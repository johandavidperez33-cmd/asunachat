package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** Una conversación: burbujas, ✓✓, responder, borrar, fotos, "escribiendo…". */
open class ChatActivity : Activity() {
    private var chatId = 0
    private var chat = JSONObject()
    private var participantes = org.json.JSONArray()
    private lateinit var arroba: TextView

    private var sugerenciasMencion: ScrollView? = null
    private val etiquetasCampo = mutableMapOf<String, String>()   // "@Nombre" que se ve en el campo -> "@usuario" que se envía
    private fun conUsuarios(texto: String): String {
        var t = texto
        for ((visible, real) in etiquetasCampo.entries.sortedByDescending { it.key.length }) t = t.replace(visible, real)
        etiquetasCampo.clear()
        return t
    }
    private fun mencionar() {
        val pos = campo.selectionStart.coerceIn(0, campo.length())
        val previo = campo.text.take(pos)
        if (!Regex("(?:^|\\s)@[a-zA-Z0-9_.]*$").containsMatchIn(previo)) {
            campo.text.insert(pos, if (pos > 0 && !previo.last().isWhitespace()) " @" else "@")
        }
        campo.requestFocus()
        actualizarMenciones()
    }

    private fun actualizarMenciones() {
        val panel = sugerenciasMencion ?: return
        val pos = campo.selectionStart.coerceIn(0, campo.length())
        val token = Regex("(?:^|\\s)@([a-zA-Z0-9_.]*)$").find(campo.text.take(pos))
        if (chat.optString("tipo") != "grupo" || token == null) {
            panel.visibility = View.GONE
            return
        }
        val consulta = token.groupValues[1]
        val opciones = panel.getChildAt(0) as LinearLayout
        opciones.removeAllViews()
        val gente = (0 until participantes.length()).map { participantes.getJSONObject(it) }
            .filter { it.optInt("id") != Api.miId && it.optString("usuario").isNotBlank() }
        val candidatos = listOf(JSONObject().put("usuario", "todos").put("nombre", "Todo el grupo")) + gente
        val filtrados = candidatos.filter { it.optString("usuario").contains(consulta, true) || it.optString("nombre").contains(consulta, true) }
        for (persona in filtrados) {
            val usuario = persona.optString("usuario")
            val nombre = persona.optString("nombre")
            val fila = Ui.fila(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(context, 10), Ui.dp(context, 4), Ui.dp(context, 10), Ui.dp(context, 4))
                addView(Ui.avatar(context, 30, if (usuario == "todos") "@" else nombre, persona.optString("foto").takeIf { it.isNotBlank() && it != "null" }), LinearLayout.LayoutParams(Ui.dp(context, 30), Ui.dp(context, 30)))
                addView(Ui.columna(context, 0).apply {
                    setPadding(Ui.dp(context, 10), 0, 0, 0)
                    addView(Ui.texto(context, nombre, 14f, Ui.TEXTO, true).apply { maxLines = 1 })
                    addView(Ui.texto(context, "@$usuario", 11f, 0xFF4295FF.toInt()).apply { maxLines = 1 })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener {
                    val desde = pos - consulta.length - 1
                    if (desde >= 0 && pos <= campo.length()) {
                        // Como WhatsApp: en el campo se ve "@Nombre"; al enviar se cambia por "@usuario"
                        val visible = if (usuario == "todos") "todos" else nombre.trim().ifEmpty { usuario }
                        etiquetasCampo["@$visible"] = "@$usuario"
                        val nuevo = "@$visible "
                        campo.text.replace(desde, pos, nuevo)
                        campo.setSelection(desde + nuevo.length)
                    }
                    panel.visibility = View.GONE
                }
            }
            opciones.addView(fila, LinearLayout.LayoutParams(-1, Ui.dp(this, 46)))
        }
        panel.layoutParams = panel.layoutParams.apply { height = Ui.dp(this@ChatActivity, minOf(184, filtrados.size * 46)) }
        panel.visibility = if (filtrados.isEmpty()) View.GONE else View.VISIBLE
    }

    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView
    private lateinit var fotoBarra: FrameLayout
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var campo: android.widget.EditText
    private lateinit var barraResp: LinearLayout
    private lateinit var textoResp: TextView
    private lateinit var nombreResp: TextView
    private lateinit var fotoResp: ImageView
    private val COLOR_CITA = 0xFFB28DFF.toInt()   // raya y nombre de la respuesta (lila, como WhatsApp)
    private val vistas = mutableMapOf<Int, View>()   // id del mensaje → su burbuja
    private val mensajes = mutableMapOf<Int, JSONObject>()
    private var primero = 0
    private var respondeA = 0
    private lateinit var raiz: FrameLayout
    private lateinit var botonMas: FrameLayout
    private lateinit var iconoMas: ImageView
    private var abanico: FrameLayout? = null
    private var opcionesAbanico = listOf<Pair<View, Int>>()
    private var marcada: View? = null
    private lateinit var panel: FrameLayout
    private lateinit var botonEmoji: ImageView
    private lateinit var botonSticker: ImageView
    private var panelStickers = false
    private var ultimoEscribiendo = 0L
    private var subtituloBase = ""
    private val oyente: (JSONObject) -> Unit = { e -> alEvento(e) }

    private var bovedaBloqueada = false
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this); Sonidos.cargar(this)
        chatId = intent.getIntExtra("chat", 0)
        if (chatId.toString() in getSharedPreferences("asunachat", MODE_PRIVATE).getStringSet("boveda:" + Api.miId, emptySet()).orEmpty()) {
            if (MainActivity.consumirPermisoBoveda(chatId)) { iniciarChat(); return }
            bovedaBloqueada = true
            val km = getSystemService(android.app.KeyguardManager::class.java)
            val clave = if (Api.yo.optBoolean("creador")) km.createConfirmDeviceCredentialIntent("Chat privado", "Introduce la clave del dispositivo") else null
            if (clave == null) finish() else startActivityForResult(clave, 7320)
            return
        }
        if(!Acceso.privado(chatId)) iniciarChat()
    }
    private fun iniciarChat() {
        leerEstilo(); firma = firmaEstilo()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Barra de arriba
        val (barra, t) = Ui.barra(this, "")
        titulo = t
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        barra.removeView(t)
        t.maxLines = 1
        textos.addView(t, LinearLayout.LayoutParams(-1, -2))
        subtitulo = Ui.texto(this, "", 12f, Ui.GRIS)
        textos.addView(subtitulo)
        fotoBarra = FrameLayout(this).apply { setOnClickListener { startActivity(Intent(this@ChatActivity, InfoChatActivity::class.java).putExtra("chat", chatId)) } }
        barra.addView(fotoBarra, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { rightMargin = Ui.dp(this@ChatActivity, 10) })
        textos.setOnClickListener { startActivity(Intent(this@ChatActivity, InfoChatActivity::class.java).putExtra("chat", chatId)) }
        barra.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        fun iconoBarra(ic: Int, hacer: (View) -> Unit) = barra.addView(Ui.icono(this, ic, Ui.TEXTO, 22).apply {
            setPadding(Ui.dp(context, 9), Ui.dp(context, 8), Ui.dp(context, 9), Ui.dp(context, 8)); setOnClickListener { hacer(it) }
        })
        iconoBarra(R.drawable.ic_video) { if (chat.optBoolean("whatsapp")) { if (chat.optString("tipo") == "grupo") Ui.aviso(this, "Las videollamadas de grupo de WhatsApp todavía no están aquí") else llamarPorWhatsApp(this, chatId, chat.optString("nombre"), true, chat.optString("foto")) } else if (chat.optString("tipo") == "grupo") startActivity(android.content.Intent(this, GrupoLlamadaActivity::class.java).putExtra("chat", chatId).putExtra("video", true).putExtra("nombre", chat.optString("nombre"))) else Llamadas.llamar(this, chat.optJSONObject("otro"), true) }
        iconoBarra(R.drawable.ic_llamada) { if (chat.optBoolean("whatsapp")) { if (chat.optString("tipo") == "grupo") Ui.aviso(this, "Las llamadas de grupo de WhatsApp todavía no están aquí") else llamarPorWhatsApp(this, chatId, chat.optString("nombre"), false, chat.optString("foto")) } else if (chat.optString("tipo") == "grupo") startActivity(android.content.Intent(this, GrupoLlamadaActivity::class.java).putExtra("chat", chatId).putExtra("video", false).putExtra("nombre", chat.optString("nombre"))) else Llamadas.llamar(this, chat.optJSONObject("otro"), false) }
        iconoBarra(R.drawable.ic_puntos) { menuChat(it) }
        barra.setOnClickListener { startActivity(Intent(this, InfoChatActivity::class.java).putExtra("chat", chatId)) }
        col.addView(barra)
        col.addView(MiniMusica(this))

        // Mensajes
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)) }
        scroll = ScrollView(this).apply {
            addView(lista); isFillViewport = true
            // Fondo propio de AsunaChat: constelación tenue en negro (repetida)
        }
        Estilo.ponerFondo(scroll)
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Barra de "respondiendo a…" como WhatsApp: tarjeta con raya de color, nombre, el mensaje y ✕
        barraResp = Ui.fila(this).apply { setPadding(Ui.dp(context, 8), Ui.dp(context, 6), Ui.dp(context, 8), 0); visibility = View.GONE }
        val tarjetaResp = Ui.fila(this).apply {
            gravity = Gravity.CENTER_VERTICAL; clipToOutline = true
            background = Ui.fondo(0xFF1A1A1A.toInt(), Ui.dp(context, 12).toFloat())
        }
        tarjetaResp.addView(View(this).apply { background = Ui.fondo(COLOR_CITA, 0f) }, LinearLayout.LayoutParams(Ui.dp(this, 4), -1))
        val colResp = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 6), Ui.dp(context, 8)) }
        nombreResp = Ui.texto(this, "", 14f, COLOR_CITA, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        textoResp = Ui.texto(this, "", 14f, 0xFFB0B0B0.toInt()).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        colResp.addView(nombreResp); colResp.addView(textoResp)
        tarjetaResp.addView(colResp, LinearLayout.LayoutParams(0, -2, 1f))
        fotoResp = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        tarjetaResp.addView(fotoResp, LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)))
        tarjetaResp.addView(Ui.icono(this, R.drawable.ic_cerrar, Ui.GRIS, 18).apply {
            setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10)); contentDescription = "Cancelar respuesta"
            setOnClickListener { responder(null) } }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.TOP })
        barraResp.addView(tarjetaResp, LinearLayout.LayoutParams(-1, -2))
        col.addView(barraResp)

        // Escribir
        val abajo = Ui.fila(this).apply { clipChildren = false; clipToPadding = false; gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 10), Ui.dp(context, 8)) }
        botonMas = FrameLayout(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat())
            iconoMas = Ui.icono(context, R.drawable.ic_mas, Ui.TEXTO)
            addView(iconoMas, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            // Tocar abre el abanico; mantener y deslizar elige sin soltar
            setOnTouchListener { _, e -> tocarAbanico(e, desdeBoton = true); true }
        }
        abajo.addView(botonMas, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)).apply { rightMargin = Ui.dp(this@ChatActivity, 6) })
        campo = Ui.campo(this, "Mensaje").apply { maxLines = 5; background = null; setPadding(Ui.dp(context, 4), Ui.dp(context, 10), Ui.dp(context, 4), Ui.dp(context, 10)) }
        campo.setOnClickListener { cerrarPanel() }
        campo.setOnFocusChangeListener { _, f -> if (f) cerrarPanel() }
        campo.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                campo.post { actualizarMenciones() }
                if (::iconoEnviar.isInitialized) iconoEnviar.setImageResource(if (s.isNullOrBlank()) R.drawable.ic_mic else R.drawable.ic_enviar)
                val t2 = System.currentTimeMillis()
                if (!s.isNullOrBlank() && t2 - ultimoEscribiendo > 3000) { ultimoEscribiendo = t2; Thread { try { Api.post("/api/chats/$chatId/escribiendo") } catch (_: Exception) {} }.start() }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val cajaCampo = Ui.fila(this).apply { background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat()); setPadding(Ui.dp(context, 6), 0, Ui.dp(context, 6), 0) }
        botonEmoji = Ui.icono(this, R.drawable.ic_emoji, Ui.GRIS, 24).apply { setPadding(Ui.dp(context, 4), 0, Ui.dp(context, 2), 0); setOnClickListener { abrirPanel(false) } }
        botonSticker = Ui.icono(this, R.drawable.ic_sticker, Ui.GRIS, 24).apply { setPadding(Ui.dp(context, 2), 0, Ui.dp(context, 4), 0); setOnClickListener { abrirPanel(true) } }
        cajaCampo.addView(Ui.avatar(this, 28, Api.yo.optString("nombre"), Api.yo.optString("foto").ifEmpty { null }).apply {
            setOnClickListener { startActivity(Intent(this@ChatActivity, PerfilActivity::class.java)) }
        }, LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)).apply { leftMargin = Ui.dp(this@ChatActivity, 2); rightMargin = Ui.dp(this@ChatActivity, 2) })
        cajaCampo.addView(botonEmoji)
        arroba = Ui.texto(this, "@", 21f, Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Mencionar miembros"
            visibility = View.GONE
            setOnClickListener { mencionar() }
        }
        cajaCampo.addView(arroba, LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 44)))
        cajaCampo.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        cajaCampo.addView(botonSticker)
        abajo.addView(cajaCampo, LinearLayout.LayoutParams(0, -2, 1f))
        iconoEnviar = Ui.icono(this, R.drawable.ic_mic, Ui.NEGRO, 24)
        botonEnviar = FrameLayout(this).apply {
            background = Ui.fondo(Ui.ROSA, Ui.dp(context, 24).toFloat())
            addView(iconoEnviar, FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), Gravity.CENTER))
            setOnTouchListener { _, e -> tocarEnviar(e); true }
        }
        abajo.addView(botonEnviar, LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)).apply { leftMargin = Ui.dp(this@ChatActivity, 6) })
        cajaGrabando = Ui.fila(this).apply {
            visibility = View.GONE; gravity = Gravity.CENTER_VERTICAL; background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat())
            setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0)
            addView(Ui.texto(context, "●", 16f, Ui.ROJO).also { puntoRojo = it })
            addView(Ui.texto(context, "0:00", 16f, Color.WHITE).apply { setPadding(Ui.dp(context, 8), 0, 0, 0) }.also { tiempoGrabando = it })
            addView(Ui.texto(context, "‹ desliza para cancelar", 13f, Ui.GRIS).apply { gravity = Gravity.END }.also { textoCancelar = it }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Ui.icono(context, R.drawable.ic_borrar, Ui.ROJO, 22).apply { visibility = View.GONE; setPadding(Ui.dp(context, 10), 0, 0, 0); setOnClickListener { terminarVoz(enviar = false); Ui.aviso(this@ChatActivity, "Nota de voz borrada") } }.also { basura = it },
                LinearLayout.LayoutParams(Ui.dp(context, 32), Ui.dp(context, 22)))
            addView(Ui.texto(context, "", 14f, Ui.GRIS).apply { setPadding(Ui.dp(context, 8), 0, 0, 0) }.also { candado = it })
            // 1️⃣ Con la grabación bloqueada: tocar para que la nota de voz se oiga una sola vez (como WhatsApp)
            addView(Ui.texto(context, "1", 13f, Ui.GRIS, true).apply {
                gravity = Gravity.CENTER; visibility = View.GONE; contentDescription = "Oír una vez"
                background = Ui.fondo(0x00000000, Ui.dp(context, 13).toFloat()).apply { setStroke(Ui.dp(context, 1), Ui.GRIS) }
                setOnClickListener { vozUnaVez = !vozUnaVez; pintarVozUnaVez()
                    Ui.aviso(this@ChatActivity, if (vozUnaVez) "1️⃣ Se podrá oír una sola vez" else "Nota de voz normal") }
            }.also { botonVozUnaVez = it }, LinearLayout.LayoutParams(Ui.dp(context, 26), Ui.dp(context, 26)).apply { leftMargin = Ui.dp(context, 8) })
        }
        abajo.addView(cajaGrabando, abajo.indexOfChild(cajaCampo) + 1, LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f))
        this.cajaCampo = cajaCampo
        sugerenciasMencion = ScrollView(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 18).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x30FFFFFF) }
            clipToOutline = true; elevation = Ui.dp(context, 5).toFloat(); visibility = View.GONE
            addView(Ui.columna(context, 0))
        }.also { col.addView(it, LinearLayout.LayoutParams(-1, 0).apply { setMargins(Ui.dp(this@ChatActivity, 36), 0, Ui.dp(this@ChatActivity, 48), Ui.dp(this@ChatActivity, 3)) }) }
        col.addView(abajo)
        barraEscribir = abajo
        // 🔒 Grupo donde solo los admins envían: en vez de la caja de texto sale este aviso
        avisoSoloAdmins = Ui.texto(this, "🔒 Solo los admins pueden enviar mensajes", 14f, Ui.GRIS).apply {
            gravity = Gravity.CENTER; setPadding(Ui.dp(context, 12), Ui.dp(context, 16), Ui.dp(context, 12), Ui.dp(context, 18)); visibility = View.GONE }
        col.addView(avisoSoloAdmins, LinearLayout.LayoutParams(-1, -2))
        panel = FrameLayout(this).apply { setBackgroundColor(Ui.PANEL); visibility = View.GONE }
        col.addView(panel, LinearLayout.LayoutParams(-1, Ui.dp(this, 290)))
        raiz = FrameLayout(this)
        raiz.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)

        Eventos.escuchar(oyente)
        cargarMensajes()
    }

    override fun onResume() {
        super.onResume()
        if (bovedaBloqueada || Acceso.bloqueada(this) || isFinishing) return
        if (!::scroll.isInitialized) iniciarChat()
         Eventos.chatAbierto = chatId; Eventos.iniciar(this); marcarLeido(); cargarInfo(); Notificaciones.limpiar(this, chatId)
        // Si cambió la personalización, se vuelve a dibujar todo
        val f = firmaEstilo()
        if (f != firma) { firma = f; leerEstilo(); Estilo.ponerFondo(scroll); mensajes.keys.toList().forEach { rehacer(it) } }
    }
    private var firma = ""
    private var estiloMio = Estilo.burbujas[0]
    private var estiloOtro = Estilo.burbujas[0]
    private var letra = android.graphics.Typeface.DEFAULT
    private var tamLetra = 16f
    private fun firmaEstilo() = getSharedPreferences("asunachat", MODE_PRIVATE).let { p -> listOf("burbujaMia", "burbujaOtro", "fondo", "chulito", "fuente", "tamano").joinToString { p.getInt(it, -9).toString() } } + Estilo.archivoFoto(this).lastModified()
    private fun leerEstilo() { estiloMio = Estilo.mia(this); estiloOtro = Estilo.otro(this); letra = Estilo.fuente(this); tamLetra = Estilo.tamano(this) }

    /** ⋮ Ajustes del chat */
    /** 🫧 Burbuja flotante como Messenger: si Android no lo permite aún, lleva a activarlo. */
    private fun abrirEnBurbuja() {
        if (android.os.Build.VERSION.SDK_INT < 30) { Ui.aviso(this, "Las burbujas necesitan Android 11 o más nuevo"); return }
        val nombre = chat.optString("nombre").ifEmpty { "Chat" }
        if (!Notificaciones.burbujasPermitidas(this)) {
            Ui.dialogo(this, "🫧 Activa las burbujas", Ui.texto(this, "Para que tus chats floten encima de otras apps (como Messenger), activa las burbujas de AsunaChat. En la pantalla que se abre elige «Todas las conversaciones pueden mostrarse como burbuja».", 15f),
                "Activar", "Ahora no", alPrimario = {
                    try { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) }
                    catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) } })
            return
        }
        if (Notificaciones.abrirBurbuja(this, chatId, nombre)) moveTaskToBack(true) else Ui.aviso(this, "No se pudo abrir la burbuja")
    }

    private fun textoInteractivo(valor: String, etiquetas: org.json.JSONArray? = null): CharSequence {
        val sb = android.text.SpannableString(valor)
        val azul = 0xFF4295FF.toInt()
        val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        val links = android.util.Patterns.WEB_URL.matcher(valor)
        val rangos = mutableListOf<IntRange>()
        while (links.find()) {
            val inicio = links.start()
            val fin = links.end()
            val raw = links.group() ?: continue
            val url = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
            rangos.add(inicio until fin)
            sb.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) {
                    if (AsunaBrowser.segura(url)) startActivity(Intent(this@ChatActivity, AsunaBrowserActivity::class.java).putExtra("url", url))
                    else Ui.aviso(this@ChatActivity, "Asuna Browser requiere un enlace HTTPS")
                }
                override fun updateDrawState(ds: android.text.TextPaint) { ds.color = azul; ds.isUnderlineText = true }
            }, inicio, fin, flags)
        }
        val menciones = Regex("(?<![\\p{L}\\p{N}_.@])@[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)*")
        for (m in menciones.findAll(valor)) {
            if (rangos.any { it.first <= m.range.last && m.range.first <= it.last }) continue
            sb.setSpan(android.text.style.ForegroundColorSpan(azul), m.range.first, m.range.last + 1, flags)
            sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), m.range.first, m.range.last + 1, flags)
        }
        // 🏷️ Etiquetas de WhatsApp ("@Mada 💗"): el nombre completo en azul, como en WhatsApp
        for (k in 0 until (etiquetas?.length() ?: 0)) {
            val e = etiquetas!!.optString(k); if (e.length < 2) continue
            var i = valor.indexOf(e)
            while (i >= 0) {
                if (rangos.none { it.first <= i + e.length - 1 && i <= it.last }) {
                    sb.setSpan(android.text.style.ForegroundColorSpan(azul), i, i + e.length, flags)
                    sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), i, i + e.length, flags)
                }
                i = valor.indexOf(e, i + e.length)
            }
        }
        return sb
    }

    private fun abrirMenuAsuna(url: String, navegador: Boolean = false) {
        val inicial = android.net.Uri.parse(url)
        if (inicial.scheme !in listOf("https", "http") || inicial.host.isNullOrBlank() || inicial.userInfo != null) return
        if (!navegador && inicial.scheme != "https") return
        val web = runCatching { android.webkit.WebView(this) }.getOrNull()
            ?: return Ui.aviso(this, "Actualiza Android System WebView")
        web.settings.apply {
            javaScriptEnabled = true
            if (navegador) { setSupportMultipleWindows(false); allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false }
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
        }
        web.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, req: android.webkit.WebResourceRequest): Boolean {
                val u = req.url
                if (navegador) return u.scheme !in listOf("https", "http") || u.host.isNullOrBlank() || u.userInfo != null
                return u.scheme != "https" || u.host != "asunabot.com" ||
                    u.port != -1 || u.userInfo != null || !(u.path ?: "").startsWith("/menu/")
            }
        }
        val dialog = android.app.Dialog(this)
        val dp = { n: Int -> Ui.dp(this, n) }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Ui.FONDO)
                cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f)
            }
            clipToOutline = true
        }
        val handle = FrameLayout(this).apply {
            contentDescription = "Arrastrar para ampliar o cerrar"
            addView(View(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFF999999.toInt()); cornerRadius = dp(3).toFloat()
                }
            }, FrameLayout.LayoutParams(dp(42), dp(5), Gravity.CENTER))
        }
        if (!navegador) panel.addView(handle, LinearLayout.LayoutParams(-1, dp(32)))
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(12), 0)
            if (navegador) addView(Ui.texto(context, "‹", 26f, Ui.TEXTO).apply { gravity = Gravity.CENTER; contentDescription = "Atrás"; setOnClickListener { if (web.canGoBack()) web.goBack() else dialog.dismiss() } }, LinearLayout.LayoutParams(dp(40), dp(44)))
            addView(Ui.texto(context, if (navegador) inicial.host.orEmpty() else "Menú de Asuna", 17f, Ui.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Ui.texto(context, "×", 26f, Ui.TEXTO).apply {
                gravity = Gravity.CENTER
                contentDescription = if (navegador) "Cerrar navegador" else "Cerrar menú"
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(dp(48), dp(44)))
        }
        panel.addView(header)
        panel.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        val chatRoot = findViewById<View>(android.R.id.content)
        val maxHeight = chatRoot.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val middle = (maxHeight * 0.65f).toInt()
        val offset = if (navegador) 0f else (maxHeight - middle).toFloat()
        val contenedor = FrameLayout(this).apply {
            clipChildren = true
            addView(panel, FrameLayout.LayoutParams(-1, if (navegador) -1 else maxHeight))
            setOnClickListener { dialog.dismiss() }
        }
        panel.isClickable = true
        dialog.setContentView(contenedor)
        var initialY = 0f
        var initialOffset = offset
        fun ajustar(destino: Float, cerrar: Boolean = false) {
            panel.animate().cancel()
            panel.animate().translationY(destino).setDuration(280)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.7f))
                .withEndAction { if (cerrar) dialog.dismiss() }.start()
        }
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    panel.animate().cancel()
                    initialY = event.rawY
                    initialOffset = panel.translationY
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    panel.translationY = (initialOffset + event.rawY - initialY).coerceIn(0f, maxHeight.toFloat())
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    val y = panel.translationY
                    if (y > maxHeight * 0.70f) ajustar(maxHeight.toFloat(), true)
                    else ajustar(if (y < offset * 0.5f) 0f else offset)
                    true
                }
                else -> false
            }
        }
        dialog.setOnDismissListener {
            if (android.os.Build.VERSION.SDK_INT >= 31) chatRoot.setRenderEffect(null)
            web.stopLoading()
            (web.parent as? android.view.ViewGroup)?.removeView(web)
            web.destroy()
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.BOTTOM)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.35f)
            setLayout(-1, if (navegador) -1 else maxHeight)
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            chatRoot.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(8).toFloat(), dp(8).toFloat(), android.graphics.Shader.TileMode.CLAMP))
        }
        panel.translationY = maxHeight.toFloat()
        ajustar(offset)
        web.loadUrl(url)
    }

    private fun verRacha(): Unit {
        enFondo({ Api.get("/api/chats/$chatId").getJSONObject("chat") }) { grupo ->
            val r = grupo.optJSONObject("racha")
            if (r == null) { Ui.aviso(this, "Actualiza el servidor para activar las rachas"); return@enFondo }
            val c = Ui.columna(this)
            c.addView(Ui.texto(this, grupo.optString("nombre"), 18f, Color.WHITE, true))
            c.addView(Ui.texto(this, "Racha del grupo", 14f, Ui.GRIS).apply { gravity = Gravity.CENTER })
            c.addView(Ui.texto(this, "🔥 ${r.optInt("dias")} días", 34f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
            c.addView(Ui.texto(this, "Récord: ${r.optInt("record")} días consecutivos", 13f, Ui.GRIS).apply { gravity = Gravity.CENTER })
            val n = r.optInt("mensajes")
            c.addView(Ui.texto(this, "Actividad de hoy · $n/20 mensajes", 15f, Color.WHITE))
            val progreso = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 20; progress = n.coerceIn(0,20)
                progressTintList = android.content.res.ColorStateList.valueOf(0xFFFF963F.toInt())
            }
            c.addView(progreso, LinearLayout.LayoutParams(-1, Ui.dp(this, 12)))
            c.addView(Ui.texto(this, "${r.optInt("participantes")}/3 participantes", 13f, Ui.GRIS))
            c.addView(Ui.texto(this, if (!r.optBoolean("activa")) "Racha desactivada" else if (r.optBoolean("cumplida")) "¡Racha de hoy completada!" else "Faltan ${(20-n).coerceAtLeast(0)} mensajes y ${(3-r.optInt("participantes")).coerceAtLeast(0)} participantes.", 13f, Ui.GRIS))
            val admin = grupo.optString("rol") == "admin"
            Ui.dialogo(this, "🔥 Racha del grupo", c, if (admin) if (r.optBoolean("activa")) "Desactivar" else "Activar" else null, "Cerrar", alPrimario = {
                enFondo({ Api.post("/api/chats/$chatId/racha", "activa" to !r.optBoolean("activa")) }) { cargarInfo(); verRacha() }
            })
        }
    }

    private fun menuChat(ancla: View) {
        val grupo = chat.optString("tipo") == "grupo"
        val ops = mutableListOf(
            AccionesChat.Op(R.drawable.ic_info, if (grupo) "Info del grupo" else "Ver contacto") { startActivity(Intent(this, InfoChatActivity::class.java).putExtra("chat", chatId)) },
            if (Notificaciones.conBurbuja(this, chatId)) AccionesChat.Op(R.drawable.ic_chatburbuja, "Quitar burbuja") { Notificaciones.marcarBurbuja(this, chatId, false); Ui.aviso(this, "🫧 Burbuja quitada") }
            else AccionesChat.Op(R.drawable.ic_chatburbuja, "Abrir en burbuja") { abrirEnBurbuja() },
            AccionesChat.Op(R.drawable.ic_info, if(Acceso.protegido(chatId)) "Cambiar bloqueo del chat" else "Bloquear chat") { Acceso.configurar(this,chatId) },
            AccionesChat.Op(R.drawable.ic_paleta, "Personalizar chat") { startActivity(Intent(this, PersonalizarActivity::class.java)) },
            AccionesChat.Op(R.drawable.ic_silenciar, if (AccionesChat.esta(this, "silenciadosChats", chatId)) "Activar notificaciones" else "Silenciar") { AccionesChat.silenciar(this, chatId) },
            AccionesChat.Op(R.drawable.ic_archivo, if (AccionesChat.esta(this, "archivados", chatId)) "Desarchivar" else "Archivar") { AccionesChat.archivar(this, chatId) },
            AccionesChat.Op(R.drawable.ic_traducir, if (AccionesChat.esta(this, "traducirAuto", chatId)) "Quitar traducción auto." else "Traducción automática") {
                val on = AccionesChat.alternar(this, "traducirAuto", chatId)
                Ui.aviso(this, if (on) "🌐 Traducción automática activada" else "Traducción automática apagada")
                if (on) mensajes.values.toList().forEach { mm -> if (mm.optJSONObject("de")?.optInt("id") != Api.miId && mm.optString("texto").isNotEmpty()) traducir(mm, avisar = false) }
            },
            // ✨ Asuna IA dentro del chat y 💾 copia del chat en un archivo
            AccionesChat.Op(R.drawable.ic_ia, "✨ Asuna IA") { Extras.menuIA(this, chatId, { campo.text.toString() }) { t -> campo.setText(t); campo.setSelection(campo.text.length) } },
            AccionesChat.Op(R.drawable.ic_descargar, "Exportar chat") { Extras.exportarChat(this, chatId) },
            AccionesChat.Op(R.drawable.ic_vaciar, "Vaciar chat", true) { AccionesChat.vaciar(this, chatId) { cargarMensajes() } })
        if (grupo) ops.add(AccionesChat.Op(R.drawable.ic_info, "🔥 Racha del grupo") { verRacha() })
        ops.add(AccionesChat.Op(R.drawable.ic_reportar, if (grupo) "Reportar grupo" else "Reportar", true) {
            val o = chat.optJSONObject("otro")
            if (grupo || o == null) AccionesChat.reportar(this, "grupo", chatId, chat.optString("nombre")) else AccionesChat.reportar(this, "usuario", o.optInt("id"), o.optString("nombre"))
        })
        chat.optJSONObject("otro")?.takeIf { !grupo }?.let { o ->
            ops.add(AccionesChat.Op(R.drawable.ic_bloquear, if (o.optBoolean("bloqueado")) "Desbloquear" else "Bloquear", true) { AccionesChat.bloquear(this, o) { cargarInfo() } })
        }
        AccionesChat.menu(this, ancla, ops)
    }
    override fun onPause() { super.onPause(); turnoAudio++; if (Eventos.chatAbierto == chatId) Eventos.chatAbierto = 0 }
    override fun onDestroy() {
        super.onDestroy(); Eventos.dejar(oyente)
        // Se paran los relojes y se sueltan el audio y la grabadora (si no, la app se cierra sola al salir mientras suena una nota)
        reloj.removeCallbacksAndMessages(null); pintarVoz.removeCallbacksAndMessages(null)
        reproductor?.let { r -> reproductor = null; try { r.release() } catch (_: Exception) { } }
        grabadora?.let { g -> grabadora = null; try { g.release() } catch (_: Exception) { } }
    }

    private var barraEscribir: View? = null
    private var avisoSoloAdmins: View? = null
    // 📦 Sin internet el chat abre igual: se muestra lo último que se vio (guardado en el celular)
    private fun guardado(nombre: String) = java.io.File(filesDir, "chat_${chatId}_$nombre.json")
    private fun <T> conGuardado(nombre: String, pedir: () -> T, leer: (String) -> T): T = try {
        pedir().also { r -> try { guardado(nombre).writeText(r.toString()) } catch (_: Exception) { } }
    } catch (e: Api.Error) {
        val f = guardado(nombre)
        if (Api.esCaida(e) && f.exists()) { runOnUiThread { avisoSinInternet() }; leer(f.readText()) } else throw e
    }
    private var avisado = false
    private fun avisoSinInternet() { /* Navegación offline sin avisos intrusivos. */ }

    private fun cargarInfo(): Unit = enFondo({ conGuardado("info", { Api.get("/api/chats/$chatId") }) { JSONObject(it) } }) { r ->
        chat = r.getJSONObject("chat")
        participantes = r.optJSONArray("miembros") ?: org.json.JSONArray()
        arroba.visibility = if (chat.optString("tipo") == "grupo") View.VISIBLE else View.GONE
        val bloqueado = chat.optJSONObject("ajustes")?.optString("enviar") == "admins" && chat.optString("rol") != "admin"
        barraEscribir?.visibility = if (bloqueado) View.GONE else View.VISIBLE
        avisoSoloAdmins?.visibility = if (bloqueado) View.VISIBLE else View.GONE
        titulo.text = Ui.conInsignia(this, chat.optString("nombre"), chat.optJSONObject("otro")?.takeIf { chat.optString("tipo") != "grupo" }, titulo.textSize / resources.displayMetrics.scaledDensity)
        chat.optJSONObject("racha")?.takeIf { it.optBoolean("activa") }?.let { titulo.append(" 🔥 ${it.optInt("dias")}") }
        fotoBarra.removeAllViews()
        fotoBarra.addView(Ui.avatar(this, 40, chat.optString("nombre"), chat.optString("foto").ifEmpty { null }))
        // 🟢 Punto verde solo si está en línea (sin punto rojo cuando no lo está, como en WhatsApp)
        chat.optJSONObject("otro")?.takeIf { chat.optString("tipo") != "grupo" && it.optBoolean("enLinea") }?.let { _ ->
            fotoBarra.addView(View(this).apply { background = Ui.fondo(0xFF2ECC71.toInt(), Ui.dp(context, 6).toFloat()).apply { setStroke(Ui.dp(context, 2), Ui.PANEL) } },
                FrameLayout.LayoutParams(Ui.dp(this, 12), Ui.dp(this, 12), Gravity.BOTTOM or Gravity.END))
        }
        subtituloBase = if (chat.optString("tipo") == "grupo") {
            val ms = r.getJSONArray("miembros")
            (0 until ms.length()).joinToString(", ") { ms.getJSONObject(it).optString("nombre") }
        } else presencia(chat.optJSONObject("otro")).let { p -> if (chat.optJSONObject("otro")?.optBoolean("creador") == true) "👑 Creador de AsunaChat · $p" else p }
        subtitulo.text = subtituloBase
        pintarChecks()
    }

    /** Perfil de alguien del grupo, con los datos completos de la lista de miembros si ya llegaron (info, en línea…). */
    private fun verPerfil(de: JSONObject) {
        val id = de.optInt("id")
        val completo = (0 until participantes.length()).map { participantes.getJSONObject(it) }.firstOrNull { it.optInt("id") == id }
        val persona = JSONObject(de.toString())
        completo?.keys()?.forEach { k -> if (!persona.has(k) || persona.isNull(k) || persona.optString(k).isEmpty()) persona.put(k, completo.get(k)) }
        PerfilMiembro.abrir(this, persona, chatId)
    }

    private fun presencia(o: JSONObject?): String = when {
        o == null -> ""
        o.optBoolean("enLinea") -> "en línea"
        o.optLong("ultimaVez") > 0 -> "últ. vez " + Ui.ultimaVez(o.optLong("ultimaVez"))
        else -> "@" + o.optString("usuario")
    }

    private fun cargarMensajes(antes: Int = 0): Unit = enFondo({
        if (antes > 0) Api.get("/api/chats/$chatId/mensajes?antes=$antes").getJSONArray("mensajes")
        else conGuardado("mensajes", { Api.get("/api/chats/$chatId/mensajes").getJSONArray("mensajes") }) { org.json.JSONArray(it) } }) { ms ->
        val alto = lista.height
        val nuevos = (0 until ms.length()).map { ms.getJSONObject(it) }.filter { it.optInt("id") > AccionesChat.vaciadoHasta(this, chatId) }
        if (antes == 0) { lista.removeAllViews(); vistas.clear(); mensajes.clear() }
        lista.findViewWithTag<View>("mas")?.let { lista.removeView(it) }
        nuevos.reversed().forEach { agregar(it, alInicio = true) }
        if (nuevos.isNotEmpty()) primero = nuevos.first().optInt("id") else if (antes == 0) primero = 0
        if (nuevos.size >= 50) lista.addView(Ui.texto(this, "Cargar mensajes anteriores", 13f, Ui.ROSA).apply {
            tag = "mas"; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 12)); setOnClickListener { cargarMensajes(primero) }
        }, 0)
        if (antes == 0) bajar() else scroll.post { scroll.scrollTo(0, lista.height - alto) }
        pintarChecks()
    }

    private fun bajar() = scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

    private fun agregar(m: JSONObject, alInicio: Boolean = false) {
        val id = m.optInt("id")
        if (vistas.containsKey(id) || id <= AccionesChat.vaciadoHasta(this, chatId)) return
        mensajes[id] = m
        Eventos.descargarAdjunto(this, m)
        val v = burbujaSegura(m)
        vistas[id] = v
        if (alInicio) {
            lista.addView(v, 0)
            // El mensaje que seguía ya no es el primero de su racha: se redibuja sin nombre ni foto
            mensajes.keys.filter { it > id }.minOrNull()?.let { rehacer(it) }
        } else if (m.optJSONObject("de")?.optBoolean("bot") == true) {
            lista.addView(v) // Respuestas del bot visibles desde el primer fotograma.
        } else {
            lista.addView(v)
            v.alpha = 0f; v.translationY = Ui.dp(this, 18).toFloat(); v.scaleX = 0.96f; v.scaleY = 0.96f
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        val mio = m.optJSONObject("de")?.optInt("id") == Api.miId
        if (mio && !alInicio) pintarChecks(id)
        if (!mio && m.optString("texto").isNotEmpty() && AccionesChat.esta(this, "traducirAuto", chatId)) traducir(m, avisar = false)
    }

    private fun traducir(m: JSONObject, avisar: Boolean = true) {
        val id = m.optInt("id")
        if (Traductor.hechas.containsKey(id)) { if (avisar) { Traductor.hechas.remove(id); rehacer(id) }; return }
        if (!Traductor.pedidas.add(id)) return
        if (avisar) Ui.aviso(this, "🌐 Traduciendo…")
        val original = m.optString("texto")
        Traductor.traducir(original) { tr ->
            Traductor.pedidas.remove(id)
            if (mensajes[id]?.optString("texto") != original) return@traducir
            if (tr == null) { if (avisar) Ui.aviso(this, "Ya está en tu idioma o no se pudo traducir"); return@traducir }
            Traductor.hechas[id] = tr; rehacer(id)
        }
    }

    /** Si el mensaje es una respuesta o reacción a un estado: (detalle del estado, texto restante, es reacción). */
    private fun citaEstado(t: String): Triple<String, String, Boolean>? {
        val primera = t.substringBefore('\n')
        val reac = primera.contains("Reaccionó a tu estado")
        if (!primera.startsWith("↩️ Respondió a tu estado") && !reac) return null
        val detalle = primera.substringAfter("a tu estado").trim().ifEmpty { "Estado" }
        val resto = if (reac) primera.substringBefore(" Reaccionó").trim() else t.substringAfter('\n', "").trim()
        return Triple(detalle, resto, reac)
    }

    /** 🛡️ Un mensaje que no se puede dibujar (dato raro o sin memoria) sale como aviso y no cierra el chat. */
    private fun burbujaSegura(m: JSONObject): View = try { burbuja(m) } catch (e: Throwable) {
        if (e is OutOfMemoryError) Imagenes.liberar(true)
        Ui.texto(this, "⚠️ No se pudo mostrar este mensaje", 13f, Ui.GRIS).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 6)) }
    }

    private fun burbuja(m0: JSONObject): View {
        // 🛡️ Owner: un mensaje eliminado se ve con lo que decía y la marca «🚫 Eliminado» (sin tocar «Ver»)
        val original = m0.optJSONObject("original")?.takeIf { m0.optBoolean("borrado") && Api.yo.optBoolean("creador") }
        val m = if (original == null) m0 else JSONObject(m0.toString()).apply {
            put("borrado", false); put("eliminado", true); remove("original"); remove("reacciones"); remove("responde")
            put("texto", original.optString("texto")); put("foto", original.opt("foto") ?: JSONObject.NULL); put("archivo", original.opt("archivo") ?: JSONObject.NULL)
        }
        if (m.optBoolean("sistema")) return Ui.texto(this, m.optString("texto"), 12f, Ui.GRIS).apply {
            gravity = Gravity.CENTER; setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val de = m.optJSONObject("de")
        val mio = de?.optInt("id") == Api.miId
        // 💬 Como WhatsApp: la colita solo sale en el primer mensaje de una racha de la misma persona
        val previo = mensajes.keys.filter { it < m.optInt("id") }.maxOrNull()?.let { mensajes[it] }
        val conCola = previo == null || previo.optBoolean("sistema") || previo.optJSONObject("de")?.optInt("id") != de?.optInt("id")
        val est = if (mio) estiloMio else estiloOtro
        val wa = est.forma == 0
        // ↩️ Deslizar el mensaje a la derecha o a la izquierda = responderlo (como WhatsApp)
        val envoltura = FilaDeslizable(this) { if (!m.optBoolean("borrado") && !m.optBoolean("eliminado")) responder(m) }.apply {
            clipChildren = false; clipToPadding = false   // la reacción redonda no se corta
            orientation = LinearLayout.VERTICAL; gravity = if (mio) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, if (conCola) 7 else 2) }
        }
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Burbuja elegida en Personalizar (la mía y la de los demás). Forma clásica = igual a WhatsApp.
            background = if (wa) Estilo.whatsapp(context, est, mio, conCola) else Estilo.dibujo(context, est, mio)
            val h = if (est.forma in listOf(1, 4)) 14 else 9
            val t = if (wa) Estilo.cola(context) else 0
            setPadding(Ui.dp(context, h + 2) + (if (mio) 0 else t), Ui.dp(context, 7), Ui.dp(context, h + 2) + (if (mio) t else 0), Ui.dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { if (mio) leftMargin = Ui.dp(context, 50) else rightMargin = Ui.dp(context, 50) }
        }
        if (m.optBoolean("sticker")) caja.apply { background = null; setPadding(0, 0, 0, 0) }
        if (m.optBoolean("eliminado")) caja.addView(Ui.texto(this, "🚫 Eliminado", 12f, 0xFFFF6B6B.toInt(), true).apply { setPadding(Ui.dp(context, 2), 0, 0, Ui.dp(context, 3)) })
        // 🖼️ Foto o video como WhatsApp: la imagen casi llena la burbuja (borde de 3 dp)
        val fotoM = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() }
        val esMedia = fotoM != null && !m.optBoolean("sticker") && !m.optBoolean("unaVez") && !m.optBoolean("borrado")
        if (esMedia) { val t = if (wa) Estilo.cola(this) else 0; val b = Ui.dp(this, 3)
            caja.setPadding(b + (if (mio) 0 else t), b, b + (if (mio) t else 0), b) }
        val tinta = (if (mio) estiloMio else estiloOtro).texto
        if (!mio && conCola && chat.optString("tipo") == "grupo" && de != null) caja.addView(Ui.texto(this, "", 13f, Ui.colorNombre(de.optString("nombre")), true).apply {
            text = Ui.conInsignia(context, de.optString("nombre"), de, 13f).let { n -> if (de.optBoolean("creador")) android.text.SpannableStringBuilder(n).append(" · 👑 Creador") else n } })
        if (Menciones.paraMi(m)) caja.addView(Ui.texto(this, "@ Te mencionaron", 13f, tinta, true))
        if (!m.optBoolean("borrado")) m.optJSONObject("responde")?.let { r ->
            // Cita como WhatsApp: raya de color a la izquierda, nombre ("Tú" si es mío) y el mensaje
            caja.addView(Ui.fila(this).apply {
                gravity = Gravity.CENTER_VERTICAL; clipToOutline = true
                background = Ui.fondo(if (tinta == Color.WHITE || Color.red(tinta) > 160) 0x26000000 else 0x14000000, Ui.dp(context, 8).toFloat())
                addView(View(context).apply { setBackgroundColor(COLOR_CITA) }, LinearLayout.LayoutParams(Ui.dp(context, 4), -1))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 8), Ui.dp(context, 4), Ui.dp(context, 8), Ui.dp(context, 5))
                    addView(Ui.texto(context, if (r.optInt("usuario") == Api.miId) "Tú" else r.optString("nombre"), 13f, COLOR_CITA, true).apply { maxLines = 1 })
                    addView(Ui.texto(context, r.optString("texto"), 13.5f, (tinta and 0x00FFFFFF) or 0xCC000000.toInt()).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(-2, -2))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(context, 4) }
            })
        }
        if (m.optBoolean("borrado")) caja.addView(Ui.texto(this, "🚫 Mensaje eliminado", 15f, if (mio) 0xFF6E6E6E.toInt() else Ui.GRIS).apply {
            // 🛡️ Owner: puede ver qué decía (30 días, solo chats de AsunaChat), por si hay reportes
            if (Api.yo.optBoolean("creador")) { append("  · 👁 Ver"); setOnClickListener { verBorrado(m.optInt("id")) } }
        })
        else {
            val foto = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() }
            if (foto != null && m.optBoolean("sticker")) {
                val a = m.optJSONObject("archivo")
                val marco = FrameLayout(this)
                marco.addView(StickerAsunaView(this, foto), FrameLayout.LayoutParams(Ui.dp(this, 150), Ui.dp(this, 150)))
                if (a != null) {
                    val parlante = Ui.texto(this, if (stickersSilenciados()) "🔇" else "🔊", 16f).apply { tag = "controlAudio"; minWidth = Ui.dp(context, 36); minHeight = Ui.dp(context, 36); gravity = Gravity.CENTER; background = Ui.fondo(0xAA000000.toInt(), Ui.dp(context, 12).toFloat()); setPadding(Ui.dp(context, 5), Ui.dp(context, 2), Ui.dp(context, 5), Ui.dp(context, 2)) }
                    marco.addView(parlante, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
                    // Los hijos también reciben pulsación larga para las reacciones.
                    // Atender el toque corto donde lo consume Android.
                    val escuchar = View.OnClickListener { sonarSticker(a) }
                    marco.setOnClickListener(escuchar)
                    marco.getChildAt(0).setOnClickListener(escuchar)
                    parlante.setOnClickListener {
                        val silenciar = !stickersSilenciados()
                        prefs.edit().putBoolean("stickers_silenciados", silenciar).apply()
                        if (silenciar && audioStickerActivo) { ++turnoAudio; reproductor?.release(); reproductor = null; audioStickerActivo = false }
                        parlante.text = if (silenciar) "🔇" else "🔊"
                        if (!silenciar) sonarSticker(a)
                    }
                }
                if (a == null) {
                    marco.setOnClickListener { menuGuardado(foto, "Sticker", true) }
                    marco.getChildAt(0).setOnClickListener { menuGuardado(foto, "Sticker", true) }
                } else {
                    marco.addView(Ui.texto(this, "⋮", 22f).apply {
                        gravity = Gravity.CENTER; tag = "controlAudio"; contentDescription = "Guardar sticker con audio"
                        setOnClickListener { menuGuardado(foto, "Sticker", true, a) }
                    }, FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48), Gravity.TOP or Gravity.END))
                }
                caja.addView(marco)
            } else if ((foto != null || m.optJSONObject("archivo") != null) && m.optBoolean("unaVez")) {
                val veces = m.optInt("veces", 1).coerceAtLeast(1)
                val videoUnaVez = m.optJSONObject("archivo")?.takeIf { it.optString("tipo") == "video" }   // 🎥 video de una vez
                val audioUnaVez = m.optJSONObject("archivo")?.takeIf { it.optString("tipo") in listOf("voz", "audio") }   // 🎤 audio de una vez
                val vistas = prefs.getInt("abierto_" + m.optInt("id"), 0)
                val abierta = vistas >= veces
                caja.addView(Ui.fila(this).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 10), Ui.dp(context, 4))
                    addView(Ui.icono(context, R.drawable.ic_unavez, tinta, 24).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24)) })
                    addView(Ui.texto(context, (if (audioUnaVez != null) "Audio" else if (videoUnaVez != null) "Video" else "Foto").let { q -> when { mio -> if (veces == 2) "$q · 2 veces" else "$q de una vez"; abierta -> "Abierta"; veces - vistas == 2 -> "$q · ver 2 veces"; veces - vistas == 1 && veces == 2 -> "$q · te queda 1 vez"; audioUnaVez != null -> "$q · oír una vez"; else -> "$q · ver una vez" } }, 15f, tinta, !mio && !abierta).apply { setPadding(Ui.dp(context, 8), 0, 0, 0) })
                    if (!mio && !abierta) {
                        // ⬇️ Como WhatsApp: se baja primero; solo se abre (y cuenta como vista) cuando ya está en el celular
                        val listo = videoUnaVez != null || audioUnaVez != null || (foto != null && Imagenes.descargada(foto))   // (el video y el audio se bajan al abrirlos)
                        if (!listo && foto != null) { addView(ProgressBar(context).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(tinta) },
                            LinearLayout.LayoutParams(Ui.dp(context, 18), Ui.dp(context, 18)).apply { leftMargin = Ui.dp(context, 8) })
                            Imagenes.cargar(foto, 1600) { b -> if (b != null) rehacer(m.optInt("id")) } }
                        setOnClickListener {
                            if (videoUnaVez == null && audioUnaVez == null && (foto == null || !Imagenes.descargada(foto))) { Ui.aviso(this@ChatActivity, "⬇️ Descargando la foto…"); return@setOnClickListener }
                            prefs.edit().putInt("abierto_" + m.optInt("id"), vistas + 1).apply()
                            if (audioUnaVez != null) { oirUnaVez(audioUnaVez); rehacer(m.optInt("id")); return@setOnClickListener }
                            if (videoUnaVez == null && foto == null) return@setOnClickListener
                            startActivity(if (videoUnaVez != null) Intent(this@ChatActivity, VideoActivity::class.java).putExtra("url", videoUnaVez.optString("url")).putExtra("unaVez", true)
                                else Intent(this@ChatActivity, FotoActivity::class.java).putExtra("foto", foto).putExtra("unaVez", true))
                            rehacer(m.optInt("id"))
                        }
                    }
                })
            } else if (foto != null && foto.endsWith(".webp", true) && m.optJSONObject("archivo") == null && android.os.Build.VERSION.SDK_INT >= 28) {
                // 🎞️ GIF de WhatsApp (llega como WebP animado): se mueve solo dentro de la burbuja, sin descargar nada
                caja.addView(StickerAsunaView(this, foto).apply {
                    tag = "medio"; background = Ui.fondo(0xFF202026.toInt(), Ui.dp(context, 12).toFloat()); clipToOutline = true
                    setOnClickListener { startActivityForResult(Intent(this@ChatActivity, FotoActivity::class.java).putExtra("foto", foto).putExtra("mensaje", m.optInt("id")), 60) }
                }, LinearLayout.LayoutParams(Ui.dp(this, 240), Ui.dp(this, 240)))
            } else if (foto != null) {
                Imagenes.iniciar(this)
                val a = m.optJSONObject("archivo")
                val video = a?.optString("tipo") == "video"
                val destino = if (video && a != null) archivoLocal(a) else Imagenes.destino(foto)
                val clave = if (video && a != null) a.optString("url") else "f:$foto"
                val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val marco = FrameLayout(this).apply {
                    tag = "medio"; background = Ui.fondo(0xFF202026.toInt(), Ui.dp(context, 12).toFloat()); clipToOutline = true
                }
                val img = ImageView(this).apply {
                    scaleType = if (video) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                }
                marco.addView(img, FrameLayout.LayoutParams(-1, -1))
                val boton = FrameLayout(this).apply { background = Ui.fondo(0xAA000000.toInt(), Ui.dp(context, 28).toFloat()) }
                val icono = Ui.icono(this, R.drawable.ic_descargar, Color.WHITE, 28)
                boton.addView(icono, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                marco.addView(boton, FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.CENTER))
                panel.addView(marco, LinearLayout.LayoutParams(-1, Ui.dp(this, if (video) 280 else 220)))
                val info = Ui.texto(this, "", 12f, tinta).apply {
                    gravity = Gravity.END; visibility = View.GONE; setPadding(Ui.dp(context, 8), Ui.dp(context, 6), Ui.dp(context, 8), Ui.dp(context, 3))
                }
                val barra = barraFina(true)
                panel.addView(info, LinearLayout.LayoutParams(-1, -2))
                panel.addView(barra, LinearLayout.LayoutParams(-1, Ui.dp(this, 6)).apply { setMargins(Ui.dp(this@ChatActivity, 8), 0, Ui.dp(this@ChatActivity, 8), Ui.dp(this@ChatActivity, 6)) })
                fun pintar() {
                    val listo = destino?.exists() == true
                    boton.visibility = if (!video && listo) View.GONE else View.VISIBLE
                    // Video bajándose solo: barrita en movimiento (no hay que tocar nada)
                    val auto = video && !listo && a != null && Eventos.bajando(a.optString("url"))
                    if (auto) { barra.isIndeterminate = true; barra.visibility = View.VISIBLE } else if (barra.isIndeterminate) { barra.isIndeterminate = false; barra.visibility = View.GONE }
                    icono.setImageResource(if (video && listo) R.drawable.ic_play else R.drawable.ic_descargar)
                    if (video) Imagenes.poner(img, foto, 900)
                    else Imagenes.cargar(foto, 1600) { bm ->
                        if (bm != null) {
                            val ancho = Ui.dp(this, 250)
                            val alto = (ancho.toDouble() * bm.height / bm.width.coerceAtLeast(1)).toInt().coerceIn(1, Ui.dp(this, 420))
                            val anchoReal = minOf(ancho, (alto.toDouble() * bm.width / bm.height.coerceAtLeast(1)).toInt().coerceAtLeast(1))
                            marco.layoutParams = marco.layoutParams.apply { width = anchoReal; height = alto }
                            // La burbuja se ajusta a la foto: sin franja gris a los lados (como WhatsApp)
                            // (si la foto ya estaba en caché esto corre antes de meter el panel en la burbuja: por eso se crea aquí)
                            val lp = panel.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(anchoReal, -2)
                            if (lp.width != anchoReal || panel.layoutParams == null) { lp.width = anchoReal; panel.layoutParams = lp }
                            img.scaleType = ImageView.ScaleType.CENTER_CROP
                            img.setImageBitmap(bm)
                            boton.visibility = View.GONE
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 31) img.setRenderEffect(
                        if (video && !listo) android.graphics.RenderEffect.createBlurEffect(12f, 12f, android.graphics.Shader.TileMode.CLAMP) else null)
                }
                fun tocar() {
                    if (destino == null) { Ui.aviso(this, "No se pudo preparar la descarga"); return }
                    if (destino.exists()) {
                        val intent = if (video && a != null) Intent(this, VideoActivity::class.java).putExtra("url", a.optString("url"))
                            else Intent(this, FotoActivity::class.java).putExtra("foto", foto)
                        startActivityForResult(intent.putExtra("mensaje", m.optInt("id")), 60)
                    } else {
                        val ruta = if (video && a != null) "/archivos/" + a.optString("url") else "/fotos/$foto"
                        descargarCon(clave, barra, info, { p -> Api.descargar(ruta, destino, p) }, total = a?.optLong("tam") ?: 0L) { pintar() }
                    }
                }
                pintar()
                boton.setOnClickListener { tocar() }
                icono.setOnClickListener { tocar() }
                marco.setOnClickListener { tocar() }
                img.setOnClickListener { tocar() }
                caja.addView(panel, panel.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(Ui.dp(this, 250), -2))
            }
            if (!m.optBoolean("sticker") && !m.optBoolean("unaVez")) m.optJSONObject("archivo")?.let { a ->
                when {
                    a.optString("tipo") in listOf("video", "foto", "imagen") && foto != null -> {}
                    a.optString("tipo") == "voz" -> caja.addView(notaVoz(a, tinta, de))
                    else -> caja.addView(vistaArchivo(a, tinta))
                }
            }
            // 📸 Respuesta / reacción a un estado: cuadrito de cita como WhatsApp
            val cita = citaEstado(m.optString("texto"))
            if (cita != null) caja.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = Ui.fondo(if (mio) 0x1A000000 else 0x1FFFFFFF, Ui.dp(context, 7).toFloat()); clipToOutline = true
                addView(View(context).apply { setBackgroundColor(Ui.colorNombre(de?.optString("nombre") ?: "")) }, LinearLayout.LayoutParams(Ui.dp(context, 4), -1))
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 9), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
                    addView(Ui.texto(context, if (mio) "Estado de ${chat.optString("nombre")}" else "Tu estado", 13f, Ui.colorNombre(de?.optString("nombre") ?: ""), true))
                    addView(Ui.texto(context, cita.first, 13f, (tinta and 0x00FFFFFF) or 0xBB000000.toInt()).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) })
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(context, 4); topMargin = Ui.dp(context, 1) }
            })
            val textoVisible = cita?.second ?: m.optString("texto")
            // Menú del bot: solo el catálogo HTTPS conocido, nunca HTML arbitrario del chat.
            val catalogo = "https://asunabot.com/menu/"
            val esMenuAsuna = !mio && de?.optBoolean("bot") == true &&
                (textoVisible.contains(catalogo) || Regex("(?i)(click|clic|toca|pulsa)\\s+(aqu[ií]|ak[ií])").containsMatchIn(textoVisible))
            val portadaMenu = esMenuAsuna && foto != null && textoVisible.trim() == catalogo
            if (cita?.third == true) caja.addView(Ui.texto(this, textoVisible, 34f, tinta).apply { setPadding(Ui.dp(context, 2), 0, 0, 0) })
            else if (!portadaMenu && textoVisible.isNotEmpty()) caja.addView(Ui.texto(this, textoVisible, tamLetra, tinta).apply { typeface = letra; tag = "texto"; setLineSpacing(0f, 1.05f)
                text = textoInteractivo(textoVisible, m.optJSONArray("etiquetas"))
                movementMethod = android.text.method.LinkMovementMethod.getInstance()
                setOnLongClickListener { menuMensaje(m); true }
                if (esMedia) { maxWidth = Ui.dp(context, 244); setPadding(Ui.dp(context, 6), Ui.dp(context, 5), Ui.dp(context, 6), 0) } })
            if (esMenuAsuna) {
                caja.addView(BotonMenuNeon(this).apply {
                    setOnClickListener { abrirMenuAsuna(catalogo) }
                })
            }
            Traductor.hechas[m.optInt("id")]?.let { tr ->
                caja.addView(Ui.texto(this, "🌐 $tr", tamLetra - 2f, (tinta and 0x00FFFFFF) or 0xCC000000.toInt()).apply {
                    setTypeface(letra, android.graphics.Typeface.ITALIC); setPadding(0, Ui.dp(context, 4), 0, 0) })
            }
        }
        val pie = Ui.texto(this, estrella(m) + Ui.hora12(m.optLong("creado")), 11f, if (m.optBoolean("sticker")) 0xFF9A9A9A.toInt() else (tinta and 0x00FFFFFF) or 0x99000000.toInt()).apply { gravity = Gravity.END; tag = "pie" }
        // Como WhatsApp: si es solo texto, la hora va pegada abajo a la derecha del mismo renglón
        val textoV = caja.findViewWithTag<TextView>("texto")
        val soloTexto = textoV != null && caja.childCount <= 2 && !Traductor.hechas.containsKey(m.optInt("id"))
        if (soloTexto && textoV != null) {
            val idx = caja.indexOfChild(textoV); caja.removeView(textoV)
            val ch = Estilo.chulito(this)
            val relleno = estrella(m) + Ui.hora12(m.optLong("creado")) + (if (mio) "\u2002" + (if (ch.leido.length > ch.enviado.length) ch.leido else ch.enviado) else "")
            textoV.text = android.text.SpannableStringBuilder(textoV.text).append("\u2004\u2004").append(relleno,
                android.text.style.ForegroundColorSpan(Color.TRANSPARENT), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE).also {
                it.setSpan(android.text.style.RelativeSizeSpan(11f / tamLetra), it.length - relleno.length, it.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
            textoV.maxWidth = (resources.displayMetrics.widthPixels * 0.72f).toInt()
            caja.addView(FrameLayout(this).apply {
                addView(textoV, FrameLayout.LayoutParams(-2, -2))
                addView(pie, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = 0 })
            }, idx)
        } else if (esMedia && m.optString("texto").isEmpty() && caja.findViewWithTag<FrameLayout>("medio") != null) {
            // Hora y chulitos encima de la foto, abajo a la derecha (con sombra suave), como WhatsApp
            val medio = caja.findViewWithTag<FrameLayout>("medio")
            medio.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x88000000.toInt(), 0)) },
                FrameLayout.LayoutParams(-1, Ui.dp(this, 36), Gravity.BOTTOM))
            pie.setTextColor(Color.WHITE); pie.setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
            medio.addView(pie, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, Ui.dp(this@ChatActivity, 8), Ui.dp(this@ChatActivity, 5)) })
        } else caja.addView(pie, LinearLayout.LayoutParams(-1, -2).apply { if (esMedia) { rightMargin = Ui.dp(this@ChatActivity, 6); bottomMargin = Ui.dp(this@ChatActivity, 2) } })
        val cuerpo = if (m.optBoolean("sticker") || m.optBoolean("borrado")) caja else Estilo.conDeco(caja, if (mio) estiloMio else estiloOtro, mio)
        if (!mio && de != null) envoltura.addView(Ui.fila(this).apply {
            gravity = Gravity.TOP
            // Como WhatsApp: la foto solo en el primer mensaje de la racha; los demás dejan el mismo espacio
            val lp = LinearLayout.LayoutParams(Ui.dp(context, 30), Ui.dp(context, 30)).apply { rightMargin = Ui.dp(context, 6) }
            addView(if (conCola) Ui.avatar(context, 30, de.optString("nombre"), de.optString("foto").ifEmpty { null }).apply { layoutParams = lp
                        // 👤 Tocar la foto en un grupo = ver su perfil y escribirle por privado
                        if (chat.optString("tipo") == "grupo") { contentDescription = "Perfil de " + de.optString("nombre"); setOnClickListener { verPerfil(de) } } }
                    else View(context).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 30), 1).apply { rightMargin = Ui.dp(context, 6) } })
            addView(cuerpo)
        }) else envoltura.addView(cuerpo)
        caja.setOnLongClickListener { menuMensaje(m); true }
        if (m.optJSONObject("archivo") != null || !m.isNull("foto")) {
            fun habilitarReacciones(v: View) {
                if (v.tag == "controlAudio") return
                if (!v.isClickable || v === caja) v.setOnLongClickListener { menuMensaje(m); true }
                if (v is android.view.ViewGroup) {
                    for (i in 0 until v.childCount) habilitarReacciones(v.getChildAt(i))
                }
            }
            habilitarReacciones(caja)
        }
        // Reacciones debajo de la burbuja (tocar = quitar / poner la mía)
        val reac = m.optJSONArray("reacciones")
        if (reac != null && reac.length() > 0 && !m.optBoolean("borrado")) {
            val emojis = (0 until reac.length()).map { reac.getJSONObject(it).optString("emoji") }
            val conSticker = emojis.mapNotNull { Stickers.deReaccion(it) }.distinct().take(3)
            val soloEmojis = emojis.filter { Stickers.deReaccion(it) == null }
            val texto = soloEmojis.distinct().take(4).joinToString("") + if (emojis.size > 1) " ${emojis.size}" else ""
            if (conSticker.isNotEmpty()) envoltura.addView(Ui.fila(this).apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = -Ui.dp(context, 14); if (mio) rightMargin = Ui.dp(context, 4) else leftMargin = Ui.dp(context, 4) }
                for (id in conSticker) {
                    val vista = if (id.startsWith("local:")) StickerAsunaView(context, id.removePrefix("local:").substringBefore("|"))
                        else ImageView(context).apply { setImageBitmap(Stickers.imagen(context, id)) }
                    addView(vista, LinearLayout.LayoutParams(Ui.dp(context, 52), Ui.dp(context, 52)))
                    vista.setOnClickListener {
                        val audio = id.substringAfter("|", "")
                        if (audio.isNotEmpty()) sonarSticker(JSONObject().put("url", audio)) else reaccionar(m, "sticker:" + id)
                    }
                }
                setOnClickListener { reaccionar(m, "sticker:" + conSticker[0]) }
            })
            if (soloEmojis.isNotEmpty()) envoltura.addView(Ui.texto(this, texto, 13f, Ui.TEXTO).apply {
                background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 12).toFloat()).apply { setStroke(Ui.dp(context, 2), Ui.FONDO) }
                setPadding(Ui.dp(context, 7), Ui.dp(context, 2), Ui.dp(context, 7), Ui.dp(context, 2))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = -Ui.dp(context, 6); if (mio) rightMargin = Ui.dp(context, 10) else leftMargin = Ui.dp(context, 10) }
                setOnClickListener {
                    val mia = (0 until reac.length()).map { reac.getJSONObject(it) }.firstOrNull { it.optInt("usuario") == Api.miId }?.optString("emoji")
                    reaccionar(m, mia ?: "❤️")
                }
            })
        }
        return envoltura
    }

    /** ✓ enviado, ✓✓ azul = leído por todos. */
    /** 🔁 Volver a mandar a WhatsApp un mensaje que no salió (⚠️). */
    private fun reintentarWhatsApp(id: Int) {
        mensajes[id]?.put("envio", "enviando"); pintarChecks(id)
        enFondo({ Api.post(WhatsAppActivity.base() + "/reintentar", "id" to id) }, alCaer = {
            mensajes[id]?.put("envio", "error"); pintarChecks(id); Ui.aviso(this, "Sin conexión, intenta otra vez")
        }) { }
    }

    private fun pintarChecks(solo: Int? = null) {
        val hasta = chat.optInt("leidoPorTodos")
        // ✓ enviado · ✓✓ gris = ya le llegó · ✓✓ azul = ya lo leyó
        val llego = maxOf(hasta, chat.optInt("entregadoPorTodos", hasta))
        val ch = Estilo.chulito(this)
        val ids = if (solo == null) mensajes.keys else listOf(solo)
        for (id in ids) {
            val m = mensajes[id] ?: continue
            if (m.optJSONObject("de")?.optInt("id") != Api.miId || m.optBoolean("borrado")) continue
            val pie = vistas[id]?.findViewWithTag<TextView>("pie") ?: continue
            val leido = id <= hasta
            // Como WhatsApp: la hora en gris y los chulitos pegaditos, de color solo si ya se leyó
            val gris = if (pie.currentTextColor == Color.WHITE) Color.WHITE else (estiloMio.texto and 0x00FFFFFF) or 0x99000000.toInt()
            // 📤 WhatsApp: 🕓 hasta que WhatsApp confirme · ⚠️ no salió (toca para reintentar)
            val envio = m.optString("envio").takeIf { !m.isNull("envio") && it.isNotEmpty() }
            val marca = when (envio) { "enviando" -> "🕓"; "error" -> "⚠️"; else -> if (leido || id <= llego) ch.leido else ch.enviado }
            if (envio == "error") pie.setOnClickListener { reintentarWhatsApp(id) }
            else if (pie.hasOnClickListeners()) { pie.setOnClickListener(null); pie.isClickable = false }
            pie.text = android.text.SpannableStringBuilder(estrella(m) + Ui.hora12(m.optLong("creado")) + "\u2002").also { sb ->
                val i = sb.length; sb.append(marca)
                sb.setSpan(android.text.style.ForegroundColorSpan(if (leido) ch.color else gris), i, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(android.text.style.RelativeSizeSpan(1f), i, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (marca == "✓✓") sb.setSpan(object : android.text.style.ReplacementSpan() {
                    override fun getSize(paint: android.graphics.Paint, text: CharSequence, start: Int, end: Int, fm: android.graphics.Paint.FontMetricsInt?): Int = kotlin.math.ceil(paint.measureText("✓") * 1.48f).toInt()
                    override fun draw(canvas: android.graphics.Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: android.graphics.Paint) {
                        val anterior = paint.color
                        paint.color = if (leido) ch.color else gris
                        canvas.drawText("✓", x, y.toFloat(), paint)
                        canvas.drawText("✓", x + paint.measureText("✓") * 0.48f, y.toFloat(), paint)
                        paint.color = anterior
                    }
                }, i, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            pie.setTextColor(gris)
        }
    }

    // ---------- 💬 Mantener presionado un mensaje: fondo borroso, el mensaje y un + ----------
    private var menuMsg: FrameLayout? = null
    private val prefs by lazy { getSharedPreferences("asunachat", MODE_PRIVATE) }
    private fun destacados(): Set<String> = prefs.getStringSet("destacados", emptySet()) ?: emptySet()
    private fun estrella(m: JSONObject) =
        (if (m.optInt("id").toString() in destacados()) "★ " else "") +
        (if (m.optLong("editado") > 0 && !m.optBoolean("borrado")) "Editado · " else "")

    private fun actualizarMensaje(id: Int, nuevo: JSONObject?) {
        val anterior = mensajes[id] ?: return
        if (anterior.optBoolean("borrado") || (nuevo != null && nuevo.optLong("editado") <= anterior.optLong("editado"))) return
        val actualizado = nuevo ?: CacheMensajes.eliminado(anterior).also { e ->
            // 🛡️ Owner: se queda viendo lo que decía, marcado como eliminado
            if (Api.yo.optBoolean("creador") && (anterior.optString("texto").isNotEmpty() || !anterior.isNull("foto") || anterior.optJSONObject("archivo") != null))
                e.put("original", JSONObject().put("texto", anterior.optString("texto")).put("foto", anterior.opt("foto") ?: JSONObject.NULL).put("archivo", anterior.opt("archivo") ?: JSONObject.NULL))
        }
        mensajes[id] = actualizado
        Traductor.hechas.remove(id)
        rehacer(id)
        if (respondeA == id) responder(nuevo)
        for ((otroId, otro) in mensajes) {
            val cita = otro.optJSONObject("responde") ?: continue
            if (cita.optInt("id") == id) {
                cita.put("texto", nuevo?.optString("texto") ?: "🚫 Mensaje eliminado")
                rehacer(otroId)
            }
        }
        CacheMensajes.corregir(guardado("mensajes"), id, nuevo)
    }

    private fun menuMensaje(m: JSONObject) {
        if (menuMsg != null || m.optBoolean("borrado") || m.optBoolean("eliminado")) return
        val orig = vistas[m.optInt("id")] ?: return
        val mio = m.optJSONObject("de")?.optInt("id") == Api.miId
        val lado = if (mio) Gravity.END else Gravity.START
        val col = raiz.getChildAt(0)
        // Blur suave (Android 12+); en celulares viejos, solo oscurece
        val conBlur = android.os.Build.VERSION.SDK_INT >= 31
        if (conBlur) col.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(Ui.dp(this, 9).toFloat(), Ui.dp(this, 9).toFloat(), android.graphics.Shader.TileMode.CLAMP))
        val capa = FrameLayout(this).apply {
            setBackgroundColor(if (conBlur) 0x8C000000.toInt() else 0xE6000000.toInt()); alpha = 0f
            isClickable = true; setOnClickListener { cerrarMenu() }
        }
        val pila = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = lado; isClickable = true; clipChildren = false; clipToPadding = false; setPadding(Ui.dp(context, 8), 0, Ui.dp(context, 8), 0) }

        // Reacciones (salen al tocar el +)
        val emojis = Ui.fila(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 26).toFloat()); elevation = 12f
            setPadding(Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 4)); visibility = View.GONE
        }
        for (e in listOf("❤️", "😂", "😮", "😢", "🙏", "👍")) emojis.addView(Ui.texto(this, e, 24f).apply {
            setPadding(Ui.dp(context, 5), 0, Ui.dp(context, 5), 0); setOnClickListener { reaccionar(m, e); cerrarMenu() }
        })
        emojis.addView(Ui.texto(this, "+", 20f, Ui.TEXTO).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(0xFF3A3A3A.toInt(), Ui.dp(context, 15).toFloat())
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 30), Ui.dp(context, 30)).apply { leftMargin = Ui.dp(context, 4) }
            setOnClickListener { masEmojis(m) }
        })
        pila.addView(emojis, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = Ui.dp(this@ChatActivity, 6) })
        // Reaccionar con un sticker (se desliza de lado)
        val filaSt = Ui.fila(this).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 4)) }
        for (id in Stickers.todos(this)) filaSt.addView(ImageView(this).apply {
            setImageBitmap(Stickers.imagen(context, id)); setPadding(Ui.dp(context, 3), 0, Ui.dp(context, 3), 0)
            setOnClickListener { reaccionar(m, "sticker:$id"); cerrarMenu() }
        }, LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 46)))
        fun carrusel() = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(Ui.dp(context, 36))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val stickersReac = carrusel().apply {
            clipToOutline = true
            visibility = View.GONE; elevation = 12f
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 26).toFloat()); addView(filaSt)
        }
        pila.addView(stickersReac, LinearLayout.LayoutParams(Ui.dp(this, 300).coerceAtMost((resources.displayMetrics.widthPixels - Ui.dp(this, 32)).coerceAtLeast(1)), -2).apply { bottomMargin = Ui.dp(this@ChatActivity, 8) })

        // El mensaje, nítido
        val copia = burbuja(m)
        pila.addView(copia, LinearLayout.LayoutParams(-2, -2))

        // + sin círculo
        val mas = Ui.icono(this, R.drawable.ic_mas, Color.WHITE, 30).apply { setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)) }
        pila.addView(mas)

        // Acciones: círculos blancos con nombre
        val acciones = Ui.fila(this).apply { visibility = View.GONE; setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 8)) }
        fun accion(icono: Int, nombre: String, hacer: () -> Unit) = acciones.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(Ui.dp(context, 4), 0, Ui.dp(context, 4), 0)
            addView(FrameLayout(context).apply {
                background = Ui.fondo(0xFFF2F2F2.toInt(), Ui.dp(context, 23).toFloat())
                addView(Ui.icono(context, icono, Ui.NEGRO, 20), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }, LinearLayout.LayoutParams(Ui.dp(context, 46), Ui.dp(context, 46)))
            addView(Ui.texto(context, nombre, 10.5f, Color.WHITE).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, Ui.dp(context, 4), 0, 0) }, LinearLayout.LayoutParams(Ui.dp(context, 58), -2))
            setOnClickListener { cerrarMenu(); hacer() }
        })
        accion(R.drawable.ic_responder, "Responder") { responder(m) }
        if (mio && !m.optBoolean("sistema") && !m.optBoolean("sticker") && !m.optBoolean("unaVez")) {
            accion(R.drawable.ic_editar, "Editar") {
                Ui.pedirTexto(this, "Editar mensaje", "Mensaje", m.optString("texto")) { texto ->
                    if (texto.isBlank() || texto.trim().length > 4000) Ui.aviso(this, "Escribe entre 1 y 4000 caracteres")
                    else enFondo({ Api.post("/api/mensajes/${m.optInt("id")}/editar", "texto" to texto.trim()).getJSONObject("mensaje") }) {
                        actualizarMensaje(m.optInt("id"), it)
                    }
                }
            }
        }
        if (!m.optBoolean("sistema") && (mio || (chat.optString("tipo") == "grupo" && chat.optString("rol") in listOf("admin", "owner")))) {
            accion(R.drawable.ic_borrar, "Eliminar") {
                Ui.confirmar(this, "Eliminar para todos", "¿Eliminar este mensaje para todos los participantes?", "Eliminar") {
                    enFondo({ Api.post("/api/mensajes/${m.optInt("id")}/borrar") }) { actualizarMensaje(m.optInt("id"), null) }
                }
            }
        }
        accion(R.drawable.ic_copiar, "Copiar") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mensaje", m.optString("texto"))); Ui.aviso(this, "Copiado")
        }
        if (!m.optBoolean("unaVez")) accion(R.drawable.ic_reenviar, "Reenviar") { reenviar(m) }
        if (!mio && !m.optBoolean("sistema")) accion(R.drawable.ic_reportar, "Reportar") { AccionesChat.reportar(this, "mensaje", m.optInt("id"), "este mensaje") }
        if (m.optString("texto").isNotEmpty()) accion(R.drawable.ic_traducir, if (Traductor.hechas.containsKey(m.optInt("id"))) "Original" else "Traducir") { traducir(m) }
        val ya = m.optInt("id").toString() in destacados()
        accion(R.drawable.ic_estrella, if (ya) "Quitar" else "Destacar") {
            val n = destacados().toMutableSet(); if (ya) n.remove(m.optInt("id").toString()) else n.add(m.optInt("id").toString())
            prefs.edit().putStringSet("destacados", n).apply(); rehacer(m.optInt("id"))
            Ui.aviso(this, if (ya) "Ya no está destacado" else "★ Destacado")
        }
        // Máscara de transparencia sobre toda la fila, sin pintar encima del fondo.
        val accionesPanel = object : android.widget.HorizontalScrollView(this) {
            private val mascara = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            }
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                val x = scrollX.toFloat()
                val y = scrollY.toFloat()
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) { super.dispatchDraw(canvas); return }
                val izquierda = canScrollHorizontally(-1)
                val derecha = canScrollHorizontally(1)
                if (!izquierda && !derecha) { super.dispatchDraw(canvas); return }
                val borde = Ui.dp(context, 48).toFloat().coerceAtMost(w / 3f)
                val capa = canvas.saveLayer(x, y, x + w, y + h, null)
                super.dispatchDraw(canvas)
                mascara.shader = android.graphics.LinearGradient(x, y, x + w, y,
                    intArrayOf(if (izquierda) Color.TRANSPARENT else Color.WHITE, Color.WHITE, Color.WHITE, if (derecha) Color.TRANSPARENT else Color.WHITE),
                    floatArrayOf(0f, borde / w, 1f - borde / w, 1f), android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRect(x, y, x + w, y + h, mascara)
                canvas.restoreToCount(capa)
            }
            override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
                super.onScrollChanged(l, t, oldl, oldt)
                invalidate()
            }
        }.apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            acciones.visibility = View.VISIBLE
            addView(acciones, android.widget.FrameLayout.LayoutParams(-2, -2))
        }
        pila.addView(accionesPanel, LinearLayout.LayoutParams((resources.displayMetrics.widthPixels - Ui.dp(this, 32)).coerceAtLeast(1), -2))

        capa.addView(pila, FrameLayout.LayoutParams(-2, -2, lado or Gravity.TOP).apply { leftMargin = Ui.dp(this@ChatActivity, 8); rightMargin = Ui.dp(this@ChatActivity, 8) })
        raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
        // Empieza en el mismo lugar donde estaba el mensaje
        val p = IntArray(2); orig.getLocationInWindow(p); val r = IntArray(2); raiz.getLocationInWindow(r)
        val yMsg = (p[1] - r[1]).toFloat()
        pila.y = yMsg
        fun acomodar() = pila.post {
            val arriba = if (emojis.visibility == View.VISIBLE) emojis.height + stickersReac.height + Ui.dp(this, 14) else 0
            val maxY = (raiz.height - pila.height - Ui.dp(this, 16)).toFloat()
            pila.animate().y((yMsg - arriba).coerceAtMost(maxY).coerceAtLeast(Ui.dp(this, 24).toFloat())).setDuration(180).start()
        }
        acomodar()
        mas.setOnClickListener {
            mas.visibility = View.GONE; emojis.visibility = View.VISIBLE; stickersReac.visibility = View.VISIBLE; accionesPanel.visibility = View.VISIBLE
            for (v in listOf(emojis, stickersReac)) { v.alpha = 0f; v.scaleX = 0.85f; v.scaleY = 0.85f; v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start() }
            acomodar()
        }
        capa.animate().alpha(1f).setDuration(160).start()
        menuMsg = capa
    }

    private fun cerrarMenu() {
        val capa = menuMsg ?: return
        menuMsg = null
        if (android.os.Build.VERSION.SDK_INT >= 31) raiz.getChildAt(0).setRenderEffect(null)
        capa.animate().alpha(0f).setDuration(130).withEndAction { raiz.removeView(capa) }.start()
    }

    private fun masEmojis(m: JSONObject) {
        val todos = listOf("😀","😁","🥹","😍","🥰","😘","😎","🤩","🤔","🙄","😴","😭","😡","🤯","🥳","😇","🔥","💯","✨","🎉","👏","🙌","💪","🌸","💔","👀","🤝","✅")
        val grilla = android.widget.GridLayout(this).apply { columnCount = 7; setPadding(Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 4)) }
        val d = AlertDialog.Builder(this).setView(grilla).create()
        for (e in todos) grilla.addView(Ui.texto(this, e, 26f).apply {
            setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6)); setOnClickListener { d.dismiss(); reaccionar(m, e); cerrarMenu() }
        })
        d.show()
    }

    private fun reaccionar(m: JSONObject, emoji: String) =
        enFondo({
            val id = emoji.removePrefix("sticker:local:")
            val audio = if (emoji.startsWith("sticker:local:") && !id.contains("|")) getSharedPreferences("biblioteca_guardada", MODE_PRIVATE).getString("stickers_guardados:$id:audio", null)?.let { JSONObject(it).optString("url") } else null
            val valor = if (!audio.isNullOrBlank()) "$emoji|$audio" else emoji
            try {
                Api.post("/api/mensajes/${m.optInt("id")}/reaccion", "emoji" to valor)
            } catch (e: Api.Error) {
                if (!emoji.startsWith("sticker:local:") || id.contains("|") || !(e.message.orEmpty().contains("no disponible", true))) throw e
                val img = Stickers.bytes(this, "local:$id")
                val meta = getSharedPreferences("biblioteca_guardada", MODE_PRIVATE).getString("stickers_guardados:$id:audio", null)?.let { JSONObject(it) }
                val fotoId = Api.subir("foto", { img.inputStream() }, img.size.toLong(), "sticker.png", "image/png")
                val audioId = meta?.let {
                    val f = guardarAudioSticker(it, java.io.File(java.io.File(filesDir, "stickers_audio"), id))
                    Api.subir("archivo", { f.inputStream() }, f.length(), it.optString("nombre", "audio.mp3"), it.optString("mime", "audio/mpeg"))
                }
                Api.post("/api/mensajes/${m.optInt("id")}/reaccion", "emoji" to valor, "foto_subida" to fotoId, "archivo_subida" to audioId)
            }
        }) { r ->
            val nuevas = r.optJSONArray("reacciones") ?: org.json.JSONArray()
            m.put("reacciones", nuevas); rehacer(m.optInt("id"))
            val mia = (0 until nuevas.length()).map { nuevas.getJSONObject(it) }.firstOrNull { it.optInt("usuario") == Api.miId }
            val sonido = mia?.optString("emoji")?.substringAfter("|", "").orEmpty()
            if (sonido.isNotBlank()) sonarSticker(JSONObject().put("url", sonido))
        }

    /** Vuelve a dibujar una burbuja en su mismo lugar. */
    private fun rehacer(id: Int) {
        val m = mensajes[id] ?: return
        val viejo = vistas[id] ?: return
        val pos = lista.indexOfChild(viejo); if (pos < 0) return
        lista.removeView(viejo); val nuevo = burbujaSegura(m); vistas[id] = nuevo; lista.addView(nuevo, pos)
        pintarChecks(id)
    }

    private fun reenviar(m: JSONObject) {
        if (m.optBoolean("unaVez")) return
        enFondo({ Api.get("/api/chats").getJSONArray("chats") }) { chats ->
            val lista = (0 until chats.length()).map { chats.getJSONObject(it) }
            if (lista.isEmpty()) { Ui.aviso(this, "No tienes chats"); return@enFondo }
            AlertDialog.Builder(this).setTitle("Reenviar a…").setItems(lista.map { it.optString("nombre") }.toTypedArray()) { _, i ->
                val destino = lista[i]
                enFondo({
                    val foto = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() }
                        ?.let { android.util.Base64.encodeToString(Api.bytes("/fotos/$it"), android.util.Base64.NO_WRAP) }
                    val a = m.optJSONObject("archivo")
                    // 📤 Videos y archivos se suben por partes (sin base64): no se llena la memoria ni se cierra la app
                    val subida = if (a != null && !Api.esLocal) bajar(a).let { f -> Api.subir("archivo", { f.inputStream() }, f.length(), a.optString("nombre", "archivo"), a.optString("mime")) } else null
                    val arch = if (a != null && subida == null) android.util.Base64.encodeToString(bajar(a).readBytes(), android.util.Base64.NO_WRAP) else null
                    Api.post("/api/chats/${destino.optInt("id")}/mensajes", "texto" to m.optString("texto"), "foto" to foto,
                        "archivo" to arch, "archivo_subida" to subida, "nombre" to a?.optString("nombre"), "mime" to a?.optString("mime"), "tipo" to a?.optString("tipo"))
                }) { r -> if (destino.optInt("id") == chatId) { agregar(r.getJSONObject("mensaje")); bajar() }; Ui.aviso(this, "Reenviado a ${destino.optString("nombre")}") }
            }.show()
        }
    }

    private fun responder(m: JSONObject?) {
        respondeA = m?.optInt("id") ?: 0
        barraResp.visibility = if (m == null) View.GONE else View.VISIBLE
        if (m != null) {
            val de = m.optJSONObject("de")
            nombreResp.text = if (de?.optInt("id") == Api.miId) "Tú" else (de?.optString("nombre") ?: "")
            textoResp.text = MainActivity.resumen(m)
            val f = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() && !m.optBoolean("unaVez") }
            fotoResp.visibility = if (f != null) View.VISIBLE else View.GONE
            if (f != null) { fotoResp.setImageDrawable(null); Imagenes.poner(fotoResp, f, 160) }
            campo.requestFocus()
        }
    }

    /** 🛡️ Owner: lo que decía un mensaje eliminado (lo guarda el servidor 30 días). */
    private fun verBorrado(id: Int) {
        enFondo({ Api.get("/api/owner/borrado/$id") }) { b ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 18), Ui.dp(context, 6), Ui.dp(context, 18), Ui.dp(context, 6)) }
            b.optString("foto").takeIf { !b.isNull("foto") && it.isNotEmpty() }?.let { f ->
                col.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; Imagenes.cargar(f, 1200) { bm -> if (bm != null) setImageBitmap(bm) }
                    setOnClickListener { startActivity(Intent(this@ChatActivity, FotoActivity::class.java).putExtra("foto", f).putExtra("unaVez", true)) } },
                    LinearLayout.LayoutParams(-1, Ui.dp(this, 240)))
            }
            b.optJSONObject("archivo")?.let { a -> col.addView(Ui.texto(this, "📎 " + a.optString("nombre") + "  · tocar para abrir", 14f, Ui.TEXTO).apply {
                setPadding(0, Ui.dp(context, 8), 0, 0)
                setOnClickListener { if (a.optString("tipo") == "video") startActivity(Intent(this@ChatActivity, VideoActivity::class.java).putExtra("url", a.optString("url")).putExtra("unaVez", true))
                    else Ui.aviso(this@ChatActivity, a.optString("nombre")) } }) }
            if (b.optString("texto").isNotEmpty()) col.addView(Ui.texto(this, b.optString("texto"), 15f, Ui.TEXTO).apply { setTextIsSelectable(true); setPadding(0, Ui.dp(context, 8), 0, 0) })
            Ui.dialogo(this, "🛡️ Mensaje eliminado", col, null, "Cerrar",
                subtitulo = "Lo borró " + b.optString("borradoPor").ifEmpty { "alguien" } + " · " + Ui.hora12(b.optLong("borradoEn")) + " · solo tú lo ves")
        }
    }

    private fun enviar(textoCampo: String, foto: String?, archivo: Adjunto? = null, veces: Int = 0) {
        val texto = conUsuarios(textoCampo)
        if (texto.isEmpty() && foto == null && archivo == null) return
        if (foto == null && archivo == null) campo.setText("")
        val resp = respondeA
        responder(null)
        // ⚡ El texto sale al instante con 🕓 mientras el servidor lo recibe
        val temporal = if (foto == null && archivo == null) burbuja(JSONObject().put("id", -1).put("texto", texto).put("de", Api.yo)
            .put("creado", System.currentTimeMillis()).put("foto", JSONObject.NULL)).also { v ->
            v.findViewWithTag<TextView>("pie")?.append(" 🕓"); lista.addView(v); bajar() } else if (foto != null) mediaEnviando(miniDeB64(foto), texto, archivo?.tipo == "video") else null
        Thread {
            try {
                val r = Api.post("/api/chats/$chatId/mensajes", "texto" to texto, "foto" to foto, "responde_a" to (if (resp > 0) resp else null),
                    "archivo" to archivo?.base64, "nombre" to archivo?.nombre, "mime" to archivo?.mime, "tipo" to archivo?.tipo, "una_vez" to (if (veces > 0) veces else null))
                runOnUiThread { temporal?.let { lista.removeView(it) }; agregar(r.getJSONObject("mensaje")); bajar(); Sonidos.enviado(this) }
            } catch (e: Exception) {
                runOnUiThread {
                    temporal?.findViewWithTag<TextView>("pie")?.let { it.text = "⚠️ No enviado · toca para reintentar"; it.setTextColor(0xFFFF6B6B.toInt()) }
                    temporal?.setOnClickListener { lista.removeView(temporal); enviar(texto, foto, archivo, veces) }
                    if (temporal == null) Ui.aviso(this, (e as? Api.Error)?.message ?: "Sin conexión")
                }
            }
        }.start()
    }

    /** 📤 Foto o video saliendo: se ve de una vez, borrosa con el circulito de carga, como WhatsApp. */
    private fun miniDeB64(b64: String): android.graphics.Bitmap? = try {
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        val op = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
        op.inSampleSize = maxOf(1, maxOf(op.outWidth, op.outHeight) / 900); op.inJustDecodeBounds = false
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
    } catch (_: Throwable) { null }
    private fun miniDeArchivo(f: java.io.File): android.graphics.Bitmap? = try {
        val op = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, op)
        op.inSampleSize = maxOf(1, maxOf(op.outWidth, op.outHeight) / 900); op.inJustDecodeBounds = false
        android.graphics.BitmapFactory.decodeFile(f.path, op)
    } catch (_: Throwable) { null }

    /** 📄 Documento o audio enviándose: tarjeta pequeña (igual a como lo recibe el otro) con barra. */
    private fun archivoEnviando(nombre: String, tam: Long, tipo: String, texto: String): View? = try {
        val envoltura = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 4) } }
        val b = Ui.dp(this, 4)
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Estilo.whatsapp(context, estiloMio, true, false); setPadding(b, b, b, b)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(context, 50) } }
        val tinta = estiloMio.texto
        val f = Ui.fila(this).apply { background = Ui.fondo(if (tinta == Ui.NEGRO) 0x14000000 else 0x18FFFFFF, Ui.dp(context, 12).toFloat())
            setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 14), Ui.dp(context, 10)) }
        f.addView(Ui.texto(this, if (tipo == "audio") "🎵" else "📄", 24f, tinta).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0) }
        txt.addView(Ui.texto(this, nombre, 14f, tinta, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        txt.addView(Ui.texto(this, "Enviando… · " + tamano(tam), 12f, if (tinta == Ui.NEGRO) 0xFF6E6E6E.toInt() else Ui.GRIS).apply { tag = "pct" })
        txt.addView(barraFina(tinta != Ui.NEGRO).apply { tag = "barra"; visibility = View.VISIBLE }, LinearLayout.LayoutParams(-1, Ui.dp(this, 4)).apply { topMargin = Ui.dp(this@ChatActivity, 6) })
        f.addView(txt, LinearLayout.LayoutParams(Ui.dp(this, 190), -2))
        caja.addView(f)
        if (texto.isNotEmpty()) caja.addView(Ui.texto(this, texto, tamLetra, tinta).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 5), Ui.dp(context, 6), Ui.dp(context, 3)); maxWidth = Ui.dp(context, 244) })
        caja.addView(Ui.texto(this, "🕓", 11f, tinta).apply { gravity = Gravity.END; tag = "pie"; setPadding(0, 0, Ui.dp(context, 6), Ui.dp(context, 2)) }, LinearLayout.LayoutParams(-1, -2))
        envoltura.addView(caja); lista.addView(envoltura); bajar(); envoltura
    } catch (_: Throwable) { null }

    private fun mediaEnviando(bm: android.graphics.Bitmap?, texto: String, video: Boolean): View? = try {
        val envoltura = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 4) } }
        val b = Ui.dp(this, 3)
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Estilo.whatsapp(context, estiloMio, true, false); setPadding(b, b, b, b)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(context, 50) } }
        caja.addView(FrameLayout(this).apply {
            background = Ui.fondo(0xFF000000.toInt(), Ui.dp(context, 7).toFloat()); clipToOutline = true
            addView(ImageView(context).apply { setImageBitmap(bm); adjustViewBounds = true; maxHeight = Ui.dp(context, 340); scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.55f },
                FrameLayout.LayoutParams(-1, -2))
            addView(FrameLayout(context).apply { background = Ui.fondo(0x99000000.toInt(), Ui.dp(context, 26).toFloat())
                addView(ProgressBar(context).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) },
                    FrameLayout.LayoutParams(Ui.dp(context, 34), Ui.dp(context, 34), Gravity.CENTER)) },
                FrameLayout.LayoutParams(Ui.dp(context, 52), Ui.dp(context, 52), Gravity.CENTER))
            addView(Ui.texto(context, if (video) "🎥 Enviando…" else "Enviando…", 11f, Color.WHITE).apply { tag = "pct"; setShadowLayer(3f, 0f, 1f, Color.BLACK) },
                FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(Ui.dp(context, 8), 0, 0, Ui.dp(context, 6)) })
            if (bm == null) minimumHeight = Ui.dp(context, 180)
        }, LinearLayout.LayoutParams(Ui.dp(this, 250), -2))
        if (texto.isNotEmpty()) caja.addView(Ui.texto(this, texto, tamLetra, estiloMio.texto).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 5), Ui.dp(context, 6), Ui.dp(context, 3)); maxWidth = Ui.dp(context, 244) })
        caja.addView(Ui.texto(this, "🕓", 11f, estiloMio.texto).apply { gravity = Gravity.END; tag = "pie"; setPadding(0, 0, Ui.dp(context, 6), Ui.dp(context, 2)) }, LinearLayout.LayoutParams(-1, -2))
        envoltura.addView(caja); lista.addView(envoltura); bajar(); envoltura
    } catch (_: Throwable) { null }

    // ---------- 📎 Adjuntar: imagen, video, audio o documento ----------
    class Adjunto(val base64: String, val nombre: String, val mime: String, val tipo: String)

    // ---------- 🪭 Abanico de adjuntar (sale en arco desde el +) ----------
    private val tiposAdjunto = listOf(
        Triple(R.drawable.ic_img, "Imagen", 10), Triple(R.drawable.ic_cam, "Cámara", 14), Triple(R.drawable.ic_video, "Video", 11),
        Triple(R.drawable.ic_audio, "Audio", 12), Triple(R.drawable.ic_doc, "Documento", 13), Triple(R.drawable.ic_unavez, "1 vez", 15))

    private fun abrirAbanico() {
        if (abanico != null) return
        val capa = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); alpha = 0f }
        val pos = IntArray(2); botonMas.getLocationInWindow(pos)
        val raizPos = IntArray(2); raiz.getLocationInWindow(raizPos)
        val cx = pos[0] - raizPos[0] + botonMas.width / 2f
        val cy = pos[1] - raizPos[1] + botonMas.height / 2f
        val radio = Ui.dp(this, 220).toFloat(); val tam = Ui.dp(this, 58)
        val ops = mutableListOf<Pair<View, Int>>()
        tiposAdjunto.forEachIndexed { i, (res, nombre, codigo) ->
            // De arriba (−90°) hasta la derecha (0°), bien separados
            val ang = Math.toRadians(-90.0 + i * (90.0 / (tiposAdjunto.size - 1)))
            val x = cx + radio * Math.cos(ang).toFloat(); val y = cy + radio * Math.sin(ang).toFloat()
            // Bolita blanca con el ícono y el nombre adentro
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = Ui.fondo(0xFFF2F2F2.toInt(), tam / 2f); elevation = 10f
            }
            item.addView(Ui.icono(this, res, Ui.NEGRO, 20).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 20), Ui.dp(context, 20)) })
            item.addView(TextView(this).apply {
                text = nombre; setTextColor(Ui.NEGRO); setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
                setAutoSizeTextTypeUniformWithConfiguration(6, 9, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                setPadding(Ui.dp(context, 3), Ui.dp(context, 2), Ui.dp(context, 3), 0)
            }, LinearLayout.LayoutParams(-1, Ui.dp(this, 13)))
            val borde = Ui.dp(this, 6)
            capa.addView(item, FrameLayout.LayoutParams(tam, tam).apply {
                leftMargin = (x - tam / 2f).toInt().coerceAtLeast(borde); topMargin = (y - tam / 2f).toInt().coerceAtLeast(borde)
            })
            // Animación: salen del + hacia su lugar, uno tras otro
            item.translationX = cx - x; item.translationY = cy - y; item.scaleX = 0.3f; item.scaleY = 0.3f
            item.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(i * 30L).setDuration(200).start()
            ops.add(item to codigo)
        }
        capa.setOnTouchListener { _, e -> tocarAbanico(e, desdeBoton = false); true }
        raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
        capa.animate().alpha(1f).setDuration(150).start()
        iconoMas.animate().rotation(45f).setDuration(180).start()
        abanico = capa; opcionesAbanico = ops
    }

    private fun cerrarAbanico() {
        val capa = abanico ?: return
        abanico = null; marcada = null
        iconoMas.animate().rotation(0f).setDuration(180).start()
        capa.animate().alpha(0f).setDuration(140).withEndAction { raiz.removeView(capa) }.start()
    }

    /** Qué opción hay bajo el dedo (en coordenadas de la pantalla). */
    private fun opcionEn(xr: Float, yr: Float): Pair<View, Int>? {
        val capa = abanico ?: return null
        val c = IntArray(2); capa.getLocationOnScreen(c)
        val margen = Ui.dp(this, 6)
        // Se usa el lugar FINAL de cada botón (no el de la animación, que empieza encima del +)
        return opcionesAbanico.firstOrNull { (v, _) ->
            val x0 = c[0] + v.left; val y0 = c[1] + v.top
            xr >= x0 - margen && xr <= x0 + v.width + margen && yr >= y0 - margen && yr <= y0 + v.height + margen
        }
    }

    private fun marcar(v: View?) {
        if (v == marcada) return
        marcada?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(100)?.start()
        v?.animate()?.scaleX(1.18f)?.scaleY(1.18f)?.setDuration(100)?.start()
        marcada = v
    }

    private var abiertoEnEsteToque = false
    private var inicioX = 0f; private var inicioY = 0f; private var deslizo = false
    private fun tocarAbanico(e: android.view.MotionEvent, desdeBoton: Boolean) {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (desdeBoton && abanico != null) { cerrarAbanico(); abiertoEnEsteToque = false; return }
                if (desdeBoton) { abrirAbanico(); abiertoEnEsteToque = true }
                inicioX = e.rawX; inicioY = e.rawY; deslizo = false
                if (!desdeBoton) marcar(opcionEn(e.rawX, e.rawY)?.first)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (Math.hypot((e.rawX - inicioX).toDouble(), (e.rawY - inicioY).toDouble()) > Ui.dp(this, 24)) deslizo = true
                if (!desdeBoton || deslizo) marcar(opcionEn(e.rawX, e.rawY)?.first)
            }
            android.view.MotionEvent.ACTION_UP -> {
                // Un toque al + solo ABRE el abanico; se elige con otro toque (o deslizando sin soltar)
                val op = if (desdeBoton && !deslizo) null else opcionEn(e.rawX, e.rawY)
                if (op != null) { cerrarAbanico(); adjuntar(op.second) }
                else if (!(desdeBoton && abiertoEnEsteToque)) cerrarAbanico()   // tocó fuera: se cierra
                else marcar(null)                                                // fue un toque al +: queda abierto
                abiertoEnEsteToque = false
            }
            android.view.MotionEvent.ACTION_CANCEL -> marcar(null)
        }
    }

    private var fotoCamara: android.net.Uri? = null
    private fun adjuntar(codigo: Int) {
        if (codigo == 14) { startActivityForResult(Intent(this, CamaraActivity::class.java), 14); return }
        if (codigo == -14) {
            val f = java.io.File(java.io.File(cacheDir, "adjuntos").apply { mkdirs() }, "camara_${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", f)
            fotoCamara = uri
            val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try { startActivityForResult(i, 14) } catch (_: Exception) { Ui.aviso(this, "No encontré la cámara") }
            return
        }
        val tipo = mapOf(10 to "image/*", 11 to "video/*", 12 to "audio/*", 13 to "*/*", 15 to "image/*")[codigo]!!
        // 🎥 Videos: se pueden escoger varios a la vez
        if (codigo == 11) try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), codigo); return } catch (_: Exception) {}
        // 1️⃣ "1 vez": foto, video o audio
        if (codigo == 15) try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*")), codigo); return } catch (_: Exception) {}
        // Fotos y videos: la galería del celular
        if (codigo == 10 || codigo == 11 || codigo == 15) {
            val donde = if (codigo == 11) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            try { startActivityForResult(Intent(Intent.ACTION_PICK).setDataAndType(donde, tipo), codigo); return } catch (_: Exception) {}
            try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType(tipo), codigo); return } catch (_: Exception) {}
        }
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(tipo), codigo)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { when { menuMsg != null -> cerrarMenu(); abanico != null -> cerrarAbanico(); panel.visibility == View.VISIBLE -> cerrarPanel(); else -> super.onBackPressed() } }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7320) { if (res == RESULT_OK && Api.yo.optBoolean("creador")) { bovedaBloqueada = false; iniciarChat() } else finish(); return }
        if (res != RESULT_OK) return
        if (req == 50 && data != null) { desdePrevia(data); return }
        // 🖼️ Desde la foto en grande: editar, responder o reenviar
        if (req == 60 && data != null) {
            val m = mensajes[data.getIntExtra("mensaje", 0)]
            when (data.getStringExtra("accion")) {
                "responder" -> responder(m)
                "reenviar" -> m?.let { reenviar(it) }
                "reaccionar" -> m?.let { menuMensaje(it) }
                "editar" -> data.data?.let { u -> startActivityForResult(Intent(this, PreviaActivity::class.java).setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra("video", false).putExtra("veces", 0).putExtra("texto", ""), 50) }
            }
            return
        }
        // 🎥 Varios videos escogidos: salen todos seguidos (el texto va con el primero)
        val varios = data?.clipData?.takeIf { req == 11 && it.itemCount > 1 }
        if (varios != null) {
            val texto = conUsuarios(campo.text.toString().trim()).also { campo.setText("") }
            for (i in 0 until minOf(varios.itemCount, 30)) enviarArchivo(varios.getItemAt(i).uri, 11, if (i == 0) texto else "")
            Ui.aviso(this, "🎥 Enviando ${minOf(varios.itemCount, 30)} videos…")
            return
        }
        val uri = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: (if (req == 14) fotoCamara else null) ?: return
        if (req !in 10..15) return
        // 🎤 Audio de una vez: sale directo (no pasa por el editor de fotos, que no sabe mostrar audio)
        if (req == 15 && contentResolver.getType(uri)?.startsWith("audio") == true) {
            enviarArchivo(uri, 12, conUsuarios(campo.text.toString().trim()).also { campo.setText("") }, 1); return }
        if (req == 10 || req == 11 || req == 14 || req == 15) {
            // Vista previa con editor, como WhatsApp
            startActivityForResult(Intent(this, PreviaActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra("4k", data?.getBooleanExtra("4k", false) == true).putExtra("video", req == 11 || data?.getBooleanExtra("video", false) == true || (req == 15 && contentResolver.getType(uri)?.startsWith("video") == true)).putExtra("veces", if (req == 15) 1 else 0).putExtra("texto", campo.text.toString().trim()), 50)
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            return
        }
        enviarArchivo(uri, req, conUsuarios(campo.text.toString().trim()).also { campo.setText("") })
    }

    /**
     * 📤 Envío de fotos y archivos subiéndolos tal cual (por partes, sin base64), con el % en la burbuja.
     * Así llegan fotos 4K y videos grandes sin errores de conexión ni gastar memoria.
     */
    private fun enviarSubiendo(texto: String, veces: Int, fotoArchivo: java.io.File?, uri: android.net.Uri?, nombre: String, mime: String, tipo: String,
                               tam: Long, miniB64: String?, vista: android.graphics.Bitmap?, borrarAlFinal: Boolean = false) {
        val compacto = fotoArchivo == null && vista == null && tipo != "video"
        val temporal = if (compacto) archivoEnviando(nombre, tam, tipo, texto) else mediaEnviando(vista, texto, tipo == "video")
        val pct = temporal?.findViewWithTag<TextView>("pct")
        val barraEnv = temporal?.findViewWithTag<ProgressBar>("barra")
        val aviso = { p: Int, que: String -> runOnUiThread { barraEnv?.progress = p; pct?.text = if (compacto) "$p% · " + tamano(tam) else "$que $p%" } }
        Thread {
            try {
                val fotoId = fotoArchivo?.let { f -> Api.subir("foto", { f.inputStream() }, f.length(), "foto.jpg", "image/jpeg") { aviso(it, "📤") } }
                val archId = uri?.let { u -> Api.subir("archivo", { contentResolver.openInputStream(u) ?: throw Api.Error(0, "No pude leer el archivo") }, tam, nombre, mime) { aviso(it, if (tipo == "video") "🎥" else "📤") } }
                val r = Api.post("/api/chats/$chatId/mensajes", "texto" to texto, "foto_subida" to fotoId, "archivo_subida" to archId, "tipo" to tipo,
                    "foto" to (if (fotoId == null) miniB64 else null), "una_vez" to (if (veces > 0) veces else null))
                // 📁 Lo que yo envío queda ya "descargado" en mi celular (no tengo que volver a bajarlo)
                try { val arch = r.getJSONObject("mensaje").optJSONObject("archivo")
                    if (arch != null && uri != null) contentResolver.openInputStream(uri)?.use { e -> archivoLocal(arch).outputStream().use { e.copyTo(it) } } } catch (_: Exception) { }
                if (borrarAlFinal) fotoArchivo?.delete()
                runOnUiThread { temporal?.let { lista.removeView(it) }; agregar(r.getJSONObject("mensaje")); bajar(); Sonidos.enviado(this) }
            } catch (e: Exception) {
                runOnUiThread {
                    pct?.text = "⚠️ " + ((e as? Api.Error)?.message ?: "No se pudo enviar") + " · toca para reintentar"
                    temporal?.setOnClickListener { lista.removeView(temporal); enviarSubiendo(texto, veces, fotoArchivo, uri, nombre, mime, tipo, tam, miniB64, vista, borrarAlFinal) }
                }
            }
        }.start()
    }

    private fun desdePrevia(d: Intent) {
        val texto = d.getStringExtra("texto") ?: ""; campo.setText("")
        val veces = d.getIntExtra("veces", 0)
        if (d.getBooleanExtra("video", false)) { d.data?.let { enviarArchivo(it, 11, texto, veces) }; return }
        val ruta = d.getStringExtra("archivo") ?: return
        if (!Api.esLocal) { val f = java.io.File(ruta); enviarSubiendo(texto, veces, f, null, "foto.jpg", "image/jpeg", "foto", 0, null, miniDeArchivo(f), true); return }
        Ui.aviso(this, if (veces > 0) "Enviando foto de $veces vez/veces…" else "Enviando foto…")
        enFondo({ java.io.File(ruta).let { f -> android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP).also { f.delete() } } }) { enviar(texto, it, veces = veces) }
    }

    private fun enviarArchivo(uri: android.net.Uri, req: Int, texto: String, veces: Int = 0) {
        val tipo = when (req) { 11 -> "video"; 12 -> "audio"; else -> "documento" }
        if (!Api.esLocal) {
            enFondo({
                var nombre = "archivo"; var tam = 0L
                contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) {
                    c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { nombre = c.getString(it) ?: nombre }
                    c.getColumnIndex(android.provider.OpenableColumns.SIZE).takeIf { it >= 0 }?.let { tam = c.getLong(it) } } }
                if (tam <= 0) tam = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                if (tam <= 0) throw Api.Error(0, "No pude leer el archivo")
                if (tam > 500L * 1024 * 1024) throw Api.Error(0, "El archivo pesa más de 500 MB")
                Triple(nombre, tam, if (req == 11) miniaturaVideo(uri) else null)
            }) { (nombre, tam, mini) ->
                enviarSubiendo(texto, veces, null, uri, nombre, contentResolver.getType(uri) ?: "", tipo, tam, mini, mini?.let { miniDeB64(it) })
            }
            return
        }
        Ui.aviso(this, "Enviando…")
        enFondo({
            var nombre = "archivo"; var tam = 0L
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { nombre = c.getString(it) ?: nombre }
                    c.getColumnIndex(android.provider.OpenableColumns.SIZE).takeIf { it >= 0 }?.let { tam = c.getLong(it) }
                }
            }
            if (tam > 50L * 1024 * 1024) throw Api.Error(0, "El archivo pesa más de 50 MB")
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Api.Error(0, "No pude leer el archivo")
            if (bytes.size > 50 * 1024 * 1024) throw Api.Error(0, "El archivo pesa más de 50 MB")
            Adjunto(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP), nombre, contentResolver.getType(uri) ?: "",
                when (req) { 11 -> "video"; 12 -> "audio"; else -> "documento" }) to (if (req == 11) miniaturaVideo(uri) else null)
        }) { (adj, mini) -> enviar(texto, mini, adj, veces) }
    }

    /** Primer cuadro del video (para verlo como en WhatsApp). */
    private fun miniaturaVideo(uri: android.net.Uri): String? = try {
        val r = android.media.MediaMetadataRetriever(); r.setDataSource(this, uri)
        val bmp = (r.getFrameAtTime(500_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime()); r.release()   // (video corto: el primer cuadro)
        bmp?.let { b ->
            val esc = minOf(1f, 960f / maxOf(b.width, b.height))
            val f = if (esc < 1f) android.graphics.Bitmap.createScaledBitmap(b, (b.width * esc).toInt(), (b.height * esc).toInt(), true) else b
            val o = java.io.ByteArrayOutputStream(); f.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o)
            android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP)
        }
    } catch (e: Exception) { null }

    private fun tamano(b: Long) = when { b >= 1048576 -> String.format("%.1f MB", b / 1048576.0); b >= 1024 -> "${b / 1024} KB"; else -> "$b B" }

    // ---------- 🎤 Notas de voz (mantener el micrófono, soltar para enviar, deslizar para cancelar) ----------
    private lateinit var botonEnviar: FrameLayout
    private lateinit var iconoEnviar: ImageView
    private lateinit var cajaGrabando: LinearLayout
    private lateinit var cajaCampo: LinearLayout
    private lateinit var tiempoGrabando: TextView
    private lateinit var puntoRojo: TextView
    private lateinit var textoCancelar: TextView
    private lateinit var candado: TextView
    private lateinit var basura: View
    private var grabadora: android.media.MediaRecorder? = null
    private var archivoVoz: java.io.File? = null
    private var inicioVoz = 0L
    private var xInicio = 0f
    private val reloj = android.os.Handler(android.os.Looper.getMainLooper())
    private val tic = object : Runnable { override fun run() {
        val s = ((System.currentTimeMillis() - inicioVoz) / 1000).toInt()
        tiempoGrabando.text = "${s / 60}:${"%02d".format(s % 60)}"; puntoRojo.alpha = if (s % 2 == 0) 1f else 0.3f
        reloj.postDelayed(this, 500)
    } }

    private var bloqueada = false
    private var soltarBloqueo = false
    private var vozUnaVez = false
    private lateinit var botonVozUnaVez: TextView
    private fun pintarVozUnaVez() {
        botonVozUnaVez.setTextColor(if (vozUnaVez) Ui.NEGRO else Ui.GRIS)
        botonVozUnaVez.background = Ui.fondo(if (vozUnaVez) Ui.ROSA else 0x00000000, Ui.dp(this, 13).toFloat()).apply { if (!vozUnaVez) setStroke(Ui.dp(this@ChatActivity, 1), Ui.GRIS) }
    }
    private var yInicio = 0f
    private fun tocarEnviar(e: android.view.MotionEvent) {
        // Que el scroll no se robe el dedo mientras se graba
        botonEnviar.parent?.requestDisallowInterceptTouchEvent(true)
        if (bloqueada) {
            if (e.action == android.view.MotionEvent.ACTION_UP) { if (soltarBloqueo) soltarBloqueo = false else terminarVoz(enviar = true) }
            return
        }
        if (campo.text.isNotBlank()) { if (e.action == android.view.MotionEvent.ACTION_UP) enviar(campo.text.toString().trim(), null); return }
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { xInicio = e.rawX; yInicio = e.rawY; empezarVoz() }
            android.view.MotionEvent.ACTION_MOVE -> if (grabadora != null) {
                val dx = xInicio - e.rawX; val dy = yInicio - e.rawY
                candado.translationY = -minOf(dy, Ui.dp(this, 90).toFloat()).coerceAtLeast(0f) / 2
                pildora?.translationY = -dy.coerceIn(0f, Ui.dp(this, 90).toFloat()) / 2
                when {
                    dy > Ui.dp(this, 90) -> bloquear()
                    dx > Ui.dp(this, 110) -> { terminarVoz(enviar = false); Ui.aviso(this, "Nota de voz cancelada") }
                    else -> botonEnviar.translationX = -dx.coerceIn(0f, Ui.dp(this, 110).toFloat()) / 2
                }
            }
            android.view.MotionEvent.ACTION_UP -> terminarVoz(enviar = true)
            android.view.MotionEvent.ACTION_CANCEL -> terminarVoz(enviar = false)
        }
    }

    // Onda roja que late detrás del micrófono y píldora del candado (como WhatsApp)
    private var onda: View? = null
    private var pildora: LinearLayout? = null
    private var latido: android.animation.ValueAnimator? = null
    private fun efectosGrabar(si: Boolean) {
        latido?.cancel(); latido = null
        onda?.let { raiz.removeView(it) }; onda = null
        pildora?.let { p -> p.animate().alpha(0f).translationY(Ui.dp(this, 30).toFloat()).setDuration(150).withEndAction { raiz.removeView(p) }.start() }; pildora = null
        botonEnviar.background = Ui.fondo(if (si) 0xFFFF3B30.toInt() else Ui.ROSA, Ui.dp(this, 24).toFloat())
        iconoEnviar.setColorFilter(if (si) Color.WHITE else Ui.NEGRO)
        if (!si) return
        val pos = IntArray(2); botonEnviar.getLocationInWindow(pos); val rp = IntArray(2); raiz.getLocationInWindow(rp)
        val cx = pos[0] - rp[0] + botonEnviar.width / 2; val cy = pos[1] - rp[1] + botonEnviar.height / 2
        val tam = Ui.dp(this, 48)
        val o = View(this).apply { background = Ui.fondo(0x55FF3B30, tam / 2f) }
        raiz.addView(o, FrameLayout.LayoutParams(tam, tam).apply { leftMargin = cx - tam / 2; topMargin = cy - tam / 2 })
        onda = o
        latido = android.animation.ValueAnimator.ofFloat(1f, 2.1f).apply {
            duration = 900; repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { a -> val v = a.animatedValue as Float; o.scaleX = v; o.scaleY = v; o.alpha = (2.1f - v) / 1.1f }
            start()
        }
        // Píldora con candado y flecha que sube y baja
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10))
            background = Ui.fondo(0xF21C1C1E.toInt(), Ui.dp(context, 22).toFloat()).apply { setStroke(1, 0x33FFFFFF) }; elevation = 12f
            addView(Ui.texto(context, "🔓", 16f).apply { gravity = Gravity.CENTER })
            addView(Ui.texto(context, "⌃", 18f, Ui.GRIS).apply { gravity = Gravity.CENTER
                animate().translationY(-Ui.dp(context, 5).toFloat()).setDuration(500).withEndAction(object : Runnable { override fun run() {
                    if (pildora == null) return
                    animate().translationY(if (translationY < 0) 0f else -Ui.dp(context, 5).toFloat()).setDuration(500).withEndAction(this).start() } }).start() })
        }
        val pw = Ui.dp(this, 44); val ph = Ui.dp(this, 86)
        raiz.addView(p, FrameLayout.LayoutParams(pw, ph).apply { leftMargin = cx - pw / 2; topMargin = cy - tam / 2 - ph - Ui.dp(this@ChatActivity, 16) })
        p.alpha = 0f; p.translationY = Ui.dp(this, 30).toFloat(); p.animate().alpha(1f).translationY(0f).setDuration(220).start()
        pildora = p
    }

    /** 🔒 Deslizar hacia arriba: sigue grabando sin tener el dedo encima. */
    private fun bloquear() {
        if (bloqueada) return
        bloqueada = true; soltarBloqueo = true
        botonEnviar.translationX = 0f
        iconoEnviar.setImageResource(R.drawable.ic_enviar)
        candado.text = "🔒"; candado.animate().translationY(0f).setDuration(150).start()
        pildora?.let { p -> pildora = null; p.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(180).withEndAction { raiz.removeView(p) }.start() }
        textoCancelar.text = "Toca 🗑 para borrar"
        basura.visibility = View.VISIBLE
        vozUnaVez = false; pintarVozUnaVez(); botonVozUnaVez.visibility = View.VISIBLE
        (getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator)?.vibrate(android.os.VibrationEffect.createOneShot(25, 80))
    }

    private fun empezarVoz() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 40); Ui.aviso(this, "Permite el micrófono y vuelve a mantener presionado"); return
        }
        try {
            val f = java.io.File(cacheDir, "voz_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            grabadora = (if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(this) else android.media.MediaRecorder()).apply {
                setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
                setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000); setAudioSamplingRate(44_100); setAudioChannels(1)
                setOutputFile(f.absolutePath); prepare(); start()
            }
            archivoVoz = f; inicioVoz = System.currentTimeMillis()
            botonEnviar.animate().scaleX(1.1f).scaleY(1.1f).setDuration(120).start()
            cajaCampo.visibility = View.GONE; botonMas.visibility = View.GONE; cajaGrabando.visibility = View.VISIBLE
            efectosGrabar(true)
            reloj.post(tic)
            (getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator)?.vibrate(android.os.VibrationEffect.createOneShot(30, 80))
        } catch (e: Exception) { grabadora?.release(); grabadora = null; Ui.aviso(this, "No pude usar el micrófono") }
    }

    private fun terminarVoz(enviar: Boolean) {
        val g = grabadora ?: return
        grabadora = null; reloj.removeCallbacks(tic)
        val unaVezVoz = vozUnaVez; vozUnaVez = false; botonVozUnaVez.visibility = View.GONE
        bloqueada = false; basura.visibility = View.GONE; candado.text = ""; candado.translationY = 0f; textoCancelar.text = "‹ desliza para cancelar"
        iconoEnviar.setImageResource(if (campo.text.isNullOrBlank()) R.drawable.ic_mic else R.drawable.ic_enviar)
        botonEnviar.animate().scaleX(1f).scaleY(1f).translationX(0f).setDuration(120).start()
        cajaGrabando.visibility = View.GONE; cajaCampo.visibility = View.VISIBLE; botonMas.visibility = View.VISIBLE
        efectosGrabar(false)
        val dur = System.currentTimeMillis() - inicioVoz
        val ok = try { g.stop(); true } catch (e: Exception) { false }
        g.release()
        val f = archivoVoz ?: return
        if (!enviar || !ok || dur < 800) { f.delete(); if (enviar && dur < 800) Ui.aviso(this, "Mantén presionado para grabar"); return }
        val seg = (dur / 1000).toInt().coerceAtLeast(1)
        enFondo({ Adjunto(android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP), "voz_$seg.m4a", "audio/mp4", "voz").also { f.delete() } }) { enviar("", null, it, veces = if (unaVezVoz) 1 else 0) }
    }

    /** Burbuja de nota de voz: ▶, barritas que se llenan al sonar y la duración. */
    private fun notaVoz(a: JSONObject, tinta: Int, de: JSONObject?): View {
        val seg = Regex("voz_(\\d+)").find(a.optString("nombre"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val quien = if (de == null || de.optInt("id") == Api.miId) "Tú" else de.optString("nombre")
        val fotoQuien = de?.optString("foto")?.takeIf { it.isNotEmpty() && it != "null" }
        val f = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 2)) }
        val boton = Ui.icono(this, R.drawable.ic_play, tinta, 30)
        val cargando = ProgressBar(this).apply { visibility = View.GONE; indeterminateTintList = android.content.res.ColorStateList.valueOf(tinta) }
        f.addView(FrameLayout(this).apply { addView(boton, FrameLayout.LayoutParams(-1, -1)); addView(cargando, FrameLayout.LayoutParams(-1, -1)) },
            LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)))
        val barras = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 6), 0, Ui.dp(context, 8), 0) }
        val rnd = java.util.Random(a.optString("url").hashCode().toLong())
        repeat(28) {
            barras.addView(View(this).apply { background = Ui.fondo((tinta and 0x00FFFFFF) or 0x66000000, Ui.dp(context, 2).toFloat()) },
                LinearLayout.LayoutParams(Ui.dp(this, 3), Ui.dp(this, 5 + rnd.nextInt(18))).apply { rightMargin = Ui.dp(this@ChatActivity, 2) })
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(barras)
        val tiempo = Ui.texto(this, "${seg / 60}:${"%02d".format(seg % 60)}", 11f, (tinta and 0x00FFFFFF) or 0x99000000.toInt()).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 2), 0, 0) }
        col.addView(tiempo)
        f.addView(col)
        f.addView(Ui.icono(this, R.drawable.ic_mic, (tinta and 0x00FFFFFF) or 0x99000000.toInt(), 18), LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)))
        boton.setOnClickListener {
            if (archivoLocal(a).exists()) { sonarVoz(a, boton, barras, tiempo, tinta, seg, quien, fotoQuien); return@setOnClickListener }
            if (Eventos.descargandoAdjunto(a.optString("url"))) return@setOnClickListener
            // ⏳ Círculo cargando mientras baja (como WhatsApp) y luego suena solo
            boton.visibility = View.INVISIBLE; cargando.visibility = View.VISIBLE
            enFondo({ Api.descargar("/archivos/" + a.optString("url"), archivoLocal(a)) { } }) {
                cargando.visibility = View.GONE; boton.visibility = View.VISIBLE; sonarVoz(a, boton, barras, tiempo, tinta, seg, quien, fotoQuien) }
        }
        // 🎧 Si esta nota sigue sonando (saliste y volviste al chat), se ve su avance
        if (AudioGlobal.sonando(a.optString("url"))) { vozSonando = boton; seguirVoz(a.optString("url"), boton, barras, tiempo, tinta) }
        return f
    }

    private var vozSonando: ImageView? = null
    private val pintarVoz = android.os.Handler(android.os.Looper.getMainLooper())
    /** 🎧 La nota de voz suena en el reproductor de toda la app: si sales del chat sigue sonando (barrita arriba). */
    private fun sonarVoz(a: JSONObject, boton: ImageView, barras: LinearLayout, tiempo: TextView, tinta: Int, seg: Int, quien: String, fotoQuien: String?) {
        val clave = a.optString("url")
        pintarVoz.removeCallbacksAndMessages(null)
        reproductor?.release(); reproductor = null
        iconoSonando?.text = "▶︎"; iconoSonando = null
        if (AudioGlobal.sonando(clave)) {   // la misma nota: pausa o sigue (como WhatsApp)
            AudioGlobal.pausarOSeguir(); vozSonando = boton; seguirVoz(clave, boton, barras, tiempo, tinta); return
        }
        val turno = ++turnoAudio
        vozSonando?.setImageResource(R.drawable.ic_play); vozSonando = null
        enFondo({ bajar(a) }) { file ->
            if (turno != turnoAudio || isDestroyed || isFinishing) return@enFondo
            try {
                val vacio = (tinta and 0x00FFFFFF) or 0x66000000
                AudioGlobal.tocar(file, clave, chatId, quien, fotoQuien, true) {
                    boton.setImageResource(R.drawable.ic_play)
                    for (i in 0 until barras.childCount) (barras.getChildAt(i).background as? android.graphics.drawable.GradientDrawable)?.setColor(vacio)
                    tiempo.text = "${seg / 60}:${"%02d".format(seg % 60)}"
                    if (vozSonando === boton) vozSonando = null
                }
                vozSonando = boton
                seguirVoz(clave, boton, barras, tiempo, tinta)
            } catch (e: Exception) { Ui.aviso(this, "No pude reproducir la nota de voz") }
        }
    }
    /** Pinta el avance de la nota que está sonando (también al volver al chat con el audio sonando). */
    private fun seguirVoz(clave: String, boton: ImageView, barras: LinearLayout, tiempo: TextView, tinta: Int) {
        val lleno = tinta; val vacio = (tinta and 0x00FFFFFF) or 0x66000000
        pintarVoz.removeCallbacksAndMessages(null)
        val paso = object : Runnable { override fun run() {
            val mp = AudioGlobal.mp
            if (mp == null || !AudioGlobal.sonando(clave) || vozSonando !== boton) return
            val (pos, dur) = try { mp.currentPosition to maxOf(1, mp.duration) } catch (_: IllegalStateException) { return }
            val p = pos.toFloat() / dur
            for (i in 0 until barras.childCount) (barras.getChildAt(i).background as? android.graphics.drawable.GradientDrawable)?.setColor(if (i < p * barras.childCount) lleno else vacio)
            val s = pos / 1000; tiempo.text = "${s / 60}:${"%02d".format(s % 60)}"
            boton.setImageResource(if (AudioGlobal.estaSonando()) R.drawable.ic_pausa else R.drawable.ic_play)
            pintarVoz.postDelayed(this, 80)
        } }
        pintarVoz.post(paso)
    }

    /** Tarjeta de un archivo dentro de la burbuja: toca para abrir (o reproducir si es audio). */
    private fun vistaArchivo(a: JSONObject, tinta: Int): View {
        val tipo = a.optString("tipo")
        val icono = when (tipo) { "video" -> "🎬"; "audio" -> "▶️"; else -> "📄" }
        val f = Ui.fila(this).apply {
            background = Ui.fondo(if (tinta == Ui.NEGRO) 0x14000000 else 0x18FFFFFF, Ui.dp(context, 12).toFloat())
            setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 14), Ui.dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 240), -2).apply { bottomMargin = Ui.dp(context, 4) }
        }
        val tenue = if (tinta == Ui.NEGRO) 0xFF6E6E6E.toInt() else Ui.GRIS
        val ic = Ui.texto(this, if (tipo == "audio") "▶︎" else icono, 24f, tinta).apply { gravity = Gravity.CENTER; if (tipo == "audio") { tag = "controlAudio"; contentDescription = "Reproducir o pausar audio" } }
        f.addView(ic, LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0) }
        txt.addView(Ui.texto(this, a.optString("nombre"), 14f, tinta, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        val info = Ui.texto(this, (when (tipo) { "video" -> "Video"; "audio" -> "Audio"; else -> "Documento" }) + " · " + tamano(a.optLong("tam")), 12f, tenue)
        txt.addView(info)
        val barra = barraFina(tinta != Ui.NEGRO)
        txt.addView(barra, LinearLayout.LayoutParams(-1, Ui.dp(this, 4)).apply { topMargin = Ui.dp(this@ChatActivity, 6) })
        f.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        // ⬇️ Botón de descargar (si todavía no está en el celular)
        val bajarBtn = FrameLayout(this).apply {
            background = Ui.fondo(0, Ui.dp(context, 17).toFloat()).apply { setStroke(Ui.dp(context, 2), tenue) }
            addView(Ui.icono(context, R.drawable.ic_descargar, tinta, 18), FrameLayout.LayoutParams(Ui.dp(context, 18), Ui.dp(context, 18), Gravity.CENTER)) }
        f.addView(bajarBtn, LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)).apply { leftMargin = Ui.dp(this@ChatActivity, 8) })
        if (tipo == "audio") f.addView(Ui.texto(this, "⋮", 24f, tinta).apply {
            tag = "controlAudio"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48))
            contentDescription = "Guardar música"
            setOnClickListener { menuGuardado(a.optString("url"), a.optString("nombre"), false) }
        })
        fun pintar() {
            val listo = archivoLocal(a).exists()
            // Se baja solo: mientras tanto, barrita en movimiento en vez del botón de descargar
            val auto = !listo && Eventos.bajando(a.optString("url"))
            bajarBtn.visibility = if (listo || auto) View.GONE else View.VISIBLE
            if (auto) { barra.isIndeterminate = true; barra.visibility = View.VISIBLE } else if (barra.isIndeterminate) { barra.isIndeterminate = false; barra.visibility = View.GONE }
        }
        pintar()
        f.setOnClickListener {
            if (tipo == "audio") { reproducir(a, ic); return@setOnClickListener }
            if (archivoLocal(a).exists()) { abrirArchivo(a) }
            else descargarCon(a.optString("url"), barra, info, { p -> Api.descargar("/archivos/" + a.optString("url"), archivoLocal(a), p) }, total = a.optLong("tam")) { pintar(); if (tipo == "audio") reproducir(a, ic) }
        }
        if (tipo == "audio") ic.setOnClickListener { reproducir(a, ic) }
        bajarBtn.setOnClickListener { f.performClick() }
        return f
    }

    // ---------- ⬇️ Descargas con barra (como WhatsApp) ----------
    private fun menuGuardado(origen: String, nombre: String, sticker: Boolean, audio: JSONObject? = null) {
        if (origen.isBlank() || origen.contains("/") || origen.contains("\\")) { Ui.aviso(this, "Archivo no disponible para guardar"); return }
        val carpeta = java.io.File(filesDir, if (sticker) "stickers_guardados" else "musica_guardada").apply { mkdirs() }
        val destino = java.io.File(carpeta, origen)
        val datos = getSharedPreferences("biblioteca_guardada", MODE_PRIVATE)
        val clave = carpeta.name + ":" + origen
        fun guardar(titulo: String, favorito: Boolean) {
            enFondo({
                if (!destino.isFile || destino.length() == 0L) {
                    val bytes = Api.bytes((if (sticker) "/fotos/" else "/archivos/") + origen)
                    destino.writeBytes(bytes)
                }
                if (sticker && audio != null) {
                    val carpetaAudio = java.io.File(filesDir, "stickers_audio").apply { mkdirs() }
                    guardarAudioSticker(audio, java.io.File(carpetaAudio, origen))
                    datos.edit().putString(clave + ":audio", audio.toString()).apply()
                }
                datos.edit().putString(clave, titulo).putBoolean(clave + ":favorito", favorito).apply()
            }) { Ui.aviso(this, "Guardado") }
        }
        val titulo = datos.getString(clave, nombre) ?: nombre
        val favorito = datos.getBoolean(clave + ":favorito", false)
        Ui.elegir(this, titulo, listOf("Guardar" to null, "Editar nombre" to null, (if (favorito) "Quitar de favoritos" else "Añadir a favoritos") to null), -1) { opcion ->
            when (opcion) {
                0 -> guardar(titulo, favorito)
                1 -> Ui.pedirTexto(this, "Editar nombre", "Nombre", titulo) { nuevo -> if (nuevo.isNotBlank()) guardar(nuevo.trim(), favorito) }
                2 -> guardar(titulo, !favorito)
            }
        }
    }

    private fun guardarAudioSticker(a: JSONObject, destino: java.io.File): java.io.File {
        val url = a.optString("url")
        if (!url.matches(Regex("[A-Za-z0-9_-]+[.][A-Za-z0-9]{1,8}"))) throw Api.Error(0, "Audio del sticker inválido")
        val tam = a.optLong("tam")
        if (destino.length() > 0 && (tam <= 0 || destino.length() == tam)) return destino
        val bytes = Api.bytes("/archivos/" + url)
        if (bytes.isEmpty() || (tam > 0 && bytes.size.toLong() != tam)) throw Api.Error(0, "Audio incompleto")
        destino.parentFile?.mkdirs()
        destino.writeBytes(bytes)
        return destino
    }

    private fun archivoLocal(a: JSONObject) = Multimedia.archivo(this, "adjuntos", a.optString("url"))
    private val bajando = mutableSetOf<String>()

    private fun barraFina(claro: Boolean) = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; indeterminateTintList = android.content.res.ColorStateList.valueOf(if (claro) 0xFFA78BFA.toInt() else 0xFF7651C5.toInt()); progressTintList = android.content.res.ColorStateList.valueOf(if (claro) 0xFFA78BFA.toInt() else 0xFF7651C5.toInt())
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(if (claro) 0x55FFFFFF else 0x33000000); visibility = View.GONE }

    /** Baja con la barra y el % visibles; al terminar llama a listo(). */
    private fun descargarCon(clave: String, barra: ProgressBar, texto: TextView?, hacer: ((Int) -> Unit) -> Unit, total: Long = 0L, listo: () -> Unit) {
        if (Eventos.descargandoAdjunto(clave) || !bajando.add(clave)) return
        val cancelado = java.util.concurrent.atomic.AtomicBoolean(false)
        barra.visibility = View.VISIBLE; barra.progress = 0
        val antes = texto?.text; val visAntes = texto?.visibility ?: View.GONE
        val clickAntes = texto?.isClickable ?: false
        texto?.apply {
            visibility = View.VISIBLE; text = "0%  ×"
            setOnClickListener { cancelado.set(true); text = "Cancelando…" }
        }
        fun restaurar() {
            bajando.remove(clave); barra.visibility = View.GONE
            texto?.apply { text = antes; visibility = visAntes; setOnClickListener(null); isClickable = clickAntes }
        }
        Thread {
            try {
                hacer { p ->
                    if (cancelado.get() && p < 100) throw java.io.InterruptedIOException("Cancelado")
                    runOnUiThread { if (!cancelado.get()) { barra.progress = p; texto?.text = if (total > 0) "${tamano(total * p / 100)} / ${tamano(total)} · $p%  ×" else "$p%  ×" } }
                }
                runOnUiThread { restaurar(); if (!isFinishing) listo() }
            } catch (e: Exception) {
                runOnUiThread { restaurar()
                    if (!cancelado.get()) Ui.aviso(this, (e as? Api.Error)?.message ?: "No se pudo descargar") }
            }
        }.start()
    }

    /** Baja el archivo (una vez) a la memoria del celular. */
    private fun bajar(a: JSONObject): java.io.File {
        val f = Multimedia.archivo(this, "adjuntos", a.optString("url"))
        if (!f.exists()) f.writeBytes(Api.bytes("/archivos/" + a.optString("url")))
        return f
    }

    /** 1️⃣ Audio de una vez: se baja, suena una sola vez y se borra del celular. */
    private fun oirUnaVez(a: JSONObject) {
        val turno = ++turnoAudio
        pintarVoz.removeCallbacksAndMessages(null)
        reproductor?.release(); reproductor = null
        vozSonando?.setImageResource(R.drawable.ic_play); vozSonando = null
        iconoSonando?.text = "▶︎"; iconoSonando = null
        AudioGlobal.parar()
        Ui.aviso(this, "🎤 Reproduciendo audio de una vez…")
        enFondo({ java.io.File(cacheDir, "unavez_" + a.optString("url")).also { it.writeBytes(Api.bytes("/archivos/" + a.optString("url"))) } }) { f ->
            if (turno != turnoAudio || isFinishing || isDestroyed) { f.delete(); return@enFondo }
            val mp = android.media.MediaPlayer()
            reproductor = mp
            fun fin() { if (reproductor === mp) reproductor = null; try { mp.release() } catch (_: Exception) { }; f.delete() }
            try {
                mp.setOnCompletionListener { fin() }
                mp.setOnErrorListener { _, _, _ -> fin(); Ui.aviso(this, "No se pudo reproducir el audio"); true }
                mp.setOnPreparedListener { if (reproductor === it) it.start() }
                java.io.FileInputStream(f).use { mp.setDataSource(it.fd) }
                mp.prepareAsync()
            } catch (_: Exception) { fin(); Ui.aviso(this, "No se pudo reproducir el audio") }
        }
    }

    private fun abrirArchivo(a: JSONObject) {
        Ui.aviso(this, "Abriendo…")
        enFondo({ bajar(a) }) { f ->
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", f)
            val mime = a.optString("mime").ifEmpty { "*/*" }
            try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            catch (e: Exception) { Ui.aviso(this, "No hay una app para abrir este archivo") }
        }
    }

    private var reproductor: android.media.MediaPlayer? = null
    private var iconoSonando: TextView? = null
    // ---------- 😀 Emojis y 🖼️ stickers ----------
    private fun abrirPanel(stickers: Boolean) {
        if (panel.visibility == View.VISIBLE && panelStickers == stickers) { cerrarPanel(); campo.requestFocus()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(campo, 0); return }
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0)
        panelStickers = stickers
        panel.removeAllViews()
        panel.addView(if (stickers) vistaStickers() else vistaEmojis())
        panel.postDelayed({ panel.visibility = View.VISIBLE; bajar() }, 80)
        botonEmoji.setImageResource(if (!stickers) R.drawable.ic_teclado else R.drawable.ic_emoji)
        botonEmoji.setColorFilter(if (!stickers) Ui.TEXTO else Ui.GRIS); botonSticker.setColorFilter(if (stickers) Ui.TEXTO else Ui.GRIS)
    }

    private fun cerrarPanel() {
        if (panel.visibility != View.VISIBLE) return
        panel.visibility = View.GONE
        botonEmoji.setImageResource(R.drawable.ic_emoji); botonEmoji.setColorFilter(Ui.GRIS); botonSticker.setColorFilter(Ui.GRIS)
    }

    private var grupoEmoji = -1   // -1 = recientes

    private fun vistaEmojis(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val grupos = Emojis.grupos(this)
        val pestanas = Ui.fila(this).apply { setPadding(Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4), 0) }
        val grilla = android.widget.GridLayout(this).apply { columnCount = 8; setPadding(Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 6)) }
        val scroll = ScrollView(this).apply { addView(grilla) }
        val celda = (resources.displayMetrics.widthPixels - Ui.dp(this, 12)) / 8
        fun llenar() {
            grilla.removeAllViews()
            val lista = if (grupoEmoji < 0) Emojis.recientes(this).ifEmpty { grupos[0].emojis.take(40) } else grupos[grupoEmoji].emojis
            for (e in lista) grilla.addView(Ui.texto(this, e, 25f).apply {
                gravity = Gravity.CENTER
                layoutParams = android.widget.GridLayout.LayoutParams().apply { width = celda; height = Ui.dp(context, 46) }
                setOnClickListener { campo.text.insert(campo.selectionStart.coerceAtLeast(0), e); Emojis.usar(this@ChatActivity, e) }
            })
            scroll.scrollTo(0, 0)
            for (k in 0 until pestanas.childCount) pestanas.getChildAt(k).background =
                if (k - 1 == grupoEmoji) Ui.fondo(0x33FFFFFF, Ui.dp(this, 10).toFloat()) else null
        }
        (listOf("🕘" to -1) + grupos.mapIndexed { i, g -> g.icono to i }).forEach { (ic, idx) ->
            pestanas.addView(Ui.texto(this, ic, 20f).apply {
                gravity = Gravity.CENTER; setOnClickListener { grupoEmoji = idx; llenar() }
            }, LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f))
        }
        col.addView(pestanas)
        col.addView(View(this).apply { setBackgroundColor(0xFF262626.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        llenar()
        return col
    }

    private fun vistaStickers(): View {
        val grilla = android.widget.GridLayout(this).apply { columnCount = 4; setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)) }
        val celda = (resources.displayMetrics.widthPixels - Ui.dp(this, 16)) / 4
        for (id in Stickers.todos(this)) grilla.addView(ImageView(this).apply {
            layoutParams = android.widget.GridLayout.LayoutParams().apply { width = celda; height = celda }
            setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8))
            scaleType = ImageView.ScaleType.FIT_CENTER; setImageBitmap(Stickers.imagen(context, id))
            setOnClickListener { enviarSticker(id) }
        })
        return ScrollView(this).apply { addView(grilla) }
    }

    private fun enviarSticker(id: String) {
        val resp = respondeA; responder(null)
        val temporal = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 4) }
            addView(FrameLayout(context).apply {
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(Stickers.imagen(context, id))
                }, FrameLayout.LayoutParams(-1, -1))
                addView(ProgressBar(context).apply {
                    indeterminateTintList = android.content.res.ColorStateList.valueOf(Ui.TEXTO)
                }, FrameLayout.LayoutParams(Ui.dp(context, 20), Ui.dp(context, 20), Gravity.BOTTOM or Gravity.END))
            }, LinearLayout.LayoutParams(Ui.dp(context, 150), Ui.dp(context, 150)))
        }
        lista.addView(temporal); bajar()
        Thread {
            try {
            val img = Stickers.bytes(this, id)
            val nombre = id.removePrefix("local:")
            val sonido = java.io.File(java.io.File(filesDir, "stickers_audio"), nombre)
            val meta = if (id.startsWith("local:")) getSharedPreferences("biblioteca_guardada", MODE_PRIVATE).getString("stickers_guardados:$nombre:audio", null)?.let { JSONObject(it) } else null
            val tareaFoto = java.util.concurrent.FutureTask<String> {
                Api.subir("foto", { img.inputStream() }, img.size.toLong(), "sticker.png", "image/png")
            }
            Thread(tareaFoto, "sticker-foto").start()
            val audioId = meta?.let {
                val f = guardarAudioSticker(it, sonido)
                Api.subir("archivo", { f.inputStream() }, f.length(), it.optString("nombre", "audio.mp3"), it.optString("mime", "audio/mpeg"))
            }
            val fotoId = tareaFoto.get()
            val r = Api.post("/api/chats/$chatId/mensajes", "foto_subida" to fotoId, "archivo_subida" to audioId, "sticker" to true, "tipo" to "audio", "responde_a" to (if (resp > 0) resp else null))
            runOnUiThread { lista.removeView(temporal); agregar(r.getJSONObject("mensaje")); bajar() }
            } catch (e: Exception) {
                runOnUiThread { lista.removeView(temporal); Ui.aviso(this, e.message ?: "No se pudo enviar el sticker") }
            }
        }.start()
    }

    private var turnoAudio = 0
    private var audioStickerActivo = false
    private fun stickersSilenciados() = prefs.getBoolean("stickers_silenciados", false)
    private fun sonarSticker(a: JSONObject) {
        if (stickersSilenciados()) return
        audioStickerActivo = true
        val turno = ++turnoAudio
        reproductor?.release(); reproductor = null
        vozSonando?.setImageResource(R.drawable.ic_play); vozSonando = null
        iconoSonando?.text = "▶︎"; iconoSonando = null
        enFondo({
            val archivo = archivoLocal(a)
            val tam = a.optLong("tam")
            if (archivo.length() == 0L || (tam > 0 && archivo.length() != tam)) {
                val datos = Api.bytes("/archivos/" + a.getString("url"))
                if (datos.isEmpty() || (tam > 0 && datos.size.toLong() != tam)) throw Api.Error(0, "Audio incompleto")
                archivo.writeBytes(datos)
            }
            archivo
        }) { f ->
            if (turno != turnoAudio || isFinishing || isDestroyed || reproductor != null) return@enFondo
            val mp = android.media.MediaPlayer()
            reproductor = mp
            fun finalizar(error: Boolean) {
                if (reproductor !== mp) return
                audioStickerActivo = false
                reproductor = null
                mp.release()
                if (error) {
                    f.delete()
                    Ui.aviso(this, "No se pudo reproducir el sticker. Toca para volver a descargar el sonido.")
                }
            }
            try {
                mp.setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                mp.setOnCompletionListener { finalizar(false) }
                mp.setOnErrorListener { _, _, _ -> finalizar(true); true }
                mp.setOnPreparedListener { if (reproductor === it) it.start() }
                java.io.FileInputStream(f).use { mp.setDataSource(it.fd) }
                mp.prepareAsync()
            } catch (_: Exception) { finalizar(true) }
        }
    }

    /** 🎧 Audio (archivo): suena en el reproductor de toda la app, así sigue al salir del chat. */
    private fun reproducir(a: JSONObject, icono: TextView) {
        audioStickerActivo = false
        val clave = a.optString("url")
        if (AudioGlobal.sonando(clave)) { AudioGlobal.pausarOSeguir(); iconoSonando = icono; icono.text = if (AudioGlobal.estaSonando()) "Ⅱ" else "▶︎"; return }
        val turno = ++turnoAudio
        pintarVoz.removeCallbacksAndMessages(null)
        reproductor?.release(); reproductor = null
        vozSonando?.setImageResource(R.drawable.ic_play); vozSonando = null
        iconoSonando?.text = "▶︎"; iconoSonando = icono; icono.text = "…"
        enFondo({ bajar(a) }) { f ->
            if (turno != turnoAudio || isFinishing || isDestroyed || iconoSonando !== icono) {
                if (iconoSonando === icono) { icono.text = "▶︎"; iconoSonando = null }
                return@enFondo
            }
            try {
                AudioGlobal.tocar(f, clave, chatId, a.optString("nombre").ifEmpty { chat.optString("nombre") }, chat.optString("foto").takeIf { it.isNotEmpty() && it != "null" }, false) {
                    icono.text = "▶︎"; if (iconoSonando === icono) iconoSonando = null
                }
                icono.text = "Ⅱ"
            } catch (_: Exception) { icono.text = "▶︎"; iconoSonando = null; Ui.aviso(this, "No pude reproducir este audio") }
        }
    }

    private var lecturaEnCurso = false
    private var lecturaPendiente = false
    private fun marcarLeido() {
        if (lecturaEnCurso) { lecturaPendiente = true; return }
        lecturaEnCurso = true
        Thread {
            try { Api.post("/api/chats/$chatId/leido") } catch (_: Exception) { }
            runOnUiThread {
                lecturaEnCurso = false
                val repetir = lecturaPendiente
                lecturaPendiente = false
                if (repetir && !isDestroyed && Eventos.chatAbierto == chatId) marcarLeido()
            }
        }.start()
    }

    private var checksPendientes = false
    private val refrescarChecks = Runnable {
        checksPendientes = false
        if (!isDestroyed && !isFinishing && Eventos.chatAbierto == chatId) cargarInfo()
    }

    private fun alEvento(e: JSONObject) {
        when (e.optString("tipo")) {
            "hola" -> { cargarMensajes(); cargarInfo(); if (Eventos.chatAbierto == chatId) marcarLeido(); return }   // se reconectó: trae lo que llegó mientras tanto
            "mensaje" -> {
                val m = e.getJSONObject("mensaje")
                if (m.optInt("chat") != chatId) return
                m.optJSONObject("racha")?.let { r ->
                    val antes = chat.optJSONObject("racha")?.optInt("dias") ?: 0
                    chat.put("racha", r)
                    titulo.text = chat.optString("nombre") + if (r.optBoolean("activa")) " 🔥 ${r.optInt("dias")}" else ""
                    if (r.optBoolean("activa") && r.optInt("dias") > antes) {
                        titulo.animate().scaleX(1.12f).scaleY(1.12f).setDuration(180).withEndAction {
                            titulo.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
                        }.start()
                        Ui.aviso(this, "🔥 ¡Racha de ${r.optInt("dias")} días!")
                    }
                }
                if (m.optBoolean("sistema")) cargarInfo()   // cambió algo del grupo (ajustes, admins…)
                val abajo = !scroll.canScrollVertically(1)
                agregar(m)
                if (abajo || m.optJSONObject("de")?.optInt("id") == Api.miId) bajar()
                subtitulo.text = subtituloBase
                if (Eventos.chatAbierto == chatId && m.optJSONObject("de")?.optInt("id") != Api.miId) marcarLeido()
            }
            "adjunto_listo" -> if (e.optInt("chat") == chatId) rehacer(e.optInt("id"))
            // 📤 WhatsApp confirmó (o no) un mensaje mío: se cambia 🕓 por ✓, o por ⚠️
            "wa_envio" -> if (e.optInt("chat") == chatId) mensajes[e.optInt("id")]?.let { m ->
                m.put("envio", if (e.optString("envio") == "enviado") JSONObject.NULL else e.optString("envio"))
                pintarChecks(e.optInt("id"))
            }
            "leido", "entregado" -> if (e.optInt("chat") == chatId && e.optInt("usuario") != Api.miId) {
                if (!checksPendientes) { checksPendientes = true; scroll.postDelayed(refrescarChecks, 100L) }
            }
            "borrado" -> if (e.optInt("chat") == chatId) actualizarMensaje(e.optInt("id"), null)
            "editado" -> if (e.optInt("chat") == chatId) {
                val nuevo = e.getJSONObject("mensaje")
                actualizarMensaje(nuevo.optInt("id"), nuevo)
            }
            "reaccion" -> if (e.optInt("chat") == chatId) {
                val mensaje = mensajes[e.optInt("id")]
                val antes = mensaje?.optJSONArray("reacciones") ?: org.json.JSONArray()
                val nuevas = e.optJSONArray("reacciones") ?: org.json.JSONArray()
                val previas = (0 until antes.length()).map { antes.getJSONObject(it) }.associate { it.optInt("usuario") to it.optString("emoji") }
                mensaje?.put("reacciones", nuevas); rehacer(e.optInt("id"))
                if (mensaje != null) {
                    val nueva = (0 until nuevas.length()).map { nuevas.getJSONObject(it) }.firstOrNull {
                        it.optInt("usuario") != Api.miId && previas[it.optInt("usuario")] != it.optString("emoji") && it.optString("emoji").contains("|")
                    }
                    val sonido = nueva?.optString("emoji")?.substringAfter("|", "").orEmpty()
                    if (sonido.isNotBlank()) sonarSticker(JSONObject().put("url", sonido))
                }
            }
            "escribiendo" -> if (e.optInt("chat") == chatId) {
                subtitulo.text = if (chat.optString("tipo") == "grupo") "${e.optString("nombre")} está escribiendo…" else "escribiendo…"
                subtitulo.setTextColor(Ui.ROSA)
                subtitulo.postDelayed({ subtitulo.text = subtituloBase; subtitulo.setTextColor(Ui.GRIS) }, 4000)
            }
            "presencia" -> if (chat.optJSONObject("otro")?.optInt("id") == e.optInt("usuario")) cargarInfo()
            "fuera" -> if (e.optInt("chat") == chatId) { Ui.aviso(this, "Ya no estás en este grupo"); finish() }
            "chats_borrados" -> if (e.optJSONArray("chats").let { l -> l != null && (0 until l.length()).any { l.optInt(it) == chatId } }) finish()
        }
    }
}

