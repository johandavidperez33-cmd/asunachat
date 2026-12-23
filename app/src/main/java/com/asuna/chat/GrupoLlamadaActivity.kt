package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import android.media.AudioManager
import android.view.View
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject
import org.webrtc.*

class GrupoLlamadaActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var chat = 0
    private var sala = ""
    private var video = false
    private var closed = false
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var videoSource: VideoSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoTrack: VideoTrack? = null
    private var camera: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var rtc: GrupoRTC? = null
    private lateinit var status: TextView
    private lateinit var grid: android.widget.FrameLayout
    private val filtro=FiltroVideo()
    private var frontal=true
    private lateinit var people: TextView
    private lateinit var quality: TextView
    private var captureWidth = 1280
    private var captureHeight = 720
    private var started = 0L
    private val tiles = mutableMapOf<Int, SurfaceViewRenderer>()
    private val tracks = mutableMapOf<Int, VideoTrack>()
    private val pending = mutableListOf<JSONObject>()
    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val listener: (JSONObject) -> Unit = { e -> h.post {
        if (!closed && e.optString("tipo") == "senal_grupo" && e.optInt("chat") == chat) {
            if (sala.isEmpty()) pending.add(e)
            else if (e.optString("sala") == sala) e.optJSONObject("datos")?.let { rtc?.signal(e.optInt("de"),it) }
        }
    } }
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        chat = intent.getIntExtra("chat",0)
        Notificaciones.quitarLlamadaGrupo(this, chat)
        video = intent.getBooleanExtra("video",false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 🎥 Diseño moderno: video a pantalla completa, título arriba y barra flotante delgada abajo
        val root = android.widget.FrameLayout(this).apply { setBackgroundColor(0xFF0E0E12.toInt()) }
        grid = android.widget.FrameLayout(this)
        root.addView(grid, android.widget.FrameLayout.LayoutParams(-1,-1))
        grid.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,orr,ob -> if(r-l!=orr-ol || b-t!=ob-ot) acomodar() }
        people=TextView(this).apply { text="👥"; textSize=64f; gravity=Gravity.CENTER; setTextColor(Ui.TEXTO) }
        root.addView(people, android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
        root.addView(View(this).apply { background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xAA000000.toInt(),0)) },
            android.widget.FrameLayout.LayoutParams(-1,Ui.dp(this,140),Gravity.TOP))
        val cabeza = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(Ui.dp(context,64),Ui.dp(context,44),Ui.dp(context,20),0) }
        cabeza.addView(TextView(this).apply { text=intent.getStringExtra("nombre") ?: (if(video) "Videollamada grupal" else "Llamada grupal"); textSize=19f; setTextColor(-1); setTypeface(null,android.graphics.Typeface.BOLD) })
        status = TextView(this).apply { text = "Conectando al grupo…"; textSize = 13f; setTextColor(0xDDFFFFFF.toInt()) }
        cabeza.addView(status)
        root.addView(cabeza, android.widget.FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        quality=TextView(this)
        if(video) {
            fun chip(t:String, hacer:()->Unit) = Ui.texto(this,t,12f,-1,true).apply { gravity=Gravity.CENTER; background=Ui.fondo(0x88000000.toInt(),Ui.dp(context,15).toFloat()).apply { setStroke(1,0x33FFFFFF) }
                setPadding(Ui.dp(context,12),Ui.dp(context,6),Ui.dp(context,12),Ui.dp(context,6)); setOnClickListener { hacer() } }
            val chips=LinearLayout(this)
            quality=chip("✨ HD") { CalidadLlamada.elegir(this,captureHeight) { h -> cambiarCalidad(if(h==2160) 3840 else if(h==1080) 1920 else 1280,h) } }
            chips.addView(quality); chips.addView(chip("🎨") { elegirFiltro() },LinearLayout.LayoutParams(-2,-2).apply { leftMargin=Ui.dp(this@GrupoLlamadaActivity,6) })
            root.addView(chips, android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END).apply { topMargin=Ui.dp(this@GrupoLlamadaActivity,46); rightMargin=Ui.dp(this@GrupoLlamadaActivity,14) })
        }
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background=Ui.fondo(0xCC1C1C20.toInt(),Ui.dp(context,30).toFloat()); elevation=Ui.dp(context,10).toFloat()
            setPadding(Ui.dp(context,8),Ui.dp(context,7),Ui.dp(context,8),Ui.dp(context,7)) }
        fun button(label: String, icon: Int, tint: Int = 0x33FFFFFF, tam: Int = 46, action: (View)->Unit) {
            val circle = android.widget.FrameLayout(this).apply {
                contentDescription=label; background=Ui.fondo(tint,Ui.dp(context,tam/2).toFloat())
                addView(Ui.icono(context,icon,-1,22),android.widget.FrameLayout.LayoutParams(Ui.dp(context,22),Ui.dp(context,22),Gravity.CENTER))
                setOnClickListener { action(this) }
            }
            controls.addView(circle,LinearLayout.LayoutParams(Ui.dp(this,tam),Ui.dp(this,tam)).apply { setMargins(Ui.dp(this@GrupoLlamadaActivity,5),0,Ui.dp(this@GrupoLlamadaActivity,5),0) })
        }
        button("Micrófono",R.drawable.ic_mic) { v -> audioTrack?.let { it.setEnabled(!it.enabled()); v.alpha=if(it.enabled()) 1f else 0.45f } }
        button("Altavoz",R.drawable.ic_sonido) { v -> audio.isSpeakerphoneOn=!audio.isSpeakerphoneOn; v.alpha=if(audio.isSpeakerphoneOn) 1f else 0.55f }
        if(video) {
            button("Cámara",R.drawable.ic_video) { v -> videoTrack?.let { it.setEnabled(!it.enabled()); v.alpha=if(it.enabled()) 1f else 0.45f } }
            button("Girar",R.drawable.ic_girar) { camera?.switchCamera(null); frontal=!frontal; tiles[Api.miId]?.setMirror(frontal) }
        }
        button("Colgar",R.drawable.ic_llamada,0xFFFF3B5C.toInt(),52) { finish() }
        root.addView(controls, android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin=Ui.dp(this@GrupoLlamadaActivity,22) })
        // 🔽 Minimizar: vuelve a la app y la llamada sigue
        root.addView(ServicioLlamada.botonMinimizar(this) { minimizar() }, ServicioLlamada.lugarMinimizar(this))
        setContentView(root)
        Eventos.escuchar(listener)
        val permissions = (if(video) listOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.CAMERA) else listOf(Manifest.permission.RECORD_AUDIO)).filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(permissions.isEmpty()) join() else requestPermissions(permissions.toTypedArray(),91)
    }
    override fun onRequestPermissionsResult(r:Int,p:Array<String>,g:IntArray) {
        super.onRequestPermissionsResult(r,p,g)
        if(r==91) { if(g.isNotEmpty() && g.all { it==PackageManager.PERMISSION_GRANTED }) join() else finish() }
    }
    private fun minimizar() { if(sala.isEmpty() || closed) finish() else ServicioLlamada.minimizar(this) }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { minimizar() }
    private fun join() {
        Api.enFondoSimple({ Api.post("/api/grupollamada/unir","chat" to chat,"video" to video,"confirmar" to true) },error={ m -> h.post { status.text=if(m.contains("No existe",true)) "Llamadas grupales aún no disponibles en el servidor" else m } }) { r -> h.post {
            if(closed) { Api.enFondoSimple { Api.post("/api/grupollamada/salir","chat" to chat,"id" to r.optString("id")) }; return@post }
            // 📹 Si yo pedí video, mi cámara se prende aunque la llamada empezara solo con audio
            sala=r.optString("id"); video=video || r.optBoolean("video")
            ServicioLlamada.empezar(this@GrupoLlamadaActivity, intent.getStringExtra("nombre") ?: "Llamada grupal", video) { finish() }   // 🎤 sigue aunque salgas de la app
            try { prepare(r); pending.filter { it.optString("sala")==sala }.forEach { e -> e.optJSONObject("datos")?.let { rtc?.signal(e.optInt("de"),it) } }; pending.clear(); sync(r); poll() }
            catch(e:Exception) { status.text="No se pudieron iniciar los medios"; finish() }
        } }
    }
    private fun prepare(r:JSONObject) {
        ServicioMusica.enLlamada=true; ServicioMusica.interrumpir()
        audio.mode=AudioManager.MODE_IN_COMMUNICATION; audio.isSpeakerphoneOn=video
        egl=EglBase.create()
        val ctx=egl!!.eglBaseContext
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions())
        val f=PeerConnectionFactory.builder().setVideoEncoderFactory(DefaultVideoEncoderFactory(ctx,true,true)).setVideoDecoderFactory(DefaultVideoDecoderFactory(ctx)).createPeerConnectionFactory()
        factory=f
        audioSource=f.createAudioSource(MediaConstraints()); audioTrack=f.createAudioTrack("grupoAudio",audioSource)
        if(video && checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) {
            val en=Camera2Enumerator(this)
            val name=en.deviceNames.firstOrNull { en.isFrontFacing(it) } ?: en.deviceNames.firstOrNull()
            if(name!=null) {
                camera=en.createCapturer(name,null); helper=SurfaceTextureHelper.create("grupoCam",ctx)
                videoSource=f.createVideoSource(false); videoSource?.setVideoProcessor(filtro); camera?.initialize(helper,applicationContext,videoSource!!.capturerObserver)
                camera?.startCapture(captureWidth,captureHeight,30); videoTrack=f.createVideoTrack("grupoVideo",videoSource)
                videoTrack?.let { tile(Api.miId,it) }
            }
        }
        val a=r.getJSONArray("ice")
        val servers=(0 until a.length()).map { a.getJSONObject(it) }.map { s ->
            val urls=s.optJSONArray("urls")?.let { u -> (0 until u.length()).map { u.getString(it) } } ?: listOf(s.optString("urls"))
            PeerConnection.IceServer.builder(urls).apply { if(s.has("username")) { setUsername(s.optString("username")); setPassword(s.optString("credential")) } }.createIceServer()
        }
        val cfg=PeerConnection.RTCConfiguration(servers).apply { sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN }
        rtc=GrupoRTC(f,cfg,audioTrack!!,videoTrack,{ id,d -> val room=sala; Api.enFondoSimple { Api.post("/api/grupollamada/senal","chat" to chat,"id" to room,"para" to id,"datos" to d) } },{ id,t -> tile(id,t) },{ action -> h.post { if(!closed) action() } })
    }
    private fun cambiarCalidad(w:Int,h:Int) {
        val cam=camera ?: run { Ui.aviso(this,"Espera a que se inicie la cámara"); return }
        val en=Camera2Enumerator(this)
        val name=en.deviceNames.firstOrNull { en.isFrontFacing(it)==frontal } ?: en.deviceNames.firstOrNull() ?: return
        val formats=en.getSupportedFormats(name).orEmpty()
        val format=formats.filter { it.width<=w && it.height<=h }.maxByOrNull { it.width*it.height } ?: return
        try { cam.changeCaptureFormat(format.width,format.height,30); captureWidth=format.width; captureHeight=format.height; quality.text="✨ "+format.height+"p" } catch(_:Exception) { Ui.aviso(this,"Calidad no disponible") }
    }
    private fun elegirFiltro() {
        val d=android.app.Dialog(this)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; background=Ui.fondo(Ui.PANEL,Ui.dp(context,24).toFloat()); setPadding(Ui.dp(context,16),Ui.dp(context,16),Ui.dp(context,16),Ui.dp(context,20)) }
        root.addView(Ui.texto(this,"Filtros de vídeo",22f,Ui.TEXTO,true))
        root.addView(Ui.texto(this,"Los cambios se aplican en directo a tu cámara.",13f,Ui.GRIS))
        val tabs=LinearLayout(this)
        val grid=android.widget.GridLayout(this).apply { columnCount=3 }
        val scroll=android.widget.ScrollView(this).apply { addView(grid) }
        fun mostrar(ids:List<Int>) {
            grid.removeAllViews()
            ids.forEach { i ->
                val selected=filtro.modo==i
                val tile=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; background=Ui.fondo(if(selected) Ui.ROSA else Ui.PANEL2,Ui.dp(context,14).toFloat()); setPadding(4,8,4,8) }
                tile.addView(Ui.texto(this,FiltroVideo.EMOJIS[i],24f,if(selected) Ui.NEGRO else Ui.TEXTO))
                tile.addView(Ui.texto(this,FiltroVideo.NOMBRES[i],12f,if(selected) Ui.NEGRO else Ui.TEXTO,true).apply { gravity=Gravity.CENTER })
                grid.addView(tile,android.widget.GridLayout.LayoutParams().apply { width=(resources.displayMetrics.widthPixels-Ui.dp(this@GrupoLlamadaActivity,64))/3; height=Ui.dp(this@GrupoLlamadaActivity,76); setMargins(3,3,3,3) })
                tile.setOnClickListener { filtro.modo=i; mostrar(ids) }
            }
        }
        listOf("Color" to listOf(0,1,2,3,13,14,16,17,18),"Efectos" to listOf(0,4,5,6,7,8,9,10,15),"Luz" to listOf(0,11,12)).forEach { (label,ids) ->
            tabs.addView(Ui.texto(this,label,15f,Ui.TEXTO,true).apply { gravity=Gravity.CENTER; setOnClickListener { mostrar(ids) } },LinearLayout.LayoutParams(0,Ui.dp(this,44),1f))
        }
        root.addView(tabs); root.addView(scroll,LinearLayout.LayoutParams(-1,Ui.dp(this,245)))
        mostrar(listOf(0,1,2,3,13,14,16,17,18))
        val nivel=Ui.texto(this,"Intensidad · "+(filtro.intensidad*100).toInt()+"%",14f,Ui.TEXTO,true)
        root.addView(nivel)
        root.addView(android.widget.SeekBar(this).apply { max=100; progress=(filtro.intensidad*100).toInt(); setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s:android.widget.SeekBar?,p:Int,user:Boolean) { filtro.intensidad=p/100f; nivel.text="Intensidad · "+p+"%" }
            override fun onStartTrackingTouch(s:android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(s:android.widget.SeekBar?) {}
        }) })
        root.addView(Ui.boton(this,"Listo") { d.dismiss() })
        d.setContentView(root); d.window?.setBackgroundDrawableResource(android.R.color.transparent); d.show()
        d.window?.setLayout(-1,-2); d.window?.setGravity(Gravity.BOTTOM); d.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }

    /** 2 personas: la otra a pantalla completa y yo en ventanita · 3: una grande arriba y dos abajo · 4+: cuadrícula. */
    private fun acomodar() {
        val w=grid.width; val h=grid.height
        if(w<=0 || h<=0) return
        val ids=tiles.keys.sortedWith(compareBy<Int> { it==Api.miId }.thenBy { it })
        val n=ids.size
        if(n==0) return
        val gap=Ui.dp(this,4); val arriba=Ui.dp(this,96); val abajo=Ui.dp(this,92)
        val altoUtil=h-arriba-abajo
        ids.forEachIndexed { i,id ->
            val local= id==Api.miId
            val marco=marcos[id] ?: return@forEachIndexed
            val p = when {
                n==1 -> android.widget.FrameLayout.LayoutParams(w,h)
                n==2 && !local -> android.widget.FrameLayout.LayoutParams(w,h)
                n==2 -> android.widget.FrameLayout.LayoutParams(Ui.dp(this,104),Ui.dp(this,150)).apply { leftMargin=w-Ui.dp(this@GrupoLlamadaActivity,120); topMargin=Ui.dp(this@GrupoLlamadaActivity,104) }
                n==3 && i==0 -> android.widget.FrameLayout.LayoutParams(w-gap*4,altoUtil/2-gap*2).apply { leftMargin=gap*2; topMargin=arriba+gap }
                n==3 -> android.widget.FrameLayout.LayoutParams(w/2-gap*3,altoUtil/2-gap*2).apply { leftMargin=if(i==1) gap*2 else w/2+gap; topMargin=arriba+altoUtil/2+gap }
                else -> { val filas=(n+1)/2; val fila=i/2; val celH=altoUtil/filas
                    android.widget.FrameLayout.LayoutParams(w/2-gap*3,celH-gap*2).apply { leftMargin=if(i%2==0) gap*2 else w/2+gap; topMargin=arriba+fila*celH+gap } }
            }
            val ventanita = n==2 && local
            val redondo = n>=3 || ventanita
            marco.layoutParams=p
            marco.background=Ui.fondo(0xFF1A1A1F.toInt(),Ui.dp(this,if(redondo) 20 else 0).toFloat())
            marco.foreground=if(ventanita) Ui.fondo(0,Ui.dp(this,20).toFloat()).apply { setStroke(Ui.dp(this@GrupoLlamadaActivity,2),0xCCFFFFFF.toInt()) } else null
            marco.elevation=if(ventanita) Ui.dp(this,8).toFloat() else 0f
            tiles[id]?.apply { setZOrderMediaOverlay(ventanita); setScalingType(if(n<=2) RendererCommon.ScalingType.SCALE_ASPECT_FILL else RendererCommon.ScalingType.SCALE_ASPECT_FILL) }
            if(ventanita) marco.bringToFront()
        }
    }
    private val marcos = mutableMapOf<Int, android.widget.FrameLayout>()
    private fun tile(id:Int,t:VideoTrack) {
        removeTile(id)
        val v=SurfaceViewRenderer(this).apply { init(egl!!.eglBaseContext,null); setMirror(id==Api.miId); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL) }
        // Cada video va dentro de un marco redondeado con su nombre
        val marco=android.widget.FrameLayout(this).apply { outlineProvider=android.view.ViewOutlineProvider.BACKGROUND; clipToOutline=true }
        marco.addView(v,android.widget.FrameLayout.LayoutParams(-1,-1))
        if(id==Api.miId) marco.addView(Ui.texto(this,"Tú",11f,-1,true).apply { background=Ui.fondo(0x88000000.toInt(),Ui.dp(context,9).toFloat()); setPadding(Ui.dp(context,8),Ui.dp(context,2),Ui.dp(context,8),Ui.dp(context,2)) },
            android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.START).apply { setMargins(Ui.dp(this@GrupoLlamadaActivity,8),0,0,Ui.dp(this@GrupoLlamadaActivity,8)) })
        marcos[id]=marco
        grid.addView(marco,android.widget.FrameLayout.LayoutParams(-1,-1))
        people.visibility=View.GONE
        tiles[id]=v; tracks[id]=t; t.addSink(v); acomodar()
    }
    private fun removeTile(id:Int) { tiles.remove(id)?.let { v -> tracks.remove(id)?.removeSink(v); marcos.remove(id)?.let { grid.removeView(it) }; v.release(); acomodar() } }
    private fun sync(r:JSONObject) {
        val a=r.optJSONArray("participantes") ?: return
        val ids=(0 until a.length()).map { a.optInt(it) }.toSet()
        if(started==0L) started=android.os.SystemClock.elapsedRealtime()
        val seconds=(android.os.SystemClock.elapsedRealtime()-started)/1000
        status.text=ids.size.toString()+" participantes · "+String.format(java.util.Locale.US,"%02d:%02d",seconds/60,seconds%60)
        tiles.keys.filter { it !in ids }.forEach { removeTile(it) }
        rtc?.sync(Api.miId,ids)
    }
    private var recibido = 0L
    private fun poll() {
        if(closed)return
        Api.enFondoSimple({ Api.post("/api/grupollamada/estado","chat" to chat,"id" to sala,"recibido" to recibido) },error={ h.postDelayed({poll()},3000) }) { r -> h.post {
            if (closed) return@post
            val ids = r.optJSONArray("participantes")
            if (!r.optBoolean("activa") || r.optString("id") != sala || ids == null ||
                (0 until ids.length()).none { ids.optInt(it) == Api.miId }) {
                finish()
                return@post
            }
            sync(r)
            val senales = r.optJSONArray("senales")
            if (senales != null) {
                for (i in 0 until senales.length()) {
                    val evento = senales.getJSONObject(i)
                    val numero = evento.getLong("numero")
                    if (numero <= recibido) continue
                    rtc?.signal(evento.getInt("de"), evento.getJSONObject("datos"))
                    recibido = numero
                }
            }
            h.postDelayed({ poll() }, if (senales != null && senales.length() > 0) 500L else 2000L)
        } }
    }
    override fun onDestroy() {
        closed=true; ServicioLlamada.terminar(this); h.removeCallbacksAndMessages(null); Eventos.dejar(listener)
        if(sala.isNotEmpty()) Api.enFondoSimple { Api.post("/api/grupollamada/salir","chat" to chat,"id" to sala) }
        tiles.keys.toList().forEach { removeTile(it) }; rtc?.close()
        try { camera?.stopCapture() } catch(_:Exception) {}
        camera?.dispose(); helper?.dispose(); videoTrack?.dispose(); audioTrack?.dispose(); videoSource?.dispose(); audioSource?.dispose(); factory?.dispose(); egl?.release()
        audio.mode=AudioManager.MODE_NORMAL; audio.isSpeakerphoneOn=false; ServicioMusica.enLlamada=false
        super.onDestroy()
    }
}
