package com.asuna.chat

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/** Info del chat: perfil del otro, o datos del grupo (miembros, admins, enlace, salir). */
class InfoChatActivity : Activity() {
    private var chatId = 0
    private lateinit var col: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        chatId = intent.getIntExtra("chat", 0)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(Ui.barra(this, "Info").first)
        col = Ui.columna(this, 20).apply { gravity = Gravity.CENTER_HORIZONTAL }
        raiz.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        cargar()
    }

    private fun cargar(): Unit = enFondo({ Api.get("/api/chats/$chatId") }) { r -> pintar(r) }

    private fun pintar(r: JSONObject) {
        col.removeAllViews()
        val chat = r.getJSONObject("chat"); chatActual = chat
        val grupo = chat.optString("tipo") == "grupo"
        val admin = chat.optString("rol") == "admin"
        val av = Ui.avatar(this, 110, chat.optString("nombre"), chat.optString("foto").ifEmpty { null })
        val fotoChat = chat.optString("foto").takeIf { !chat.isNull("foto") && it.isNotEmpty() }
        av.setOnClickListener {
            val ver = { if (fotoChat != null) startActivity(Intent(this, FotoActivity::class.java).putExtra("foto", fotoChat)) else Ui.aviso(this, "Sin foto de perfil") }
            if (grupo && admin) Ui.hojaCirculos(this, listOf(
                Triple(R.drawable.ic_info, "Ver foto") { ver() },
                Triple(R.drawable.ic_cam, "Cámara") { startActivityForResult(Intent(this, CamaraActivity::class.java), 6) },
                Triple(R.drawable.ic_img, "Galería") { startActivityForResult(Intent(Intent.ACTION_PICK).setType("image/*"), 6) }))
            else ver()
        }
        col.addView(av)
        val otroI = chat.optJSONObject("otro")?.takeIf { !grupo }
        col.addView(Ui.texto(this, "", 24f, negrita = true).apply { text = Ui.conInsignia(context, chat.optString("nombre"), otroI, 24f); gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 12), 0, 0) })
        if (otroI?.optBoolean("creador") == true) col.addView(Ui.etiquetaCreador(this), LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(this@InfoChatActivity, 6); bottomMargin = Ui.dp(this@InfoChatActivity, 4) })

        if (!grupo) {
            val o = chat.optJSONObject("otro") ?: return
            col.addView(Ui.texto(this, "@" + o.optString("usuario") + "  ⧉", 15f, Ui.GRIS).apply { gravity = Gravity.CENTER
                setOnClickListener { (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("usuario", "@" + o.optString("usuario"))); Ui.aviso(this@InfoChatActivity, "Usuario copiado") } }, LinearLayout.LayoutParams(-1, -2))
            col.addView(Ui.texto(this, when { o.optBoolean("enLinea") -> "en línea"; o.optLong("ultimaVez") > 0 -> "últ. vez " + Ui.ultimaVez(o.optLong("ultimaVez")); else -> "desconectado" }, 13f, if (o.optBoolean("enLinea")) Ui.VERDE else Ui.GRIS).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
            botonesRapidos()
            tarjeta().apply {
                addView(Ui.texto(context, "Info", 13f, Ui.GRIS))
                addView(Ui.texto(context, o.optString("info").ifEmpty { "Sin info" }, 16f).apply { setPadding(0, Ui.dp(context, 4), 0, 0) })
            }
            opcionesComunes()
            tarjeta().apply {
                addView(fila(R.drawable.ic_grupo, "Guardar en contactos", android.graphics.Color.WHITE) {
                    Ui.pedirTexto(this@InfoChatActivity, "📇 Guardar contacto", "Nombre para el contacto", o.optString("nombre")) { t ->
                        enFondo({ Api.post("/api/contactos", "usuario" to o.optString("usuario"), "nombre" to t) }) {
                            Ui.aviso(this@InfoChatActivity, "📇 Guardado en tus contactos") } }
                })
                addView(fila(R.drawable.ic_bloquear, if (o.optBoolean("bloqueado")) "Desbloquear a ${o.optString("nombre")}" else "Bloquear a ${o.optString("nombre")}", Ui.ROJO) { AccionesChat.bloquear(this@InfoChatActivity, o) { cargar() } })
                addView(fila(R.drawable.ic_reportar, "Reportar a ${o.optString("nombre")}", Ui.ROJO) { AccionesChat.reportar(this@InfoChatActivity, "usuario", o.optInt("id"), o.optString("nombre")) })
                addView(fila(R.drawable.ic_borrar, "Eliminar chat", Ui.ROJO) { AccionesChat.eliminar(this@InfoChatActivity, chatId) })
            }
            return
        }
        col.addView(Ui.texto(this, "Grupo · ${chat.optInt("miembros")} miembros", 14f, Ui.GRIS).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        botonesRapidos()
        if (r.optString("invitacion").let { it.isNotEmpty() && it != "null" }) compartir(chat.optString("nombre"), r.optString("invitacion"), admin)
        opcionesComunes()

        // ⚙️ Permisos según los ajustes del grupo (como WhatsApp)
        val aj = chat.optJSONObject("ajustes") ?: JSONObject()
        val puedeEditar = admin || aj.optString("editar", "todos") == "todos"
        val puedeAgregar = admin || aj.optString("agregar", "admins") == "todos"

        // 📝 Descripción del grupo
        val desc = chat.optString("descripcion")
        if (desc.isNotEmpty() || puedeEditar) tarjeta().apply {
            addView(Ui.texto(context, "Descripción", 13f, Ui.GRIS, true))
            addView(Ui.texto(context, desc.ifEmpty { "Agrega una descripción del grupo" }, 15f, if (desc.isEmpty()) Ui.ROSA else Ui.TEXTO).apply {
                setPadding(0, Ui.dp(context, 4), 0, 0)
                if (puedeEditar) setOnClickListener {
                    val c = Ui.campo(this@InfoChatActivity, "Reglas, de qué trata el grupo…").apply { setText(desc); minLines = 3 }
                    Ui.dialogo(this@InfoChatActivity, "📝 Descripción", c, "Guardar", alPrimario = {
                        enFondo({ Api.post("/api/chats/$chatId/descripcion", "descripcion" to c.text.toString()) }) { cargar() } })
                }
            })
        }

        if (puedeEditar) {
            val cambiar = Ui.boton(this, "✏️ Cambiar nombre", false) {
                Ui.pedirTexto(this, "✏️ Nombre del grupo", "Nombre del grupo", chat.optString("nombre")) { t ->
                    enFondo({ Api.post("/api/chats/$chatId/nombre", "nombre" to t) }) { cargar() } }
            }
            col.addView(cambiar); Ui.margen(cambiar, this, arriba = 16)
        }
        if (puedeAgregar) {
            val agregar = Ui.boton(this, "➕ Agregar persona") {
                Ui.pedirTexto(this, "➕ Agregar al grupo", "@usuario o número (+57…)", boton = "Agregar", subtitulo = "Escribe su usuario o su número completo") { t ->
                    enFondo({ Api.post("/api/chats/$chatId/agregar", "usuario" to t.trim().removePrefix("@")) }) { Ui.aviso(this, "✅ Agregado al grupo"); cargar() } }
            }
            col.addView(agregar); Ui.margen(agregar, this, arriba = 18)
        }

        if (admin) {
            // 🙋 Solicitudes para entrar (cuando el grupo pide aprobación)
            val nSol = chat.optInt("solicitudes")
            if (aj.optBoolean("aprobar") || nSol > 0) tarjeta().addView(fila(R.drawable.ic_info, "🙋 Solicitudes pendientes ($nSol)", if (nSol > 0) Ui.ROSA else android.graphics.Color.WHITE) { verSolicitudes() })
            // ⚙️ Ajustes del grupo
            tarjeta().apply {
                addView(Ui.texto(context, "⚙️ Ajustes del grupo (solo admins)", 13f, Ui.GRIS, true))
                fun quien(v: String) = if (v == "admins") "Solo admins" else "Todos"
                fun opcion(icono: Int, titulo: String, explica: String, clave: String, porDefecto: String) {
                    val actual = aj.optString(clave, porDefecto)
                    addView(fila(icono, "$titulo:  ${quien(actual)}") {
                        Ui.elegir(this@InfoChatActivity, titulo, listOf("Todos los miembros" to "Cualquiera del grupo puede hacerlo", "Solo admins" to "Solo los administradores"),
                            if (actual == "admins") 1 else 0, subtitulo = explica) { i -> guardarAjuste(clave to if (i == 1) "admins" else "todos") }
                    })
                }
                opcion(R.drawable.ic_enviar, "Enviar mensajes", "¿Quién puede escribir en el grupo?", "enviar", "todos")
                opcion(R.drawable.ic_editar, "Editar la info del grupo", "Nombre, foto y descripción", "editar", "todos")
                opcion(R.drawable.ic_grupo, "Agregar personas", "¿Quién puede sumar gente al grupo?", "agregar", "admins")
                val apr = aj.optBoolean("aprobar")
                addView(fila(R.drawable.ic_leido, "Aprobar nuevos miembros:  " + if (apr) "Sí" else "No") {
                    Ui.elegir(this@InfoChatActivity, "Aprobar nuevos miembros", listOf("Desactivado" to "Entran directo con el enlace", "Activado" to "Quedan en espera hasta que un admin los apruebe"),
                        if (apr) 1 else 0) { i -> guardarAjuste("aprobar" to (i == 1)) }
                })
            }
        }

        col.addView(Ui.texto(this, "Miembros", 15f, Ui.ROSA, true).apply { setPadding(0, Ui.dp(context, 22), 0, Ui.dp(context, 6)) }, LinearLayout.LayoutParams(-1, -2))
        val ms = r.getJSONArray("miembros")
        for (i in 0 until ms.length()) {
            val m = ms.getJSONObject(i)
            val f = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
            f.addView(Ui.avatar(this, 42, m.optString("nombre"), m.optString("foto").ifEmpty { null }))
            val yo = m.optInt("id") == Api.miId
            f.addView(Ui.texto(this, "", 15f).apply { text = android.text.SpannableStringBuilder("  ").append(Ui.conInsignia(context, if (yo) "Tú" else m.optString("nombre"), m)).append("  ·  @" + m.optString("usuario") + if (m.optBoolean("creador")) "  👑" else "") }, LinearLayout.LayoutParams(0, -2, 1f))
            if (m.optString("rol") == "owner") f.addView(Ui.texto(this, "👑 Owner", 12f, 0xFFF5C542.toInt(), true))
            else if (m.optString("rol") == "admin") f.addView(Ui.texto(this, "Admin", 12f, Ui.VERDE, true))
            if (!yo) f.setOnClickListener { opcionesMiembro(m, admin) }
            col.addView(f, LinearLayout.LayoutParams(-1, -2))
        }

        val salir = Ui.boton(this, "🚪 Salir del grupo", false) {
            Ui.confirmar(this, "🚪 Salir del grupo", "¿Seguro que quieres salir de \"${chat.optString("nombre")}\"?", "Salir") {
                enFondo({ Api.post("/api/chats/$chatId/salir") }) {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish()
                }
            }
        }
        salir.setTextColor(Ui.ROJO)
        tarjeta().addView(fila(R.drawable.ic_reportar, "Reportar grupo", Ui.ROJO) { AccionesChat.reportar(this, "grupo", chatId, chat.optString("nombre")) })
        col.addView(salir); Ui.margen(salir, this, arriba = 24)
    }

    private fun guardarAjuste(par: Pair<String, Any>) = enFondo({ Api.post("/api/chats/$chatId/ajustes", par) }) { Ui.aviso(this, "⚙️ Ajuste guardado"); cargar() }

    /** 🙋 Lista de quienes pidieron entrar: aceptar o rechazar. */
    private fun verSolicitudes(): Unit = enFondo({ Api.get("/api/chats/$chatId/solicitudes").getJSONArray("solicitudes") }) { lista ->
        if (lista.length() == 0) { Ui.aviso(this, "No hay solicitudes pendientes"); return@enFondo }
        val c = Ui.columna(this)
        var d: android.app.Dialog? = null
        for (i in 0 until lista.length()) {
            val u = lista.getJSONObject(i)
            val f = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
            f.addView(Ui.avatar(this, 40, u.optString("nombre"), u.optString("foto").ifEmpty { null }))
            f.addView(Ui.texto(this, "", 15f).apply { text = android.text.SpannableStringBuilder("  ").append(Ui.conInsignia(context, u.optString("nombre"), u)) }, LinearLayout.LayoutParams(0, -2, 1f))
            fun responder(si: Boolean) = enFondo({ Api.post("/api/chats/$chatId/solicitudes", "usuario_id" to u.optInt("id"), "aceptar" to si) }) {
                Ui.aviso(this, if (si) "✅ ${u.optString("nombre")} entró al grupo" else "Solicitud rechazada"); d?.dismiss(); cargar() }
            f.addView(Ui.texto(this, "✖", 20f, Ui.ROJO, true).apply { setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0); setOnClickListener { responder(false) } })
            f.addView(Ui.texto(this, "✔", 20f, Ui.VERDE, true).apply { setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 4), 0); setOnClickListener { responder(true) } })
            c.addView(f)
        }
        d = Ui.dialogo(this, "🙋 Solicitudes", android.widget.ScrollView(this).apply { addView(c) }, null, "Cerrar")
    }

    // ---------- Piezas de la pantalla ----------
    private fun tarjeta(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 16), Ui.dp(context, 12), Ui.dp(context, 16), Ui.dp(context, 12))
        background = Ui.fondo(0xFF161618.toInt(), Ui.dp(context, 16).toFloat())
        col.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@InfoChatActivity, 14) })
    }

    private fun fila(icono: Int, texto: String, color: Int = android.graphics.Color.WHITE, hacer: () -> Unit) = Ui.fila(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(context, 11), 0, Ui.dp(context, 11))
        addView(Ui.icono(context, icono, color, 22).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22)) })
        addView(Ui.texto(context, texto, 16f, color).apply { setPadding(Ui.dp(context, 16), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        setOnClickListener { hacer() }
    }

    /** Mensaje · Llamar · Video, como en WhatsApp. */
    private var chatActual = org.json.JSONObject()
    private fun botonesRapidos() {
        val f = Ui.fila(this).apply { gravity = Gravity.CENTER }
        for ((ic, t, hacer) in listOf(Triple(R.drawable.ic_chatburbuja, "Mensaje") { finish() },
            Triple(R.drawable.ic_llamada, "Llamar") { Llamadas.llamar(this, chatActual.optJSONObject("otro")?.takeIf { chatActual.optString("tipo") != "grupo" }, false) },
            Triple(R.drawable.ic_video, "Video") { Llamadas.llamar(this, chatActual.optJSONObject("otro")?.takeIf { chatActual.optString("tipo") != "grupo" }, true) })) {
            f.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10))
                background = Ui.fondo(0xFF161618.toInt(), Ui.dp(context, 14).toFloat())
                addView(Ui.icono(context, ic, android.graphics.Color.WHITE, 22).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22)) })
                addView(Ui.texto(context, t, 13f).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
                setOnClickListener { hacer() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(Ui.dp(this@InfoChatActivity, 5), 0, Ui.dp(this@InfoChatActivity, 5), 0) })
        }
        col.addView(f, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@InfoChatActivity, 18) })
    }

    private fun opcionesComunes() = tarjeta().apply {
        val callado = AccionesChat.esta(this@InfoChatActivity, "silenciadosChats", chatId)
        val archivado = AccionesChat.esta(this@InfoChatActivity, "archivados", chatId)
        addView(fila(R.drawable.ic_silenciar, if (callado) "Activar notificaciones" else "Silenciar notificaciones") { AccionesChat.silenciar(this@InfoChatActivity, chatId); cargar() })
        addView(fila(R.drawable.ic_paleta, "Personalizar chat") { startActivity(Intent(this@InfoChatActivity, PersonalizarActivity::class.java)) })
        addView(fila(R.drawable.ic_archivo, if (archivado) "Desarchivar chat" else "Archivar chat") { AccionesChat.archivar(this@InfoChatActivity, chatId); cargar() })
        addView(fila(R.drawable.ic_vaciar, "Vaciar chat") { AccionesChat.vaciar(this@InfoChatActivity, chatId) { } })
    }

    /** 🔗 Compartir el grupo: código corto, copiar, compartir, enviar por AsunaChat y restablecer. */
    private fun compartir(nombre: String, codigo: String, admin: Boolean) {
        val enlace = "asunachat://g/$codigo"
        val invitacion = "Únete a mi grupo \"$nombre\" en AsunaChat 💬\n$enlace\nCódigo: $codigo"
        tarjeta().apply {
            addView(Ui.texto(context, "Invitar con enlace", 13f, Ui.GRIS))
            addView(Ui.texto(context, codigo.uppercase(), 26f, android.graphics.Color.WHITE, true).apply { letterSpacing = 0.18f; setPadding(0, Ui.dp(context, 6), 0, 0); setTextIsSelectable(true) })
            addView(Ui.texto(context, enlace, 13f, Ui.GRIS).apply { setTextIsSelectable(true) })
            addView(fila(R.drawable.ic_copiar, "Copiar enlace") {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("enlace", enlace)); Ui.aviso(this@InfoChatActivity, "Enlace copiado")
            })
            addView(fila(R.drawable.ic_compartir, "Compartir enlace") {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, invitacion), "Compartir enlace"))
            })
            addView(fila(R.drawable.ic_reenviar, "Enviar por AsunaChat") { enviarPorChat(invitacion) })
            if (admin) addView(fila(R.drawable.ic_refrescar, "Restablecer enlace", Ui.ROJO) {
                Ui.confirmar(this@InfoChatActivity, "🔄 Restablecer enlace", "El enlace viejo dejará de servir. ¿Crear uno nuevo?", "Restablecer") {
                    enFondo({ Api.post("/api/chats/$chatId/invitacion") }) { cargar() }
                }
            })
        }
    }

    private fun enviarPorChat(texto: String): Unit = enFondo({ Api.get("/api/chats").getJSONArray("chats") }) { cs ->
        val lista = (0 until cs.length()).map { cs.getJSONObject(it) }.filter { it.optInt("id") != chatId }
        if (lista.isEmpty()) { Ui.aviso(this, "No tienes otros chats"); return@enFondo }
        Ui.acciones(this, "Enviar a…", lista.map { Triple(if (it.optString("tipo") == "grupo") R.drawable.ic_grupo else R.drawable.ic_chat, it.optString("nombre"), android.graphics.Color.WHITE) }) { i ->
            enFondo({ Api.post("/api/chats/${lista[i].optInt("id")}/mensajes", "texto" to texto) }) { Ui.aviso(this, "✅ Enviado a ${lista[i].optString("nombre")}") }
        }
    }

    private fun opcionesMiembro(m: JSONObject, admin: Boolean) {
        fun privado() {
            enFondo({
                val c = Api.post("/api/privado", "usuario" to m.optString("usuario"),
                    "usuario_id" to m.optInt("id"), "grupo_id" to chatId).getJSONObject("chat")
                if (c.optJSONObject("otro")?.optInt("id") != m.optInt("id")) throw Api.Error(409, "Actualiza los miembros del grupo")
                c.optInt("id")
            }) { startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", it)) }
        }
        if (!admin) { privado(); return }
        val esAdmin = m.optString("rol") == "admin"
        Ui.acciones(this, m.optString("nombre"), listOf(
            Triple(R.drawable.ic_chat, "Escribir en privado", Ui.TEXTO),
            Triple(R.drawable.ic_estrella, if (esAdmin) "Quitar de admin" else "Hacer admin del grupo", android.graphics.Color.WHITE),
            Triple(R.drawable.ic_bloquear, "Expulsar del grupo", Ui.ROJO))) { i ->
            if (i == 0) privado()
            else if (i == 1) enFondo({ Api.post("/api/chats/$chatId/admin", "usuario_id" to m.optInt("id"), "admin" to !esAdmin) }) { cargar() }
            else Ui.confirmar(this, "🚫 Expulsar", "¿Expulsar a ${m.optString("nombre")} del grupo?", "Expulsar") {
                enFondo({ Api.post("/api/chats/$chatId/expulsar", "usuario_id" to m.optInt("id")) }) { cargar() }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req == 6 && res == RESULT_OK) enFondo({
            val b64 = Ui.fotoEnBase64(this, uri, 1440) ?: throw Api.Error(0, "No pude leer esa foto")
            Api.post("/api/chats/$chatId/foto", "foto" to b64)
        }) { cargar() }
    }
}
