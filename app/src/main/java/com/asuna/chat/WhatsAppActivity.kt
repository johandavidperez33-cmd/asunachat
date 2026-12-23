package com.asuna.chat

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/**
 * 📱 WhatsApp vinculado: vincula tu WhatsApp con un código, como WhatsApp Web.
 * Después, cada chat de WhatsApp sale en la lista normal de AsunaChat. No trae el historial: solo lo nuevo.
 * Lo usa el owner (panel 👑) y las cuentas de prueba a las que el owner les dio permiso (Ajustes › Vincular WhatsApp);
 * cada una con SU propio WhatsApp, separado del de las demás.
 */
class WhatsAppActivity : Activity() {
    companion object {
        /** ¿Esta cuenta puede abrir esta pantalla? (el owner, o una cuenta de prueba con permiso) */
        fun puede(): Boolean = Api.yo.optBoolean("creador") || Api.yo.optBoolean("wa_vincular")
        /** Rutas del servidor: las del panel 👑 para el owner; las suyas para una cuenta de prueba. */
        fun base(): String = if (Api.yo.optBoolean("creador")) "/api/owner/whatsapp" else "/api/whatsapp"
    }
    private val prueba get() = !Api.yo.optBoolean("creador")
    private lateinit var cuerpo: FrameLayout
    private lateinit var tituloBarra: android.widget.TextView
    private var esperandoCodigo = false
    private val principal = Handler(Looper.getMainLooper())
    private val revisar = object : Runnable {
        override fun run() { if (esperandoCodigo && !isFinishing) { mostrar(); principal.postDelayed(this, 2000) } }
    }
    private val oyente: (JSONObject) -> Unit = { e ->
        when (e.optString("tipo")) {
            "whatsapp_estado" -> mostrar()
            "whatsapp_permiso" -> if (!e.optBoolean("permitido")) runOnUiThread { Ui.aviso(this, "El owner quitó el permiso de WhatsApp"); finish() }
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (!puede()) { finish(); return }
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0B0B0E.toInt()) }
        val (barra, t) = Ui.barra(this, "📱 WhatsApp")
        tituloBarra = t
        raiz.addView(barra)
        cuerpo = FrameLayout(this)
        raiz.addView(cuerpo, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        Eventos.iniciar(this)
        Eventos.escuchar(oyente)
        mostrar()
    }

    override fun onDestroy() { super.onDestroy(); Eventos.dejar(oyente); principal.removeCallbacksAndMessages(null) }