/** Foto en pantalla completa. */
class FotoActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val foto = intent.getStringExtra("foto") ?: ""
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val iv = ZoomImageView(this)   // 🔍 zoom como WhatsApp: pellizcar, arrastrar y doble toque
        Imagenes.poner(iv, foto, 1600)
        raiz.addView(iv, FrameLayout.LayoutParams(-1, -1))
        // ✕ arriba y, abajo, Editar · Responder · Reenviar · Guardar (como WhatsApp). Tocar la foto = esconderlos.
        val arriba = Ui.fila(this).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 36), Ui.dp(context, 14), Ui.dp(context, 20))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xAA000000.toInt(), 0))
            addView(Ui.texto(context, "✕", 22f, Color.WHITE, true).apply { setPadding(Ui.dp(context, 8), 0, Ui.dp(context, 8), 0); minimumWidth = Ui.dp(context, 48); minimumHeight = Ui.dp(context, 48); gravity = Gravity.CENTER; contentDescription = "Cerrar foto"; setOnClickListener { finish() } }) }
        raiz.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val id = intent.getIntExtra("mensaje", 0)
        val unaVez = intent.getBooleanExtra("unaVez", false)
        val abajo = Ui.fila(this).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 26), 0, Ui.dp(context, 30))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0)) }
        fun boton(ic: Int, t: String, hacer: () -> Unit) = abajo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setOnClickListener { hacer() }
            addView(FrameLayout(context).apply { background = Ui.fondo(0x33FFFFFF, Ui.dp(context, 24).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x44FFFFFF) }
                addView(Ui.icono(context, ic, Color.WHITE, 22), FrameLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), Gravity.CENTER)) },
                LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48)))
            addView(Ui.texto(context, t, 11.5f, Color.WHITE).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 6), 0, 0) })
        }, LinearLayout.LayoutParams(Ui.dp(this, 78), -2))
        if (!unaVez && id > 0) {
            boton(R.drawable.ic_editar, "Editar") {
                val f = Imagenes.destino(foto)?.takeIf { it.exists() } ?: run { Ui.aviso(this, "Espera a que cargue"); return@boton }
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", f)
                setResult(RESULT_OK, Intent().putExtra("accion", "editar").putExtra("mensaje", id).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() }
            boton(R.drawable.ic_responder, "Responder") { setResult(RESULT_OK, Intent().putExtra("accion", "responder").putExtra("mensaje", id)); finish() }
            boton(R.drawable.ic_reenviar, "Reenviar") { setResult(RESULT_OK, Intent().putExtra("accion", "reenviar").putExtra("mensaje", id)); finish() }
        }
        if (!unaVez) boton(R.drawable.ic_descargar, "Descargar") { guardar(foto) }
        if (abajo.childCount > 0) raiz.addView(abajo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        var visibles = true
        iv.setOnClickListener { visibles = !visibles; val a = if (visibles) 1f else 0f
            arriba.animate().alpha(a).setDuration(160).start(); abajo.animate().alpha(a).setDuration(160).start() }
        setContentView(raiz)
    }

    /** 💾 Guarda la foto en la galería (carpeta AsunaChat). */
    private fun guardar(foto: String) {
        val f = Imagenes.destino(foto)?.takeIf { it.exists() } ?: run { Ui.aviso(this, "Espera a que cargue"); return }
        Thread {
            val ok = try {
                val nombre = "AsunaChat_${System.currentTimeMillis()}.jpg"
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val v = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, nombre); put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AsunaChat") }
                    val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                    contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
                } else {
                    val dir = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "AsunaChat").apply { mkdirs() }
                    f.copyTo(java.io.File(dir, nombre), true)
                }
                true
            } catch (_: Exception) { false }
            runOnUiThread { Ui.aviso(this, if (ok) "💾 Guardada en Galería › AsunaChat" else "No se pudo guardar") }
        }.start()
    }
}

