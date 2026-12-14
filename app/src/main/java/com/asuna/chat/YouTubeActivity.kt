package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.LinearLayout
import android.widget.ProgressBar

/** Página oficial en primer plano. No se extraen resultados ni audio. */
class YouTubeActivity : Activity() {
    private var web: WebView? = null
    private lateinit var consulta: String
    private var musica = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        consulta = intent.getStringExtra("consulta").orEmpty().trim()
        if (consulta.isEmpty()) { finish(); return }
        musica = state?.getBoolean("musica") ?: intent.getBooleanExtra("musica", false)
        val panel = Ui.columna(this, 0).apply { setBackgroundColor(Ui.FONDO) }
        val barra = Ui.fila(this)
        fun boton(t: String, accion: () -> Unit) = Ui.texto(this, t, 14f, Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { accion() }
            barra.addView(this, LinearLayout.LayoutParams(0, Ui.dp(context, 52), 1f))
        }
        boton("‹ Asuna") { finish() }
        fun alternativo() = if (musica) "YouTube" else "YT Music"
        val cambiar = boton(alternativo()) {
            musica = !musica
            cargar()
        }
        boton("Abrir app ↗") { externo(direccion()) }
        panel.addView(barra)
        val progreso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        panel.addView(progreso, LinearLayout.LayoutParams(-1, Ui.dp(this, 3)))
        val aviso = Ui.texto(this, "No se pudo cargar la página. Toca para reintentar o usa Abrir app.", 15f).apply {
            gravity = Gravity.CENTER
            setPadding(18, 24, 18, 24)
            visibility = View.GONE
            setOnClickListener { cargar() }
        }
        panel.addView(aviso)
        setContentView(panel)
        val vista = runCatching { WebView(this) }.getOrNull()
        if (vista == null) { externo(direccion()); finish(); return }
        web = vista
        panel.addView(vista, LinearLayout.LayoutParams(-1, 0, 1f))
        vista.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
        }
        vista.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, n: Int) {
                progreso.progress = n
                progreso.visibility = if (n == 100) View.INVISIBLE else View.VISIBLE
            }
        }
        vista.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                cambiar.text = alternativo()
                aviso.visibility = View.GONE
            }
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (!req.isForMainFrame) return u.scheme != "https"
                if (BusquedaYouTube.integrada(u.scheme, u.host)) return false
                if (req.hasGesture() && u.scheme == "https") externo(u.toString())
                else aviso.visibility = View.VISIBLE
                return true
            }
            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                if (req.isForMainFrame) aviso.visibility = View.VISIBLE
            }
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, response: WebResourceResponse) {
                if (req.isForMainFrame) aviso.visibility = View.VISIBLE
            }
        }
        cargar()
    }

    private fun direccion() = BusquedaYouTube.url(consulta, musica)
    private fun cargar() { web?.loadUrl(direccion()) }

    private fun externo(url: String) {
        val enlace = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        if (url == direccion()) {
            val paquete = if (musica) "com.google.android.apps.youtube.music" else "com.google.android.youtube"
            if (runCatching { startActivity(Intent(enlace).setPackage(paquete)) }.isSuccess) return
        }
        runCatching { startActivity(enlace) }.onFailure { Ui.aviso(this, "No hay navegador disponible") }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("musica", musica)
        super.onSaveInstanceState(out)
    }

    override fun onBackPressed() {
        val vista = web
        if (vista != null && vista.canGoBack()) vista.goBack() else finish()
    }

    override fun onPause() { web?.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); web?.onResume() }
    override fun onDestroy() {
        web?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        web = null
        super.onDestroy()
    }
}
