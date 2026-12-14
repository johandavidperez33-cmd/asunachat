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
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** Una conversación: burbujas, ✓✓, responder, borrar, fotos, "escribiendo…". */
class ChatActivity : Activity() {
    private var chatId = 0
    private var chat = JSONObject()
    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var campo: android.widget.EditText
    private lateinit var barraResp: LinearLayout
    private lateinit var textoResp: TextView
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
    private var ultimoEscribiendo = 0L
    private var subtituloBase = ""
    private val oyente: (JSONObject) -> Unit = { e -> alEvento(e) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        chatId = intent.getIntExtra("chat", 0)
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
        barra.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        barra.setOnClickListener { startActivity(Intent(this, InfoChatActivity::class.java).putExtra("chat", chatId)) }
        col.addView(barra)

        // Mensajes
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)) }
        scroll = ScrollView(this).apply {
            addView(lista); isFillViewport = true
            // Fondo propio de AsunaChat: constelación tenue en negro (repetida)
            background = android.graphics.drawable.BitmapDrawable(resources, android.graphics.BitmapFactory.decodeResource(resources, R.drawable.fondo_chat)).apply {
                setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
            }
        }
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Barra de "respondiendo a…"
        barraResp = Ui.fila(this).apply {
            background = Ui.fondo(Ui.PANEL2, 0f); setPadding(Ui.dp(context, 14), Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8)); visibility = View.GONE
        }
        textoResp = Ui.texto(this, "", 13f, Ui.ROSA).apply { maxLines = 2 }
        barraResp.addView(textoResp, LinearLayout.LayoutParams(0, -2, 1f))
        barraResp.addView(Ui.texto(this, "✕", 18f, Ui.GRIS).apply { setPadding(Ui.dp(context, 10), 0, 0, 0); setOnClickListener { responder(null) } })
        col.addView(barraResp)

        // Escribir
        val abajo = Ui.fila(this).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 8)) }
        botonMas = FrameLayout(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat())
            iconoMas = Ui.icono(context, R.drawable.ic_mas, Ui.TEXTO)
            addView(iconoMas, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            // Tocar abre el abanico; mantener y deslizar elige sin soltar
            setOnTouchListener { _, e -> tocarAbanico(e, desdeBoton = true); true }
        }
        abajo.addView(botonMas, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)).apply { rightMargin = Ui.dp(this@ChatActivity, 6) })
        campo = Ui.campo(this, "Mensaje").apply { maxLines = 5; background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat()) }
        campo.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val t2 = System.currentTimeMillis()
                if (!s.isNullOrBlank() && t2 - ultimoEscribiendo > 3000) { ultimoEscribiendo = t2; Thread { try { Api.post("/api/chats/$chatId/escribiendo") } catch (_: Exception) {} }.start() }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        abajo.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        abajo.addView(Ui.texto(this, "➤", 20f, Ui.NEGRO).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.ROSA, Ui.dp(context, 24).toFloat())
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48)).apply { leftMargin = Ui.dp(context, 6) }
            setOnClickListener { enviar(campo.text.toString().trim(), null) }
        })
        col.addView(abajo)
        raiz = FrameLayout(this)
        raiz.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)

        Eventos.escuchar(oyente)
        cargarInfo()
        cargarMensajes()
    }

    override fun onResume() { super.onResume(); Eventos.chatAbierto = chatId; Eventos.iniciar(this); marcarLeido() }
    override fun onPause() { super.onPause(); if (Eventos.chatAbierto == chatId) Eventos.chatAbierto = 0 }
    override fun onDestroy() { super.onDestroy(); Eventos.dejar(oyente); reproductor?.release() }

    private fun cargarInfo(): Unit = enFondo({ Api.get("/api/chats/$chatId") }) { r ->
        chat = r.getJSONObject("chat")
        titulo.text = chat.optString("nombre")
        subtituloBase = if (chat.optString("tipo") == "grupo") {
            val ms = r.getJSONArray("miembros")
            (0 until ms.length()).joinToString(", ") { ms.getJSONObject(it).optString("nombre") }
        } else presencia(chat.optJSONObject("otro"))
        subtitulo.text = subtituloBase
        pintarChecks()
    }

    private fun presencia(o: JSONObject?): String = when {
        o == null -> ""
        o.optBoolean("enLinea") -> "en línea"
        o.optLong("ultimaVez") > 0 -> "últ. vez " + Ui.haceCuanto(o.optLong("ultimaVez"))
        else -> "@" + o.optString("usuario")
    }

    private fun cargarMensajes(antes: Int = 0): Unit = enFondo({ Api.get("/api/chats/$chatId/mensajes" + if (antes > 0) "?antes=$antes" else "").getJSONArray("mensajes") }) { ms ->
        val alto = lista.height
        val nuevos = (0 until ms.length()).map { ms.getJSONObject(it) }
        if (antes == 0) { lista.removeAllViews(); vistas.clear(); mensajes.clear() }
        lista.findViewWithTag<View>("mas")?.let { lista.removeView(it) }
        nuevos.reversed().forEach { agregar(it, alInicio = true) }
        if (nuevos.isNotEmpty()) primero = nuevos.first().optInt("id")
        if (nuevos.size >= 50) lista.addView(Ui.texto(this, "Cargar mensajes anteriores", 13f, Ui.ROSA).apply {
            tag = "mas"; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 12)); setOnClickListener { cargarMensajes(primero) }
        }, 0)
        if (antes == 0) bajar() else scroll.post { scroll.scrollTo(0, lista.height - alto) }
        pintarChecks()
    }

    private fun bajar() = scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

    private fun agregar(m: JSONObject, alInicio: Boolean = false) {
        val id = m.optInt("id")
        if (vistas.containsKey(id)) return
        mensajes[id] = m
        val v = burbuja(m)
        vistas[id] = v
        if (alInicio) lista.addView(v, 0) else lista.addView(v)
    }

    private fun burbuja(m: JSONObject): View {
        if (m.optBoolean("sistema")) return Ui.texto(this, m.optString("texto"), 12f, Ui.GRIS).apply {
            gravity = Gravity.CENTER; setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val de = m.optJSONObject("de")
        val mio = de?.optInt("id") == Api.miId
        val envoltura = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = if (mio) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 3) }
        }
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Burbujas: la mía blanca, la del otro gris oscuro; esquina "pegada" del lado de quien habla
            val r = Ui.dp(context, 18).toFloat(); val chico = Ui.dp(context, 4).toFloat()
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (mio) Ui.ROSA_OSCURO else Ui.PANEL2)
                cornerRadii = if (mio) floatArrayOf(r, r, r, r, chico, chico, r, r) else floatArrayOf(r, r, r, r, r, r, chico, chico)
            }
            setPadding(Ui.dp(context, 10), Ui.dp(context, 6), Ui.dp(context, 10), Ui.dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { if (mio) leftMargin = Ui.dp(context, 50) else rightMargin = Ui.dp(context, 50) }
        }
        val tinta = if (mio) Ui.NEGRO else Ui.TEXTO
        if (!mio && chat.optString("tipo") == "grupo" && de != null) caja.addView(Ui.texto(this, de.optString("nombre"), 13f, Ui.colorNombre(de.optString("nombre")), true))
        m.optJSONObject("responde")?.let { r ->
            caja.addView(Ui.texto(this, r.optString("nombre") + "\n" + r.optString("texto"), 13f, tinta).apply {
                maxLines = 3; background = Ui.fondo(if (mio) 0x14000000 else 0x22FFFFFF, Ui.dp(context, 8).toFloat())
                setPadding(Ui.dp(context, 8), Ui.dp(context, 4), Ui.dp(context, 8), Ui.dp(context, 4))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(context, 4) }
            })
        }
        if (m.optBoolean("borrado")) caja.addView(Ui.texto(this, "🚫 Mensaje eliminado", 15f, if (mio) 0xFF6E6E6E.toInt() else Ui.GRIS))
        else {
            val foto = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() }
            if (foto != null) caja.addView(ImageView(this).apply {
                adjustViewBounds = true; maxHeight = Ui.dp(context, 320); scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 240), -2)
                minimumHeight = Ui.dp(context, 140)
                Imagenes.poner(this, foto, 720)
                setOnClickListener { startActivity(Intent(this@ChatActivity, FotoActivity::class.java).putExtra("foto", foto)) }
            })
            m.optJSONObject("archivo")?.let { caja.addView(vistaArchivo(it, tinta)) }
            if (m.optString("texto").isNotEmpty()) caja.addView(Ui.texto(this, m.optString("texto"), 16f, tinta))
        }
        val pie = Ui.texto(this, Ui.horaCorta(m.optLong("creado")), 11f, if (mio) 0xFF6E6E6E.toInt() else 0xFF9A9A9A.toInt()).apply { gravity = Gravity.END; tag = "pie" }
        caja.addView(pie, LinearLayout.LayoutParams(-1, -2))
        envoltura.addView(caja)
        caja.setOnLongClickListener { opciones(m); true }
        return envoltura
    }

    /** ✓ enviado, ✓✓ azul = leído por todos. */
    private fun pintarChecks() {
        val hasta = chat.optInt("leidoPorTodos")
        for ((id, m) in mensajes) {
            if (m.optJSONObject("de")?.optInt("id") != Api.miId || m.optBoolean("borrado")) continue
            val pie = vistas[id]?.findViewWithTag<TextView>("pie") ?: continue
            val leido = id <= hasta
            pie.text = Ui.horaCorta(m.optLong("creado")) + if (leido) "  ✓✓" else "  ✓"
            pie.setTextColor(if (leido) Ui.AZUL else 0xFF6E6E6E.toInt())
        }
    }

    private fun opciones(m: JSONObject) {
        val mio = m.optJSONObject("de")?.optInt("id") == Api.miId
        val puedeBorrar = !m.optBoolean("borrado") && (mio || chat.optString("rol") == "admin")
        val items = mutableListOf("↩️ Responder", "📋 Copiar")
        if (puedeBorrar) items.add("🗑️ Borrar para todos")
        AlertDialog.Builder(this).setItems(items.toTypedArray()) { _, i ->
            when (items[i]) {
                "↩️ Responder" -> responder(m)
                "📋 Copiar" -> { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mensaje", m.optString("texto"))); Ui.aviso(this, "Copiado") }
                else -> enFondo({ Api.post("/api/mensajes/${m.optInt("id")}/borrar") })
            }
        }.show()
    }

    private fun responder(m: JSONObject?) {
        respondeA = m?.optInt("id") ?: 0
        barraResp.visibility = if (m == null) View.GONE else View.VISIBLE
        if (m != null) { textoResp.text = "↩️ " + (m.optJSONObject("de")?.optString("nombre") ?: "") + ": " + MainActivity.resumen(m); campo.requestFocus() }
    }

    private fun enviar(texto: String, foto: String?, archivo: Adjunto? = null) {
        if (texto.isEmpty() && foto == null && archivo == null) return
        if (foto == null && archivo == null) campo.setText("")
        val resp = respondeA
        responder(null)
        enFondo({ Api.post("/api/chats/$chatId/mensajes", "texto" to texto, "foto" to foto, "responde_a" to (if (resp > 0) resp else null),
            "archivo" to archivo?.base64, "nombre" to archivo?.nombre, "mime" to archivo?.mime, "tipo" to archivo?.tipo) }) { r ->
            agregar(r.getJSONObject("mensaje")); pintarChecks(); bajar()
        }
    }

    // ---------- 📎 Adjuntar: imagen, video, audio o documento ----------
    class Adjunto(val base64: String, val nombre: String, val mime: String, val tipo: String)

    // ---------- 🪭 Abanico de adjuntar (sale en arco desde el +) ----------
    private val tiposAdjunto = listOf(
        Triple(R.drawable.ic_img, "Imagen", 10), Triple(R.drawable.ic_cam, "Cámara", 14), Triple(R.drawable.ic_video, "Video", 11),
        Triple(R.drawable.ic_audio, "Audio", 12), Triple(R.drawable.ic_doc, "Documento", 13))

    private fun abrirAbanico() {
        if (abanico != null) return
        val capa = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); alpha = 0f }
        val pos = IntArray(2); botonMas.getLocationInWindow(pos)
        val raizPos = IntArray(2); raiz.getLocationInWindow(raizPos)
        val cx = pos[0] - raizPos[0] + botonMas.width / 2f
        val cy = pos[1] - raizPos[1] + botonMas.height / 2f
        val radio = Ui.dp(this, 195).toFloat(); val tam = Ui.dp(this, 52)
        val ops = mutableListOf<Pair<View, Int>>()
        tiposAdjunto.forEachIndexed { i, (res, nombre, codigo) ->
            // De arriba (−90°) hasta la derecha (0°), bien separados
            val ang = Math.toRadians(-90.0 + i * (90.0 / (tiposAdjunto.size - 1)))
            val x = cx + radio * Math.cos(ang).toFloat(); val y = cy + radio * Math.sin(ang).toFloat()
            val item = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val circ = FrameLayout(this).apply { background = Ui.fondo(0xFFF2F2F2.toInt(), tam / 2f); elevation = 10f }
            circ.addView(Ui.icono(this, res, Ui.NEGRO), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            item.addView(circ, LinearLayout.LayoutParams(tam, tam))
            item.addView(Ui.texto(this, nombre, 11f, Ui.TEXTO).apply { setShadowLayer(6f, 0f, 0f, Ui.NEGRO); setPadding(0, Ui.dp(context, 3), 0, 0) })
            val ancho = Ui.dp(this, 80)
            capa.addView(item, FrameLayout.LayoutParams(ancho, -2).apply { leftMargin = (x - ancho / 2f).toInt(); topMargin = (y - tam / 2f).toInt() })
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
        if (codigo == 14) {
            val f = java.io.File(java.io.File(cacheDir, "adjuntos").apply { mkdirs() }, "camara_${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", f)
            fotoCamara = uri
            val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try { startActivityForResult(i, 14) } catch (_: Exception) { Ui.aviso(this, "No encontré la cámara") }
            return
        }
        val tipo = mapOf(10 to "image/*", 11 to "video/*", 12 to "audio/*", 13 to "*/*")[codigo]!!
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(tipo), codigo)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (abanico != null) cerrarAbanico() else super.onBackPressed() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK) return
        val uri = (if (req == 14) fotoCamara else data?.data) ?: return
        if (req !in 10..14) return
        val texto = campo.text.toString().trim().also { campo.setText("") }
        if (req == 10 || req == 14) {
            Ui.aviso(this, "Enviando imagen…")
            enFondo({ Ui.fotoEnBase64(this, uri) ?: throw Api.Error(0, "No pude leer esa imagen") }) { enviar(texto, it) }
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
            if (tam > 20L * 1024 * 1024) throw Api.Error(0, "El archivo pesa más de 20 MB")
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Api.Error(0, "No pude leer el archivo")
            if (bytes.size > 20 * 1024 * 1024) throw Api.Error(0, "El archivo pesa más de 20 MB")
            Adjunto(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP), nombre, contentResolver.getType(uri) ?: "",
                when (req) { 11 -> "video"; 12 -> "audio"; else -> "documento" })
        }) { enviar(texto, null, it) }
    }

    private fun tamano(b: Long) = when { b >= 1048576 -> String.format("%.1f MB", b / 1048576.0); b >= 1024 -> "${b / 1024} KB"; else -> "$b B" }

    /** Tarjeta de un archivo dentro de la burbuja: toca para abrir (o reproducir si es audio). */
    private fun vistaArchivo(a: JSONObject, tinta: Int): View {
        val tipo = a.optString("tipo")
        val icono = when (tipo) { "video" -> "🎬"; "audio" -> "▶️"; else -> "📄" }
        val f = Ui.fila(this).apply {
            background = Ui.fondo(if (tinta == Ui.NEGRO) 0x14000000 else 0x18FFFFFF, Ui.dp(context, 12).toFloat())
            setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 14), Ui.dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 240), -2).apply { bottomMargin = Ui.dp(context, 4) }
        }
        val ic = Ui.texto(this, icono, 24f, tinta)
        f.addView(ic)
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0) }
        txt.addView(Ui.texto(this, a.optString("nombre"), 14f, tinta, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        txt.addView(Ui.texto(this, (when (tipo) { "video" -> "Video"; "audio" -> "Audio"; else -> "Documento" }) + " · " + tamano(a.optLong("tam")), 12f, if (tinta == Ui.NEGRO) 0xFF6E6E6E.toInt() else Ui.GRIS))
        f.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        f.setOnClickListener { if (tipo == "audio") reproducir(a, ic) else abrirArchivo(a) }
        return f
    }

    /** Baja el archivo (una vez) a la memoria del celular. */
    private fun bajar(a: JSONObject): java.io.File {
        val dir = java.io.File(cacheDir, "adjuntos").apply { mkdirs() }
        val f = java.io.File(dir, a.optString("url"))
        if (!f.exists()) f.writeBytes(Api.bytes("/archivos/" + a.optString("url")))
        return f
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
    private fun reproducir(a: JSONObject, icono: TextView) {
        val mismo = iconoSonando == icono
        reproductor?.release(); reproductor = null; iconoSonando?.text = "▶️"; iconoSonando = null
        if (mismo) return
        enFondo({ bajar(a) }) { f ->
            try {
                reproductor = android.media.MediaPlayer().apply {
                    setDataSource(f.absolutePath); prepare(); start()
                    setOnCompletionListener { icono.text = "▶️"; release(); reproductor = null; iconoSonando = null }
                }
                icono.text = "⏸️"; iconoSonando = icono
            } catch (e: Exception) { Ui.aviso(this, "No pude reproducir este audio") }
        }
    }

    private fun marcarLeido() = Thread { try { Api.post("/api/chats/$chatId/leido") } catch (_: Exception) {} }.start()

    private fun alEvento(e: JSONObject) {
        when (e.optString("tipo")) {
            "mensaje" -> {
                val m = e.getJSONObject("mensaje")
                if (m.optInt("chat") != chatId) return
                val abajo = !scroll.canScrollVertically(1)
                agregar(m); pintarChecks()
                if (abajo || m.optJSONObject("de")?.optInt("id") == Api.miId) bajar()
                subtitulo.text = subtituloBase
                if (m.optJSONObject("de")?.optInt("id") != Api.miId) marcarLeido()
            }
            "leido" -> if (e.optInt("chat") == chatId && e.optInt("usuario") != Api.miId) cargarInfo()
            "borrado" -> if (e.optInt("chat") == chatId) {
                val id = e.optInt("id")
                mensajes[id]?.let { m ->
                    m.put("borrado", true).put("texto", "").put("foto", JSONObject.NULL)
                    val viejo = vistas[id] ?: return@let
                    val pos = lista.indexOfChild(viejo)
                    lista.removeView(viejo); val nuevo = burbuja(m); vistas[id] = nuevo; lista.addView(nuevo, pos)
                }
            }
            "escribiendo" -> if (e.optInt("chat") == chatId) {
                subtitulo.text = if (chat.optString("tipo") == "grupo") "${e.optString("nombre")} está escribiendo…" else "escribiendo…"
                subtitulo.setTextColor(Ui.ROSA)
                subtitulo.postDelayed({ subtitulo.text = subtituloBase; subtitulo.setTextColor(Ui.GRIS) }, 4000)
            }
            "presencia" -> if (chat.optJSONObject("otro")?.optInt("id") == e.optInt("usuario")) cargarInfo()
            "fuera" -> if (e.optInt("chat") == chatId) { Ui.aviso(this, "Ya no estás en este grupo"); finish() }
        }
    }
}

/** Foto en pantalla completa. */
class FotoActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.BLACK); setOnClickListener { finish() } }
        Imagenes.poner(iv, intent.getStringExtra("foto") ?: "", 1600)
        setContentView(FrameLayout(this).apply { addView(iv, FrameLayout.LayoutParams(-1, -1)) })
    }
}
