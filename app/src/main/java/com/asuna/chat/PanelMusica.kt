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
        colaVideo.shutdownNow()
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

    private fun <T> consultarConReintento(buscar:()->T):T {
        try { return buscar() } catch(e:Exception) {
            val temporal=generateSequence<Throwable>(e){it.cause}.take(8).any {
                it is java.net.SocketException || it is java.net.SocketTimeoutException || it is java.net.UnknownHostException
            }
            if(!temporal || Thread.currentThread().isInterrupted) throw e
            Thread.sleep(950)
            return buscar()
        }
    }
    private fun cargar(n: Int) {
        pendiente = false
        val turno = ++generacion
        val consulta = buscar.text.toString().trim()
        val fuente = if (lista == "YouTube") lista else Catalogos.fuente(lista, consulta) ?: return
        estado = "Buscando en $fuente…"
        hayMas = false
        pintar()
        solicitud?.cancel(true)
        solicitud = ejecutor.submit {
            val r = runCatching { consultarConReintento {
                if (fuente != "YouTube") Catalogos.consultar(fuente, consulta, n)
                else BusquedaYouTube.videoId(consulta)?.let {
                    listOf(Pista("https://www.youtube.com/watch?v=$it", "Reproducir video", "YouTube", "Video"))
                } ?: MotorCanciones.videos(consulta)
            } }
            a.runOnUiThread {
                if (turno != generacion || a.isDestroyed) return@runOnUiThread
                val nuevas = r.getOrNull().orEmpty().filter { p -> red.none { it.url == p.url } }
                red.addAll(nuevas)
                pagina = n
                hayMas = fuente != "YouTube" && nuevas.isNotEmpty() && ((consulta.isBlank() && n < 4))
                estado = when {
                    r.isFailure -> "No se pudo consultar $fuente" + (r.exceptionOrNull()?.let { e -> " · " + (e.message?.take(60) ?: e.javaClass.simpleName) } ?: "")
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
    private var vistaWeb: android.webkit.WebView? = null
    private val colaVideo=java.util.concurrent.Executors.newSingleThreadExecutor()
    private var tareaVideo: java.util.concurrent.Future<*>? = null
    private var compacta=false
    private var pausada=false
    private var barraMini: View?=null
    private fun continuarVideo() {
        val web=vistaWeb ?: return
        web.post {
            if (vistaWeb===web && !plegado && !pausada && web.isShown && !ServicioMusica.enLlamada)
                web.evaluateJavascript("if(window.repro && window.repro.playVideo) window.repro.playVideo()",null)
        }
    }
    var volverAMusica: (() -> Unit)?=null
    private val anteriores=mutableMapOf<View,Int>()

    var reservarBarra: ((Boolean)->Unit)?=null
    private var plegado=false
    private var asa:View?=null
    private var posX=0f
    private var posY=0f
    private fun ubicar(){
        val zona=parent as? View ?: return
        if(plegado || !compacta || panelVideo==null) {translationX=0f; translationY=0f; return}
        translationX=posX.coerceIn((width+dp(12)-zona.width).coerceAtMost(0).toFloat(),0f)
        translationY=posY.coerceIn(0f,(zona.height-height-dp(92)).coerceAtLeast(0).toFloat())
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun agarrar(v:View) {
        var dx=0f
        var dy=0f
        var x0=0f
        var y0=0f
        v.setOnTouchListener { _,e ->
            when(e.actionMasked){
                android.view.MotionEvent.ACTION_DOWN -> {
                    x0=e.rawX; y0=e.rawY; dx=translationX; dy=translationY
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    posX=dx+e.rawX-x0; posY=dy+e.rawY-y0
                    ubicar()
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if(kotlin.math.abs(e.rawX-x0)+kotlin.math.abs(e.rawY-y0)<dp(6)) v.performClick()
                }
            }
            true
        }
    }
    fun mostrarPestana(enMusica:Boolean) {
        val marco=panelVideo
        compacta=!enMusica
        if(enMusica) plegado=false
        val lp=layoutParams as? FrameLayout.LayoutParams ?: return
        if(compacta && marco!=null) {
            for (i in 0 until childCount) {
                val v=getChildAt(i)
                if(v!==marco && v!==scroll) {
                    if(v !in anteriores) anteriores[v]=v.visibility
                    v.visibility=GONE
                }
            }
            setPadding(0,0,0,0)
            lp.gravity=Gravity.TOP or Gravity.END
            lp.width=if(plegado) -1 else dp(208)
            lp.height=if(plegado) dp(52) else dp(244)
            if(plegado) lp.setMargins(dp(12),dp(2),dp(12),0) else lp.setMargins(dp(6),dp(4),dp(6),0)
            elevation=dp(5).toFloat()
        } else {
            anteriores.forEach { (v,vis) -> v.visibility=vis }
            anteriores.clear()
            val yt=lista=="YouTube"
            setPadding(dp(if(yt) 4 else 14),0,dp(if(yt) 4 else 10),dp(if(yt) 2 else 8))
            lp.gravity=Gravity.TOP
            lp.width=-1
            lp.height=-1
            lp.setMargins(0,0,0,dp(84))
            elevation=0f
            translationX=0f; translationY=0f
        }
        layoutParams=lp
        reservarBarra?.invoke(compacta && plegado && marco!=null)
        if(plegado) vistaWeb?.evaluateJavascript("if(window.repro && window.repro.pauseVideo) window.repro.pauseVideo()",null)
        marco?.let {
            for(j in 0 until it.childCount) {
                val v=it.getChildAt(j)
                val ver=when {
                    !compacta -> v!==barraMini && v!==asa
                    plegado -> v===barraMini
                    else -> v===vistaWeb || v===asa
                }
                v.visibility=if(ver) VISIBLE else GONE
            }
        }
        visibility=if(enMusica || marco!=null) VISIBLE else GONE
        post { ubicar() }
    }

    fun pausarWeb(){
        pausada=true
        vistaWeb?.let {
            it.evaluateJavascript("window.enPausa=true;if(window.repro && window.repro.pauseVideo) window.repro.pauseVideo()",null)
            it.onPause()
        }
    }

    fun regresarWeb(){
        pausada=false
        vistaWeb?.let {
            it.onResume()
            it.evaluateJavascript("window.enPausa=false",null)
        }
    }

    fun cerrarVideo(): Boolean {
        val panel = panelVideo ?: return false
        panelVideo = null
        tareaVideo?.cancel(true)
        tareaVideo = null
        vistaWeb?.let {
            panel.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        vistaWeb=null
        barraMini=null
        asa=null
        plegado=false
        removeView(panel)
        mostrarPestana(!compacta)
        scroll.visibility = VISIBLE
        return true
    }

    private fun youtube(id:String) = reproducir(listOf(Pista("asuna-music://video/$id","YouTube","","Video")),0)

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun reproducir(cola:List<Pista>, i:Int) {
        if(i !in cola.indices) return
        cerrarVideo()
        if(ServicioMusica.enLlamada) return Ui.aviso(a,"Termina la llamada para reproducir")
        mini.detenerAudio()
        reproducirVideo(cola,i)
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun reproducirVideo(cola:List<Pista>,i:Int,segundoInicial:Int=0) {
        var ultimoSegundo=segundoInicial
        val pista=cola.getOrNull(i) ?: return
        buscar.clearFocus()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(buscar.windowToken,0)
        val marco=LinearLayout(a).apply { orientation=VERTICAL }
        panelVideo=marco
        val cabecera=Ui.fila(a).apply {
            gravity=Gravity.CENTER_VERTICAL
            background=Ui.fondo(Ui.PANEL2,dp(12).toFloat())
            val mango=Ui.texto(a,"⠿  "+pista.titulo,12f,Ui.TEXTO,true).apply {
                setSingleLine()
                ellipsize=android.text.TextUtils.TruncateAt.END
                gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(7),0,0,0)
                contentDescription="Mover o ampliar reproductor"
                setOnClickListener { volverAMusica?.invoke() }
            }
            agarrar(mango)
            addView(mango,LayoutParams(0,-1,1f))
            addView(Ui.texto(a,"−",22f,Ui.TEXTO).apply {
                gravity=Gravity.CENTER
                contentDescription="Pausar y reducir a barra"
                setOnClickListener { plegado=true; mostrarPestana(false) }
            },LayoutParams(dp(42),-1))
            addView(Ui.texto(a,"×",21f,Ui.TEXTO).apply {
                gravity=Gravity.CENTER
                contentDescription="Cerrar"
                setOnClickListener { cerrarVideo() }
            },LayoutParams(dp(42),-1))
        }
        asa=cabecera
        marco.addView(cabecera,LayoutParams(-1,dp(42)))
        val aviso=Ui.texto(a,"Buscando en YouTube…",13f,Ui.GRIS).apply { maxLines=2 }
        marco.addView(Ui.fila(a).apply {
            addView(aviso,LayoutParams(0,-2,1f))
            addView(accion("Cerrar"){ cerrarVideo() })
        })
        val web=runCatching { android.webkit.WebView(a) }.getOrNull()
        vistaWeb=web
        if(web!=null) marco.addView(web,LayoutParams(-1,0,1f))
        var enlace="https://www.youtube.com/results?search_query="+android.net.Uri.encode(pista.artista+" "+pista.titulo)
        marco.addView(Ui.fila(a).apply {
            if(i>0) addView(accion("◀"){ reproducir(cola,i-1) })
            addView(accion("Reintentar"){ if(!ServicioMusica.enLlamada){ cerrarVideo(); mini.detenerAudio(); reproducirVideo(cola,i,ultimoSegundo) } },LayoutParams(0,-2,1f))
            addView(accion("Abrir YouTube"){ 
                val abrir=Intent(Intent.ACTION_VIEW,android.net.Uri.parse(enlace))
                runCatching { a.startActivity(Intent(abrir).setPackage("com.google.android.youtube")) }
                    .recoverCatching { a.startActivity(abrir) }
                    .onFailure { Ui.aviso(a,"No se pudo abrir YouTube") }
            },LayoutParams(0,-2,1f))
            if(i<cola.lastIndex) addView(accion("▶"){ reproducir(cola,i+1) })
        })
        val portada=ImageView(a).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            background=Ui.fondo(Ui.PANEL,dp(10).toFloat())
            clipToOutline=true
            setImageResource(android.R.drawable.ic_media_play)
        }
        val barra=Ui.fila(a).apply {
            gravity=Gravity.CENTER_VERTICAL
            background=Ui.fondo(Ui.PANEL2,dp(16).toFloat())
            addView(portada,LayoutParams(dp(38),dp(38)).apply { setMargins(dp(7),0,dp(8),0) })
            addView(Ui.columna(a,0).apply {
                addView(Ui.texto(a,pista.titulo,13f,Ui.TEXTO,true).apply {
                    setSingleLine(); ellipsize=android.text.TextUtils.TruncateAt.END
                })
                addView(Ui.texto(a,pista.artista.ifBlank { "YouTube" },11f,Ui.GRIS).apply {
                    setSingleLine(); ellipsize=android.text.TextUtils.TruncateAt.END
                })
            }, LayoutParams(0,-2,1f))
            fun boton(icono:String,desc:String,click:()->Unit) {
                addView(Ui.texto(a,icono,18f,Ui.TEXTO).apply {
                    gravity=Gravity.CENTER
                    contentDescription=desc
                    setOnClickListener { click() }
                },LayoutParams(dp(40),dp(48)))
            }
            if(i>0) boton("❮","Anterior"){ volverAMusica?.invoke(); reproducir(cola,i-1) }
            boton("▶","Continuar en ventana"){ plegado=false; mostrarPestana(false); continuarVideo() }
            if(i+1<cola.size) boton("❯","Siguiente"){ volverAMusica?.invoke(); reproducir(cola,i+1) }
            boton("×","Cerrar reproductor"){ cerrarVideo() }
            setOnClickListener { volverAMusica?.invoke() }
        }
        barraMini=barra
        marco.addView(barra,LayoutParams(-1,dp(52)))
        scroll.visibility=GONE
        addView(marco,LayoutParams(-1,0,1f))
        mostrarPestana(!compacta)
        if(web==null){ aviso.text="Actualiza Android System WebView"; return }
        tareaVideo=colaVideo.submit {
            val r=runCatching { consultarConReintento { MotorCanciones.identificar(pista.url) } }
            a.runOnUiThread {
                if(panelVideo!==marco || a.isDestroyed) return@runOnUiThread
                if(pausada || ServicioMusica.enLlamada){ cerrarVideo(); return@runOnUiThread }
                val id=r.getOrNull()
                if(id==null){
                    aviso.text=if(r.isFailure) "Falló la búsqueda en YouTube" else "Sin coincidencias en YouTube"
                    return@runOnUiThread
                }
                portada.load("https://i.ytimg.com/vi/$id/mqdefault.jpg") { error(android.R.drawable.ic_media_play) }
                enlace="https://www.youtube.com/watch?v=$id"
                val origen="https://"+a.packageName
                aviso.text="Cargando reproductor de YouTube…"
                web.settings.apply {
                    javaScriptEnabled=true
                    domStorageEnabled=true
                    allowFileAccess=false
                    allowContentAccess=false
                    mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    mediaPlaybackRequiresUserGesture=false
                }
                var listo=false
                var ronda=0
                var posicion=segundoInicial
                var reintentando=false
                var detenido=false
                fun vigente()=panelVideo===marco && vistaWeb===web && !a.isDestroyed
                fun activo()=vigente() && !pausada && !plegado && !ServicioMusica.enLlamada && isShown
                fun cargarMarco(){
                    if(!vigente()) return
                    reintentando=false
                    listo=false
                    val turno=++ronda
                    val html="""<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                        <style>html,body,#player{width:100%;height:100%;margin:0;background:black;border:0}</style></head>
                        <body><div id="player"></div><script>
                        var timer,version='$turno|';
                        function enviar(t){ document.title=version+t }
                        function posicionActual(){return Math.max(0,Math.floor(window.repro.getCurrentTime()||0))}
                        function cambio(e){
                          clearTimeout(timer);
                          if(e.data===0) enviar('fin');
                          if(e.data===1) enviar('play');
                          if(e.data===2) enviar('pausa');
                          if(e.data===3){
                            var inicio=posicionActual();
                            timer=setTimeout(function(){
                              if(!window.enPausa && window.repro.getPlayerState()===3 && posicionActual()===inicio)
                                enviar('atasco'+inicio)
                            },20000)
                          }
                        }
                        function onYouTubeIframeAPIReady(){
                          window.repro=new YT.Player('player',{videoId:'$id',playerVars:{origin:'$origen',playsinline:1,controls:1,start:$posicion},
                            events:{onReady:function(){enviar('listo')},
                            onAutoplayBlocked:function(){clearTimeout(timer);enviar('tocar')},
                            onError:function(e){clearTimeout(timer);enviar('error'+e.data)},
                            onStateChange:cambio}})
                        }
                        </script><script src="https://www.youtube.com/iframe_api" onerror="enviar('sinred')"></script></body></html>"""
                    web.loadDataWithBaseURL(origen+"/",html,"text/html","UTF-8",null)
                    web.postDelayed({
                        if(vigente() && ronda==turno && !listo && !reintentando) {
                            if(activo() && ronda<3) {
                                aviso.text="YouTube tarda en responder · Reintentando…"
                                cargarMarco()
                            } else aviso.text="YouTube no respondió. Pulsa Reintentar."
                        }
                    },20000)
                }
                fun recuperar(){
                    if(!vigente() || reintentando || detenido) return
                    if(ronda>=3 || !activo()){
                        aviso.text="Conexión interrumpida · Pulsa Reintentar"
                        return
                    }
                    aviso.text="Reconectando YouTube · $ronda/2"
                    reintentando=true
                    val turno=ronda
                    web.postDelayed({
                        if(vigente() && turno==ronda && reintentando) {
                            reintentando=false
                            if(activo() && !detenido) cargarMarco()
                            else aviso.text="Pulsa Reintentar para continuar"
                        }
                    },if(ronda==1) 2000L else 5000L)
                }
                web.webViewClient=object: android.webkit.WebViewClient(){
                    override fun onRenderProcessGone(v:android.webkit.WebView,detail:android.webkit.RenderProcessGoneDetail):Boolean {
                        if(vistaWeb===v){
                            vistaWeb=null
                            marco.removeView(v)
                            v.destroy()
                            aviso.text="El reproductor se cerró. Pulsa Reintentar."
                        }
                        return true
                    }
                    override fun shouldOverrideUrlLoading(v:android.webkit.WebView,req:android.webkit.WebResourceRequest):Boolean {
                        if(!req.isForMainFrame) return req.url.scheme!="https"
                        if(req.hasGesture() && req.url.scheme=="https")
                            runCatching { a.startActivity(Intent(Intent.ACTION_VIEW,req.url)) }
                        return true
                    }
                }
                web.webChromeClient=object: android.webkit.WebChromeClient(){
                    override fun onReceivedTitle(v:android.webkit.WebView,t:String?) {
                        if(!vigente() || t==null || !t.startsWith("$ronda|")) return
                        val evento=t.substringAfter('|')
                        when {
                            evento=="listo" -> { listo=true; reintentando=false; aviso.text=pista.titulo; if(activo()) continuarVideo() }
                            evento=="play" -> {
                                detenido=false; reintentando=false; listo=true; aviso.text=pista.titulo
                                if(!activo()) v.evaluateJavascript("window.repro.pauseVideo()",null)
                            }
                            evento=="pausa" || evento=="tocar" -> {
                                detenido=true; listo=true; reintentando=false; aviso.text="Toca ▶ en el video"
                            }
                            evento=="fin" -> {
                                detenido=true; reintentando=false
                                if(i+1<cola.size) v.post { if(activo()) reproducir(cola,i+1) }
                            }
                            evento.startsWith("atasco") -> {
                                posicion=evento.removePrefix("atasco").toIntOrNull()?.coerceAtLeast(0) ?: posicion
                                ultimoSegundo=posicion
                                recuperar()
                            }
                            evento=="sinred" -> recuperar()
                            evento.startsWith("error") -> {
                                listo=true; reintentando=false
                                val codigo=evento.removePrefix("error").take(6)
                                aviso.text=when(codigo){
                                    "101","150" -> "Este video solo se puede abrir en YouTube"
                                    "100" -> "Video privado o no disponible"
                                    "153" -> "YouTube no validó la app · Abre YouTube"
                                    else -> "YouTube · Error $codigo · Prueba Abrir YouTube"
                                }
                            }
                        }
                    }
                }
                cargarMarco()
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
            if (lista == "YouTube") { buscarVideo(); return@setOnEditorActionListener true }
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
    }

    private fun listas() = prefs.all.keys.filter { it.startsWith("lista:") }.sorted()
    private fun leer(key: String) = prefs.getStringSet(key, emptySet()).orEmpty()
    private fun seleccionar(key: String) {
        lista = key
        buscar.hint = when (key) {
            "YouTube" -> "Buscar videos o pegar enlace"
            else -> "Canción, artista o álbum"
        }
        plataformas.removeAllViews()
        val web = key == "YouTube"
        for ((k, titulo) in listOf(Catalogos.MUSICA to "♫ Música", "YouTube" to "▶ YouTube")) {
            val elegido = if (k == Catalogos.MUSICA) !web else key == k
            val acento = when(k) { "YouTube" -> 0xFFFF4141.toInt(); else -> Ui.ROSA }
            plataformas.addView(Ui.texto(a, titulo, 13f, if (elegido && k != Catalogos.MUSICA) acento else Ui.TEXTO, true).apply {
                gravity = Gravity.CENTER
                setSingleLine()
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (elegido && k == "YouTube") 0xFF3B2026.toInt() else Ui.PANEL2)
                    cornerRadius = dp(14).toFloat()
                    if (elegido) setStroke(dp(1), acento)
                }
                setOnClickListener { seleccionar(k) }
            }, LayoutParams(0, dp(48), 1f).apply { setMargins(dp(2), dp(6), dp(2), dp(6)) })
        }
        setPadding(dp(if (web) 4 else 14), 0, dp(if (web) 4 else 10), dp(if (web) 2 else 8))
        filaFiltros.visibility = if (web) GONE else VISIBLE
        filtros.removeAllViews()
        for (k in listOf(Catalogos.MUSICA, "fav", "local") + listas()) {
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
        if(p.url.startsWith("asuna-music:")) col.addView(accion("Ver en el reproductor de YouTube") {
            d.dismiss()
            reproducir(listOf(p),0)
        })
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
        if (lista == "YouTube") {
            val videos = red.toList()
                resultados.addView(Ui.texto(a, estado, 13f, Ui.GRIS))
                if (estado.startsWith("No se pudo")) resultados.addView(accion("Reintentar") { buscarVideo() })
            scroll.adapter = object : BaseAdapter() {
                override fun getCount() = videos.size
                override fun getItem(position: Int) = videos[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    val pista = videos[position]
                    val id = (BusquedaYouTube.videoId(pista.url) ?: return View(a))
                    return Ui.fila(a).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10),dp(12),dp(10),dp(12))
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
                        addView(Ui.columna(a,0).apply {
                            addView(Ui.texto(a,pista.titulo,15f,Ui.TEXTO,true).apply { maxLines = 2 })
                            addView(Ui.texto(a,pista.artista,13f,Ui.GRIS).apply { maxLines = 1 })
                        },LayoutParams(0,-2,1f))
                        setOnClickListener { reproducir(listOf(Pista("asuna-music://video/$id",pista.titulo,pista.artista,"Video")),0) }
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
            resultados.addView(accion("♫ Escuchar en la barra",true) {
                mini.reproducir(listOf(Pista("asuna-music://video/$idVideo","YouTube Music","YouTube","Música")),0)
            })
            resultados.addView(accion("Ver vídeo") { youtube(idVideo) })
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

    private fun creditos() = Ui.texto(a, "Búsqueda · NewPipeExtractor   /   Reproducción · YouTube", 12f, Ui.GRIS).apply {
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
