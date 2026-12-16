package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import org.json.JSONArray
import java.io.File

class PanelMusica(private val a: Activity, private val mini: MiniMusica) : LinearLayout(a) {
    private val prefs = a.getSharedPreferences("musica-${Api.miId}", 0)
    private val biblioteca = mutableListOf<Pista>()
    private val buscar = Ui.campo(a, "Canción, artista o álbum")
    private val filtros = Ui.fila(a)
    private val plataformas = Ui.fila(a)
    private lateinit var filaFiltros: HorizontalScrollView
    private val resultados = Ui.columna(a, 0)
    private val scroll = ListView(a)
    private var lista = ""
    private val libres = mutableListOf<Pista>()
    private val red = mutableListOf<Pista>()
    private val ejecutor = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var solicitud: java.util.concurrent.Future<*>? = null
    private var activa = false
    private var generacion = 0
    private var pagina = 0
    private var estado = ""
    private var hayMas = false
    private var pendiente = false
    private val consultar = Runnable { cargar(0) }

    fun abrir() {
        if (activa) { pintar(); return }
        activa = true
        actualizar()
    }

    override fun onDetachedFromWindow() {
        generacion++
        removeCallbacks(consultar)
        cerrarVideo()
        ejecutor.shutdownNow()
        super.onDetachedFromWindow()
    }

    private fun actualizar() {
        cerrarVideo()
        removeCallbacks(consultar)
        solicitud?.cancel(true)
        pendiente = false
        generacion++
        red.clear()
        hayMas = false
        pagina = 0
        estado = ""
        val texto = buscar.text.toString().trim()
        if (lista == "TikTok") { pintar(); return }
        val fuente = if (lista == "YouTube") "YouTube" else Catalogos.fuente(lista, texto)
        if (activa && fuente != null) {
            if (texto.length == 1) estado = "Escribe al menos dos caracteres"
            else {
                estado = "Buscando en $fuente…"
                pendiente = true
                postDelayed(consultar, if (texto.isEmpty()) 0L else 550L)
            }
        }
        pintar()
        scroll.setSelection(0)
    }

    private fun cargar(n: Int) {
        pendiente = false
        val turno = ++generacion
        val consulta = buscar.text.toString().trim()
        val fuente = if (lista == "YouTube" || lista == "TikTok") lista else Catalogos.fuente(lista, consulta) ?: return
        estado = "Buscando en $fuente…"
        hayMas = false
        pintar()
        solicitud = ejecutor.submit {
            val r = runCatching {
                if (fuente == "TikTok") MotorCanciones.tikTok(consulta)
                else if (fuente != "YouTube") Catalogos.consultar(fuente, consulta, n)
                else BusquedaYouTube.videoId(consulta)?.let {
                    listOf(Pista("https://www.youtube.com/watch?v=$it", "Reproducir video", "YouTube", "Video"))
                } ?: MotorCanciones.videos(consulta)
            }
            a.runOnUiThread {
                if (turno != generacion || a.isDestroyed) return@runOnUiThread
                val nuevas = r.getOrNull().orEmpty().filter { p -> red.none { it.url == p.url } }
                red.addAll(nuevas)
                pagina = n
                hayMas = fuente != "YouTube" && nuevas.isNotEmpty() && (fuente == Catalogos.RADIO || (consulta.isBlank() && n < 4))
                estado = when {
                    r.isFailure -> "No se pudo consultar $fuente"
                    nuevas.isEmpty() && n == 0 -> "Sin coincidencias en $fuente. Prueba otro título o artista."
                    nuevas.isEmpty() -> "Sin más resultados en $fuente"

                    consulta.isEmpty() && fuente == Catalogos.MUSICA -> "Colombia · Top 50"
                    else -> "$fuente · ${red.size} resultados"
                }
                pintar()
            }
        }
    }

    private var panelVideo: LinearLayout? = null
    private var reproductor: androidx.media3.exoplayer.ExoPlayer? = null
    private var tareaVideo: java.util.concurrent.Future<*>? = null

