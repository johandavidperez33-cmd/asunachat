package com.asuna.chat

import android.app.Activity
import coil.load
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
        if (lista == "TikTok") {
            if (texto.isEmpty() || texto.equals("Colombia",true)) {
                red.addAll(catalogoTik())
                estado = if (descubiertos.isEmpty()) "Desliza hacia arriba para ver el siguiente video" else "TikTok · ${red.size} videos"
            } else red.addAll(catalogoTik().filter { it.coincide(texto) })
            pintar()
            scroll.setSelection(0)
            return
        }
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
                if (fuente == "TikTok" && nuevas.isEmpty() && red.isEmpty() && consulta.isNotBlank()) {
                    estado = "Sin resultados en línea. Prueba un enlace de TikTok o explora la selección."
                    pintar()
                    return@runOnUiThread
                }
                red.addAll(nuevas)
                pagina = n
                hayMas = fuente != "YouTube" && nuevas.isNotEmpty() && (fuente == Catalogos.RADIO || (consulta.isBlank() && n < 4))
                estado = when {
                    fuente == "TikTok" && r.isFailure && red.isNotEmpty() -> "Resultados locales · Búsqueda en línea no disponible"
                    fuente == "TikTok" && r.isFailure -> "Búsqueda no disponible. Pega el enlace completo de un video público."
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

    private val seleccionTik = listOf(
        Pista("https://www.tiktok.com/@karolg/video/7402364365887868190", "Karol G · 1:16", "@karolg", "TikTok"),
        Pista("https://www.tiktok.com/@maluma/video/7304333746692558086", "Maluma bailando · 0:28", "@maluma", "TikTok"),
        Pista("https://www.tiktok.com/@shakira/video/7484362670443924782", "Shakira · 1:14", "@shakira", "TikTok"),
        Pista("https://www.tiktok.com/@soydianamelo_/video/6988864794258377990", "Un hotel cerca de Bogotá · 0:29", "@soydianamelo_", "TikTok"),
        Pista("https://www.tiktok.com/@tropicanacolombia/video/7480917360698871046", "Tropicana Colombia · 2:29", "@tropicanacolombia", "TikTok"),
        Pista("https://www.tiktok.com/@carlosferiag/video/7409393805352258822", "Carlos Feria · 0:09", "@carlosferiag", "TikTok"),
        Pista("https://www.tiktok.com/@_karentovar_/video/7448813705468431622", "Karen Tovar · 0:42", "@_karentovar_", "TikTok"),
        Pista("https://www.tiktok.com/@shakira/video/7238426865944382762", "Shakira · 0:29", "@shakira", "TikTok"),
        Pista("https://www.tiktok.com/@maluma/video/7263636998517230853", "Maluma · 0:46", "@maluma", "TikTok"),
        Pista("https://www.tiktok.com/@shakira/video/7599061763161607454", "Shakira · 0:20", "@shakira", "TikTok"),
        Pista("https://www.tiktok.com/@shakira/video/7650651611039141150", "Shakira · 0:57", "@shakira", "TikTok"),
        Pista("https://www.tiktok.com/@shakira/video/7190100711928253742", "Shakira · 0:18", "@shakira", "TikTok")
    )

    private fun idTik(q: String): String? {
        val uri = android.net.Uri.parse(q)
        if (uri.scheme != "https" || uri.host !in setOf("tiktok.com","www.tiktok.com","m.tiktok.com")) return null
        return Regex("/(?:video|player/v1)/(\\d{15,22})(?:/|$)").find(uri.path.orEmpty())?.groupValues?.get(1)
    }

    private val descubiertos = linkedMapOf<String, Pista>()
    private val portadasTik = mutableMapOf<String, String>()
    private fun catalogoTik() = (descubiertos.values.toList() + seleccionTik).distinctBy { idTik(it.url) }
    private var visorTik: android.app.Dialog? = null
    private var playerTik: android.webkit.WebView? = null
    private val hostsTik = setOf("www.tiktok.com","m.tiktok.com","tiktok.com","vm.tiktok.com","vt.tiktok.com")

    private fun paginaTik(url: String): Boolean {
        val u = android.net.Uri.parse(url)
        return u.scheme == "https" && u.host in hostsTik && u.userInfo == null && u.port == -1 &&
            (idTik(url) != null || u.host in setOf("vm.tiktok.com","vt.tiktok.com") || u.path.orEmpty().startsWith("/t/"))
    }

    private fun sugerenciasTik(web: android.webkit.WebView) {
        if (playerTik !== web || lista != "TikTok" || !paginaTik(web.url.orEmpty())) return
        web.evaluateJavascript("""Array.from(document.querySelectorAll('a[href*="/video/"]')).slice(0,50).map(a=>[a.href,(a.querySelector('img')?.alt||a.innerText||a.title||'').slice(0,90),a.querySelector('img')?.currentSrc||a.querySelector('img')?.src||''])""") { datos ->
            if (playerTik !== web || lista != "TikTok") return@evaluateJavascript
            val filas = runCatching { JSONArray(datos) }.getOrNull() ?: return@evaluateJavascript
            val antes = red.size
            for (i in 0 until filas.length()) {
                val fila = filas.optJSONArray(i) ?: continue
                val url = fila.optString(0).substringBefore('?').substringBefore('#')
                if (!paginaTik(url)) continue
                val id = idTik(url) ?: continue
                val autor = android.net.Uri.parse(url).pathSegments.firstOrNull() ?: continue
                if (!autor.matches(Regex("@[A-Za-z0-9._]{1,32}"))) continue
                val img = android.net.Uri.parse(fila.optString(2))
                if (img.scheme == "https" && listOf(".tiktokcdn.com",".tiktokcdn-us.com",".tiktokcdn-eu.com",".tiktok.com").any { img.host?.endsWith(it) == true }) portadasTik[id] = img.toString()
                if (red.any { idTik(it.url) == id } || red.size >= 120) continue
                val titulo = fila.optString(1).trim().takeIf { it != "recommend-cover" && it.count { ch -> ch.isLetter() } >= 3 } ?: "Video de $autor"
                val pista = Pista(url,titulo,autor,"TikTok")
                descubiertos[id] = pista
                if (descubiertos.size > 120) portadasTik.remove(descubiertos.keys.first().also { descubiertos.remove(it) })
                red.add(pista)
            }
            if (red.size > antes) {
                estado = "TikTok · ${red.size} videos con sugerencias"
                pintar()
            }
        }
    }

    private fun abrirTik(url: String) {
        if (ServicioMusica.enLlamada) return Ui.aviso(a, "Termina la llamada para ver videos")
        if (!paginaTik(url)) return
        cerrarVideo()
        ServicioMusica.interrumpir()
        val dialogo = android.app.Dialog(a, android.R.style.Theme_Material_NoActionBar)
        visorTik = dialogo
        val marco = LinearLayout(a).apply { orientation = VERTICAL; setBackgroundColor(android.graphics.Color.BLACK) }
        val info = Ui.texto(a, "TikTok", 15f, Ui.TEXTO, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12),0,0,0)
        }
        val zona = FrameLayout(a)
        val aviso = Ui.texto(a,"Cargando video…",15f,android.graphics.Color.WHITE,true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18),0,dp(18),0)
        }
        var actual = url
        var agotado = false
        fun liberar() {
            val web = playerTik ?: return
            playerTik = null
            web.stopLoading()
            zona.removeView(web)
            web.destroy()
        }
        lateinit var cargarTik: (String) -> Unit
        fun mover(paso: Int) {
            val cola = red.filter { paginaTik(it.url) }.ifEmpty { catalogoTik() }
            val i = cola.indexOfFirst { it.url == actual }
            if (cola.isEmpty() || (cola.size == 1 && i == 0)) {
                Ui.aviso(a, "Todavía no hay más videos")
                return
            }
            val pos = if (i < 0) 0 else (i + paso + cola.size) % cola.size
            cargarTik(cola[pos].url)
        }
        marco.addView(Ui.fila(a).apply {
            addView(info,LayoutParams(0,-2,1f))
            addView(accion("↻") { cargarTik(actual) }.apply { contentDescription = "Reintentar" })
            addView(accion("Cerrar") { cerrarVideo() })
        })
        marco.addView(zona,LayoutParams(-1,0,1f))
        zona.addView(aviso,FrameLayout.LayoutParams(-1,-1))
        marco.addView(Ui.fila(a).apply {
            gravity = Gravity.CENTER
            addView(accion("Anterior") { mover(-1) })
            addView(accion("Siguiente") { mover(1) })
        })
        val adaptar = """(function(){
 const v=document.querySelector('video');
 if(!document.head||!v)return 'waiting';
 if(!v.hasAttribute('data-asuna')){
   const meta=document.querySelector('meta[name=viewport]')||document.createElement('meta');
   meta.name='viewport';meta.content='width=device-width,initial-scale=1';document.head.appendChild(meta);
   v.playsInline=true;v.controls=true;v.loop=true;v.setAttribute('data-asuna','1');
   v.setAttribute('controlslist','nodownload nofullscreen');
   v.disablePictureInPicture=true;
   const style=document.createElement('style');
   style.textContent='html,body{background:black!important;overflow:hidden!important}body *{visibility:hidden!important}body video[data-asuna]{visibility:visible!important;position:fixed!important;inset:0!important;z-index:2147483647!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;object-fit:contain!important;background:black!important}';
   for(let p=v.parentElement;p&&p!==document.body;p=p.parentElement){
     ['transform','filter','perspective','contain'].forEach(k=>p.style.setProperty(k,'none','important'));
     p.style.setProperty('overflow','visible','important');
   }
   document.head.appendChild(style);
   v.play().catch(()=>{});
 }
 if(v.error)return 'error';
 return v.readyState>=1?'ready':'waiting';
})()"""
        cargarTik = cargar@{ destino ->
            if (visorTik !== dialogo || !paginaTik(destino) || ServicioMusica.enLlamada) return@cargar
            liberar()
            actual = destino
            info.text = red.firstOrNull { it.url == destino }?.artista ?: "TikTok"
            aviso.text = "Cargando video…"
            aviso.visibility = VISIBLE
            agotado = false
            val web = android.webkit.WebView(a)
            playerTik = web
            web.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
                useWideViewPort = true
                loadWithOverviewMode = false
            }
            web.setBackgroundColor(android.graphics.Color.BLACK)
            web.webChromeClient = android.webkit.WebChromeClient()
            web.alpha = 0f
            web.isVerticalScrollBarEnabled = false
            var x = 0f
            var y = 0f
            web.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y }
                    android.view.MotionEvent.ACTION_UP -> {
                        val dy = e.y - y
                        if (y < v.height - dp(54) && kotlin.math.abs(dy) > dp(68) && kotlin.math.abs(dy) > kotlin.math.abs(e.x - x) * 1.4f) {
                            v.post { if (playerTik === web) mover(if (dy < 0) 1 else -1) }
                            return@setOnTouchListener true
                        }
                    }
                }
                web.alpha == 0f && e.actionMasked != android.view.MotionEvent.ACTION_DOWN
            }
            fun fallo(msg: String) {
                if (playerTik !== web || agotado) return
                agotado = true
                aviso.text = msg
                aviso.visibility = VISIBLE
                liberar()
            }
            var listo = false
            val comprobar = object : Runnable {
                override fun run() {
                    if (web !== playerTik || listo || agotado) return
                    if (!paginaTik(web.url.orEmpty())) { web.postDelayed(this,400); return }
                    web.evaluateJavascript(adaptar) { resultado ->
                        if (web !== playerTik || agotado) return@evaluateJavascript
                        when (resultado) {
                            "\"ready\"" -> {
                                listo = true
                                aviso.visibility = GONE
                                web.animate().alpha(1f).setDuration(180).start()
                                sugerenciasTik(web)
                                web.postDelayed({ sugerenciasTik(web) },3200)
                                web.postDelayed({ sugerenciasTik(web) },7500)
                            }
                            "\"error\"" -> fallo("El video no está disponible. Prueba el siguiente.")
                            else -> web.postDelayed(this,400)
                        }
                    }
                }
            }
            web.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(v: android.webkit.WebView, req: android.webkit.WebResourceRequest): Boolean =
                    req.url.scheme != "https" || (req.isForMainFrame && !paginaTik(req.url.toString()))
                override fun onReceivedHttpError(v: android.webkit.WebView, req: android.webkit.WebResourceRequest, r: android.webkit.WebResourceResponse) {
                    if (req.isForMainFrame) v.post { fallo("TikTok respondió con HTTP " + r.statusCode + ". Prueba otro video.") }
                }
            }
            zona.addView(web,0,FrameLayout.LayoutParams(-1,-1))
            web.loadUrl(destino)
            web.postDelayed(comprobar,550)
            web.postDelayed({ if (!listo) fallo("TikTok no cargó este video. Reintenta o pasa al siguiente.") },20000)
        }
        dialogo.setContentView(marco)
        dialogo.setOnDismissListener {
            if (visorTik === dialogo) {
                visorTik = null
                liberar()
            }
        }
        dialogo.show()
        dialogo.window?.setLayout(-1,-1)
        cargarTik(url)
    }

    private var panelVideo: LinearLayout? = null
    private var reproductor: androidx.media3.exoplayer.ExoPlayer? = null
    private var tareaVideo: java.util.concurrent.Future<*>? = null

    fun cerrarVideo(): Boolean {
        visorTik?.let { d ->
            visorTik = null
            d.setOnDismissListener(null)
            playerTik?.let { w ->
                playerTik = null
                w.stopLoading()
                (w.parent as? android.view.ViewGroup)?.removeView(w)
                w.destroy()
            }
            d.dismiss()
            return true
        }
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
    private data class Anime(val nombre: String, val imagen: String, val ficha: String)

    private fun abrirAnime() {
        cerrarVideo()
        val paquete = "io.kitsux.app"
        val apk = "https://github.com/richtunic/Kitsu-X/releases/download/v1.1.1/Kitsu-X-v1.1.1-universal.apk"
        val dialogo = android.app.Dialog(a, android.R.style.Theme_Material_NoActionBar)
        val fondo = Ui.columna(a, 0).apply {
            setBackgroundColor(0xFF101016.toInt())
            setPadding(dp(14),dp(8),dp(14),dp(8))
        }
        fun kitsu(titulo: String = "") {
            val inicio = a.packageManager.getLaunchIntentForPackage(paquete)
            if (inicio == null) {
                android.app.AlertDialog.Builder(a).setTitle("Instalar Kitsu-X")
                    .setMessage("Se descargará el APK universal desde GitHub. Android pedirá confirmar la instalación. Configura una fuente en Kitsu-X y regresa para buscar el título.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Descargar") { _, _ ->
                        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(apk))) }
                            .onFailure { Ui.aviso(a,"No se pudo abrir la descarga de GitHub") }
                    }.show()
                return
            }
            val destino = if (titulo.isBlank()) inicio else Intent(Intent.ACTION_SEARCH)
                .setClassName(paquete, "eu.kanade.tachiyomi.ui.deeplink.anime.DeepLinkAnimeActivity")
                .putExtra(android.app.SearchManager.QUERY, titulo)
            runCatching { a.startActivity(destino) }.onFailure { Ui.aviso(a,"No se pudo abrir Kitsu-X. Comprueba tu versión.") }
        }
        val campo = Ui.campo(a,"Busca una serie o película").apply {
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        val estadoAnime = Ui.texto(a,"",13f,Ui.GRIS).apply { setPadding(0,dp(6),0,dp(10)) }
        val grid = GridView(a).apply {
            numColumns = if (resources.configuration.screenWidthDp >= 600) 4 else 2
            horizontalSpacing = dp(12)
            verticalSpacing = dp(14)
            isVerticalScrollBarEnabled = false
        }
        val series = mutableListOf<Anime>()
        val adaptador = object : BaseAdapter() {
            override fun getCount() = series.size
            override fun getItem(position: Int) = series[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val item = series[position]
                return Ui.columna(a,0).apply {
                    addView(ImageView(a).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = Ui.fondo(0xFF262632.toInt(),dp(14).toFloat())
                        clipToOutline = true
                        load(item.imagen) { crossfade(120) }
                    },LayoutParams(-1,dp(205)))
                    addView(Ui.texto(a,item.nombre,15f,android.graphics.Color.WHITE,true).apply {
                        setPadding(0,dp(7),0,dp(2))
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(Ui.texto(a,item.ficha,12f,0xFFB8B7CE.toInt()))
                }
            }
        }
        grid.adapter = adaptador
        grid.setOnItemClickListener { _,_,pos,_ -> kitsu(series[pos].nombre) }
        var turno = 0
        var tarea: java.util.concurrent.Future<*>? = null
        var paginaAnime = 0
        var consultaAnime = ""
        val mas = accion("Más") {}.apply { visibility = GONE }
        fun consultar(pag: Int = 1) {
            val q = if (pag == 1) campo.text.toString().trim() else consultaAnime
            val id = ++turno
            tarea?.cancel(true)
            mas.visibility = GONE
            if (pag == 1) {
                consultaAnime = q
                series.clear()
                adaptador.notifyDataSetChanged()
                grid.setSelection(0)
            }
            estadoAnime.text = "Cargando catálogo…"
            a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(campo.windowToken,0)
            campo.clearFocus()
            tarea = ejecutor.submit {
                val r = runCatching {
                    val respuestaAni = runCatching {
                        val conexion = java.net.URL("https://graphql.anilist.co").openConnection() as java.net.HttpURLConnection
                        try {
                            conexion.connectTimeout = 5500
                            conexion.readTimeout = 8500
                            conexion.requestMethod = "POST"
                            conexion.setRequestProperty("Content-Type","application/json")
                            conexion.doOutput = true
                            val filtro = if (q.isBlank()) "" else "search:" + org.json.JSONObject.quote(q) + ","
                            val gql = "{Page(page:$pag,perPage:20){pageInfo{hasNextPage} media(${filtro}type:ANIME,isAdult:false,sort:POPULARITY_DESC){title{romaji} coverImage{large} episodes seasonYear format}}}"
                            conexion.outputStream.bufferedWriter().use { it.write(org.json.JSONObject().put("query",gql).toString()) }
                            val pagina = org.json.JSONObject(conexion.inputStream.bufferedReader().use { it.readText() }).getJSONObject("data").getJSONObject("Page")
                            val filas = pagina.getJSONArray("media")
                            val items = (0 until filas.length()).mapNotNull { i ->
                                val f = filas.optJSONObject(i) ?: return@mapNotNull null
                                val nombre = f.getJSONObject("title").getString("romaji")
                                val imagen = f.optJSONObject("coverImage")?.optString("large").orEmpty()
                                val ep = f.optInt("episodes")
                                val anio = f.optInt("seasonYear")
                                val tipo = if (f.optString("format") == "MOVIE") "Película" else if (ep > 0) "$ep ep." else "Anime"
                                Anime(nombre,imagen,if (anio > 0) "$tipo · $anio" else tipo)
                            }
                            items to pagina.getJSONObject("pageInfo").optBoolean("hasNextPage")
                        } finally { conexion.disconnect() }
                    }.getOrNull()
                    if (respuestaAni != null) return@runCatching respuestaAni
                    val ruta = if (q.isBlank()) "top/anime?filter=bypopularity" else "anime?q=" + android.net.Uri.encode(q)
                    val c = java.net.URL("https://api.jikan.moe/v4/$ruta&sfw=true&limit=20&page=$pag").openConnection() as java.net.HttpURLConnection
                    try {
                        c.connectTimeout = 8000
                        c.readTimeout = 14000
                        val obj = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                        val datos = obj.getJSONArray("data")
                        val items = (0 until datos.length()).mapNotNull { i ->
                            val fila = datos.getJSONObject(i)
                            val nombre = fila.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                            val imagen = fila.optJSONObject("images")?.optJSONObject("jpg")?.optString("image_url").orEmpty()
                            val episodios = fila.optInt("episodes")
                            val anio = fila.optInt("year")
                            val ficha = listOfNotNull(
                                if (fila.optString("type") == "Movie") "Película" else if (episodios > 0) "$episodios ep." else "Anime",
                                if (anio > 0) anio.toString() else null
                            ).joinToString(" · ")
                            Anime(nombre,imagen,ficha)
                        }
                        items to (obj.optJSONObject("pagination")?.optBoolean("has_next_page") == true)
                    } finally { c.disconnect() }
                }
                a.runOnUiThread {
                    if (turno != id || !dialogo.isShowing || a.isDestroyed) return@runOnUiThread
                    val respuesta = r.getOrNull()
                    if (respuesta == null) {
                        estadoAnime.text = "Catálogo no disponible. Puedes buscar directamente en Kitsu-X."
                        mas.visibility = if (pag > 1) VISIBLE else GONE
                    } else {
                        paginaAnime = pag
                        series.addAll(respuesta.first)
                        adaptador.notifyDataSetChanged()
                        mas.visibility = if (respuesta.second) VISIBLE else GONE
                        estadoAnime.text = when {
                            series.isEmpty() -> "Sin coincidencias. Prueba otro nombre."
                            q.isBlank() -> "Populares · Toca una portada para buscar en Kitsu-X"
                            else -> "Resultados · Toca una portada para buscar en Kitsu-X"
                        }
                    }
                }
            }
        }
        mas.setOnClickListener { consultar(paginaAnime+1) }
        campo.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { consultar(); true } else false
        }
        fondo.addView(Ui.fila(a).apply {
            addView(Ui.texto(a,"Asuna Anime",22f,android.graphics.Color.WHITE,true), LayoutParams(0,-2,1f))
            addView(accion("Cerrar") { dialogo.dismiss() })
        })
        fondo.addView(Ui.fila(a).apply {
            addView(campo, LayoutParams(0,-2,1f))
            addView(accion("Buscar",true) { consultar() })
        })
        fondo.addView(estadoAnime)
        fondo.addView(grid,LayoutParams(-1,0,1f))
        fondo.addView(Ui.fila(a).apply {
            addView(accion("Kitsu-X") { kitsu(campo.text.toString().trim()) })
            addView(mas)
        })
        fondo.addView(Ui.texto(a,"AniList y Jikan · Los episodios dependen de las fuentes configuradas en Kitsu-X.",12f,0xFFBCBACA.toInt()))
        dialogo.setContentView(fondo)
        dialogo.setOnDismissListener { turno++; tarea?.cancel(true) }
        dialogo.show()
        dialogo.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        consultar()
    }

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
        if (q.isBlank() || q.equals("Colombia", true)) {
            actualizar()
            red.firstOrNull()?.let { abrirTik(it.url) }
            return
        }
        val compartido = Regex("https://(?:www\\.|m\\.|vm\\.|vt\\.)?tiktok\\.com/[^\\s]+").find(q)?.value ?: q
        val directa = android.net.Uri.parse(compartido)
        if (directa.scheme == "https") {
            if (idTik(compartido) != null || directa.host in setOf("vm.tiktok.com","vt.tiktok.com") ||
                (directa.host == "www.tiktok.com" && directa.path.orEmpty().startsWith("/t/"))) {
                abrirTik(directa.buildUpon().clearQuery().fragment(null).build().toString())
            } else Ui.aviso(a, "Pega el enlace público de un video de TikTok")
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
        for ((k, titulo) in listOf(Catalogos.MUSICA to "♫ Música", "TikTok" to "♫ TikTok", "YouTube" to "▶ YouTube", "Anime" to "Anime")) {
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
                setOnClickListener { if (k == "Anime") abrirAnime() else seleccionar(k) }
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
                resultados.addView(accion(if (buscar.text.isNullOrBlank()) "▶  Ver videos" else if (idTik(buscar.text.toString().trim()) != null) "Ver video" else "Buscar en TikTok", true) { buscarVideo() })
                if (buscar.text.isNotBlank()) resultados.addView(accion("Ver selección Colombia") { buscar.setText("") })
                resultados.addView(Ui.texto(a, estado.ifBlank { "Busca un tema o pega un enlace público" }, 14f, Ui.GRIS))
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
                    val id = if (pista.album == "TikTok") null else (BusquedaYouTube.videoId(pista.url) ?: return View(a))
                    return Ui.fila(a).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10),dp(12),dp(10),dp(12))
                        if (id != null) {
                            val ancho = dp(112)
                            addView(ImageView(a).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                background = Ui.fondo(0xFF202127.toInt(), dp(10).toFloat())
                                clipToOutline = true
                                contentDescription = "Miniatura de " + pista.titulo
                                load("https://i.ytimg.com/vi/$id/mqdefault.jpg") {
                                    crossfade(140)
                                    placeholder(android.R.drawable.ic_media_play)
                                    error(android.R.drawable.ic_media_play)
                                }
                            }, LayoutParams(ancho, dp(63)).apply { marginEnd = dp(12) })
                        } else {
                            val portada = portadasTik[idTik(pista.url).orEmpty()]
                            if (portada != null) addView(ImageView(a).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                background = Ui.fondo(0xFF212327.toInt(), dp(10).toFloat())
                                clipToOutline = true
                                load(portada) { crossfade(120); error(android.R.drawable.ic_media_play) }
                            }, LayoutParams(dp(58),dp(80)).apply { marginEnd = dp(12) })
                            else addView(Ui.texto(a,"▶",20f,0xFF25F4EE.toInt(),true).apply {
                                gravity = Gravity.CENTER
                                background = Ui.fondo(0xFF152529.toInt(), dp(12).toFloat())
                            },LayoutParams(dp(58),dp(68)).apply { marginEnd = dp(12) })
                        }
                        addView(Ui.columna(a,0).apply {
                            addView(Ui.texto(a,pista.titulo,15f,Ui.TEXTO,true).apply { maxLines = 2 })
                            addView(Ui.texto(a,pista.artista,13f,Ui.GRIS).apply { maxLines = 1 })
                        },LayoutParams(0,-2,1f))
                        setOnClickListener { if (id != null) youtube(id) else if (idTik(pista.url) != null) abrirTik(pista.url) else verVideo(null, pista) }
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