/** 🎬 Video a pantalla completa, con controles (como WhatsApp). */
class VideoActivity : Activity() {
    private var unaVez: java.io.File? = null
    override fun onDestroy() { unaVez?.delete(); super.onDestroy() }
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val cargando = Ui.texto(this, "Cargando video…", 15f, Color.WHITE)
        raiz.addView(cargando, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(raiz)
        val url = intent.getStringExtra("url") ?: return finish()
        enFondo({
            val f = Multimedia.archivo(this, "adjuntos", url)
            if (intent.getBooleanExtra("unaVez", false)) unaVez = f   // 1️⃣ se borra del celular al cerrar
            if (!f.exists()) f.writeBytes(Api.bytes("/archivos/$url"))
            f
        }) { f ->
            raiz.removeView(cargando)
            val v = android.widget.VideoView(this)
            raiz.addView(v, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
            v.setMediaController(android.widget.MediaController(this).apply { setAnchorView(v) })
            v.setVideoPath(f.absolutePath); v.setOnPreparedListener { v.start() }
            v.setOnErrorListener { _, _, _ -> Ui.aviso(this, "No pude reproducir este video"); true }
            if (!intent.getBooleanExtra("unaVez", false)) {
                val id = intent.getIntExtra("mensaje", 0)
                if (id != 0) {
                    val acciones = Ui.fila(this).apply {
                        gravity = Gravity.CENTER
                        background = Ui.fondo(0xAA222222.toInt(), Ui.dp(context, 22).toFloat())
                        for ((nombre, accion) in listOf("↩ Responder" to "responder", "➦ Reenviar" to "reenviar", "♡ Reaccionar" to "reaccionar")) {
                            addView(Ui.texto(context, nombre, 13f, Color.WHITE, true).apply {
                                gravity = Gravity.CENTER
                                setPadding(Ui.dp(context, 10), Ui.dp(context, 14), Ui.dp(context, 10), Ui.dp(context, 14))
                                setOnClickListener {
                                    setResult(RESULT_OK, Intent().putExtra("accion", accion).putExtra("mensaje", id))
                                    finish()
                                }
                            })
                        }
                    }
                    raiz.addView(acciones, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                        bottomMargin = Ui.dp(this@VideoActivity, 24)
                    })
                }
                raiz.addView(Ui.texto(this, "↓  Guardar en galería", 15f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(Ui.dp(context, 18), Ui.dp(context, 12), Ui.dp(context, 18), Ui.dp(context, 12))
                    background = Ui.fondo(0x55333333, Ui.dp(context, 24).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x44FFFFFF) }
                    setOnClickListener {
                        if (android.os.Build.VERSION.SDK_INT < 29) {
                            Ui.aviso(this@VideoActivity, "Esta función requiere Android 10 o superior")
                        } else {
                            isEnabled = false
                            Thread {
                                val ok = try {
                                    val values = android.content.ContentValues().apply {
                                        put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, "AsunaChat_${System.currentTimeMillis()}.mp4")
                                        put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                                        put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/AsunaChat")
                                        put(android.provider.MediaStore.Video.Media.IS_PENDING, 1)
                                    }
                                    val dest = contentResolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("No se pudo crear el archivo")
                                    try {
                                        contentResolver.openOutputStream(dest)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                                        contentResolver.update(dest, android.content.ContentValues().apply { put(android.provider.MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                                    } catch (e: Exception) { contentResolver.delete(dest, null, null); throw e }
                                    true
                                } catch (_: Exception) { false }
                                runOnUiThread { isEnabled = true; Ui.aviso(this@VideoActivity, if (ok) "Video guardado en galería" else "No se pudo guardar") }
                            }.start()
                        }
                    }
                }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                    topMargin = Ui.dp(this@VideoActivity, 42); rightMargin = Ui.dp(this@VideoActivity, 12)
                })
            }

        }
    }
}