    fun cerrarVideo(): Boolean {
        val panel = panelVideo ?: return false
        panelVideo = null
        tareaVideo?.cancel(true)
        tareaVideo = null
        reproductor?.release()
        reproductor = null
        removeView(panel)
        scroll.visibility = VISIBLE
        return true
    }

    private fun youtube(id: String) = verVideo(id, null)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun verVideo(id: String?, clip: Pista?) {
        if (ServicioMusica.enLlamada) return Ui.aviso(a, "Termina la llamada para ver videos")
        cerrarVideo()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(buscar.windowToken, 0)
        buscar.clearFocus()
        ServicioMusica.interrumpir()
        val marco = LinearLayout(a).apply { orientation = VERTICAL }
        val aviso = Ui.texto(a, "Cargando video…", 13f, Ui.GRIS)
        val vista = androidx.media3.ui.PlayerView(a)
        val motor = androidx.media3.exoplayer.ExoPlayer.Builder(a).build()
        motor.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
        motor.setHandleAudioBecomingNoisy(true)
        vista.player = motor
        vista.setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        reproductor = motor
        panelVideo = marco
        marco.addView(Ui.fila(a).apply {
            addView(aviso, LayoutParams(0,-2,1f))
            addView(accion("Cerrar") { cerrarVideo() })
        })
        marco.addView(vista, LayoutParams(-1,0,1f))
        scroll.visibility = GONE
        addView(marco, LayoutParams(-1,0,1f))
        val fuentes = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(a)
        var opciones = emptyList<MotorCanciones.FuenteVideo>()
        var indice = 0
        fun siguiente() {
            if (panelVideo !== marco) return
            val f = opciones.getOrNull(indice++)
            if (f == null || ServicioMusica.enLlamada) {
                aviso.text = "Video no disponible · Reintentar"
                aviso.setOnClickListener { verVideo(id, clip) }
                return
            }
            val item = androidx.media3.common.MediaItem.Builder().setUri(f.video)
            if (f.hls) item.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
            val imagen = fuentes.createMediaSource(item.build())
            val audio = f.audio
            if (audio == null) motor.setMediaSource(imagen)
            else motor.setMediaSource(androidx.media3.exoplayer.source.MergingMediaSource(
                imagen, fuentes.createMediaSource(androidx.media3.common.MediaItem.fromUri(audio))))
            motor.prepare()
            motor.play()
        }
        motor.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                marco.post { siguiente() }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == androidx.media3.common.Player.STATE_READY)
                    aviso.text = clip?.artista ?: "YouTube"
            }
        })
        tareaVideo = ejecutor.submit {
            val listaVideo = runCatching {
                if (id != null) MotorCanciones.fuentes(id)
                else listOf(MotorCanciones.FuenteVideo(requireNotNull(clip).url))
            }.getOrDefault(emptyList())
            a.runOnUiThread {
                if (panelVideo === marco && !a.isDestroyed) {
                    opciones = listaVideo
                    siguiente()
                }
            }
        }
    }

    private fun recordar(p: Pista) {
        if (p !in red && p !in libres) return
        if (biblioteca.none { it.url == p.url }) biblioteca.add(p)
        prefs.edit().putString("audio:${p.url}",
            JSONArray(listOf(p.titulo, p.artista, p.album)).toString()).apply()
    }

    private fun dp(n: Int) = Ui.dp(a, n)
    private fun accion(t: String, activa: Boolean = false, click: () -> Unit) =
        Ui.texto(a, t, 14f, if (activa) Ui.NEGRO else Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER
            background = Ui.fondo(if (activa) Ui.TEXTO else Ui.PANEL2, dp(20).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LayoutParams(-2, -2).apply { setMargins(0, dp(5), dp(5), dp(5)) }
            setOnClickListener { click() }
        }

    init {
        orientation = VERTICAL
        setPadding(dp(14), 0, dp(10), dp(8))
        prefs.all.filterKeys { it.startsWith("audio:") }.forEach { (key, value) ->
            val datos = runCatching { JSONArray(value.toString()) }.getOrNull() ?: return@forEach
            if(datos.length()<3) return@forEach
            biblioteca.add(Pista(key.removePrefix("audio:"), datos.optString(0), datos.optString(1), datos.optString(2)))
        }
        addView(Ui.fila(a).apply {
            addView(Ui.texto(a, "Asuna Music", 23f, Ui.TEXTO, true), LayoutParams(0, -2, 1f))
            addView(accion("＋ Audio") {
                a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "audio/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }, 7104)
            })
        })
        buscar.setSingleLine()
        buscar.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        buscar.setOnEditorActionListener { v, action, event ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH &&
                (event?.keyCode != android.view.KeyEvent.KEYCODE_ENTER ||
                    event.action != android.view.KeyEvent.ACTION_UP)) return@setOnEditorActionListener false
            if (lista in listOf("YouTube", "TikTok")) { buscarVideo(); return@setOnEditorActionListener true }
            if (pendiente) {
                removeCallbacks(consultar)
                cargar(0)
            }
            a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(v.windowToken, 0)
            true
        }
        buscar.doAfterTextChanged { actualizar() }
        addView(buscar)
        addView(plataformas, LayoutParams(-1, -2))
        filaFiltros = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(filtros) }
        addView(filaFiltros)
        scroll.addHeaderView(resultados, null, false)
        scroll.divider = null
        addView(scroll, LayoutParams(-1, 0, 1f))
        seleccionar(Catalogos.MUSICA)
    }

    private fun buscarVideo() {
        val q = buscar.text.toString().trim()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(buscar.windowToken, 0)
        buscar.clearFocus()
        if (lista == "YouTube") {
            val id = BusquedaYouTube.videoId(q)
            if (id != null) youtube(id) else { actualizar(); removeCallbacks(consultar); cargar(0) }
            return
        }
        fun consultarTikTok() {
            if (lista != "TikTok") return
            actualizar()
            cargar(0)
        }
        if (prefs.getBoolean("tikwmPermitido", false)) consultarTikTok()
        else android.app.AlertDialog.Builder(a)
            .setTitle("Videos públicos de TikTok")
            .setMessage("Para buscar y reproducir videos, Asuna enviará a TikWM las búsquedas y enlaces que confirmes en esta pestaña. No necesitas iniciar sesión. ¿Continuar?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ ->
                prefs.edit().putBoolean("tikwmPermitido",true).apply()
                consultarTikTok()
            }.show()
    }

    private fun listas() = prefs.all.keys.filter { it.startsWith("lista:") }.sorted()
    private fun leer(key: String) = prefs.getStringSet(key, emptySet()).orEmpty()
    private fun seleccionar(key: String) {
        lista = key
        buscar.hint = when (key) {
            "YouTube" -> "Buscar videos o pegar enlace"
            "TikTok" -> "Buscar en TikTok o pegar enlace"
            Catalogos.RADIO -> "Buscar emisora"
            else -> "Canción, artista o álbum"
        }
        plataformas.removeAllViews()
        val web = key in listOf("TikTok", "YouTube")
        for ((k, titulo) in listOf(Catalogos.MUSICA to "♫ Música", "TikTok" to "♫ TikTok", "YouTube" to "▶ YouTube")) {
            val elegido = if (k == Catalogos.MUSICA) !web else key == k
            val acento = when(k) { "TikTok" -> 0xFF25F4EE.toInt(); "YouTube" -> 0xFFFF4141.toInt(); else -> Ui.ROSA }
            plataformas.addView(Ui.texto(a, titulo, 13f, if (elegido && k != Catalogos.MUSICA) acento else Ui.TEXTO, true).apply {
                gravity = Gravity.CENTER
                setSingleLine()
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (elegido && k == "YouTube") 0xFF3B2026.toInt() else if (elegido && k == "TikTok") 0xFF183436.toInt() else Ui.PANEL2)
                    cornerRadius = dp(14).toFloat()
                    if (elegido) setStroke(dp(1), acento)
                }
                setOnClickListener { seleccionar(k) }
            }, LayoutParams(0, dp(48), 1f).apply { setMargins(dp(2), dp(6), dp(2), dp(6)) })
        }
        setPadding(dp(if (web) 4 else 14), 0, dp(if (web) 4 else 10), dp(if (web) 2 else 8))
        filaFiltros.visibility = if (web) GONE else VISIBLE
        filtros.removeAllViews()
        for (k in listOf(Catalogos.MUSICA, "fav", "local", Catalogos.RADIO) + listas()) {
            val nombre = when (k) {
                Catalogos.MUSICA -> "Explorar"
                "" -> "Explorar"
                "local" -> "Mi música"
                "fav" -> "♥ Favoritos"
                else -> k.removePrefix("lista:")
            }
            filtros.addView(accion(nombre, k == lista) { seleccionar(k) })
        }
        filtros.addView(accion("＋ Lista") { crear(null) })
        actualizar()
        
    }

    private fun crear(p: Pista?) {
        val campo = Ui.campo(a, "Nombre de la lista")
        Ui.dialogo(a, "Nueva lista", campo, "Guardar", alPrimario = {
            val nombre = campo.text.toString().trim()
            val key = "lista:$nombre"
            if (nombre.isBlank() || prefs.contains(key)) Ui.aviso(a, "Elige un nombre nuevo")
            else {
                p?.let { recordar(it) }
                prefs.edit().putStringSet(key, setOfNotNull(p?.url)).apply()
                seleccionar(key)
            }
        })
    }

    private fun alternar(key: String, p: Pista) {
        recordar(p)
        prefs.edit().putStringSet(key, cambiarSeleccion(leer(key), p.url)).apply()
        pintar()
    }

    private fun opciones(p: Pista) {
        val col = Ui.columna(a, 0)
        val d = Ui.dialogo(a, p.titulo, ScrollView(a).apply { addView(col) }, secundario = "Cerrar")
        for (key in listas()) {
            val marca = if (p.url in leer(key)) "Quitar de " else "Añadir a "
            col.addView(accion(marca + key.removePrefix("lista:")) { alternar(key, p); d.dismiss() })
        }
        col.addView(accion("＋ Nueva lista") { d.dismiss(); crear(p) })
        if (p.url.startsWith("content:")) col.addView(accion("Quitar de la biblioteca") {
            biblioteca.remove(p)
            val edit = prefs.edit().remove("audio:${p.url}")
            (listas() + "fav").forEach { edit.putStringSet(it, leer(it) - p.url) }
            edit.apply()
            d.dismiss()
            pintar()
        })
    }

    private fun pintar() {
        resultados.removeAllViews()
        if (lista == "TikTok" || lista == "YouTube") {
            val videos = red.toList()
            if (lista == "TikTok") {
                resultados.addView(accion(if (buscar.text.isNullOrBlank()) "Explorar Colombia" else "Buscar en TikTok", true) { buscarVideo() })
                resultados.addView(Ui.texto(a, estado.ifBlank { "Busca un tema o pega un enlace público · TikWM" }, 14f, Ui.GRIS))
            } else {
                resultados.addView(Ui.texto(a, estado, 13f, Ui.GRIS))
                if (estado.startsWith("No se pudo")) resultados.addView(accion("Reintentar") { buscarVideo() })
            }
            scroll.adapter = object : BaseAdapter() {
                override fun getCount() = videos.size
                override fun getItem(position: Int) = videos[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    val pista = videos[position]
                    val id = if (pista.album == "TikTok") null else BusquedaYouTube.videoId(pista.url) ?: return View(a)
                    return Ui.fila(a).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10),dp(12),dp(10),dp(12))
                        addView(Ui.texto(a,"▶",22f,0xFFFF4141.toInt(),true),LayoutParams(dp(40),-2))
                        addView(Ui.columna(a,0).apply {
                            addView(Ui.texto(a,pista.titulo,15f,Ui.TEXTO,true).apply { maxLines = 2 })
                            addView(Ui.texto(a,pista.artista,13f,Ui.GRIS).apply { maxLines = 1 })
                        },LayoutParams(0,-2,1f))
                        setOnClickListener { if (id == null) verVideo(null, pista) else youtube(id) }
                    }
                }
            }
            return
        }
        val guardadas = a.getSharedPreferences("biblioteca_guardada", 0)
        val carpetaBot = java.io.File(a.filesDir, "musica_guardada")
        val pistasBot = carpetaBot.listFiles().orEmpty().filter { it.isFile }.map { f ->
            Pista(android.net.Uri.fromFile(f).toString(), guardadas.getString("musica_guardada:" + f.name, f.name) ?: f.name, "Asuna Bot", "Guardadas")
        }
        biblioteca.removeAll { it.url.startsWith("file:") && it.artista == "Asuna Bot" }
        biblioteca.addAll(pistasBot)
        val favBot = pistasBot.filter { guardadas.getBoolean("musica_guardada:" + android.net.Uri.parse(it.url).lastPathSegment + ":favorito", false) }.map { it.url }.toSet()
        val fav = leer("fav") + favBot
        val ids = if (lista == "fav") fav else leer(lista)
        val q = buscar.text.toString().trim()
        val idVideo = if (lista.isEmpty() || lista == Catalogos.MUSICA) BusquedaYouTube.videoId(q) else null
        val cola = when (lista) {
            "" -> Catalogos.explorar(q, red, biblioteca, libres)
            "local" -> biblioteca.filter { (it.url.startsWith("content:") || it.url.startsWith("file:")) && it.coincide(q) }
            Catalogos.LIBRE -> libres.filter { it.coincide(q) }
            in Catalogos.remotos -> red.toList()
            else -> biblioteca.filter { it.url in ids && it.coincide(q) }
        }
        if (idVideo != null) {
            resultados.addView(accion("▶ Reproducir vídeo aquí", true) { youtube(idVideo) })
        }
        if (lista == Catalogos.MUSICA && q.isBlank()) {
            resultados.addView(Ui.texto(a, "Tendencias", 24f, Ui.TEXTO, true).apply {
                setPadding(0, dp(14), 0, dp(4))
            })
            resultados.addView(Ui.texto(a, "Colombia y Latinoamérica · Listas de Apple Music", 13f, Ui.GRIS))
            if (cola.isNotEmpty()) resultados.addView(Ui.fila(a).apply {
                addView(accion("▶ Reproducir", true) { mini.reproducir(cola.take(50), 0) })
                addView(accion("⤨ Aleatorio") { mini.reproducir(cola.shuffled().take(50), 0) })
            })
        }
        if (estado.isNotEmpty()) {
            resultados.addView(Ui.fila(a).apply {
                addView(Ui.texto(a, estado, 13f, Ui.GRIS), LayoutParams(0, -2, 1f))
                if (estado.startsWith("No se pudo")) addView(accion("Reintentar") { cargar(pagina) })
                else if (hayMas) addView(accion("Más") { cargar(pagina + 1) })
            })
        }
        if (lista.startsWith("lista:")) resultados.addView(accion("Eliminar lista") {
            val key = lista
            Ui.dialogo(a, "¿Eliminar la lista?", Ui.texto(a, key.removePrefix("lista:")), "Eliminar", alPrimario = {
                prefs.edit().remove(key).apply()
                seleccionar(Catalogos.MUSICA)
            })
        })
        if (cola.isEmpty() && estado.isEmpty() && resultados.childCount == 0) resultados.addView(Ui.texto(a, "No hay canciones aquí", 16f, Ui.GRIS))
        val pos = scroll.firstVisiblePosition
        val top = scroll.getChildAt(0)?.top ?: 0
        scroll.adapter = object : BaseAdapter() {
            override fun getCount() = if (cola.isEmpty()) 0 else cola.size + 1
            override fun getItem(position: Int) = cola.getOrNull(position)
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(i: Int, reciclada: View?, parent: android.view.ViewGroup): View {
                val p = cola.getOrNull(i) ?: return creditos()
                return filaPista(p, fav, cola, i)
            }
        }
        if (pos <= cola.size) scroll.setSelectionFromTop(pos, top)
    }

    private fun filaPista(p: Pista, fav: Set<String>, cola: List<Pista>, i: Int) =
            Ui.fila(a).apply {
                setPadding(dp(8), dp(9), dp(4), dp(9))
                background = Ui.fondo(0x22333333, dp(14).toFloat())
                addView(FrameLayout(a).apply {
                    addView(ImageView(a).apply { setImageBitmap(p.portada(a)) }, FrameLayout.LayoutParams(-1, -1))
                    addView(Ui.texto(a, "▶", 18f, Ui.TEXTO).apply {
                        gravity = Gravity.CENTER
                        setBackgroundColor(0x60000000)
                    }, FrameLayout.LayoutParams(-1, -1))
                },
                    LayoutParams(dp(60), dp(60)).apply { rightMargin = dp(10) })
                addView(Ui.columna(a, 0).apply {
                    addView(Ui.texto(a, p.titulo, 16f, Ui.TEXTO, true).apply { maxLines = 2 })
                    addView(Ui.texto(a, "${p.artista} · ${p.album}", 12f, Ui.GRIS).apply { maxLines = 2 })
                }, LayoutParams(0, -2, 1f))
                contentDescription = "Reproducir ${p.titulo} · ${p.artista}"
                addView(accion(if (p.url in fav) "♥" else "♡", p.url in fav) { alternar("fav", p) }
                    .apply { contentDescription = "Favorito: ${p.titulo}" })
                addView(accion("⋯") { opciones(p) }.apply { contentDescription = "Listas y opciones" })
                setOnClickListener {
                    a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        .hideSoftInputFromWindow(buscar.windowToken, 0)
                    buscar.clearFocus()
                    val inicio = (i - 10).coerceAtLeast(0)
                    mini.reproducir(cola.drop(inicio).take(50), i - inicio)
                }
            }

    private fun creditos() = Ui.texto(a, "NewPipeExtractor · Radio Browser\nIncompetech · Kevin MacLeod · CC BY 4.0", 12f, Ui.GRIS).apply {
            setPadding(0, dp(15), 0, dp(20))
            setOnClickListener { Ui.aviso(a, "https://creativecommons.org/licenses/by/4.0/") }
        }

    fun importar(data: Intent) {
        val clip = data.clipData
        val uris = if (clip == null) listOfNotNull(data.data)
            else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        Thread {
            val nuevas = uris.distinct().mapNotNull { uri ->
                runCatching {
                    a.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val m = MediaMetadataRetriever()
                    try {
                        m.setDataSource(a, uri)
                        val p = Pista(uri.toString(),
                            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Audio",
                            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Artista desconocido",
                            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "Mi música")
                        m.embeddedPicture?.let { bytes ->
                            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
                            opt.inJustDecodeBounds = false
                            opt.inSampleSize = (maxOf(opt.outWidth, opt.outHeight) / 144).coerceAtLeast(1)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)?.let { b ->
                                File(a.filesDir, "art-${p.url.hashCode()}.jpg").outputStream().use {
                                    b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)
                                }
                            }
                        }
                        p
                    } finally { m.release() }
                }.getOrNull()
            }
            a.runOnUiThread {
                val edit = prefs.edit()
                nuevas.forEach { p ->
                    edit.putString("audio:${p.url}", JSONArray(listOf(p.titulo, p.artista, p.album)).toString())
                    biblioteca.removeAll { it.url == p.url }
                    biblioteca.add(p)
                }
                edit.apply()
                if (!a.isDestroyed) {
                    buscar.setText("")
                    seleccionar("local")
                    Ui.aviso(a, "Importadas: ${nuevas.size} de ${uris.size}")
                }
            }
        }.start()
    }
}
