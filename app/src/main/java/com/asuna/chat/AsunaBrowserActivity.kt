package com.asuna.chat

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.ProgressBar

class AsunaBrowserActivity : Activity() {
    private var navegador: WebView? = null
    @Volatile private var escudo = true

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = getSharedPreferences("asuna_browser", MODE_PRIVATE)
        escudo = prefs.getBoolean("escudo", true)
        val panel = Ui.columna(this, 0).apply { setBackgroundColor(Ui.FONDO) }
        val fila = Ui.fila(this)
        val campo = Ui.campo(this, "Buscar o escribir URL").apply {
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
        }
        fun control(t: String, desc: String, accion: (View) -> Unit) {
            fila.addView(Ui.texto(this, t, 23f).apply {
                contentDescription = desc
                gravity = Gravity.CENTER
                setOnClickListener(accion)
            }, LayoutParams(Ui.dp(this, 46), Ui.dp(this, 54)))
        }
        val web = runCatching { WebView(this) }.getOrNull()
        if (web == null) {
            Ui.aviso(this, "Actualiza Android System WebView para usar Asuna Browser")
            finish()
            return
        }
        navegador = web
        val inicio = Ui.texto(this, "Asuna Browser", 28f, Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER
        }
        fun ir() {
            val url = AsunaBrowser.destino(campo.text.toString())
                ?: return Ui.aviso(this, "Escribe una búsqueda o una dirección HTTPS válida")
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0)
            campo.clearFocus()
            web.loadUrl(url)
        }
        campo.setOnEditorActionListener { _, _, _ -> ir(); true }
        control("‹", "Volver") { onBackPressed() }
        fila.addView(campo, LayoutParams(0, -2, 1f))
        control("→", "Ir") { ir() }
        control("⋮", "Menú de Asuna Browser") { ancla ->
            PopupMenu(this, ancla).apply {
                val url = web.url?.takeIf(AsunaBrowser::segura)
                fun opcion(nombre: String, tarea: () -> Unit) {
                    menu.add(nombre).setOnMenuItemClickListener { tarea(); true }
                }
                opcion(if (escudo) "Escudo activo · Desactivar" else "Escudo desactivado · Activar") {
                    escudo = !escudo
                    prefs.edit().putBoolean("escudo", escudo).apply()
                    CookieManager.getInstance().setAcceptThirdPartyCookies(web, !escudo)
                    web.reload()
                }
                if (web.canGoForward()) opcion("Adelante") { web.goForward() }
                if (url != null) {
                    opcion("Recargar") { web.reload() }
                    opcion("Copiar enlace") {
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Asuna Browser", url))
                        Ui.aviso(this@AsunaBrowserActivity, "Enlace copiado")
                    }
                    opcion("Compartir enlace") {
                        val compartir = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                        startActivity(Intent.createChooser(compartir, "Compartir enlace"))
                    }
                    opcion("Abrir en otra aplicación") {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            .onFailure { Ui.aviso(this@AsunaBrowserActivity, "No hay navegador disponible") }
                    }
                }
                opcion("Cerrar Asuna Browser") { finish() }
                show()
            }
        }
        panel.addView(fila)
        val progreso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.GONE }
        panel.addView(progreso, LayoutParams(-1, Ui.dp(this, 3)))
        panel.addView(inicio, LayoutParams(-1, 0, 1f))
        web.visibility = View.GONE
        panel.addView(web, LayoutParams(-1, 0, 1f))
        setContentView(panel)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, !escudo)
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, n: Int) {
                progreso.progress = n
                progreso.visibility = if (n == 100) View.GONE else View.VISIBLE
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (escudo && !req.isForMainFrame && AsunaBrowser.bloqueada(req.url.host.orEmpty()))
                    return WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean =
                !AsunaBrowser.segura(req.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                inicio.visibility = View.GONE
                view.visibility = View.VISIBLE
                campo.clearFocus()
                campo.setText(url)
                campo.setSelection(0)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, reload: Boolean) {
                if (!campo.hasFocus()) { campo.setText(url); campo.setSelection(0) }
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                if (req.isForMainFrame) Ui.aviso(this@AsunaBrowserActivity, "No se pudo abrir la página")
            }
        }
        if (state != null && web.restoreState(state) != null) {
            inicio.visibility = View.GONE
            web.visibility = View.VISIBLE
            campo.setText(web.url)
        } else {
            intent.getStringExtra("url")?.takeIf(AsunaBrowser::segura)?.let { web.loadUrl(it) }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        navegador?.saveState(out)
        super.onSaveInstanceState(out)
    }

    override fun onBackPressed() {
        val web = navegador
        if (web != null && web.canGoBack()) web.goBack() else finish()
    }
    override fun onPause() { navegador?.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); navegador?.onResume() }
    override fun onDestroy() {
        navegador?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        navegador = null
        super.onDestroy()
    }
}
