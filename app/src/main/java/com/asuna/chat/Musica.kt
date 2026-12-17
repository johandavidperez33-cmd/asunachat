package com.asuna.chat

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 🎵 Música para estados y notas (como WhatsApp/Instagram).
 * - Buscar: catálogo de Apple Music (iTunes), gratis y legal; trae un fragmento de ~30 segundos de cada canción.
 * - Letra: lrclib.net (letras sincronizadas con el tiempo). Se muestra desde la frase que eligió quien publicó.
 * Una canción se guarda así: {titulo, artista, portada, audio, duracion, inicio}  (inicio = segundo de la letra elegida)
 */
object Musica {
    private val principal = Handler(Looper.getMainLooper())

    private fun leer(url: String): String? = try {
        (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 8000; readTimeout = 10000; setRequestProperty("User-Agent", "AsunaChat")
            if (responseCode != 200) null else inputStream.bufferedReader().use { it.readText() }
        }
    } catch (_: Exception) { null }

    private fun enc(t: String) = URLEncoder.encode(t, "UTF-8")

    /** 🔎 Busca canciones (en otro hilo). null = sin internet / falló. */
    fun buscar(t: String): JSONArray? {
        val txt = leer("https://itunes.apple.com/search?media=music&entity=song&limit=30&term=${enc(t)}") ?: return null
        val res = JSONObject(txt).optJSONArray("results") ?: return JSONArray()
        val lista = JSONArray()
        for (i in 0 until res.length()) {
            val r = res.getJSONObject(i)
            val audio = r.optString("previewUrl").takeIf { it.startsWith("https://") } ?: continue
            lista.put(JSONObject().put("titulo", r.optString("trackName")).put("artista", r.optString("artistName"))
                .put("portada", r.optString("artworkUrl100").replace("100x100", "300x300")).put("audio", audio)
                .put("duracion", r.optLong("trackTimeMillis") / 1000).put("inicio", 0))
        }
        return lista
    }

    // ---------- 📝 Letras ----------
    private val letras = HashMap<String, List<Pair<Long, String>>>()

    /** Letra sincronizada: lista de (milisegundo, frase). Vacía si no se encontró. (En otro hilo.) */
    fun letra(m: JSONObject): List<Pair<Long, String>> {
        val titulo = m.optString("titulo"); val artista = m.optString("artista")
        val clave = "$artista|$titulo"
        synchronized(letras) { letras[clave]?.let { return it } }
        var sinc: String? = null
        leer("https://lrclib.net/api/get?track_name=${enc(titulo)}&artist_name=${enc(artista)}" +
            (m.optLong("duracion").takeIf { it > 0 }?.let { "&duration=$it" } ?: ""))?.let { sinc = JSONObject(it).optString("syncedLyrics").takeIf { s -> s.isNotBlank() && s != "null" } }
        if (sinc == null) leer("https://lrclib.net/api/search?track_name=${enc(titulo)}&artist_name=${enc(artista)}")?.let { t ->
            val a = JSONArray(t)
            for (i in 0 until a.length()) { val s = a.getJSONObject(i).optString("syncedLyrics"); if (s.isNotBlank() && s != "null") { sinc = s; break } }
        }
        val lineas = mutableListOf<Pair<Long, String>>()
        val patron = Regex("""\[(\d+):(\d+(?:\.\d+)?)\](.*)""")
        sinc?.lineSequence()?.forEach { l ->
            patron.find(l.trim())?.let { r ->
                val ms = r.groupValues[1].toLong() * 60_000 + (r.groupValues[2].toDouble() * 1000).toLong()
                val frase = r.groupValues[3].trim()
                if (frase.isNotEmpty()) lineas.add(ms to frase)
            }
        }
        // Solo se guarda si de verdad respondió (si falló el internet se vuelve a intentar luego)
        if (sinc != null || lineas.isEmpty()) synchronized(letras) { letras[clave] = lineas }
        return lineas
    }