    private fun poner(v: android.view.View) { cuerpo.removeAllViews(); cuerpo.addView(v, FrameLayout.LayoutParams(-1, -1)) }
    private fun nota(t: String, tam: Float = 14f, color: Int = Ui.GRIS) = Ui.texto(this, t, tam, color).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 6)) }

    /** Según el estado: falta instalar · vincular · esperando el código · lista de chats. */
    private fun mostrar(): Unit = enFondo({
        // Servidor sin actualizar: la ruta no existe todavía (404) → aviso claro en vez de pantalla negra
        try { Api.get(base()) } catch (e: Api.Error) { if (e.codigo == 404) JSONObject().put("viejo", true) else throw e }
    }) { st ->
        val estado = st.optString("estado")
        val antes = esperandoCodigo
        esperandoCodigo = estado == "esperando_codigo"
        if (esperandoCodigo && !antes) principal.postDelayed(revisar, 2000)
        when {
            st.optBoolean("viejo") -> poner(Ui.columna(this).apply {
                addView(Ui.texto(context, "⚠️ El servidor de AsunaChat no está actualizado", 17f, Color.WHITE, true))
                addView(nota("Esta sección necesita la versión nueva del servidor. En el servidor, como root, corre el instalador (instalar.sh) y vuelve a entrar aquí."))
            })
            !st.optBoolean("instalado") -> poner(Ui.columna(this).apply {
                addView(Ui.texto(context, "⚠️ Falta instalar WhatsApp en el servidor", 17f, Color.WHITE, true))
                addView(nota("En el servidor, vuelve a correr instalar.sh (instala el paquete de WhatsApp) y entra otra vez aquí."))
            })
            estado == "sin_vincular" -> pantallaVincular(st.optInt("chats"))
            esperandoCodigo && st.optString("codigo").isNotEmpty() -> pantallaCodigo(st.optString("codigo"))
            esperandoCodigo -> pantallaVincular(st.optInt("chats"))
            else -> pantallaConectado(st)
        }
    }

    /** [quedan]: chats de WhatsApp que siguen en AsunaChat de una vinculación anterior. */
    private fun pantallaVincular(quedan: Int = 0) {
        val c = Ui.columna(this, 20)
        c.addView(Ui.texto(this, "Vincula tu WhatsApp", 21f, Color.WHITE, true))
        c.addView(nota("Tus chats de WhatsApp saldrán en tu lista de chats de AsunaChat, junto a los de siempre, y los respondes desde ahí. No se trae el historial."))
        val numero = Ui.campo(this, "Tu número con código de país (ej: 573001234567)").apply { inputType = InputType.TYPE_CLASS_PHONE }
        c.addView(numero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 14) })
        c.addView(Ui.boton(this, "Pedir código") {
            val n = numero.text.toString().filter { it.isDigit() }
            if (n.length < 8) { Ui.aviso(this, "Escribe el número completo con el código del país"); return@boton }
            val pedir = {
                Ui.aviso(this, "Pidiendo el código a WhatsApp…")
                enFondo({ if (prueba) Api.post(base() + "/vincular", "numero" to n, "acepto" to true) else Api.post(base() + "/vincular", "numero" to n) }) { r -> esperandoCodigo = true; principal.postDelayed(revisar, 2000); pantallaCodigo(r.optString("codigo")) }
            }
            // ⚠️ Cuenta de prueba: primero el aviso del riesgo de bloqueo (sin aceptarlo, el servidor no da código)
            if (prueba) Ui.confirmar(this, "⚠️ Antes de vincular",
                "WhatsApp no permite oficialmente conectar apps como AsunaChat. Se conecta como un WhatsApp Web y con cuidado (sin envíos masivos ni respuestas automáticas), pero WhatsApp podría bloquear ese número, por un tiempo o para siempre.\n\nÚsalo solo con un número que aceptes arriesgar y con permiso de su dueño.",
                "Entiendo, vincular") { pedir() }
            else pedir()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 12) })
        c.addView(nota("⚠️ WhatsApp no permite oficialmente estas conexiones. Se conecta como un WhatsApp Web y con cuidado (sin envíos masivos), pero el riesgo de bloqueo no es cero.", 12f),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
        // 🧹 Ya se desvinculó, pero sus chats siguen en la lista
        if (quedan > 0) c.addView(Ui.boton(this, "🗑️ Borrar chats de WhatsApp ($quedan)", false) {
            Ui.confirmar(this, "Borrar chats de WhatsApp", "Se borran de AsunaChat todos los chats de WhatsApp que quedaron, con sus fotos y archivos. En tu WhatsApp no se borra nada. No se puede deshacer.", "Borrar") {
                enFondo({ Api.post(base() + "/borrar-chats") }) { Ui.aviso(this, "🗑️ Chats de WhatsApp borrados"); mostrar() } }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
        poner(ScrollView(this).apply { addView(c) })
    }

    private fun pantallaCodigo(codigo: String) {
        val c = Ui.columna(this, 20)
        c.addView(Ui.texto(this, "Tu código", 15f, Ui.GRIS).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        c.addView(Ui.texto(this, codigo.chunked(4).joinToString("-"), 38f, Color.WHITE, true).apply { gravity = Gravity.CENTER; letterSpacing = 0.12f; setTextIsSelectable(true) },
            LinearLayout.LayoutParams(-1, -2))
        c.addView(Ui.boton(this, "Copiar código", false) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("codigo", codigo)); Ui.aviso(this, "Código copiado")
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 10) })
        c.addView(nota("En el celular que tiene ese WhatsApp:\n\n1. Abre WhatsApp › ⋮ (o Configuración) › Dispositivos vinculados.\n2. Toca «Vincular un dispositivo».\n3. Abajo toca «Vincular con el número de teléfono».\n4. Escribe este código.\n\nVence en unos 3 minutos. Esta pantalla cambia sola cuando quede vinculado.", 14f, Ui.TEXTO),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
        c.addView(Ui.boton(this, "Pedir otro código", false) { esperandoCodigo = false; pantallaVincular() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 12) })
        poner(ScrollView(this).apply { addView(c) })
    }

    /** 👥 Los contactos de la agenda de WhatsApp: tocar uno abre (o crea) su chat en AsunaChat. */
    private fun contactos(): Unit = enFondo({ Api.get(base() + "/contactos").getJSONArray("contactos") }) { lista ->
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var d: android.app.Dialog? = null
        fun pintar(filtro: String) {
            col.removeAllViews()
            var n = 0
            for (i in 0 until lista.length()) {
                val ct = lista.getJSONObject(i)
                val nombre = ct.optString("nombre"); val numero = ct.optString("numero").takeIf { !ct.isNull("numero") } ?: ""
                if (filtro.isNotEmpty() && !nombre.lowercase().contains(filtro) && !numero.contains(filtro)) continue
                if (++n > 300) break
                val f = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
                f.addView(Ui.avatar(this, 40, nombre, null))
                f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, 0, 0)
                    addView(Ui.texto(context, nombre, 15f, Color.WHITE, true).apply { maxLines = 1 })
                    if (numero.isNotEmpty()) addView(Ui.texto(context, numero, 12.5f, Ui.GRIS))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                f.setOnClickListener {
                    enFondo({ Api.post(base() + "/abrir", "jid" to ct.optString("jid")) }) { r ->
                        d?.dismiss(); startActivity(android.content.Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id"))) }
                }
                col.addView(f)
            }
            if (n == 0) col.addView(nota(if (lista.length() == 0) "Todavía no llegan tus contactos. WhatsApp los manda unos minutos después de vincular." else "No hay contactos con ese nombre."))
        }
        pintar("")
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(Ui.buscador(this, "Buscar contacto") { t -> pintar(t) })
        c.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, Ui.dp(this, 380)))
        d = Ui.dialogo(this, "👥 Contactos de WhatsApp", c, null, "Cerrar", subtitulo = "Toca uno para escribirle desde AsunaChat", alto = 480)
    }

    /** ✅ Conectado: los chats de WhatsApp ya salen en la lista normal de AsunaChat. */
    private fun pantallaConectado(st: JSONObject) {
        val c = Ui.columna(this, 20)
        val conectado = st.optString("estado") == "conectado"
        c.addView(Ui.texto(this, if (conectado) "● Conectado" else "● Reconectando…", 15f, if (conectado) Ui.VERDE else Ui.GRIS, true))
        st.optString("numero").takeIf { !st.isNull("numero") && it.isNotEmpty() }?.let { c.addView(Ui.texto(this, it, 22f, Color.WHITE, true)) }
        c.addView(nota("Tus chats de WhatsApp salen en tu lista de chats de AsunaChat, junto a los de siempre: ahí los lees y respondes (texto, fotos, notas de voz, videos, stickers y documentos). Los estados de tus contactos salen en Estados, y ves quién está en línea o escribiendo. " +
            "Tus chats de AsunaChat siguen igual.\n\nChats de WhatsApp hasta ahora: ${st.optInt("chats")}", 14f, Ui.TEXTO),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 12) })
        c.addView(Ui.boton(this, "👥 Mis contactos de WhatsApp (${st.optInt("contactos")})", false) { contactos() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
        // 📸 Mis estados de AsunaChat también como estados de WhatsApp (los ven tus contactos)
        val estados = st.optBoolean("estadosAWhatsApp")
        if (!prueba) c.addView(Ui.boton(this, if (estados) "📸 Mis estados también salen en WhatsApp: SÍ" else "📸 Mis estados también salen en WhatsApp: NO", false) {
            enFondo({ Api.post(base() + "/estados", "activo" to !estados) }) { r ->
                Ui.aviso(this, if (r.optBoolean("estadosAWhatsApp")) "📸 Tus próximos estados también salen en WhatsApp" else "Tus estados quedan solo en AsunaChat"); mostrar() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 10) })
        c.addView(Ui.boton(this, "Ir a mis chats") { startActivity(android.content.Intent(this, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)); finish() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
        c.addView(Ui.boton(this, "Desvincular WhatsApp", false) {
            Ui.confirmar(this, "Desvincular WhatsApp", "AsunaChat deja de recibir y mandar tus mensajes de WhatsApp. Sus chats también se borran de AsunaChat, con sus fotos y archivos. En tu WhatsApp no se borra nada. No se puede deshacer.", "Desvincular y borrar") {
                enFondo({ Api.post(base() + "/desvincular", "borrar" to true) }) { mostrar() } }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 10) })
        c.addView(nota("⚠️ WhatsApp no permite oficialmente estas conexiones. Se conecta como un WhatsApp Web y con cuidado, pero el riesgo de bloqueo no es cero.", 12f),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
        poner(ScrollView(this).apply { addView(c) })
    }
}
