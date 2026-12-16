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
    private val biblioteca = Pista.catalogo.toMutableList()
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
        ejecutor.execute {
            val pistas = a.assets.open("incompetech.tsv").bufferedReader().useLines { Catalogos.libres(it) }
            a.runOnUiThread {
                if (!a.isDestroyed) {
                    libres.addAll(pistas)
                    pintar()
                }
            }
        }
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
        if (lista in listOf("YouTube", "TikTok")) { pintar(); return }
        val fuente = Catalogos.fuente(lista, texto)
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
        val fuente = Catalogos.fuente(lista, consulta) ?: return
        estado = "Buscando en $fuente…"
        hayMas = false
        pintar()
        solicitud = ejecutor.submit {
            val r = runCatching { Catalogos.consultar(fuente, consulta, n) }
            a.runOnUiThread {
                if (turno != generacion || a.isDestroyed) return@runOnUiThread
                val nuevas = r.getOrNull().orEmpty().filter { p -> red.none { it.url == p.url } }
                red.addAll(nuevas)
                pagina = n
                hayMas = nuevas.isNotEmpty()
                estado = when {
                    r.isFailure -> "No se pudo consultar $fuente"
                    nuevas.isEmpty() && n == 0 -> "Sin coincidencias en $fuente. Prueba otro título o artista."
                    nuevas.isEmpty() -> "Sin más resultados en $fuente"

                    consulta.isEmpty() && fuente == Catalogos.AUDIUS -> "Tendencias de Audius"
                    else -> "$fuente · ${red.size} resultados"
                }
                pintar()
            }
        }
    }

    private var video: PanelYouTube? = null
    private var webMusica: android.webkit.WebView? = null
    private var marcoWeb: LinearLayout? = null

    fun cerrarVideo(): Boolean {
        webMusica?.let { web -> webMusica = null; web.stopLoading(); marcoWeb?.let { removeView(it); it.removeAllViews() }; marcoWeb = null; web.destroy(); scroll.visibility = VISIBLE; return true }
        val panel = video ?: return false
        video = null
        panel.liberar()
        removeView(panel)
        scroll.visibility = VISIBLE
        return true
    }

    private fun youtube(id: String) {
        if (ServicioMusica.enLlamada) return Ui.aviso(a, "Termina la llamada para escuchar música")
        cerrarVideo()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(buscar.windowToken, 0)
        buscar.clearFocus()
        val panel = runCatching {
            PanelYouTube(a, id) { cerrarVideo() }
        }.getOrElse {
            Ui.aviso(a, "Actualiza Android System WebView para reproducir YouTube aquí")
            return
        }
        ServicioMusica.interrumpir()
        video = panel
        scroll.visibility = GONE
        addView(panel, LayoutParams(-1, 0, 1f))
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
            if (lista in listOf("YouTube", "TikTok")) { buscarYouTube(); return@setOnEditorActionListener true }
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
        seleccionar(Catalogos.AUDIUS)
    }

    private fun buscarYouTube() {
        if (ServicioMusica.enLlamada) return Ui.aviso(a, "Termina la llamada para escuchar música")
        cerrarVideo()
        ServicioMusica.interrumpir()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(buscar.windowToken, 0)
        buscar.clearFocus()
                val consulta = buscar.text.toString().trim()
                val tiktok = lista == "TikTok"
                val hosts = if (tiktok) setOf("www.tiktok.com", "tiktok.com", "m.tiktok.com") else setOf("m.youtube.com", "www.youtube.com", "youtube.com", "consent.youtube.com", "consent.google.com")
                val web = android.webkit.WebView(a)
                web.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    mediaPlaybackRequiresUserGesture = true
                    if (tiktok) {
                        userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
                        useWideViewPort = true
                        loadWithOverviewMode = false
                        builtInZoomControls = false
                        displayZoomControls = false
                    }
                }
                val escudoPrefs = a.getSharedPreferences("asuna_browser", 0)
                val escudoActivo = escudoPrefs.getBoolean("escudo", true)
                val bloqueos = java.util.concurrent.atomic.AtomicInteger(0)
                val limpiarPagina = """
                    (() => {
                        if (window.__asunaClean) return;
                        window.__asunaClean = true;
                        const limpiar = () => {
                            const selectors = ${if (tiktok) "'[data-e2e=app-download-banner], [data-e2e=bottom-banner]'" else "'ytm-app-promo, ytm-companion-ad-renderer, ytm-promoted-sparkles-web-renderer, ytm-display-ad-renderer, ytm-in-feed-ad-layout-renderer, ytm-ad-slot-renderer, ytd-ad-slot-renderer, ytd-promoted-sparkles-web-renderer, ytd-display-ad-renderer, ytd-in-feed-ad-layout-renderer'"};
                            if ($escudoActivo) {
                                if (!document.getElementById('asuna-ad-css')) {
                                    const css = document.createElement('style');
                                    css.id = 'asuna-ad-css';
                                    css.textContent = selectors + '{display:none!important}';
                                    (document.head || document.documentElement).appendChild(css);
                                }
                                document.querySelectorAll(selectors).forEach(e => e.style.setProperty('display','none','important'));
                                document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button').forEach(b => { if (b.getClientRects().length && !b.disabled) b.click(); });
                            }
                            if ($tiktok) {
                                let viewport = document.querySelector('meta[name="viewport"]');
                                if (!viewport) { viewport = document.createElement('meta'); viewport.name = 'viewport'; document.head.appendChild(viewport); }
                                const fit = 'width=device-width, initial-scale=1';
                                if (viewport.content !== fit) viewport.content = fit;
                                if (!document.getElementById('asuna-fit')) {
                                    const style = document.createElement('style');
                                    style.id = 'asuna-fit';
                                    style.textContent = 'html,body{max-width:100vw;overflow-x:hidden} video{max-width:100%;max-height:100%;object-fit:contain}';
                                    document.head.appendChild(style);
                                }
                                document.querySelectorAll('[role=dialog], [aria-modal=true]').forEach(d => {
                                    const t = (d.innerText || '').toLowerCase();
                                    if (/abrir tiktok|open tiktok|disfruta de una experiencia completa/.test(t)) {
                                        const close = d.querySelector('button[aria-label*="Close"], button[aria-label*="Cerrar"], [data-e2e*="close"]');
                                        if (close) close.click();
                                    }
                                });
                            }
                        };
                        limpiar();
                        let pendiente = false;
                        new MutationObserver(() => { if (!pendiente) { pendiente = true; setTimeout(() => { pendiente = false; limpiar(); }, 250); } }).observe(document.documentElement, {childList:true, subtree:true});
                    })();
                """.trimIndent()
                android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web, !escudoPrefs.getBoolean("escudo", true))
                web.webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldInterceptRequest(view: android.webkit.WebView, req: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                        if (escudoPrefs.getBoolean("escudo", true) && !req.isForMainFrame && AsunaBrowser.bloqueadaUrl(req.url.toString())) {
                            bloqueos.incrementAndGet()
                            return android.webkit.WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                        }
                        return null
                    }
                    override fun onPageFinished(v: android.webkit.WebView, url: String) {
                        super.onPageFinished(v, url)
                        if (android.net.Uri.parse(url).host in hosts) v.evaluateJavascript(limpiarPagina, null)
                    }
                    override fun shouldOverrideUrlLoading(v: android.webkit.WebView, req: android.webkit.WebResourceRequest): Boolean {
                        val u = req.url
                        return u.scheme != "https" || (req.isForMainFrame && u.host !in hosts)
                    }
                }
                web.webChromeClient = android.webkit.WebChromeClient()
        webMusica = web
        scroll.visibility = GONE
        val acento = if (tiktok) 0xFF25F4EE.toInt() else 0xFFFF0033.toInt()
        val marco = LinearLayout(a).apply {
            orientation = VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF101014.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), acento)
            }
            clipToOutline = true
            setPadding(dp(3), dp(2), dp(3), dp(3))
            addView(Ui.fila(a).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(Ui.texto(a, if (tiktok) "♫  TikTok" else "▶  YouTube", 18f, acento, true), LayoutParams(0, -2, 1f))
                addView(accion(if (escudoPrefs.getBoolean("escudo", true)) "Escudo ✓" else "Escudo") {
                    val activo = !escudoPrefs.getBoolean("escudo", true)
                    escudoPrefs.edit().putBoolean("escudo", activo).apply()
                    buscarYouTube()
                })
                addView(accion("Info") { Ui.aviso(a, "Solicitudes bloqueadas: " + bloqueos.get()) })
                addView(accion("Cerrar") { cerrarVideo() })
            })
            addView(web, LayoutParams(-1, 0, 1f))
            addView(View(a).apply {
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    if (tiktok) intArrayOf(acento, 0xFF29252F.toInt(), 0xFFFE2C55.toInt()) else intArrayOf(acento, 0xFF29252F.toInt(), acento)
                )
            }, LayoutParams(-1, dp(2)).apply { topMargin = dp(6) })
        }
        marcoWeb = marco
        addView(marco, LayoutParams(-1, 0, 1f).apply { topMargin = dp(2); bottomMargin = dp(2) })
        web.loadUrl(if (tiktok) {
            if (consulta.isBlank()) "https://www.tiktok.com/" else "https://www.tiktok.com/search?q=" + android.net.Uri.encode(consulta)
        } else if (consulta.isBlank()) "https://m.youtube.com/" else "https://m.youtube.com/results?search_query=" + android.net.Uri.encode(consulta))
    }

    private fun listas() = prefs.all.keys.filter { it.startsWith("lista:") }.sorted()
    private fun leer(key: String) = prefs.getStringSet(key, emptySet()).orEmpty()
    private fun seleccionar(key: String) {
        lista = key
        buscar.hint = if (key == Catalogos.RADIO) "Buscar emisora" else "Canción, artista o álbum"
        plataformas.removeAllViews()
        val web = key in listOf("TikTok", "YouTube")
        for ((k, titulo) in listOf(Catalogos.AUDIUS to "♫ Música", "TikTok" to "♫ TikTok", "YouTube" to "▶ YouTube")) {
            val elegido = if (k == Catalogos.AUDIUS) !web else key == k
            val acento = when(k) { "TikTok" -> 0xFF25F4EE.toInt(); "YouTube" -> 0xFFFF4141.toInt(); else -> Ui.ROSA }
            plataformas.addView(Ui.texto(a, titulo, 13f, if (elegido && k != Catalogos.AUDIUS) acento else Ui.TEXTO, true).apply {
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
        for (k in listOf("", "fav", "local", Catalogos.RADIO, Catalogos.LIBRE) + listas()) {
            val nombre = when (k) {
                Catalogos.AUDIUS -> "Música"
                "" -> "Explorar"
                "local" -> "Mi música"
                "fav" -> "♥ Favoritos"
                else -> k.removePrefix("lista:")
            }
            filtros.addView(accion(nombre, k == lista) { seleccionar(k) })
        }
        filtros.addView(accion("＋ Lista") { crear(null) })
        actualizar()
        if (web) buscarYouTube()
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
        if (lista in listOf("YouTube", "TikTok")) { resultados.addView(accion(if (lista == "TikTok") "▶ Abrir TikTok" else "▶ Buscar canciones", true) { buscarYouTube() }); if (lista == "YouTube") {
            resultados.addView(accion("Escuchar en Audius") { seleccionar(Catalogos.AUDIUS) })
        }; scroll.adapter = object : BaseAdapter() { override fun getCount() = 0; override fun getItem(position: Int): Any? = null; override fun getItemId(position: Int) = position.toLong(); override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View = View(a) }; return }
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
        val idVideo = if (lista.isEmpty()) BusquedaYouTube.videoId(q) else null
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
        if (lista == Catalogos.AUDIUS && q.isBlank()) {
            resultados.addView(Ui.texto(a, "Descubre música", 24f, Ui.TEXTO, true).apply {
                setPadding(0, dp(14), 0, dp(4))
            })
            resultados.addView(Ui.texto(a, "Tendencias · Escucha sin anuncios añadidos por Asuna", 13f, Ui.GRIS))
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
                seleccionar("")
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

    private fun creditos() = Ui.texto(a, "Audius · Radio Browser\nIncompetech · Kevin MacLeod · CC BY 4.0", 12f, Ui.GRIS).apply {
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
