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
        abajo.addView(Ui.texto(this, "+", 28f, Ui.TEXTO).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat())
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 44), Ui.dp(context, 44)).apply { rightMargin = Ui.dp(context, 6) }
            setOnClickListener { menuAdjuntar() }
        })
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
        setContentView(col)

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

    private fun menuAdjuntar() {
        val opciones = arrayOf("🖼️  Imagen", "🎬  Video", "🎵  Audio", "📄  Documento")
        AlertDialog.Builder(this).setItems(opciones) { _, i ->
            val tipo = arrayOf("image/*", "video/*", "audio/*", "*/*")[i]
            val elegir = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(tipo)
            startActivityForResult(elegir, 10 + i)
        }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (res != RESULT_OK || req !in 10..13) return
        val texto = campo.text.toString().trim().also { campo.setText("") }
        if (req == 10) {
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
