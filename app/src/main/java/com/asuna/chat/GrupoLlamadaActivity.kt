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
    private lateinit var grid: GridLayout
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
        video = intent.getBooleanExtra("video",false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(Ui.PANEL2,Ui.FONDO,Ui.PANEL)); setPadding(Ui.dp(context,20),Ui.dp(context,28),Ui.dp(context,20),Ui.dp(context,16)) }
        status = TextView(this).apply { text = "Conectando al grupo…"; textSize = 20f; setTextColor(-1); gravity = Gravity.CENTER }
        root.addView(TextView(this).apply { text=if(video) "Videollamada grupal" else "Llamada grupal"; textSize=24f; setTextColor(Ui.TEXTO); gravity=Gravity.CENTER; setTypeface(null,android.graphics.Typeface.BOLD) })
        root.addView(status)
        people=TextView(this).apply { text="◉"; textSize=72f; gravity=Gravity.CENTER; setTextColor(Ui.TEXTO); setPadding(0,32,0,24) }
        root.addView(people)
        quality=TextView(this).apply { text="Calidad de vídeo · HD / 4K  ›"; background=Ui.fondo(Ui.PANEL2,Ui.dp(context,16).toFloat()); gravity=Gravity.CENTER; setTextColor(Ui.GRIS); setPadding(0,8,0,16) }
        if(video) root.addView(quality,LinearLayout.LayoutParams(-1,Ui.dp(this,48)).apply { bottomMargin=Ui.dp(this@GrupoLlamadaActivity,12) })
        grid = GridLayout(this).apply { columnCount = 2 }
        val scroll = ScrollView(this).apply { addView(grid) }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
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
            button("Girar",R.drawable.ic_girar) { camera?.switchCamera(null) }
        }
        root.addView(controls)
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
        Api.enFondoSimple({ Api.post("/api/grupollamada/unir","chat" to chat,"video" to video) },error={ m -> h.post { status.text=if(m.contains("No existe",true)) "Llamadas grupales aún no disponibles en el servidor" else m } }) { r -> h.post {
            if(closed) { Api.enFondoSimple { Api.post("/api/grupollamada/salir","chat" to chat,"id" to r.optString("id")) }; return@post }
            sala=r.optString("id"); video=r.optBoolean("video")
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
        if(video) {
            val en=Camera2Enumerator(this)
            val name=en.deviceNames.firstOrNull { en.isFrontFacing(it) } ?: en.deviceNames.firstOrNull()
            if(name!=null) {
                camera=en.createCapturer(name,null); helper=SurfaceTextureHelper.create("grupoCam",ctx)
                videoSource=f.createVideoSource(false); camera?.initialize(helper,applicationContext,videoSource!!.capturerObserver)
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
        val name=en.deviceNames.firstOrNull { en.isFrontFacing(it) } ?: en.deviceNames.firstOrNull() ?: return
        val formats=en.getSupportedFormats(name).orEmpty()
        val format=formats.filter { it.width<=w && it.height<=h }.maxByOrNull { it.width*it.height } ?: return
        try { cam.changeCaptureFormat(format.width,format.height,30); captureWidth=format.width; captureHeight=format.height; quality.text="Captura solicitada: "+format.width+" × "+format.height } catch(_:Exception) { quality.text="Calidad no disponible" }
    }
    private fun tile(id:Int,t:VideoTrack) {
        removeTile(id)
        val v=SurfaceViewRenderer(this).apply { init(egl!!.eglBaseContext,null); setMirror(id==Api.miId); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT) }
        val w=(resources.displayMetrics.widthPixels-Ui.dp(this,48))/2
        grid.addView(v,GridLayout.LayoutParams().apply { width=w; height=w; setMargins(4,4,4,4) })
        people.visibility=View.GONE
        tiles[id]=v; tracks[id]=t; t.addSink(v)
    }
    private fun removeTile(id:Int) { tiles.remove(id)?.let { v -> tracks.remove(id)?.removeSink(v); grid.removeView(v); v.release() } }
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
    private fun poll() {
        if(closed)return
        Api.enFondoSimple({ Api.post("/api/grupollamada/estado","chat" to chat,"id" to sala) },error={ h.postDelayed({poll()},3000) }) { r -> h.post {
            if(!closed) { if(!r.optBoolean("activa") || r.optString("id")!=sala) finish() else { sync(r); h.postDelayed({poll()},2000) } }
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
