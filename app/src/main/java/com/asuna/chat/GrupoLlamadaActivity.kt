package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import android.media.AudioManager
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
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF101016.toInt()); setPadding(16,24,16,24) }
        status = TextView(this).apply { text = "Conectando al grupo…"; textSize = 20f; setTextColor(-1); gravity = Gravity.CENTER }
        root.addView(status)
        grid = GridLayout(this).apply { columnCount = 2 }
        val scroll = ScrollView(this).apply { addView(grid) }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun button(label: String, action: (Button)->Unit) { controls.addView(Button(this).apply { text=label; setOnClickListener { action(this) } },LinearLayout.LayoutParams(0,-2,1f)) }
        button("Mic") { b -> audioTrack?.let { it.setEnabled(!it.enabled()); b.text=if(it.enabled()) "Mic" else "Mudo" } }
        button("Audio") { audio.isSpeakerphoneOn = !audio.isSpeakerphoneOn }
        button("Cámara") { b -> videoTrack?.let { it.setEnabled(!it.enabled()); b.text=if(it.enabled()) "Cámara" else "Apagada" } }
        button("Girar") { camera?.switchCamera(null) }
        button("Salir") { finish() }
        root.addView(controls); setContentView(root)
        Eventos.escuchar(listener)
        val permissions = listOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.CAMERA).filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(permissions.isEmpty()) join() else requestPermissions(permissions.toTypedArray(),91)
    }
    override fun onRequestPermissionsResult(r:Int,p:Array<String>,g:IntArray) {
        super.onRequestPermissionsResult(r,p,g)
        if(r==91) { if(g.isNotEmpty() && g.all { it==PackageManager.PERMISSION_GRANTED }) join() else finish() }
    }
    private fun join() {
        Api.enFondoSimple({ Api.post("/api/grupollamada/unir","chat" to chat,"video" to video) },error={ m -> h.post { status.text=m } }) { r -> h.post {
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
                camera?.startCapture(640,480,20); videoTrack=f.createVideoTrack("grupoVideo",videoSource)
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
    private fun tile(id:Int,t:VideoTrack) {
        removeTile(id)
        val v=SurfaceViewRenderer(this).apply { init(egl!!.eglBaseContext,null); setMirror(id==Api.miId); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT) }
        val w=(resources.displayMetrics.widthPixels-40)/2
        grid.addView(v,GridLayout.LayoutParams().apply { width=w; height=w })
        tiles[id]=v; tracks[id]=t; t.addSink(v)
    }
    private fun removeTile(id:Int) { tiles.remove(id)?.let { v -> tracks.remove(id)?.removeSink(v); grid.removeView(v); v.release() } }
    private fun sync(r:JSONObject) {
        val a=r.optJSONArray("participantes") ?: return
        val ids=(0 until a.length()).map { a.optInt(it) }.toSet()
        status.text=(if(video) "Videollamada" else "Llamada grupal")+" · "+ids.size+" participantes"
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