    // ---------- 🖼️ Portadas ----------
    private val portadas = object : android.util.LruCache<String, Bitmap>(6 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    fun portada(url: String?, v: ImageView) {
        if (url.isNullOrEmpty()) return
        portadas.get(url)?.let { v.setImageBitmap(it); return }
        v.tag = url
        Thread {
            val b = try { (URL(url).openConnection() as HttpURLConnection).run { connectTimeout = 8000; readTimeout = 10000; inputStream.use { BitmapFactory.decodeStream(it) } } } catch (_: Exception) { null }
            if (b != null) { portadas.put(url, b); principal.post { if (v.tag == url) v.setImageBitmap(b) } }
        }.start()
    }

    // ---------- ▶️ Reproductor (uno solo para toda la app) ----------
    private var jugador: MediaPlayer? = null
    private var generacion = 0L
    var sonando: String? = null; private set
    var carpeta: java.io.File? = null

    /** ⬇️ Archivo de la canción ya descargada en el celular (se baja completa una sola vez). */
    private fun archivo(audio: String) = carpeta?.let { java.io.File(it, "m" + audio.hashCode().toUInt().toString() + ".m4a") }
    fun descargada(audio: String) = archivo(audio)?.let { it.exists() && it.length() > 1000 } == true
    /** Baja la canción completa (en otro hilo). true = ya está en el celular. */
    fun descargar(audio: String): Boolean {
        val f = archivo(audio) ?: return false
        if (f.exists() && f.length() > 1000) return true
        return try {
            val tmp = java.io.File(f.path + ".tmp")
            (URL(audio).openConnection() as HttpURLConnection).run { connectTimeout = 8000; readTimeout = 15000
                if (responseCode != 200) return false
                inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } } }
            tmp.renameTo(f)
        } catch (_: Exception) { false }
    }

    /** ▶️ Suena la canción SOLO cuando ya está descargada completa (no se corta a medias). */
    fun sonar(c: Context, audio: String, alEmpezar: () -> Unit = {}, alFallar: () -> Unit = {}, desde: Int = 0) {
        parar()
        if (carpeta == null) carpeta = java.io.File(c.cacheDir, "musica").apply { mkdirs() }
        sonando = audio
        val solicitud = generacion
        Thread {
            val ok = descargar(audio)
            principal.post {
                if (sonando != audio || solicitud != generacion) return@post
                if (!ok) { sonando = null; alFallar(); return@post }
                jugador = MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    isLooping = true
                    setOnPreparedListener { if (sonando == audio && solicitud == generacion) { if (desde > 0) it.seekTo(desde); it.start(); alEmpezar() } }
                    // Con una parte elegida, al terminar vuelve a esa parte (no al inicio)
                    if (desde > 0) { isLooping = false; setOnCompletionListener { try { it.seekTo(desde); it.start() } catch (_: Exception) { } } }
                    setOnErrorListener { _, _, _ -> sonando = null; alFallar(); true }
                    try { setDataSource(archivo(audio)!!.path); prepareAsync() } catch (_: Exception) { sonando = null; alFallar() }
                }
            }
        }.start()
    }
    /** Baja de una vez la canción del siguiente estado, para que no haya que esperar. */
    fun precargar(c: Context, audio: String) { if (carpeta == null) carpeta = java.io.File(c.cacheDir, "musica").apply { mkdirs() }; Thread { descargar(audio) }.start() }
    fun posicion(): Int = try { jugador?.takeIf { it.isPlaying }?.currentPosition ?: -1 } catch (_: Exception) { -1 }
    fun pausar(si: Boolean) { try { if (si) jugador?.pause() else jugador?.start() } catch (_: Exception) { } }
    fun parar() { generacion++; sonando = null; try { jugador?.release() } catch (_: Exception) { }; jugador = null }

    // ---------- 🎛️ Elegir canción ----------
    /** Ventana para buscar, escuchar y elegir una canción (y la frase de la letra que se mostrará). */
    fun elegir(a: Activity, parte: Boolean = false, listo: (JSONObject) -> Unit) {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val campo = Ui.campo(a, "Busca una canción o artista")
        col.addView(campo)
        val estado = Ui.texto(a, "Escribe para buscar 🎶", 13f, Ui.GRIS).apply { setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 4)); gravity = Gravity.CENTER }
        col.addView(estado, LinearLayout.LayoutParams(-1, -2))
        val lista = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ScrollView(a).apply { addView(lista) }, LinearLayout.LayoutParams(-1, Ui.dp(a, 380)))
        var d: android.app.Dialog? = null
        var pedido = 0
        val buscarLuego = Runnable {
            val t = campo.text.toString().trim(); if (t.length < 2) return@Runnable
            val mio = ++pedido; estado.text = "Buscando…"
            Thread {
                val r = buscar(t)
                principal.post {
                    if (mio != pedido) return@post
                    lista.removeAllViews()
                    estado.text = when { r == null -> "📴 No se pudo buscar. Revisa tu internet"; r.length() == 0 -> "No encontré esa canción"; else -> "Toca ▶ para escuchar · toca la canción para elegirla" }
                    for (i in 0 until (r?.length() ?: 0)) lista.addView(filaCancion(a, r!!.getJSONObject(i)) { m -> d?.dismiss(); if (parte) elegirParte(a, m, listo) else elegirFrase(a, m, listo) })
                }
            }.start()
        }
        campo.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { principal.removeCallbacks(buscarLuego); principal.postDelayed(buscarLuego, 450) }
        })
        d = Ui.dialogo(a, "🎵 Música", col, null, "Cerrar", subtitulo = "Elige la canción para tu estado o nota")
        d.setOnDismissListener { principal.removeCallbacks(buscarLuego); parar() }
    }

    private fun filaCancion(a: Activity, m: JSONObject, elegida: (JSONObject) -> Unit): View = Ui.fila(a).apply {
        setPadding(0, Ui.dp(a, 7), 0, Ui.dp(a, 7))
        val img = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            background = Ui.fondo(0x22FFFFFF, Ui.dp(a, 8).toFloat()); outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        portada(m.optString("portada"), img)
        addView(img, LinearLayout.LayoutParams(Ui.dp(a, 46), Ui.dp(a, 46)))
        addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 8), 0)
            addView(Ui.texto(a, m.optString("titulo"), 15f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(Ui.texto(a, m.optString("artista"), 13f, Ui.GRIS).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val boton = Ui.icono(a, R.drawable.ic_play, Color.WHITE, 22)
        addView(FrameLayout(a).apply { background = Ui.fondo(0x30FFFFFF, Ui.dp(a, 19).toFloat())
            addView(boton, FrameLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20), Gravity.CENTER))
            setOnClickListener {
                if (sonando == m.optString("audio")) { parar(); boton.setImageResource(R.drawable.ic_play) }
                else { boton.setImageResource(R.drawable.ic_pausa); sonar(a, m.optString("audio"), alFallar = { boton.setImageResource(R.drawable.ic_play) }) }
            } }, LinearLayout.LayoutParams(Ui.dp(a, 38), Ui.dp(a, 38)))
        setOnClickListener { elegida(m) }
    }

    /** 🎚️ Elegir la parte de la canción (notas, como Instagram): portada, barra de la canción y un recuadro
     *  que se arrastra; al soltarlo suena esa parte. Se guarda en "desde" (ms) y la nota va sin letra. */
    private fun elegirParte(a: Activity, m: JSONObject, listo: (JSONObject) -> Unit) {
        val dp = { v: Int -> Ui.dp(a, v) }
        val total = 30_000              // el audio de iTunes dura 30 s
        val ventana = 12_000            // la parte que se escucha
        var desde = 0
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val img = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            background = Ui.fondo(0x22FFFFFF, dp(14).toFloat()); outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        portada(m.optString("portada"), img)
        col.addView(img, LinearLayout.LayoutParams(dp(120), dp(120)).apply { bottomMargin = dp(10) })
        col.addView(Ui.texto(a, m.optString("titulo"), 16f, Color.WHITE, true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2))
        col.addView(Ui.texto(a, m.optString("artista"), 13f, 0xFFAAAAAA.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        // Barra de la canción (rayitas) con el recuadro encima
        val onda = FrameLayout(a)
        val rayas = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (i in 0 until 46) rayas.addView(View(a).apply { background = Ui.fondo(0xFF555555.toInt(), dp(2).toFloat()) },
            LinearLayout.LayoutParams(0, dp(12 + (Math.abs(Math.sin(i * 1.7)) * 30).toInt()), 1f).apply { leftMargin = dp(1); rightMargin = dp(1) })
        onda.addView(rayas, FrameLayout.LayoutParams(-1, dp(46), Gravity.CENTER_VERTICAL))
        val recuadro = View(a).apply { background = Ui.fondo(0x14FFFFFF, dp(10).toFloat()).apply { setStroke(dp(2), Color.WHITE) } }
        onda.addView(recuadro, FrameLayout.LayoutParams(0, dp(54), Gravity.CENTER_VERTICAL or Gravity.START))
        col.addView(onda, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })
        fun tiempo(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
        val izq = Ui.texto(a, tiempo(0), 11f, 0xFF888888.toInt())
        val der = Ui.texto(a, tiempo(ventana), 11f, 0xFF888888.toInt())
        col.addView(LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL
            addView(izq); addView(Ui.texto(a, "arrastra el recuadro · suena esa parte", 11f, 0xFF888888.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f)); addView(der)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        fun sonarParte() { sonar(a, m.optString("audio"), desde = desde) }
        fun acomodar() {
            val w = onda.width; if (w <= 0) return
            val ancho = w * ventana / total
            recuadro.layoutParams = (recuadro.layoutParams as FrameLayout.LayoutParams).apply { width = ancho }
            recuadro.translationX = (w - ancho) * desde.toFloat() / (total - ventana)
            izq.text = tiempo(desde); der.text = tiempo(desde + ventana)
        }
        onda.post { acomodar() }
        var inicioX = 0f; var inicioDesde = 0
        onda.setOnTouchListener { v, e ->
            val w = v.width; val ancho = w * ventana / total
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN -> { inicioX = e.x; inicioDesde = desde; v.parent?.requestDisallowInterceptTouchEvent(true) }
                android.view.MotionEvent.ACTION_MOVE -> { if (w > ancho) { desde = (inicioDesde + ((e.x - inicioX) / (w - ancho) * (total - ventana)).toInt()).coerceIn(0, total - ventana); acomodar() } }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> sonarParte()
            }
            true
        }
        val d = Ui.dialogo(a, "🎚️ Elige la parte", col, "Listo", "Cancelar", alPrimario = {
            parar(); listo(m.put("inicio", 0).put("sinLetra", true).put("desde", desde)) })
        d.setOnDismissListener { parar() }
        sonarParte()
    }

    /** Después de elegir la canción: si tiene letra, se escoge desde qué frase sale (como WhatsApp). */
    private fun elegirFrase(a: Activity, m: JSONObject, listo: (JSONObject) -> Unit) {
        Ui.aviso(a, "Buscando la letra…")
        Thread {
            val l = letra(m)
            principal.post {
                if (a.isFinishing) return@post
                if (l.isEmpty()) { listo(m.put("inicio", 0)); return@post }
                val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                var d: android.app.Dialog? = null
                for ((ms, frase) in l) col.addView(Ui.texto(a, frase, 16f, Color.WHITE).apply {
                    setPadding(Ui.dp(a, 6), Ui.dp(a, 9), Ui.dp(a, 6), Ui.dp(a, 9))
                    setOnClickListener { d?.dismiss(); listo(m.put("inicio", (ms / 1000).toInt())) } })
                d = Ui.dialogo(a, "📝 ¿Desde qué parte?", ScrollView(a).apply { addView(col) }, "Sin letra", "Cancelar",
                    alPrimario = { listo(m.put("inicio", 0).put("sinLetra", true)) }, subtitulo = "Toca la frase que quieres que se vea", alto = 460)
            }
        }.start()
    }
}

/**
 * 🎧 Tarjeta de canción que suena y muestra la letra al ritmo (para estados y notas).
 * iniciar() / parar() — la letra avanza desde la frase elegida.
 */
/** [fija] = true: la letra NO corre con el audio, se queda la frase que eligió quien publicó (y la siguiente).
 *  Sirve cuando el audio es el pedacito de 30 s de iTunes, que no empieza donde va la letra y se desfasa. */
class TarjetaMusica(c: Context, private val m: JSONObject, conLetra: Boolean = true, private val fija: Boolean = false) : LinearLayout(c) {
    private val h = Handler(Looper.getMainLooper())
    private val actual: TextView
    private val siguiente: TextView
    private var lineas: List<Pair<Long, String>> = emptyList()
    private var activa = false

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        val tarjeta = Ui.fila(c).apply {
            background = Ui.fondo(0x66000000, Ui.dp(c, 18).toFloat()).apply { setStroke(Ui.dp(c, 1), 0x33FFFFFF) }
            setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8))
            val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = Ui.fondo(0x33FFFFFF, Ui.dp(c, 10).toFloat()); outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
            Musica.portada(m.optString("portada"), img)
            addView(img, LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44)))
            addView(LinearLayout(c).apply { orientation = VERTICAL; setPadding(Ui.dp(c, 10), 0, 0, 0)
                addView(Ui.texto(c, "🎵 " + m.optString("titulo"), 14f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(Ui.texto(c, m.optString("artista"), 12f, 0xCCFFFFFF.toInt()).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            })
        }
        addView(tarjeta, LayoutParams(-2, -2))
        actual = Ui.texto(c, "", 22f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setShadowLayer(10f, 0f, 2f, 0xAA000000.toInt()); setPadding(Ui.dp(c, 18), Ui.dp(c, 14), Ui.dp(c, 18), 0) }
        siguiente = Ui.texto(c, "", 16f, 0x99FFFFFF.toInt(), true).apply { gravity = Gravity.CENTER; setShadowLayer(8f, 0f, 2f, 0xAA000000.toInt()); setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), 0) }
        if (conLetra && !m.optBoolean("sinLetra")) { addView(actual, LayoutParams(-1, -2)); addView(siguiente, LayoutParams(-1, -2))
            Thread { val l = Musica.letra(m); h.post { lineas = l; if (fija) mostrarFija() } }.start() }
    }

    private fun mostrarFija() {
        if (lineas.isEmpty()) return
        val t = m.optInt("inicio") * 1000L
        val i = lineas.indexOfLast { it.first <= t }.coerceAtLeast(0)
        actual.text = lineas[i].second; siguiente.text = lineas.getOrNull(i + 1)?.second ?: ""
    }

    private val tic = object : Runnable {
        override fun run() {
            if (!activa || fija) return
            val pos = Musica.posicion()
            if (pos >= 0 && lineas.isNotEmpty()) {
                val t = m.optInt("inicio") * 1000L + pos
                val i = lineas.indexOfLast { it.first <= t }.coerceAtLeast(0)
                val txt = lineas[i].second
                if (actual.text.toString() != txt) {
                    actual.text = txt; actual.alpha = 0f; actual.translationY = Ui.dp(context, 10).toFloat()
                    actual.animate().alpha(1f).translationY(0f).setDuration(220).start()
                    siguiente.text = lineas.getOrNull(i + 1)?.second ?: ""
                }
            }
            h.postDelayed(this, 150)
        }
    }

    /** Empieza cuando la canción ya está descargada: [listo] avisa (true = suena, false = no se pudo). */
    fun iniciar(listo: (Boolean) -> Unit = {}) {
        activa = true; h.removeCallbacks(tic)
        Musica.sonar(context, m.optString("audio"), desde = m.optInt("desde"), alEmpezar = { if (activa) { h.post(tic); listo(true) } }, alFallar = { listo(false) })
    }
    fun pausar(si: Boolean) = Musica.pausar(si)
    fun parar() { activa = false; h.removeCallbacks(tic); if (Musica.sonando == m.optString("audio")) Musica.parar() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); parar() }
}
