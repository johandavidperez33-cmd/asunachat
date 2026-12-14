package com.asuna.chat

import android.app.Activity
import android.view.View
import android.webkit.*
import android.widget.LinearLayout
import android.widget.ProgressBar

/** Reproductor de enlaces explícitos dentro de la pestaña Música. */
internal class PanelYouTube(
    private val a: Activity, private val id: String, cerrar: () -> Unit
) : LinearLayout(a) {
    private val web = WebView(a)
    private val progreso = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal)
    private val aviso = Ui.texto(a, "No se pudo cargar YouTube. Toca para reintentar.", 14f)
    init {
        orientation = VERTICAL
        addView(Ui.boton(a, "Cerrar vídeo", false) { cerrar() })
        addView(progreso, LayoutParams(-1, Ui.dp(a, 3)))
        aviso.visibility = GONE
        aviso.setOnClickListener { reproducir() }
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
                if (req.hasGesture()) Ui.aviso(a, "Este enlace no está disponible dentro de Asuna Music")
                return true
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                if (req.isForMainFrame) aviso.visibility = VISIBLE
            }
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, response: WebResourceResponse) {
                if (req.isForMainFrame) aviso.visibility = VISIBLE
            }
        }
        reproducir()
    }

    private fun reproducir() {
        if (ServicioMusica.enLlamada || !id.matches(Regex("[A-Za-z0-9_-]{11}"))) return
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

    fun liberar() {
        web.stopLoading()
        removeView(web)
        web.destroy()
    }
}
