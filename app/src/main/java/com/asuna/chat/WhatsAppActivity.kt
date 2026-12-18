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
 * 📱 WhatsApp vinculado (solo el owner): vincula tu WhatsApp con un código, como WhatsApp Web,
 * y aquí llegan todos tus mensajes para leerlos y responderlos. No trae el historial: solo lo nuevo.
 */
class WhatsAppActivity : Activity() {
    private lateinit var cuerpo: FrameLayout
    private lateinit var tituloBarra: android.widget.TextView
    private var chatAbierto: String? = null
    private var nombreAbierto = ""
    private var esperandoCodigo = false
    private val principal = Handler(Looper.getMainLooper())
    private val revisar = object : Runnable {
        override fun run() { if (esperandoCodigo && !isFinishing) { mostrar(); principal.postDelayed(this, 4000) } }
    }
    private val oyente: (JSONObject) -> Unit = { e ->
        when (e.optString("tipo")) {
            "whatsapp_estado" -> if (chatAbierto == null) mostrar()
            "whatsapp" -> if (chatAbierto == null) mostrar() else if (e.optString("chat") == chatAbierto) abrirChat(chatAbierto!!, nombreAbierto)
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (Api.yo.optBoolean("creador") != true) { finish(); return }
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (chatAbierto != null) { chatAbierto = null; tituloBarra.text = "📱 WhatsApp"; mostrar() } else super.onBackPressed()
    }

    private fun poner(v: android.view.View) { cuerpo.removeAllViews(); cuerpo.addView(v, FrameLayout.LayoutParams(-1, -1)) }
    private fun nota(t: String, tam: Float = 14f, color: Int = Ui.GRIS) = Ui.texto(this, t, tam, color).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 6)) }

    /** Según el estado: falta instalar · vincular · esperando el código · lista de chats. */
    private fun mostrar(): Unit = enFondo({
        // Servidor sin actualizar: la ruta no existe todavía (404) → aviso claro en vez de pantalla negra
        try { Api.get("/api/owner/whatsapp") } catch (e: Api.Error) { if (e.codigo == 404) JSONObject().put("viejo", true) else throw e }
    }) { st ->
        if (chatAbierto != null) return@enFondo
        val estado = st.optString("estado")
        val antes = esperandoCodigo
        esperandoCodigo = estado == "esperando_codigo"
        if (esperandoCodigo && !antes) principal.postDelayed(revisar, 4000)
        when {
            st.optBoolean("viejo") -> poner(Ui.columna(this).apply {
                addView(Ui.texto(context, "⚠️ El servidor de AsunaChat no está actualizado", 17f, Color.WHITE, true))
                addView(nota("Esta sección necesita la versión nueva del servidor. En el servidor, como root, corre el instalador (instalar.sh) y vuelve a entrar aquí."))
            })
            !st.optBoolean("instalado") -> poner(Ui.columna(this).apply {
                addView(Ui.texto(context, "⚠️ Falta instalar WhatsApp en el servidor", 17f, Color.WHITE, true))
                addView(nota("En el servidor, vuelve a correr instalar.sh (instala el paquete de WhatsApp) y entra otra vez aquí."))
            })
            estado == "sin_vincular" -> pantallaVincular()
            esperandoCodigo && st.optString("codigo").isNotEmpty() -> pantallaCodigo(st.optString("codigo"))
            esperandoCodigo -> pantallaVincular()
            else -> listaChats(st)
        }
    }

    private fun pantallaVincular() {
        val c = Ui.columna(this, 20)
        c.addView(Ui.texto(this, "Vincula tu WhatsApp", 21f, Color.WHITE, true))
        c.addView(nota("Te llegarán aquí todos tus mensajes nuevos y podrás responderlos, como en WhatsApp Web. No se trae el historial."))
        val numero = Ui.campo(this, "Tu número con código de país (ej: 573001234567)").apply { inputType = InputType.TYPE_CLASS_PHONE }
        c.addView(numero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 14) })
        c.addView(Ui.boton(this, "Pedir código") {
            val n = numero.text.toString().filter { it.isDigit() }
            if (n.length < 8) { Ui.aviso(this, "Escribe el número completo con el código del país"); return@boton }
            Ui.aviso(this, "Pidiendo el código a WhatsApp…")
            enFondo({ Api.post("/api/owner/whatsapp/vincular", "numero" to n) }) { r -> esperandoCodigo = true; principal.postDelayed(revisar, 4000); pantallaCodigo(r.optString("codigo")) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 12) })
        c.addView(nota("⚠️ WhatsApp no permite oficialmente estas conexiones. Se conecta como un WhatsApp Web y con cuidado (sin envíos masivos), pero el riesgo de bloqueo no es cero.", 12f),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@WhatsAppActivity, 16) })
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

    private fun listaChats(st: JSONObject): Unit = enFondo({ Api.get("/api/owner/whatsapp/chats").getJSONArray("chats") }) { chats ->
        if (chatAbierto != null) return@enFondo
        val c = Ui.columna(this, 12)
        val estado = st.optString("estado")
        val cab = Ui.fila(this).apply { setPadding(Ui.dp(context, 4), 0, Ui.dp(context, 4), Ui.dp(context, 8)) }
        cab.addView(Ui.texto(this, (if (estado == "conectado") "● Conectado" else "● Reconectando…") + (st.optString("numero").takeIf { !st.isNull("numero") && it.isNotEmpty() }?.let { " · $it" } ?: ""),
            13f, if (estado == "conectado") Ui.VERDE else Ui.GRIS), LinearLayout.LayoutParams(0, -2, 1f))
        cab.addView(Ui.texto(this, "Desvincular", 13f, Ui.ROJO).apply { setOnClickListener {
            Ui.confirmar(this@WhatsAppActivity, "Desvincular WhatsApp", "AsunaChat deja de recibir tus mensajes de WhatsApp y se borran los que están aquí.", "Desvincular") {
                enFondo({ Api.post("/api/owner/whatsapp/desvincular") }) { mostrar() } } } })
        c.addView(cab, LinearLayout.LayoutParams(-1, -2))
        if (chats.length() == 0) c.addView(nota("Todavía no hay mensajes. Los nuevos te aparecen aquí al instante.").apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        for (i in 0 until chats.length()) {
            val ch = chats.getJSONObject(i)
            val f = Ui.fila(this).apply { setPadding(Ui.dp(context, 4), Ui.dp(context, 9), Ui.dp(context, 4), Ui.dp(context, 9)) }
            f.addView(Ui.avatar(this, 46, ch.optString("nombre"), null))
            f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 8), 0)
                addView(Ui.texto(context, (if (ch.optBoolean("grupo")) "👥 " else "") + ch.optString("nombre"), 16f, Color.WHITE, true).apply { maxLines = 1 })
                addView(Ui.texto(context, ch.optString("ultimo"), 13.5f, Ui.GRIS).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                addView(Ui.texto(context, Ui.horaCorta(ch.optLong("ultimoTs")), 11.5f, Ui.GRIS))
                val n = ch.optInt("noLeidos")
                if (n > 0) addView(Ui.texto(context, if (n > 99) "99+" else n.toString(), 11.5f, Ui.NEGRO, true).apply {
                    gravity = Gravity.CENTER; background = Ui.fondo(Ui.VERDE, Ui.dp(context, 10).toFloat()); minWidth = Ui.dp(context, 20)
                    setPadding(Ui.dp(context, 6), Ui.dp(context, 1), Ui.dp(context, 6), Ui.dp(context, 1)) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(context, 4) })
            })
            f.setOnClickListener { abrirChat(ch.optString("jid"), ch.optString("nombre")) }
            c.addView(f, LinearLayout.LayoutParams(-1, -2))
        }
        poner(ScrollView(this).apply { addView(c) })
    }

    /** 💬 Un chat: mensajes y caja para responder. */
    private fun abrirChat(jid: String, nombre: String) {
        chatAbierto = jid; nombreAbierto = nombre; tituloBarra.text = nombre
        val ruta = "/api/owner/whatsapp/chats/" + java.net.URLEncoder.encode(jid, "UTF-8")
        enFondo({ val r = Api.get("$ruta/mensajes"); Api.enFondoSimple { Api.post("$ruta/leido") }; r }) { r ->
            if (chatAbierto != jid) return@enFondo
            val anterior = (cuerpo.getChildAt(0)?.tag as? android.widget.EditText)?.text?.toString() ?: ""
            val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val lista = Ui.columna(this, 10)
            val ms = r.getJSONArray("mensajes")
            val grupo = r.optJSONObject("chat")?.optBoolean("grupo") == true
            r.optJSONObject("chat")?.optString("numero")?.takeIf { it.isNotEmpty() && it != "null" }?.let { lista.addView(nota(it, 12f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2)) }
            for (i in 0 until ms.length()) {
                val m = ms.getJSONObject(i)
                val yo = m.optBoolean("yo")
                val burbuja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
                    background = Ui.fondo(if (yo) 0xFF1F3D2B.toInt() else 0xFF1C1C20.toInt(), Ui.dp(context, 14).toFloat())
                    setPadding(Ui.dp(context, 12), Ui.dp(context, 7), Ui.dp(context, 12), Ui.dp(context, 7))
                    if (grupo && !yo) addView(Ui.texto(context, m.optString("autor").takeIf { it.isNotEmpty() && it != "null" } ?: "?", 12.5f, Ui.colorNombre(m.optString("autor")), true))
                    addView(Ui.texto(context, m.optString("texto"), 15f, Color.WHITE).apply { setTextIsSelectable(true) })
                    addView(Ui.texto(context, Ui.hora12(m.optLong("creado")), 10.5f, Ui.GRIS).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(-1, -2))
                }
                lista.addView(burbuja, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = if (yo) Gravity.END else Gravity.START; topMargin = Ui.dp(this@WhatsAppActivity, 3); bottomMargin = Ui.dp(this@WhatsAppActivity, 3)
                    if (yo) leftMargin = Ui.dp(this@WhatsAppActivity, 48) else rightMargin = Ui.dp(this@WhatsAppActivity, 48) })
            }
            val scroll = ScrollView(this).apply { addView(lista) }
            raiz.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            val abajo = Ui.fila(this).apply { setPadding(Ui.dp(context, 8), Ui.dp(context, 6), Ui.dp(context, 8), Ui.dp(context, 8)) }
            val caja = Ui.campo(this, "Escribe un mensaje").apply { setText(anterior); setSelection(anterior.length); maxLines = 5
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
            raiz.tag = caja
            abajo.addView(caja, LinearLayout.LayoutParams(0, -2, 1f))
            val enviar = Ui.icono(this, R.drawable.ic_enviar, Ui.NEGRO, 24).apply {
                background = Ui.fondo(Ui.VERDE, Ui.dp(context, 24).toFloat()); setPadding(Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 12)); contentDescription = "Enviar" }
            enviar.setOnClickListener {
                val t = caja.text.toString().trim()
                if (t.isEmpty() || !enviar.isEnabled) return@setOnClickListener
                enviar.isEnabled = false; enviar.alpha = 0.5f
                enFondo({ Api.post("$ruta/mensajes", "texto" to t) }) { caja.setText(""); enviar.isEnabled = true; enviar.alpha = 1f; if (chatAbierto == jid) abrirChat(jid, nombre) }
                principal.postDelayed({ enviar.isEnabled = true; enviar.alpha = 1f }, 8000)   // si falló, se puede volver a intentar
            }
            abajo.addView(enviar, LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)).apply { leftMargin = Ui.dp(this@WhatsAppActivity, 8) })
            raiz.addView(abajo, LinearLayout.LayoutParams(-1, -2))
            poner(raiz)
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }
}
