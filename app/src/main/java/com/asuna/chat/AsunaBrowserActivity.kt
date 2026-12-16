package com.asuna.chat

import android.app.Activity
import androidx.core.widget.doAfterTextChanged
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
    private var salirBusqueda: (() -> Boolean)? = null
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
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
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
        val auto = getSystemService(android.view.autofill.AutofillManager::class.java)
        fun aplicarAuto() {
            web.importantForAutofill = if (prefs.getBoolean("auto",true))
                View.IMPORTANT_FOR_AUTOFILL_YES else View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        aplicarAuto()
        fun claves() {
            val activo = prefs.getBoolean("auto",true)
            val listo = auto?.isEnabled == true
            android.app.AlertDialog.Builder(this)
                .setTitle("Contraseñas y autocompletado")
                .setMessage((if (!activo) "Desactivado en Asuna" else if (listo) "Gestor de Android activo" else "Selecciona un gestor en Android") +
                    "\n\nEn sitios compatibles, completa el formulario y confirma el guardado cuando tu gestor lo ofrezca. Asuna no guarda tus contraseñas. Comprueba el dominio antes de rellenar.")
                .setPositiveButton("Configurar Android") { _,_ ->
                    val i = Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,Uri.parse("package:$packageName"))
                    runCatching { startActivity(i) }.onFailure {
                        runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
                            .onFailure { Ui.aviso(this,"Busca Autocompletar en Ajustes de Android") }
                    }
                }
                .setNeutralButton(if(activo) "Desactivar" else "Activar") { _,_ ->
                    if (activo) auto?.cancel()
                    prefs.edit().putBoolean("auto",!activo).apply()
                    aplicarAuto()
                }.setNegativeButton("Cerrar",null).show()
        }
        val motores = arrayOf("Google","DuckDuckGo","Bing")
        fun motor() = prefs.getInt("motor",0).coerceIn(0,2)
        val tamanos = intArrayOf(85,100,115,130,150,175,200)
        fun ajustes() {
            val js = prefs.getBoolean("js",true)
            val imagenes = prefs.getBoolean("imagenes",true)
            val terceros = prefs.getBoolean("terceros",false)
            fun marca(v:Boolean) = if(v) "Sí" else "No"
            val filas = arrayOf("Contraseñas y autocompletado","Buscador · "+motores[motor()],
                "Tamaño del texto · "+web.settings.textZoom+" %",
                "Mostrar imágenes · "+marca(imagenes),"JavaScript · "+marca(js),
                "Cookies de terceros · "+marca(terceros),"Limpiar caché web")
            android.app.AlertDialog.Builder(this).setTitle("Ajustes del navegador").setItems(filas) { _,i ->
                when(i) {
                    0 -> claves()
                    1 -> android.app.AlertDialog.Builder(this).setTitle("Buscador")
                        .setSingleChoiceItems(motores,motor()) { d,k -> prefs.edit().putInt("motor",k).apply(); d.dismiss() }.show()
                    2 -> android.app.AlertDialog.Builder(this).setTitle("Tamaño del texto")
                        .setSingleChoiceItems(tamanos.map { "$it %" }.toTypedArray(),tamanos.indexOf(web.settings.textZoom)) { d,k ->
                            web.settings.textZoom=tamanos[k]
                            prefs.edit().putInt("zoom",tamanos[k]).apply()
                            d.dismiss()
                        }.show()
                    3 -> { prefs.edit().putBoolean("imagenes",!imagenes).apply(); web.settings.loadsImagesAutomatically=!imagenes; web.reload() }
                    4 -> { prefs.edit().putBoolean("js",!js).apply(); web.settings.javaScriptEnabled=!js; web.reload() }
                    5 -> { prefs.edit().putBoolean("terceros",!terceros).apply(); CookieManager.getInstance().setAcceptThirdPartyCookies(web,!terceros); web.reload() }
                    6 -> android.app.AlertDialog.Builder(this).setTitle("¿Limpiar caché web?")
                        .setMessage("Borra los recursos web temporales de la aplicación. Conserva las cookies y los favoritos.")
                        .setPositiveButton("Limpiar") { _,_ -> web.clearCache(true); Ui.aviso(this,"Caché web limpia") }
                        .setNegativeButton("Cancelar",null).show()
                }
            }.setNegativeButton("Cerrar",null).show()
        }
        fun guardados() = prefs.getStringSet("favoritos",emptySet()).orEmpty().filter(AsunaBrowser::segura).toMutableSet()
        fun alternar(url:String) {
            val f=guardados()
            val quitar=f.remove(url)
            if (!quitar) f.add(url)
            prefs.edit().putStringSet("favoritos",f).apply()
            Ui.aviso(this,if(quitar) "Favorito eliminado" else "Favorito guardado")
        }
        fun favoritos() {
            val f=guardados().sorted().toTypedArray()
            if(f.isEmpty()) return Ui.aviso(this,"Abre una página y elige Guardar favorito en el menú")
            android.app.AlertDialog.Builder(this).setTitle("Favoritos").setItems(f) { _,i ->
                android.app.AlertDialog.Builder(this).setMessage(f[i]).setPositiveButton("Abrir") { _,_ -> web.loadUrl(f[i]) }
                    .setNeutralButton("Eliminar") { _,_ -> alternar(f[i]) }.setNegativeButton("Cancelar",null).show()
            }.show()
        }
        val barra = Ui.fila(this).apply { visibility=View.GONE; gravity=Gravity.CENTER_VERTICAL }
        val termino=Ui.campo(this,"Buscar aquí").apply {
            setSingleLine()
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions=EditorInfo.IME_ACTION_SEARCH
        }
        val cuenta=Ui.texto(this,"",12f,Ui.GRIS)
        barra.addView(termino,LayoutParams(0,-2,1f))
        barra.addView(cuenta)
        fun cerrarBusqueda(){
            barra.visibility=View.GONE
            termino.clearFocus()
            termino.setText("")
            web.clearMatches()
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(termino.windowToken,0)
        }
        fun flecha(t:String,nombre:String,accion:()->Unit){
            barra.addView(Ui.texto(this,t,21f).apply {
                gravity=Gravity.CENTER
                contentDescription=nombre
                setOnClickListener { accion() }
            },LayoutParams(Ui.dp(this,44),Ui.dp(this,48)))
        }
        flecha("↑","Anterior"){web.findNext(false)}
        flecha("↓","Siguiente"){web.findNext(true)}
        flecha("×","Cerrar búsqueda"){cerrarBusqueda()}
        termino.doAfterTextChanged { if(it.isNullOrEmpty()){web.clearMatches(); cuenta.text=""} else web.findAllAsync(it.toString()) }
        termino.setOnEditorActionListener { _,_,_ -> web.findNext(true); true }
        web.setFindListener { i,n,fin -> if(fin) cuenta.text=if(n==0) "0/0" else "${i+1}/$n" }
        salirBusqueda = { if(barra.visibility==View.VISIBLE){cerrarBusqueda();true} else false }
        val inicio = Ui.texto(this, "Asuna Browser", 28f, Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER
        }
        fun ir() {
            val url = AsunaBrowser.destino(campo.text.toString())
                ?: return Ui.aviso(this, "Escribe una búsqueda o una dirección HTTPS válida")
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0)
            campo.clearFocus()
            val texto=campo.text.toString().trim()
            val consulta=texto.none { it.isWhitespace() } && ('.' in texto.substringBefore('/') || texto.startsWith("https:",true))
            val destino=if(consulta) url else when(motor()){
                1 -> "https://duckduckgo.com/?q="+Uri.encode(texto)
                2 -> "https://www.bing.com/search?q="+Uri.encode(texto)
                else -> url
            }
            web.loadUrl(destino)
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
                opcion("Ajustes del navegador") { ajustes() }
                opcion("Contraseñas y autocompletado") { claves() }
                opcion("Favoritos") { favoritos() }
                if(url!=null) {
                    opcion(if(url in guardados()) "Quitar favorito" else "Guardar favorito") {
                        if(url in guardados()) alternar(url) else android.app.AlertDialog.Builder(this@AsunaBrowserActivity)
                            .setTitle("Guardar enlace en este dispositivo")
                            .setMessage(url+"\n\nEvita guardar enlaces con códigos de acceso.")
                            .setPositiveButton("Guardar") { _,_ -> alternar(url) }.setNegativeButton("Cancelar",null).show()
                    }
                    opcion("Buscar en la página") {
                        barra.visibility=View.VISIBLE
                        termino.requestFocus()
                        termino.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(termino,InputMethodManager.SHOW_IMPLICIT) }
                    }
                    if(auto?.isEnabled==true && prefs.getBoolean("auto",true)) opcion("Solicitar guardado al gestor") {
                        auto.commit()
                        Ui.aviso(this@AsunaBrowserActivity,"El gestor decide si hay datos compatibles para guardar")
                    }
                }
                opcion(if (escudo) "Escudo activo · Desactivar" else "Escudo desactivado · Activar") {
                    escudo = !escudo
                    prefs.edit().putBoolean("escudo", escudo).apply()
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
        panel.addView(barra)
        val progreso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.GONE }
        panel.addView(progreso, LayoutParams(-1, Ui.dp(this, 3)))
        panel.addView(inicio, LayoutParams(-1, 0, 1f))
        web.visibility = View.GONE
        panel.addView(web, LayoutParams(-1, 0, 1f))
        setContentView(panel)
        web.settings.apply {
            javaScriptEnabled = prefs.getBoolean("js",true)
            loadsImagesAutomatically = prefs.getBoolean("imagenes",true)
            textZoom = prefs.getInt("zoom",100)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, prefs.getBoolean("terceros",false))
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, n: Int) {
                progreso.progress = n
                progreso.visibility = if (n == 100) View.GONE else View.VISIBLE
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (escudo && !req.isForMainFrame && AsunaBrowser.bloqueadaUrl(req.url.toString()))
                    return WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean =
                !AsunaBrowser.segura(req.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if(barra.visibility==View.VISIBLE) cerrarBusqueda()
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
        if (salirBusqueda?.invoke()==true) return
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
        salirBusqueda = null
        navegador = null
        super.onDestroy()
    }
}