/** 🫧 El mismo chat, pero dentro de la burbuja flotante (Android lo abre en una ventanita encima de otras apps). */
class BurbujaActivity : ChatActivity()

/**
 * ↩️ Fila de mensaje que se puede deslizar hacia un lado para responder (como WhatsApp).
 * Sigue el dedo con resistencia, sale la flechita, vibra al llegar y vuelve a su sitio con rebote.
 */
class FilaDeslizable(c: android.content.Context, private val alResponder: () -> Unit) : LinearLayout(c) {
    private val umbral = Ui.dp(c, 64).toFloat()
    private val tope = Ui.dp(c, 96).toFloat()
    private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
    private var x0 = 0f; private var y0 = 0f
    private var arrastrando = false
    private var desplazado = 0f
    private var avisado = false
    private val flecha = androidx.core.content.ContextCompat.getDrawable(c, R.drawable.ic_responder)?.mutate()?.apply { setTint(Color.WHITE) }
    private val circulo = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }

    init { setWillNotDraw(false) }

    override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; arrastrando = false }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = e.x - x0; val dy = e.y - y0
                if (!arrastrando && Math.abs(dx) > slop * 1.5f && Math.abs(dx) > Math.abs(dy) * 1.8f) {
                    arrastrando = true; avisado = false; parent?.requestDisallowInterceptTouchEvent(true); x0 = e.x
                }
            }
        }
        return arrastrando
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> return true
            android.view.MotionEvent.ACTION_MOVE -> if (arrastrando) {
                val dx = e.x - x0
                // Resistencia: cuanto más lejos, más cuesta (se siente suave, como goma)
                desplazado = Math.signum(dx) * tope * (1f - Math.exp(-Math.abs(dx) / tope.toDouble()).toFloat())
                for (i in 0 until childCount) getChildAt(i).translationX = desplazado
                if (!avisado && Math.abs(desplazado) >= umbral * 0.85f) { avisado = true; performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
                if (avisado && Math.abs(desplazado) < umbral * 0.6f) avisado = false
                invalidate()
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (arrastrando && e.actionMasked == android.view.MotionEvent.ACTION_UP && avisado) alResponder()
                arrastrando = false; parent?.requestDisallowInterceptTouchEvent(false)
                for (i in 0 until childCount) getChildAt(i).animate().translationX(0f).setDuration(260)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).setUpdateListener { invalidate() }.start()
                desplazado = 0f; invalidate()
            }
        }
        return true
    }

    override fun dispatchDraw(cv: android.graphics.Canvas) {
        super.dispatchDraw(cv)
        val d = if (childCount > 0) getChildAt(0).translationX else 0f
        if (Math.abs(d) < 4f || flecha == null) return
        val prog = (Math.abs(d) / umbral).coerceIn(0f, 1f)
        val r = Ui.dp(context, 16) * (0.6f + 0.4f * prog)
        val cx = if (d > 0) Ui.dp(context, 26).toFloat() else width - Ui.dp(context, 26).toFloat()
        val cy = height / 2f
        circulo.alpha = (prog * 90).toInt()
        cv.drawCircle(cx, cy, r, circulo)
        val t = (Ui.dp(context, 18) * (0.6f + 0.4f * prog)).toInt()
        flecha.alpha = (prog * 255).toInt()
        flecha.setBounds((cx - t / 2).toInt(), (cy - t / 2).toInt(), (cx + t / 2).toInt(), (cy + t / 2).toInt())
        cv.save(); if (d < 0) cv.scale(-1f, 1f, cx, cy); flecha.draw(cv); cv.restore()
    }
}

