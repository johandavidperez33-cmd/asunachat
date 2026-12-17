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
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(Ui.PANEL2,Ui.FONDO,Ui.PANEL)); setPadding(Ui.dp(context,20),Ui.dp(context,28),Ui.dp(context,20),Ui.dp(context,16)) }
        status = TextView(this).apply { text = "Conectando al grupo…"; textSize = 20f; setTextColor(-1); gravity = Gravity.CENTER }
        root.addView(TextView(this).apply { text=if(video) "Videollamada grupal" else "Llamada grupal"; textSize=24f; setTextColor(Ui.TEXTO); gravity=Gravity.CENTER; setTypeface(null,android.graphics.Typeface.BOLD) })
        root.addView(status)
        people=TextView(this).apply { text="◉"; textSize=72f; gravity=Gravity.CENTER; setTextColor(Ui.TEXTO); setPadding(0,32,0,24) }
        if(!video) root.addView(people)
        quality=TextView(this).apply { text="Calidad de vídeo · HD / 4K  ›"; background=Ui.fondo(Ui.PANEL2,Ui.dp(context,16).toFloat()); gravity=Gravity.CENTER; setTextColor(Ui.GRIS); setPadding(0,8,0,16) }
        
        grid = android.widget.FrameLayout(this)
        root.addView(grid,LinearLayout.LayoutParams(-1,0,1f))
        grid.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,orr,ob -> if(r-l!=orr-ol || b-t!=ob-ot) acomodar() }
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER; background=Ui.fondo(Ui.PANEL,Ui.dp(context,24).toFloat()); setPadding(0,Ui.dp(context,12),0,Ui.dp(context,12)) }
        fun button(label: String, icon: Int, tint: Int = Ui.PANEL2, action: (View)->Unit) {
            val col = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER }
            val circle = android.widget.FrameLayout(this).apply {
                background=Ui.fondo(tint,Ui.dp(context,28).toFloat())
                addView(Ui.icono(context,icon,-1,24),android.widget.FrameLayout.LayoutParams(Ui.dp(context,24),Ui.dp(context,24),Gravity.CENTER))
                setOnClickListener { action(this) }
            }
            col.addView(circle,LinearLayout.LayoutParams(Ui.dp(this,52),Ui.dp(this,52)))
            col.addView(TextView(this).apply { text=label; textSize=11f; setTextColor(-1); gravity=Gravity.CENTER; setPadding(0,8,0,0) })
            controls.addView(col,LinearLayout.LayoutParams(0,-2,1f))
        }
        button("Micrófono",R.drawable.ic_mic) { v -> audioTrack?.let { it.setEnabled(!it.enabled()); v.alpha=if(it.enabled()) 1f else 0.45f } }
        button("Altavoz",R.drawable.ic_sonido) { v -> audio.isSpeakerphoneOn=!audio.isSpeakerphoneOn; v.alpha=if(audio.isSpeakerphoneOn) 1f else 0.55f }
        if(video) {
            button("Cámara",R.drawable.ic_video) { v -> videoTrack?.let { it.setEnabled(!it.enabled()); v.alpha=if(it.enabled()) 1f else 0.45f } }
            button("Girar",R.drawable.ic_girar) { camera?.switchCamera(null); frontal=!frontal; tiles[Api.miId]?.setMirror(frontal) }
        }
        root.addView(controls)
        if(video) {
            val opciones=LinearLayout(this).apply { gravity=Gravity.CENTER }
            quality.setTextColor(Ui.NEGRO); quality.background=Ui.fondo(Ui.ROSA,Ui.dp(this,16).toFloat()); quality.setPadding(0,0,0,0)
            opciones.addView(quality,LinearLayout.LayoutParams(0,Ui.dp(this,44),1f))
            opciones.addView(Ui.texto(this,"Filtros",14f,Ui.TEXTO,true).apply { gravity=Gravity.CENTER; setOnClickListener { elegirFiltro() } },LinearLayout.LayoutParams(0,Ui.dp(this,44),1f))
            root.addView(opciones)
        }
        val hang=LinearLayout(this).apply { gravity=Gravity.CENTER; setPadding(0,8,0,16) }
        hang.addView(Ui.icono(this,R.drawable.ic_llamada,-1,30).apply { background=Ui.fondo(Ui.ROJO,Ui.dp(this@GrupoLlamadaActivity,32).toFloat()); setPadding(18,18,18,18); contentDescription="Colgar"; setOnClickListener { finish() } },LinearLayout.LayoutParams(Ui.dp(this,64),Ui.dp(this,64)))
        root.addView(hang); setContentView(root)
        quality.setOnClickListener { if(video) CalidadLlamada.elegir(this,captureHeight) { h -> cambiarCalidad(if(h==2160) 3840 else if(h==1080) 1920 else 1280,h) } }
        Eventos.escuchar(listener)
        val permissions = (if(video) listOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.CAMERA) else listOf(Manifest.permission.RECORD_AUDIO)).filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(permissions.isEmpty()) join() else requestPermissions(permissions.toTypedArray(),91)
    }
    override fun onRequestPermissionsResult(r:Int,p:Array<String>,g:IntArray) {
        super.onRequestPermissionsResult(r,p,g)
        if(r==91) { if(g.isNotEmpty() && g.all { it==PackageManager.PERMISSION_GRANTED }) join() else finish() }
    }
    private fun join() {
        Api.enFondoSimple({ Api.post("/api/grupollamada/unir","chat" to chat,"video" to video,"confirmar" to true) },error={ m -> h.post { status.text=if(m.contains("No existe",true)) "Llamadas grupales aún no disponibles en el servidor" else m } }) { r -> h.post {
            if(closed) { Api.enFondoSimple { Api.post("/api/grupollamada/salir","chat" to chat,"id" to r.optString("id")) }; return@post }
            // 📹 Si yo pedí video, mi cámara se prende aunque la llamada empezara solo con audio
            sala=r.optString("id"); video=video || r.optBoolean("video")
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
        try { cam.changeCaptureFormat(format.width,format.height,30); captureWidth=format.width; captureHeight=format.height; quality.text="Captura solicitada: "+format.width+" × "+format.height } catch(_:Exception) { quality.text="Calidad no disponible" }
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

    private fun acomodar() {
        val w=grid.width; val h=grid.height
        if(w<=0 || h<=0) return
        val ids=tiles.keys.sortedWith(compareBy<Int> { it==Api.miId }.thenBy { it })
        val n=ids.size
        if(n==0) return
        val rows=when(n){1->1;2->1;3,4->2;else->(n+1)/2}
        val gap=Ui.dp(this,3)
        ids.forEachIndexed { i,id ->
            val local= id==Api.miId
            val p=if(n==2 && local) android.widget.FrameLayout.LayoutParams(minOf(w/3,Ui.dp(this,110)),minOf(h/3,Ui.dp(this,160)),Gravity.TOP or Gravity.END).apply { topMargin=gap*3; rightMargin=gap*3 }
            else if(n<=2) android.widget.FrameLayout.LayoutParams(w,h)
            else {
                val row=i/2; val count=if(row==rows-1 && n%2==1) 1 else 2
                val cellW=w/count; val cellH=h/rows
                android.widget.FrameLayout.LayoutParams(maxOf(1,cellW-gap*2),maxOf(1,cellH-gap*2)).apply { leftMargin=(i%2)*cellW+gap; topMargin=row*cellH+gap }
            }
            tiles[id]?.apply { layoutParams=p; setZOrderMediaOverlay(n==2 && local); if(n==2 && local) bringToFront() }
        }
    }
    private fun tile(id:Int,t:VideoTrack) {
        removeTile(id)
        val v=SurfaceViewRenderer(this).apply { init(egl!!.eglBaseContext,null); setMirror(id==Api.miId); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT) }
        grid.addView(v,android.widget.FrameLayout.LayoutParams(-1,-1))
        people.visibility=View.GONE
        tiles[id]=v; tracks[id]=t; t.addSink(v); acomodar()
    }
    private fun removeTile(id:Int) { tiles.remove(id)?.let { v -> tracks.remove(id)?.removeSink(v); grid.removeView(v); v.release(); acomodar() } }
    private fun sync(r:JSONObject) {
        val a=r.optJSONArray("participantes") ?: return
        val ids=(0 until a.length()).map { a.optInt(it) }.toSet()
        if(started==0L) started=android.os.SystemClock.elapsedRealtime()
        val seconds=(android.os.SystemClock.elapsedRealtime()-started)/1000
        status.text=ids.size.toString()+" participantes · "+String.format(java.util.Locale.US,"%02d:%02d",seconds/60,seconds%60)
        if(!video) people.text="●  ".repeat(minOf(ids.size,4)).trim()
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
        closed=true; h.removeCallbacksAndMessages(null); Eventos.dejar(listener)
        if(sala.isNotEmpty()) Api.enFondoSimple { Api.post("/api/grupollamada/salir","chat" to chat,"id" to sala) }
        tiles.keys.toList().forEach { removeTile(it) }; rtc?.close()
        try { camera?.stopCapture() } catch(_:Exception) {}
        camera?.dispose(); helper?.dispose(); videoTrack?.dispose(); audioTrack?.dispose(); videoSource?.dispose(); audioSource?.dispose(); factory?.dispose(); egl?.release()
        audio.mode=AudioManager.MODE_NORMAL; audio.isSpeakerphoneOn=false; ServicioMusica.enLlamada=false
        super.onDestroy()
    }
}
