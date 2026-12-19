package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/**
 * 👑 Panel del owner (solo la cuenta del creador de AsunaChat):
 * resumen de la app, reportes con sus pruebas y acciones (borrar mensaje, suspender cuenta, cerrar grupo),
 * buscar cuentas para suspender o reactivar, y mandar un anuncio a todos.
 */
class PanelOwnerActivity : Activity() {
    private lateinit var col: LinearLayout
    private var verResueltos = false

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (Api.yo.optBoolean("creador") != true) { finish(); return }
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0B0B0E.toInt()) }
        raiz.addView(Ui.barra(this, "👑 Panel del owner").first)
        col = Ui.columna(this, 16)
        raiz.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        cargar()
    }

    /** Botón del panel: sin el tamaño mínimo de Android, texto en una línea y que se achica si no cabe. */
    private fun botonPanel(t: String, hacer: () -> Unit) = Ui.boton(this, t, false) { hacer() }.apply {
        minWidth = 0; minimumWidth = 0; minHeight = Ui.dp(context, 52); minimumHeight = Ui.dp(context, 52); stateListAnimator = null
        textSize = 14f; maxLines = 1; setPadding(Ui.dp(context, 8), Ui.dp(context, 12), Ui.dp(context, 8), Ui.dp(context, 12))
        if (android.os.Build.VERSION.SDK_INT >= 26) setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
    }

    private fun cargar() {
        enFondo({ Pair(Api.get("/api/owner/resumen"), Api.get("/api/owner/reportes" + if (verResueltos) "?estado=resueltos" else "").getJSONArray("reportes")) }) { (res, reps) ->
            col.removeAllViews()
            // 📊 Resumen
            val cuadros = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            var filaC: LinearLayout? = null
            fun cuadro(num: Any, que: String, color: Int = Color.WHITE) = (filaC?.takeIf { it.childCount < 2 } ?: Ui.fila(this).also { filaC = it
                cuadros.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@PanelOwnerActivity, 6) }) }).addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = Ui.fondo(0xFF161618.toInt(), Ui.dp(context, 16).toFloat()); setPadding(0, Ui.dp(context, 12), 0, Ui.dp(context, 12))
                addView(Ui.texto(context, num.toString(), 22f, color, true).apply { gravity = Gravity.CENTER })
                addView(Ui.texto(context, que, 12f, Ui.GRIS).apply { gravity = Gravity.CENTER; maxLines = 1 })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(Ui.dp(this@PanelOwnerActivity, 3), 0, Ui.dp(this@PanelOwnerActivity, 3), 0) })
            cuadro(res.optInt("usuarios"), "Cuentas"); cuadro(res.optInt("enLinea"), "En línea", Ui.VERDE)
            cuadro(res.optInt("mensajesHoy"), "Mensajes hoy"); cuadro(res.optInt("reportesPendientes"), "Reportes", if (res.optInt("reportesPendientes") > 0) Ui.ROJO else Color.WHITE)
            col.addView(cuadros, LinearLayout.LayoutParams(-1, -2))
            col.addView(Ui.texto(this, "${res.optInt("grupos")} grupos · ${res.optInt("nuevosHoy")} cuentas nuevas hoy · ${res.optInt("suspendidos")} suspendidas", 13f, Ui.GRIS).apply {
                gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 4)) }, LinearLayout.LayoutParams(-1, -2))

            // 🛠️ Herramientas
            val herr = Ui.fila(this).apply { setPadding(Ui.dp(context, 4), 0, Ui.dp(context, 4), Ui.dp(context, 6)); clipChildren = false; clipToPadding = false }
            fun boton(t: String, hacer: () -> Unit) = herr.addView(botonPanel(t, hacer), LinearLayout.LayoutParams(0, Ui.dp(this@PanelOwnerActivity, 54), 1f).apply { setMargins(Ui.dp(this@PanelOwnerActivity, 4), Ui.dp(this@PanelOwnerActivity, 10), Ui.dp(this@PanelOwnerActivity, 4), Ui.dp(this@PanelOwnerActivity, 4)) })
            boton("👥 Cuentas") { buscarCuentas("") }
            boton("📢 Anuncio") { anuncio() }
            boton("🤖 Bot") { bot() }
            col.addView(herr, LinearLayout.LayoutParams(-1, -2))
            col.addView(botonPanel("✨ Foto de Asuna IA") {
                Ui.elegir(this@PanelOwnerActivity, "Foto de Asuna IA", listOf("Subir una foto de la galería" to null, "Volver al robotín 🤖" to null), -1) { i ->
                    if (i == 0) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 792)
                    else enFondo({ Api.post("/api/owner/ia/foto") }) { Ui.aviso(this@PanelOwnerActivity, "Asuna IA volvió al robotín 🤖") }
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@PanelOwnerActivity, 8) })
            col.addView(botonPanel("📱 Mi WhatsApp (como WhatsApp Web)") { startActivity(Intent(this@PanelOwnerActivity, WhatsAppActivity::class.java)) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@PanelOwnerActivity, 8) })
            col.addView(botonPanel("🐞 Fallos de la app (${res.optInt("fallos")} en 7 días)") { fallos() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@PanelOwnerActivity, 8) })

            // 🚩 Reportes
            val cab = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 22), 0, Ui.dp(context, 8)) }
            cab.addView(Ui.texto(this, if (verResueltos) "✅ Reportes atendidos" else "🚩 Reportes pendientes", 17f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
            cab.addView(Ui.texto(this, if (verResueltos) "Ver pendientes" else "Ver atendidos", 13f, Ui.ROSA).apply { setOnClickListener { verResueltos = !verResueltos; cargar() } })
            col.addView(cab, LinearLayout.LayoutParams(-1, -2))
            if (reps.length() == 0) col.addView(Ui.texto(this, if (verResueltos) "Todavía no hay reportes atendidos." else "🎉 No hay reportes pendientes.", 14f, Ui.GRIS).apply {
                gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 20), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
            for (i in 0 until reps.length()) col.addView(tarjetaReporte(reps.getJSONObject(i)), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@PanelOwnerActivity, 12) })
        }
    }

    private fun tarjetaReporte(r: JSONObject): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.fondo(0xFF161618.toInt(), Ui.dp(context, 18).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x22FFFFFF) }
        setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14), Ui.dp(context, 12))
        val tipo = r.optString("tipo")
        val u = r.optJSONObject("usuario"); val g = r.optJSONObject("grupo"); val de = r.optJSONObject("de")
        val que = when (tipo) { "mensaje" -> "💬 Mensaje de ${u?.optString("nombre") ?: "?"}"; "grupo" -> "👥 Grupo «${g?.optString("nombre") ?: "borrado"}»"; else -> "👤 ${u?.optString("nombre") ?: "?"} (@${u?.optString("usuario")})" }
        addView(Ui.texto(context, que, 16f, Color.WHITE, true))
        addView(Ui.texto(context, "Motivo: ${r.optString("motivo").ifEmpty { "sin motivo" }}", 14f, 0xFFFFB4B4.toInt()).apply { setPadding(0, Ui.dp(context, 3), 0, 0) })
        addView(Ui.texto(context, "Reportó: ${de?.optString("nombre") ?: "?"} · ${Ui.horaCorta(r.optLong("creado"))}" + (if (u?.optBoolean("suspendido") == true) " · 🚫 cuenta suspendida" else ""), 12f, Ui.GRIS))
        // 🔎 Pruebas (lo que la persona que reportó podía ver)
        val ps = r.optJSONArray("pruebas")
        if (ps != null && ps.length() > 0) addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.fondo(0xFF0E0E10.toInt(), Ui.dp(context, 12).toFloat())
            setPadding(Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8))
            for (k in 0 until ps.length()) {
                val m = ps.getJSONObject(k)
                val linea = Ui.fila(context).apply { setPadding(0, Ui.dp(context, 3), 0, Ui.dp(context, 3)) }
                val txt = when { m.optBoolean("borrado") -> "🚫 (borrado)"; m.optString("texto").isNotEmpty() -> m.optString("texto"); else -> MainActivity.resumen(m) }
                linea.addView(Ui.texto(context, "${m.optJSONObject("de")?.optString("nombre") ?: "Sistema"}: $txt", 13f, 0xFFDADADF.toInt()).apply { maxLines = 4 }, LinearLayout.LayoutParams(0, -2, 1f))
                val foto = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() }
                if (foto != null) linea.addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; Imagenes.poner(this, foto, 200)
                    setOnClickListener { startActivity(Intent(this@PanelOwnerActivity, FotoActivity::class.java).putExtra("foto", foto)) }
                }, LinearLayout.LayoutParams(Ui.dp(context, 46), Ui.dp(context, 46)).apply { leftMargin = Ui.dp(context, 8) })
                addView(linea)
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 8) })
        // ⚡ Acciones
        val acciones = mutableListOf<Triple<Int, String, Int>>()
        val hacer = mutableListOf<() -> Unit>()
        fun accion(ic: Int, t: String, color: Int = Color.WHITE, f: () -> Unit) { acciones.add(Triple(ic, t, color)); hacer.add(f) }
        if (tipo == "mensaje") accion(R.drawable.ic_borrar, "Borrar el mensaje", Ui.ROJO) {
            Ui.confirmar(this@PanelOwnerActivity, "🗑️ Borrar mensaje", "Se borrará para todos en ese chat.", "Borrar") {
                enFondo({ Api.post("/api/owner/borrar-mensaje", "id" to r.optInt("objetivo")) }) { resolver(r, "resuelto") } } }
        if (u != null) {
            val susp = u.optBoolean("suspendido")
            accion(R.drawable.ic_bloquear, if (susp) "Reactivar la cuenta" else "Suspender la cuenta", if (susp) Ui.VERDE else Ui.ROJO) { suspender(u, !susp) { resolver(r, "resuelto") } }
            if (!u.optBoolean("creador")) accion(R.drawable.ic_borrar, "Eliminar la cuenta", Ui.ROJO) { eliminar(u) }
        }
        if (g != null) accion(R.drawable.ic_vaciar, "Cerrar el grupo", Ui.ROJO) {
            Ui.confirmar(this@PanelOwnerActivity, "⛔ Cerrar grupo", "El grupo «${g.optString("nombre")}» se borrará para sus ${g.optInt("miembros")} miembros.", "Cerrar") {
                enFondo({ Api.post("/api/owner/cerrar-grupo", "chat_id" to g.optInt("id")) }) { resolver(r, "resuelto") } } }
        if (r.optString("estado") == "pendiente") {
            accion(R.drawable.ic_leido, "Marcar como atendido") { resolver(r, "resuelto") }
            accion(R.drawable.ic_cerrar, "Descartar (no pasa nada)") { resolver(r, "descartado") }
        } else accion(R.drawable.ic_refrescar, "Volver a pendientes") { resolver(r, "pendiente") }
        addView(botonPanel("⚡ Acciones") { Ui.acciones(this@PanelOwnerActivity, que, acciones) { i -> hacer[i]() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 10) })
    }

    private fun resolver(r: JSONObject, estado: String) = enFondo({ Api.post("/api/owner/reportes/${r.optInt("id")}", "estado" to estado) }) {
        Ui.aviso(this, when (estado) { "resuelto" -> "✅ Reporte atendido"; "descartado" -> "Reporte descartado"; else -> "Reporte pendiente otra vez" }); cargar() }

    private fun suspender(u: JSONObject, si: Boolean, luego: () -> Unit = { cargar() }) {
        val titulo = if (si) "🚫 Suspender a ${u.optString("nombre")}" else "✅ Reactivar a ${u.optString("nombre")}"
        val texto = if (si) "No podrá entrar a AsunaChat hasta que lo reactives. Se cierran sus sesiones abiertas." else "Podrá volver a entrar a AsunaChat."
        Ui.confirmar(this, titulo, texto, if (si) "Suspender" else "Reactivar") {
            enFondo({ Api.post("/api/owner/suspender", "usuario_id" to u.optInt("id"), "suspender" to si) }) {
                Ui.aviso(this, if (si) "🚫 Cuenta suspendida" else "✅ Cuenta reactivada"); luego() } }
    }

    /** ⚙️ Qué hacer con una cuenta: suspender/reactivar o eliminar para siempre. */
    private fun opcionesCuenta(u: JSONObject) {
        val susp = u.optBoolean("suspendido")
        val wa = u.optBoolean("wa_vincular")
        val opciones = mutableListOf(
            Triple(R.drawable.ic_bloquear, if (susp) "Reactivar la cuenta" else "Suspender la cuenta", if (susp) Ui.VERDE else Ui.ROJO),
            Triple(R.drawable.ic_borrar, "Eliminar la cuenta", Ui.ROJO))
        if (!u.optBoolean("whatsapp")) opciones.add(Triple(R.drawable.ic_link, if (wa) "Quitar permiso de vincular WhatsApp" else "Permitir vincular WhatsApp (prueba)", if (wa) Ui.ROJO else Ui.VERDE))
        Ui.acciones(this, u.optString("nombre"), opciones) { i -> when (i) { 0 -> suspender(u, !susp); 1 -> eliminar(u); else -> permisoWhatsApp(u, !wa) } }
    }
    /** 📱 Dar o quitar a una cuenta el botón «Vincular WhatsApp» (en sus Ajustes). Al quitarlo se desvincula su WhatsApp. */
    private fun permisoWhatsApp(u: JSONObject, dar: Boolean) {
        val hacer = { enFondo({ Api.post("/api/owner/whatsapp/permitir", "usuario_id" to u.optInt("id"), "permitir" to dar) }) {
            Ui.aviso(this, if (dar) "📱 @${u.optString("usuario")} ya puede vincular su WhatsApp (Ajustes › Vincular WhatsApp)" else "Permiso quitado: su WhatsApp se desvinculó") } }
        if (dar) hacer() else Ui.confirmar(this, "Quitar permiso de WhatsApp", "Se desvincula el WhatsApp de @${u.optString("usuario")}. Sus chats que ya llegaron se quedan como historial. Tu WhatsApp no se toca.", "Quitar") { hacer() }
    }
    private fun eliminar(u: JSONObject) = Ui.confirmar(this, "🗑️ Eliminar a ${u.optString("nombre")}",
        "La cuenta @${u.optString("usuario")} se borra para siempre: pierde su nombre, foto y número, sale de sus grupos y no podrá volver a entrar. No se puede deshacer.", "Eliminar") {
        enFondo({ Api.post("/api/owner/eliminar-cuenta", "usuario_id" to u.optInt("id")) }) { Ui.aviso(this, "🗑️ Cuenta eliminada"); cargar() } }

    /** 👥 Buscar cuentas para suspender o reactivar. */
    private fun buscarCuentas(t: String) {
        enFondo({ Api.get("/api/owner/usuarios?q=" + java.net.URLEncoder.encode(t, "UTF-8")).getJSONArray("usuarios") }) { us ->
            val c = Ui.columna(this)
            val campo = Ui.campo(this, "Buscar por nombre o @usuario").apply { setText(t) }
            c.addView(campo)
            var d: android.app.Dialog? = null
            c.addView(botonPanel("🔎 Buscar") { d?.dismiss(); buscarCuentas(campo.text.toString().trim()) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@PanelOwnerActivity, 8); bottomMargin = Ui.dp(this@PanelOwnerActivity, 6) })
            for (i in 0 until us.length()) {
                val u = us.getJSONObject(i)
                val f = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 7), 0, Ui.dp(context, 7)) }
                f.addView(Ui.avatar(this, 38, u.optString("nombre"), u.optString("foto").ifEmpty { null }))
                f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0)
                    addView(Ui.texto(context, "", 15f, Color.WHITE, true).apply { text = Ui.conInsignia(context, u.optString("nombre"), u) })
                    addView(Ui.texto(context, "@${u.optString("usuario")}" + (if (u.optInt("reportes") > 0) " · 🚩 ${u.optInt("reportes")}" else "") + (if (u.optBoolean("suspendido")) " · 🚫 suspendida" else "") + (if (u.optBoolean("wa_vincular")) " · 📱 WhatsApp" else ""), 12f, Ui.GRIS))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (!u.optBoolean("creador")) f.setOnClickListener { d?.dismiss(); opcionesCuenta(u) }
                c.addView(f)
            }
            d = Ui.dialogo(this, "👥 Cuentas", ScrollView(this).apply { addView(c) }, null, "Cerrar", subtitulo = "Toca una cuenta para suspenderla, eliminarla o darle WhatsApp", alto = 460)
        }
    }

    /** 🤖 Vincular el bot de WhatsApp (como «dispositivos vinculados»): código de 6 números que vence en 10 minutos. */
    /** 🐞 Los cierres de golpe que tuvo la app en los celulares de la gente (para arreglarlos). */
    private fun fallos() = enFondo({ Api.get("/api/owner/fallos").getJSONArray("fallos") }) { lista ->
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (lista.length() == 0) col.addView(Ui.texto(this, "✅ Ningún fallo. ¡Todo estable!", 14f, Ui.GRIS))
        for (i in 0 until lista.length()) { val f = lista.getJSONObject(i)
            col.addView(Ui.texto(this, "${Ui.haceCuanto(f.optLong("creado"))} · @${f.optString("usuario")}", 12.5f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 10), 0, 2) })
            col.addView(Ui.texto(this, f.optString("texto").take(900), 11f, Color.WHITE).apply { setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE }) }
        Ui.dialogo(this, "🐞 Fallos de la app", android.widget.ScrollView(this).apply { addView(col) }, null, "Cerrar", alto = 480)
    }

    private fun bot(): Unit { enFondo({ Api.get("/api/owner/bot") }) { st ->
        val c = Ui.columna(this)
        val nombreActual = st.optString("nombre")
        val foto = st.optString("foto").takeIf { !st.isNull("foto") && it.isNotBlank() }
        val cab = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = Ui.fondo(0xFF161618.toInt(), Ui.dp(context, 18).toFloat())
            setPadding(0, Ui.dp(context, 16), 0, Ui.dp(context, 16))
            addView(Ui.avatar(context, 88, nombreActual, foto).apply {
                setOnClickListener { seleccionarFotoBot() }
            })
            addView(Ui.texto(context, nombreActual, 21f, Color.WHITE, true))
            addView(Ui.texto(context, "@${st.optString("usuario")}", 14f, Ui.GRIS))
            addView(Ui.texto(context, if (st.optBoolean("conectado")) "● Conectado" else if (st.optBoolean("vinculado")) "● Desconectado" else "● Sin vincular", 13f, if (st.optBoolean("conectado")) Ui.VERDE else Ui.GRIS))
        }
        c.addView(cab)
        c.addView(botonPanel("Cambiar foto de perfil") { seleccionarFotoBot() })
        val nombre = Ui.campo(this, "Nombre").apply { setText(nombreActual) }
        val usuario = Ui.campo(this, "Usuario").apply { setText(st.optString("usuario")) }
        val clave = Ui.campo(this, "Nueva contraseña (opcional)").apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        c.addView(Ui.texto(this, "Nombre visible", 13f, Ui.GRIS)); c.addView(nombre)
        c.addView(Ui.texto(this, "Nombre de usuario", 13f, Ui.GRIS)); c.addView(usuario)
        c.addView(Ui.texto(this, "Seguridad", 13f, Ui.GRIS)); c.addView(clave)
        c.addView(Ui.texto(this, "Deja la contraseña vacía para conservar la actual.", 12f, Ui.GRIS))
        var d: android.app.Dialog? = null
        c.addView(botonPanel("Guardar cambios") {
            val n = nombre.text.toString().trim()
            val u = usuario.text.toString().trim().removePrefix("@")
            val k = clave.text.toString()
            if (n.isBlank() || u.isBlank() || (k.isNotEmpty() && k.length < 8)) {
                Ui.aviso(this, "Revisa el nombre, usuario y contraseña (mínimo 8 caracteres)")
            } else enFondo({ Api.post("/api/owner/bot/perfil", "nombre" to n, "usuario" to u, "clave" to k.takeIf { it.isNotEmpty() }) }) {
                d?.dismiss(); Ui.aviso(this, "Perfil actualizado"); bot()
            }
        })
        c.addView(Ui.texto(this, "Conexión del bot", 15f, Color.WHITE, true))
        c.addView(botonPanel("Vincular con código") { d?.dismiss(); pedirCodigoBot() })
        if (st.optBoolean("vinculado")) c.addView(botonPanel("Desvincular bot") {
            Ui.confirmar(this, "Desvincular el bot", "El bot dejará de responder en AsunaChat.", "Desvincular") {
                enFondo({ Api.post("/api/owner/bot/desvincular") }) { d?.dismiss(); bot() }
            }
        })
        dialogoBot = Ui.dialogo(this, "Administrar bot", ScrollView(this).apply { addView(c) }, null, "Cerrar", alto = 560)
        d = dialogoBot
    } }
    private var dialogoBot: android.app.Dialog? = null
    private fun seleccionarFotoBot() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 791)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 792) {
            enFondo({ Api.post("/api/owner/ia/foto", "foto" to (Ui.fotoEnBase64(this, uri, 1024) ?: throw Api.Error(0, "No pude leer esa foto"))) }) {
                Ui.aviso(this, "Foto de Asuna IA actualizada ✨") }
            return
        }
        if (requestCode != 791) return
        enFondo({
            val foto = Ui.fotoEnBase64(this, uri, 1440) ?: throw Api.Error(0, "No pude leer esa foto")
            Api.post("/api/owner/bot/perfil", "foto" to foto)
        }) { dialogoBot?.dismiss(); Ui.aviso(this, "Foto del bot actualizada"); bot() }
    }

    private fun pedirCodigoBot() = enFondo({ Api.post("/api/owner/bot/codigo") }) { r ->
        val comando = "#asunachat vincular ${Api.servidor} ${r.optString("codigo")}"
        val c = Ui.columna(this)
        c.addView(Ui.texto(this, r.optString("codigo").chunked(3).joinToString(" "), 34f, Color.WHITE, true).apply { gravity = Gravity.CENTER; letterSpacing = 0.1f })
        c.addView(Ui.texto(this, "En WhatsApp, escríbele al bot este mensaje (vence en ${r.optInt("minutos")} minutos):", 13f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 12), 0, Ui.dp(context, 6)) })
        c.addView(Ui.texto(this, comando, 13f, Color.WHITE).apply { setTextIsSelectable(true)
            background = Ui.fondo(0x22FFFFFF, Ui.dp(context, 12).toFloat()); setPadding(Ui.dp(context, 12), Ui.dp(context, 10), Ui.dp(context, 12), Ui.dp(context, 10)) })
        Ui.dialogo(this, "🔗 Vincular el bot", c, "Copiar mensaje", "Cerrar", alPrimario = {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("bot", comando))
            Ui.aviso(this, "Copiado: pégalo en el chat del bot en WhatsApp") })
    }

    /** 📢 Anuncio a todas las personas conectadas (les llega como notificación). */
    private fun anuncio() = Ui.pedirTexto(this, "📢 Anuncio para todos", "Escribe el anuncio…", boton = "Enviar", subtitulo = "Le llega como notificación a todas las personas conectadas") { t ->
        if (t.isBlank()) return@pedirTexto
        enFondo({ Api.post("/api/owner/anuncio", "texto" to t) }) { r -> Ui.aviso(this, "📢 Enviado a ${r.optInt("enviados")} personas") }
    }
}