private class BotonMenuNeon(ctx: android.content.Context) : android.widget.TextView(ctx) {
    private val dp = resources.displayMetrics.density
    private val tinta = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val marco = android.graphics.RectF()

    init {
        text = "Abrir menú"
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 16f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        minimumHeight = (58 * dp).toInt()
        minimumWidth = (196 * dp).toInt()
        val horizontal = (20 * dp).toInt()
        val vertical = (12 * dp).toInt()
        setPadding(horizontal, vertical, horizontal, vertical)
        isFocusable = true
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    override fun onDraw(canvas: android.graphics.Canvas) {
        val margen = 7 * dp
        val radio = 8 * dp
        marco.set(margen, margen, width - margen, height - margen)
        tinta.style = android.graphics.Paint.Style.FILL
        tinta.color = if (isPressed) 0xFF650016.toInt() else 0xFF200006.toInt()
        canvas.drawRoundRect(marco, radio, radio, tinta)
        tinta.style = android.graphics.Paint.Style.STROKE
        for (i in 6 downTo 1) {
            tinta.strokeWidth = (2 * i + 1) * dp
            tinta.color = Color.argb(38 / i, 255, 0, 30)
            canvas.drawRoundRect(marco, radio, radio, tinta)
        }
        tinta.strokeWidth = if (isFocused) 2.5f * dp else 1.7f * dp
        tinta.color = if (isFocused || isPressed) 0xFFFF7580.toInt() else 0xFFFF0025.toInt()
        canvas.drawRoundRect(marco, radio, radio, tinta)
        super.onDraw(canvas)
    }
}

/** Los WebP animados necesitan un Drawable, un Bitmap pierde los fotogramas. */
private class StickerAsunaView(ctx: android.content.Context, private val foto: String) : ImageView(ctx) {
    private companion object {
        val lectores = java.util.concurrent.Executors.newFixedThreadPool(2)
    }
    // 🎞️ Un grupo con muchos stickers animados cerraba la app (todos se decodificaban y se movían a la vez).
    //    Ahora cada sticker se decodifica la primera vez que se ve y solo se mueve mientras está en pantalla.
    private var pedido = false
    private val marco = android.graphics.Rect()
    private val alDesplazar = android.view.ViewTreeObserver.OnScrollChangedListener { revisar() }
    private var observador: android.view.ViewTreeObserver? = null

