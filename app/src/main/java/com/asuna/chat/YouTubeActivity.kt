package com.asuna.chat

import android.app.Activity
import android.view.View
import android.webkit.*
import android.widget.LinearLayout
import android.widget.ProgressBar

/** Buscador oficial y reproductor visible dentro de la pestaña Música. */
internal class PanelYouTube(
    private val a: Activity, consulta: String, musica: Boolean, cerrar: () -> Unit
) : LinearLayout(a) {
    private val web = WebView(a)
    private val busqueda = BusquedaYouTube.url(consulta, musica)
    private val progreso = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal)
    private val aviso = Ui.texto(a, "No se pudo cargar YouTube. Toca para reintentar.", 14f)
    private var actual: String? = null
    private var liberado = false

    init {
        orientation = VERTICAL
        addView(Ui.fila(a).apply {
            addView(Ui.boton(a, "‹ Resultados", false) { resultados() }, LayoutParams(0, -2, 1f))
            addView(Ui.boton(a, "Cerrar", false) { cerrar() }, LayoutParams(-2, -2))
        })
        addView(progreso, LayoutParams(-1, Ui.dp(a, 3)))
        aviso.visibility = GONE
        aviso.setOnClickListener { actual?.let { reproducir(it) } ?: resultados() }
        addView(aviso)
        addView(web, LayoutParams(-1, 0, 1f))
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, n: Int) {
                progreso.progress = n
                progreso.visibility = if (n == 100) View.INVISIBLE else View.VISIBLE
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (!req.isForMainFrame) return u.scheme != "https"
                val id = BusquedaYouTube.videoId(u.toString())
                if (id != null) {
                    if (id != actual) reproducir(id)
                    return true
                }
                if (actual == null && BusquedaYouTube.integrada(u.scheme, u.host)) return false
                if (req.hasGesture()) Ui.aviso(a, "Este enlace no está disponible dentro de Asuna Music")
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, reload: Boolean) {
                // YouTube también cambia el vídeo sin recargar la página.
                if (actual != null) return
                val id = BusquedaYouTube.videoId(url) ?: return
                view.post { if (!liberado && actual == null && web.url == url) reproducir(id) }
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                if (req.isForMainFrame) aviso.visibility = VISIBLE
            }
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, response: WebResourceResponse) {
                if (req.isForMainFrame) aviso.visibility = VISIBLE
            }
        }
        BusquedaYouTube.videoId(consulta)?.let { reproducir(it) } ?: resultados()
    }

    private fun resultados() {
        actual = null
        aviso.visibility = GONE
        web.loadUrl(busqueda)
    }

    private fun reproducir(id: String) {
        if (liberado || ServicioMusica.enLlamada) return
        actual = id
        aviso.visibility = GONE
        // Identidad de la aplicación para el Referer del reproductor de YouTube.
        val base = "https://${a.packageName}/"
        val html = """
            <!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>body{margin:0;background:#101010}iframe{border:0;width:100%;height:100vh;min-height:200px}</style>
            <iframe title="YouTube" src="https://www.youtube.com/embed/$id?playsinline=1&amp;fs=0"
                allow="encrypted-media; picture-in-picture"></iframe>
        """.trimIndent()
        web.loadDataWithBaseURL(base, html, "text/html", "UTF-8", null)
    }

    fun atras(): Boolean {
        if (actual == null) return false
        resultados()
        return true
    }

    fun liberar() {
        liberado = true
        web.stopLoading()
        removeView(web)
        web.destroy()
    }
}