    init {
        scaleType = ScaleType.FIT_CENTER
        contentDescription = "Sticker"
        setImageDrawable(null)
    }

    private fun enPantalla() = isAttachedToWindow && isShown && getGlobalVisibleRect(marco)

    /** Al aparecer: se carga (una vez) y se anima; al salir de la pantalla: se detiene. */
    private fun revisar() {
        val ver = enPantalla()
        if (ver && !pedido) { pedido = true; cargar() }
        val animacion = drawable as? android.graphics.drawable.Animatable ?: return
        if (ver && !animacion.isRunning) animacion.start() else if (!ver && animacion.isRunning) animacion.stop()
    }

    private fun cargar() {
        if (android.os.Build.VERSION.SDK_INT >= 28 && foto.endsWith(".webp", true)) cargarWebp()
        else Imagenes.cargar(foto, 512) { imagen ->
            if (imagen != null) setImageBitmap(imagen) else setImageResource(android.R.drawable.ic_dialog_alert)
        }
    }

    @android.annotation.TargetApi(28)
    private fun cargarWebp() {
        lectores.execute {
            val archivo = Imagenes.destino(foto)
            fun decodificar(datos: ByteArray) = android.graphics.ImageDecoder.decodeDrawable(
                android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(datos))
            ) { decoder, info, _ ->
                val lado = maxOf(info.size.width, info.size.height)
                if (lado > 512) decoder.setTargetSampleSize((lado + 511) / 512)
            }
            // 🛡️ Throwable: también la falta de memoria (antes cerraba la app entera)
            val imagen = try {
                archivo?.takeIf { it.isFile }?.let { decodificar(it.readBytes()) }
            } catch (_: Throwable) { null } ?: try {
                val datos = Api.bytes("/fotos/$foto")
                try { archivo?.writeBytes(datos) } catch (_: Exception) { }
                decodificar(datos)
            } catch (_: Throwable) { null }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (imagen != null) {
                    setImageDrawable(imagen)
                    if (imagen is android.graphics.drawable.AnimatedImageDrawable) {
                        imagen.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                        if (enPantalla()) imagen.start()
                    }
                } else {
                    Imagenes.cargar(foto, 512) { bmp ->
                        if (bmp != null) setImageBitmap(bmp)
                        else setImageResource(android.R.drawable.ic_dialog_alert)
                    }
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observador = viewTreeObserver.also { it.addOnScrollChangedListener(alDesplazar) }
        post { revisar() }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) post { revisar() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        post { revisar() }
    }

    override fun onDetachedFromWindow() {
        observador?.takeIf { it.isAlive }?.removeOnScrollChangedListener(alDesplazar); observador = null
        (drawable as? android.graphics.drawable.Animatable)?.stop()
        super.onDetachedFromWindow()
    }
}
