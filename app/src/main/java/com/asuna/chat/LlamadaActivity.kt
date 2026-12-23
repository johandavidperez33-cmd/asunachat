package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.*

/** 📞 Lo que llega de las llamadas mientras la pantalla de llamada todavía no está abierta. */
object Llamadas {
    val pendientes = mutableMapOf<Int, MutableList<JSONObject>>()
    @Volatile var activa = 0

    /** Lo llama Eventos con cada evento del servidor. */
    fun evento(c: Context, e: JSONObject) {
        val id = e.optInt("llamada")
        when (e.optString("tipo")) {
            "llamada_entrante" -> if (activa == 0) sonar(c, e) else Api.enFondoSimple { Api.post("/api/llamadas/$id/fin", "duracion" to 0) }
            "senal" -> if (activa != id) pendientes.getOrPut(id) { mutableListOf() }.add(e.optJSONObject("datos") ?: JSONObject())
            "llamada_fin" -> if (activa != id) { pendientes.remove(id); quitarAviso(c, id) }
        }
    }

    private fun sonar(c: Context, e: JSONObject) {
        ServicioMusica.interrumpir()
        val i = Intent(c, LlamadaActivity::class.java).putExtra("entrante", true).putExtra("llamada", e.optInt("llamada"))
            .putExtra("video", e.optBoolean("video")).putExtra("de", e.optJSONObject("de")?.toString() ?: "{}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // 📞 Notificación con timbre, pantalla completa y botones Contestar / Rechazar (suena aunque la app esté cerrada)
        Notificaciones.llamada(c, e)
        try { c.startActivity(i) } catch (_: Exception) { }
    }
    fun quitarAviso(c: Context, id: Int) = c.getSystemService(NotificationManager::class.java).cancel(100000 + id)

    fun llamar(a: Activity, otro: JSONObject?, video: Boolean) {
        if (otro == null) { Ui.aviso(a, "Las llamadas de grupo llegan pronto"); return }
        if (otro.optString("usuario") == "asunaia") { Ui.aviso(a, "Asuna IA todavía no contesta llamadas"); return }
        if (Api.esLocal) { Ui.aviso(a, "Las llamadas solo funcionan con el servidor de verdad"); return }
        if (ServicioLlamada.ocupada(a)) return
        a.startActivity(Intent(a, LlamadaActivity::class.java).putExtra("video", video).putExtra("de", otro.toString()))
    }
}

/** 📞 Pantalla de llamada y videollamada (WebRTC, de persona a persona). */
class LlamadaActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var llamada = 0
    private var entrante = false
    private var video = false
    private lateinit var otro: JSONObject
    private var conectada = false
    private var inicio = 0L
    private var terminada = false

    private var egl: EglBase? = null
    private var fabrica: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var camara: CameraVideoCapturer? = null
    private var ayudante: SurfaceTextureHelper? = null
    private var pistaAudio: AudioTrack? = null
    private var pistaVideo: VideoTrack? = null
    private var remotoListo = false
    private val iceEnEspera = mutableListOf<IceCandidate>()
    private var frontal = true
    private var calidadElegida = 720   // (HD por defecto: 1080p y 4K calientan el celular; se suben con ✨ HD)

    private lateinit var estado: TextView
    private lateinit var tiempo: TextView
    private lateinit var lejos: SurfaceViewRenderer
    private lateinit var cerca: SurfaceViewRenderer
    private lateinit var cara: View
    private lateinit var botones: LinearLayout
    private lateinit var calidadBoton: TextView
    private var timbre: android.media.Ringtone? = null
    private var tono: ToneGenerator? = null
    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    /** 🔊 Altavoz o auricular. En Android 12+ se elige el aparato de salida (la forma vieja falla en algunos celulares). */
    @Suppress("DEPRECATION")
    private fun ponerAltavoz(si: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (si) audio.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { audio.setCommunicationDevice(it) } ?: run { audio.isSpeakerphoneOn = true }
                else audio.clearCommunicationDevice()
            } else audio.isSpeakerphoneOn = si
        } catch (_: Exception) { }
    }
    private var mudo = false
    private var altavoz = false
    private var camaraApagada = false
    private val filtro = FiltroVideo()
    private var pistaRemota: VideoTrack? = null
    private var invertido = false   // true = mi cámara en grande y la otra en el recuadro

    /** 🔄 Pone cada video en su pantalla (grande o recuadro). */
    private fun ponerVistas() {
        pistaVideo?.removeSink(cerca); pistaVideo?.removeSink(lejos)
        pistaRemota?.removeSink(cerca); pistaRemota?.removeSink(lejos)
        // Borra el último cuadro: así el recuadro nunca se queda pegado con la imagen de la otra persona (se veía doble)
        cerca.clearImage()
        pistaVideo?.addSink(if (invertido) lejos else cerca)
        pistaRemota?.addSink(if (invertido) cerca else lejos)
        lejos.setMirror(invertido && frontal); cerca.setMirror(!invertido && frontal)
    }
    // ---------- 📷 Mi cámara se reinicia sola si Android la corta ----------
    @Volatile private var ultimoCuadroMio = 0L
    private val contadorMio = VideoSink { ultimoCuadroMio = System.currentTimeMillis() }
    private val eventosCamara = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(e: String?) { h.postDelayed({ reiniciarCamara() }, 800) }
        override fun onCameraDisconnected() { h.postDelayed({ reiniciarCamara() }, 800) }
        override fun onCameraFreezed(e: String?) { h.postDelayed({ reiniciarCamara() }, 800) }
        override fun onCameraOpening(n: String?) {}
        override fun onFirstFrameAvailable() {}
        override fun onCameraClosed() {}
    }
    private fun reiniciarCamara() {
        if (terminada || camaraApagada || isFinishing) return
        val cam = camara ?: return
        try { cam.stopCapture() } catch (_: Exception) { }
        try {
            val f = CalidadLlamada.formato(this, frontal, calidadElegida)
            cam.startCapture(f?.first ?: 1280, f?.second ?: 720, 30)
        } catch (_: Exception) { }
    }
    /**
     * 🧊 Video con H.264 primero: casi todos los celulares lo comprimen con el chip de video (no con el procesador),
     * que es lo que más calentaba. Si el celular no tiene H.264 por chip, no aparece en la lista y sigue con VP8.
     */
    private fun preferirH264() {
        val f = fabrica ?: return; val p = pc ?: return
        try {
            val codecs = f.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
            val orden = codecs.sortedBy { if (it.name.equals("H264", true)) 0 else if (it.name.equals("VP8", true)) 1 else 2 }
            p.transceivers.filter { it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO }.forEach { it.setCodecPreferences(orden) }
        } catch (_: Throwable) { }
    }

    // ---------- 🌡️ Sin calentar ----------
    private var dejarDeVigilar: () -> Unit = {}
    private var pausadaPorFondo = false
    /** Muy caliente: baja a 480p y menos datos (se puede volver a subir con ✨ HD). */
    private fun enfriar() {
        val cam = camara ?: return
        try {
            cam.changeCaptureFormat(640, 480, 24)
            pc?.senders?.filter { it.track() is VideoTrack }?.forEach { e -> val p = e.parameters; p.encodings.forEach { it.maxBitrateBps = 1_000_000 }; e.parameters = p }
            Ui.aviso(this, "🌡️ El celular está muy caliente: bajé la calidad del video")
        } catch (_: Exception) { }
    }
    override fun onStop() {
        super.onStop()
        // Saliste de la app sin ventanita: tu cámara se pausa (no gasta batería ni calienta); el audio sigue
        if (video && conectada && !terminada && !camaraApagada && !(Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode)) {
            try { camara?.stopCapture(); pausadaPorFondo = true } catch (_: Exception) { }
        }
    }
    override fun onStart() {
        super.onStart()
        if (pausadaPorFondo) { pausadaPorFondo = false; reiniciarCamara() }
    }

    private fun intercambiar() { if (pistaRemota == null) return; invertido = !invertido; ponerVistas() }

    private val oyente: (JSONObject) -> Unit = { e -> if (e.optInt("llamada") == llamada && llamada != 0) alEvento(e) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        ServicioMusica.enLlamada = true
        ServicioMusica.interrumpir()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        entrante = intent.getBooleanExtra("entrante", false)
        llamada = intent.getIntExtra("llamada", 0)
        video = intent.getBooleanExtra("video", false)
        otro = try { JSONObject(intent.getStringExtra("de") ?: "{}") } catch (_: Exception) { JSONObject() }
        if (entrante) Llamadas.activa = llamada
        armarPantalla()
        Eventos.escuchar(oyente)
        if (entrante) { estado.text = if (video) "📹 Videollamada entrante" else "📞 Llamada entrante"; ponerBotonesEntrante()
            if (intent.getBooleanExtra("contestarYa", false)) contestarDesdeAviso() else sonarTimbre() }
        else { estado.text = "Llamando…"; ponerBotonesEnLlamada(); pedirPermisos { empezarSaliente() } }
        // Sin respuesta en 45 s: se cuelga sola
        h.postDelayed({ if (!conectada && !terminada) { estado.text = if (entrante) "Llamada perdida" else "No contestó"; colgar() } }, 45000)
    }

    // ---------- 🖼️ Pantalla ----------
    private fun armarPantalla() {
        val raiz = FrameLayout(this).apply { setBackgroundColor(0xFF0B0B0E.toInt()) }
        egl = EglBase.create()
        lejos = SurfaceViewRenderer(this).apply { init(egl!!.eglBaseContext, null); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL); visibility = View.GONE }
        raiz.addView(lejos, FrameLayout.LayoutParams(-1, -1))
        cerca = SurfaceViewRenderer(this).apply { init(egl!!.eglBaseContext, null); setMirror(true); setZOrderMediaOverlay(true); visibility = View.GONE }
        cerca.setOnClickListener { intercambiar() }
        // 🔍 Pellizcar para hacer zoom a mi cámara
        val lupa = Ui.texto(this, "", 14f, Color.WHITE, true).apply { gravity = Gravity.CENTER; visibility = View.GONE
            background = Ui.fondo(0x88000000.toInt(), Ui.dp(context, 14).toFloat()); setPadding(Ui.dp(context, 12), Ui.dp(context, 5), Ui.dp(context, 12), Ui.dp(context, 5)) }
        val pellizco = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                if (!video) return false
                filtro.zoom = (filtro.zoom * d.scaleFactor).coerceIn(1f, 4f)
                lupa.text = String.format("%.1fx", filtro.zoom); lupa.visibility = View.VISIBLE
                h.removeCallbacksAndMessages("lupa"); h.postAtTime({ lupa.visibility = View.GONE }, "lupa", android.os.SystemClock.uptimeMillis() + 1200)
                return true
            }
        })
        raiz.setOnTouchListener { _, e -> pellizco.onTouchEvent(e); true }
        raiz.addView(lupa, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        // 🪟 Mi cámara en una ventanita redondeada con borde y sombra
        val marcoCerca = FrameLayout(this).apply {
            background = Ui.fondo(0xFF000000.toInt(), Ui.dp(context, 20).toFloat()); elevation = Ui.dp(context, 8).toFloat()
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true
            foreground = Ui.fondo(0, Ui.dp(context, 20).toFloat()).apply { setStroke(Ui.dp(context, 2), 0xCCFFFFFF.toInt()) }
            visibility = View.GONE
        }
        marcoCerca.addView(cerca, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(marcoCerca, FrameLayout.LayoutParams(Ui.dp(this, 104), Ui.dp(this, 150), Gravity.TOP or Gravity.END).apply {
            topMargin = Ui.dp(this@LlamadaActivity, 104); rightMargin = Ui.dp(this@LlamadaActivity, 16) })
        cercaMarco = marcoCerca
        cara = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(context, 110), 0, 0)
            addView(Ui.avatar(context, 120, otro.optString("nombre", "?"), otro.optString("foto").ifEmpty { null }.takeIf { !otro.isNull("foto") }))
            addView(Ui.texto(context, otro.optString("nombre"), 28f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 20), 0, 0) })
        }
        raiz.addView(cara, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        estado = Ui.texto(this, "", 16f, 0xFFCCCCCC.toInt()).apply { gravity = Gravity.CENTER }
        tiempo = Ui.texto(this, "", 15f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        info.addView(estado); info.addView(tiempo)
        raiz.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = Ui.dp(this@LlamadaActivity, 360) })
        // Degradado arriba para que se lea el nombre sobre el video
        raiz.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xAA000000.toInt(), 0)) },
            FrameLayout.LayoutParams(-1, Ui.dp(this, 150), Gravity.TOP))
        botones = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        raiz.addView(botones, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = Ui.dp(this@LlamadaActivity, 22) })
        // ✨ HD y 🎨 filtros: botoncitos arriba a la derecha
        chips = LinearLayout(this).apply { visibility = View.GONE }
        raiz.addView(chips, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = Ui.dp(this@LlamadaActivity, 46); rightMargin = Ui.dp(this@LlamadaActivity, 14) })
        // 🎨 Tira de filtros (como WhatsApp): aparece encima de los botones
        tiraFiltros = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; visibility = View.GONE; clipToPadding = false
            setPadding(Ui.dp(context, 10), 0, Ui.dp(context, 10), 0) }
        raiz.addView(tiraFiltros, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = Ui.dp(this@LlamadaActivity, 100) })
        // 🔽 Minimizar: vuelve a la app y la llamada sigue
        bajar = ServicioLlamada.botonMinimizar(this) { minimizar() }.apply { visibility = View.GONE }
        raiz.addView(bajar, ServicioLlamada.lugarMinimizar(this))
        setContentView(raiz)
    }
    private lateinit var bajar: View
    /** Con video conectado queda en la ventanita flotante; si no (voz, o todavía timbrando), con la barra verde arriba. */
    private fun minimizar() { if (terminada) cerrar() else if (!ventanita()) ServicioLlamada.minimizar(this) }

    private fun boton(icono: Int, texto: String, fondo: Int, tinta: Int = Color.WHITE, tam: Int = 48, hacer: (View) -> Unit): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(Ui.dp(context, 2), 0, Ui.dp(context, 2), 0) }
        val b = FrameLayout(this).apply {
            background = Ui.fondo(fondo, Ui.dp(context, tam / 2).toFloat())
            addView(Ui.icono(context, icono, tinta, 28), FrameLayout.LayoutParams(Ui.dp(context, 28), Ui.dp(context, 28), Gravity.CENTER))
            setOnClickListener { hacer(this) }
        }
        col.addView(b, LinearLayout.LayoutParams(Ui.dp(this, tam), Ui.dp(this, tam)))
        col.addView(Ui.texto(this, texto, 12f, 0xFFDDDDDD.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 6), 0, 0) })
        return col
    }
    private lateinit var chips: LinearLayout
    private var cercaMarco: View? = null
    /** Botón redondo solo con ícono, para la barra flotante. */
    private fun redondo(icono: Int, fondo: Int, tinta: Int = Color.WHITE, tam: Int = 46, desc: String, hacer: (View) -> Unit) = FrameLayout(this).apply {
        contentDescription = desc
        background = Ui.fondo(fondo, Ui.dp(context, tam / 2).toFloat())
        addView(Ui.icono(context, icono, tinta, 22), FrameLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), Gravity.CENTER))
        setOnClickListener { hacer(this) }
    }
    private fun chip(t: String, hacer: () -> Unit) = Ui.texto(this, t, 12f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(0x88000000.toInt(), Ui.dp(context, 15).toFloat()).apply { setStroke(1, 0x33FFFFFF) }
        setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6)); setOnClickListener { hacer() }
    }
    private fun pintarBoton(v: View, activo: Boolean) = ((v as FrameLayout).apply { background = Ui.fondo(if (activo) Color.WHITE else 0x33FFFFFF, Ui.dp(context, 23).toFloat()) }
        .getChildAt(0) as android.widget.ImageView).setColorFilter(if (activo) Ui.NEGRO else Color.WHITE)

    private fun ponerBotonesEntrante() {
        botones.removeAllViews()
        val fila=LinearLayout(this).apply { gravity=Gravity.CENTER }
        botones.addView(fila,LinearLayout.LayoutParams(-1,-2))
        fila.addView(boton(R.drawable.ic_llamada, "Rechazar", 0xFFFF3B30.toInt(), tam = 72) { colgar() }, LinearLayout.LayoutParams(0, -2, 1f))
        fila.addView(boton(if (video) R.drawable.ic_video else R.drawable.ic_llamada, "Contestar", 0xFF34C759.toInt(), tam = 72) {
            pararTimbre(); pedirPermisos { contestar() } }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun ponerBotonesEnLlamada() {
        botones.removeAllViews()
        bajar.visibility = View.VISIBLE
        // 💊 Barra flotante y delgada con solo íconos (ocupa poco espacio)
        val fila = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fondo(0xCC1C1C20.toInt(), Ui.dp(context, 30).toFloat()); elevation = Ui.dp(context, 10).toFloat()
            setPadding(Ui.dp(context, 8), Ui.dp(context, 7), Ui.dp(context, 8), Ui.dp(context, 7))
        }
        botones.addView(fila, LinearLayout.LayoutParams(-2, -2))
        val lp = { LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)).apply { setMargins(Ui.dp(this@LlamadaActivity, 5), 0, Ui.dp(this@LlamadaActivity, 5), 0) } }
        altavoz = video
        fila.addView(redondo(R.drawable.ic_mic, 0x33FFFFFF, desc = "Silenciar") { v -> mudo = !mudo; pistaAudio?.setEnabled(!mudo); pintarBoton(v, mudo) }, lp())
        fila.addView(redondo(R.drawable.ic_sonido, if (altavoz) Color.WHITE else 0x33FFFFFF, if (altavoz) Ui.NEGRO else Color.WHITE, desc = "Altavoz") { v ->
            altavoz = !altavoz; ponerAltavoz(altavoz); pintarBoton(v, altavoz) }, lp())
        if (video) {
            fila.addView(redondo(R.drawable.ic_video, 0x33FFFFFF, desc = "Cámara") { v ->
                camaraApagada = !camaraApagada; pistaVideo?.setEnabled(!camaraApagada); cercaMarco?.visibility = if (camaraApagada) View.INVISIBLE else View.VISIBLE
                pintarBoton(v, camaraApagada) }, lp())
            fila.addView(redondo(R.drawable.ic_girar, 0x33FFFFFF, desc = "Girar") { camara?.switchCamera(null); frontal = !frontal; ponerVistas() }, lp())
            chips.removeAllViews(); chips.visibility = View.VISIBLE
            calidadBoton = chip("✨ HD") { elegirCalidad() }
            chips.addView(calidadBoton); chips.addView(chip("🎨") { elegirFiltro() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@LlamadaActivity, 6) })
        }
        fila.addView(redondo(R.drawable.ic_llamada, 0xFFFF3B5C.toInt(), tam = 52, desc = "Colgar") { colgar() }, LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)).apply { leftMargin = Ui.dp(this@LlamadaActivity, 5) })
    }

    // ---------- 🎨 Filtros de cámara ----------
    private lateinit var tiraFiltros: android.widget.HorizontalScrollView
    private fun elegirCalidad() {
        CalidadLlamada.elegir(this,calidadElegida) { h ->
            val cam=camara ?: run { Ui.aviso(this,"Espera a que se inicie la cámara"); return@elegir }
            val f=CalidadLlamada.formato(this,frontal,h)
            if(f==null) { Ui.aviso(this,"Formato no disponible"); return@elegir }
            try {
                cam.changeCaptureFormat(f.first,f.second,30)
                calidadElegida=h
                if(::calidadBoton.isInitialized) calidadBoton.text="Calidad · "+f.second+"p  ›"
                pc?.senders?.filter { it.track() is VideoTrack }?.forEach { e ->
                    val p=e.parameters
                    p.encodings.forEach { it.maxBitrateBps=if(h==2160) 16_000_000 else if(h==1080) 6_000_000 else 2_500_000; it.minBitrateBps=100_000 }
                    e.parameters=p
                }
                Ui.aviso(this,"Captura solicitada: "+f.first+" × "+f.second)
            } catch(_:Exception) { Ui.aviso(this,"No se pudo cambiar la calidad") }
        }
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
                grid.addView(tile,android.widget.GridLayout.LayoutParams().apply { width=(resources.displayMetrics.widthPixels-Ui.dp(this@LlamadaActivity,64))/3; height=Ui.dp(this@LlamadaActivity,76); setMargins(3,3,3,3) })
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

    // ---------- 🔔 Timbre ----------
    private fun sonarTimbre() {
        try { timbre = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply { if (Build.VERSION.SDK_INT >= 28) isLooping = true; play() } } catch (_: Exception) { }
    }
    private fun pararTimbre() { try { timbre?.stop() } catch (_: Exception) { }; try { tono?.release() } catch (_: Exception) { }; tono = null }

    // ---------- 🔐 Permisos ----------
    private var trasPermisos: (() -> Unit)? = null
    private fun pedirPermisos(luego: () -> Unit) {
        val faltan = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (video) Manifest.permission.CAMERA else null)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (faltan.isEmpty()) luego() else { trasPermisos = luego; requestPermissions(faltan.toTypedArray(), 77) }
    }
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(req: Int, permisos: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(req, permisos, r)
        if (req != 77) return
        if (r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) trasPermisos?.invoke()
        else { Ui.aviso(this, "Sin permiso de micrófono${if (video) " o cámara" else ""} no se puede llamar"); colgar() }
    }

    // ---------- 📡 Llamada ----------
    private fun empezarSaliente() = tonoLlamando().also {
        // 🎤 Desde que timbra: así se puede minimizar antes de que contesten sin que Android corte el micrófono
        ServicioLlamada.empezar(this, otro.optString("nombre"), video, conectada = false) { colgar() }
    }.let { Api.enFondoSimple({
        Api.post("/api/llamadas", "para" to otro.optInt("id"), "video" to video)
    }, error = { m -> runOnUiThread { pararTimbre(); estado.text = m; h.postDelayed({ cerrar() }, 1800) } }) { r ->
        runOnUiThread {
            val l = r.getJSONObject("llamada"); llamada = l.optInt("id"); Llamadas.activa = llamada
            if (!l.optBoolean("enLinea")) { pararTimbre(); estado.text = "${otro.optString("nombre")} no está conectado ahora"; terminada = true; h.postDelayed({ cerrar() }, 2500); return@runOnUiThread }
            estado.text = "Sonando…"
            prepararMedios(r.getJSONArray("ice"))
            preferirH264()
            pc?.createOffer(sdp { o -> pc?.setLocalDescription(sdp(), o); mandar(JSONObject().put("sdp", JSONObject().put("type", "offer").put("sdp", o.description))) }, MediaConstraints())
        }
    } }

    /** 📞 "Tuuu… tuuu…" apenas empieza a llamar, como en WhatsApp. Para al contestar o colgar. */
    private fun tonoLlamando() {
        if (tono != null) return
        try { tono = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 90).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) } } catch (_: Exception) { }
    }

    /** ✅ Tocó "Contestar" en la notificación: contesta de una. */
    private var contestando = false
    private fun contestarDesdeAviso() { if (contestando || conectada || terminada) return; contestando = true; pararTimbre(); Llamadas.quitarAviso(this, llamada); pedirPermisos { contestar() } }
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        // La llamada anterior ya terminó y se estaba cerrando: se abre una pantalla nueva para esta
        val nueva = i.hasExtra("de") && !(entrante && i.getIntExtra("llamada", 0) == llamada)
        if (terminada && nueva) { finish(); startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        if (entrante && i.getBooleanExtra("contestarYa", false) && i.getIntExtra("llamada", 0) == llamada) contestarDesdeAviso()
    }
    /** 🪟 Videollamada en ventanita: al salir a otra app (botón de inicio), la llamada sigue en un recuadro flotante. */
    private fun puedeVentanita() = video && conectada && !terminada && Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
    private fun paramsVentanita(): android.app.PictureInPictureParams {
        val b = android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(9, 16))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(puedeVentanita()).setSeamlessResizeEnabled(true)
        return b.build()
    }
    private fun ventanita(): Boolean {
        if (!puedeVentanita()) return false
        return try { enterPictureInPictureMode(paramsVentanita()) } catch (_: Exception) { false }
    }
    override fun onUserLeaveHint() { super.onUserLeaveHint(); if (Build.VERSION.SDK_INT < 31) ventanita() }
    override fun onPictureInPictureModeChanged(enVentana: Boolean, cfg: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(enVentana, cfg)
        // En la ventanita solo se ve el video de la otra persona: sin botones ni textos
        val v = if (enVentana) View.GONE else View.VISIBLE
        botones.visibility = v; estado.visibility = v; tiempo.visibility = v; bajar.visibility = v
        if (!camaraApagada) cercaMarco?.visibility = v
        if (video) chips.visibility = v
    }
    /** Al conectar se avisa a Android que esta pantalla puede pasar sola a ventanita (Android 12+). */
    private fun activarVentanita() { if (Build.VERSION.SDK_INT >= 31 && puedeVentanita()) try { setPictureInPictureParams(paramsVentanita()) } catch (_: Exception) { } }
    override fun onResume() {
        super.onResume()
        // 📷 Al volver a la app: si mi cámara se quedó congelada (Android la cortó), se vuelve a prender
        if (video && conectada && !terminada && !camaraApagada) h.postDelayed({ if (System.currentTimeMillis() - ultimoCuadroMio > 1500) reiniciarCamara() }, 1500)
        // La pantalla de llamada ya se ve: su propio timbre suena, el de la notificación se quita para no sonar doble
        if (entrante && !conectada && !terminada && !contestando) Llamadas.quitarAviso(this, llamada)
    }

    private fun contestar() {
        ponerBotonesEnLlamada(); estado.text = "Conectando…"
        ServicioLlamada.empezar(this, otro.optString("nombre"), video, conectada = false, espera = "Conectando…") { colgar() }
        Llamadas.quitarAviso(this, llamada)
        Api.enFondoSimple({ Api.post("/api/llamadas/$llamada/contestar") }, error = { m -> runOnUiThread { estado.text = m; h.postDelayed({ cerrar() }, 1800) } }) { r ->
            runOnUiThread {
                prepararMedios(r.getJSONArray("ice"))
                // La oferta y los candidatos que llegaron mientras sonaba
                Llamadas.pendientes.remove(llamada)?.forEach { senal(it) }
            }
        }
    }

    private fun alEvento(e: JSONObject) {
        when (e.optString("tipo")) {
            "senal" -> senal(e.optJSONObject("datos") ?: return)
            "llamada_contestada" -> { pararTimbre(); estado.text = "Conectando…" }
            "llamada_fin" -> { estado.text = if (conectada) "Llamada finalizada" else if (entrante) "Llamada perdida" else "Rechazada"; terminada = true; ServicioLlamada.terminar(this); h.postDelayed({ cerrar() }, 1200) }
        }
    }

    private fun senal(d: JSONObject) {
        val p = pc ?: run { Llamadas.pendientes.getOrPut(llamada) { mutableListOf() }.add(d); return }
        d.optJSONObject("sdp")?.let { s ->
            val tipo = if (s.optString("type") == "offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
            p.setRemoteDescription(sdp(listo = {
                remotoListo = true; iceEnEspera.forEach { p.addIceCandidate(it) }; iceEnEspera.clear()
                if (tipo == SessionDescription.Type.OFFER) { preferirH264() }
                if (tipo == SessionDescription.Type.OFFER) p.createAnswer(sdp { a ->
                    p.setLocalDescription(sdp(), a); mandar(JSONObject().put("sdp", JSONObject().put("type", "answer").put("sdp", a.description))) }, MediaConstraints())
            }), SessionDescription(tipo, s.optString("sdp")))
        }
        d.optJSONObject("ice")?.let { i ->
            val c = IceCandidate(i.optString("sdpMid"), i.optInt("sdpMLineIndex"), i.optString("candidate"))
            if (remotoListo) p.addIceCandidate(c) else iceEnEspera.add(c)
        }
    }

    private fun mandar(datos: JSONObject) { val id = llamada; Api.enFondoSimple { Api.post("/api/llamadas/$id/senal", "datos" to datos) } }

    private fun prepararMedios(ice: JSONArray) {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        ponerAltavoz(video)
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions())
        val ctx = egl!!.eglBaseContext
        val f = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(ctx, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(ctx))
            .createPeerConnectionFactory()
        fabrica = f
        val servidores = (0 until ice.length()).map { ice.getJSONObject(it) }.map { s ->
            val urls = s.optJSONArray("urls")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf(s.optString("urls"))
            PeerConnection.IceServer.builder(urls).apply {
                if (s.has("username")) { setUsername(s.optString("username")); setPassword(s.optString("credential")) }
            }.createIceServer()
        }
        val cfg = PeerConnection.RTCConfiguration(servidores).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
        pc = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) { mandar(JSONObject().put("ice", JSONObject().put("sdpMid", c.sdpMid).put("sdpMLineIndex", c.sdpMLineIndex).put("candidate", c.sdp))) }
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) { runOnUiThread {
                when (s) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> if (!conectada) alConectar()
                    PeerConnection.IceConnectionState.DISCONNECTED -> estado.text = "Reconectando…"
                    PeerConnection.IceConnectionState.FAILED -> { estado.text = "No se pudo conectar"; colgar() }
                    else -> {}
                }
            } }
            override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {
                (r.track() as? VideoTrack)?.let { t -> runOnUiThread { pistaRemota = t; ponerVistas(); lejos.visibility = View.VISIBLE; cara.visibility = View.GONE
                    // Con video: nombre y tiempo arriba a la izquierda, sobre el degradado
                    (estado.parent as? View)?.let { info -> (info as LinearLayout).gravity = Gravity.START
                        info.layoutParams = (info.layoutParams as FrameLayout.LayoutParams).apply { topMargin = Ui.dp(this@LlamadaActivity, 46); leftMargin = Ui.dp(this@LlamadaActivity, 64) }
                        if (info.findViewWithTag<View>("nombre") == null) info.addView(Ui.texto(this@LlamadaActivity, otro.optString("nombre"), 19f, Color.WHITE, true).apply { tag = "nombre" }, 0) }
                    estado.gravity = Gravity.START; tiempo.gravity = Gravity.START } }
            }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: MediaStream) {}
            override fun onRemoveStream(s: MediaStream) {}
            override fun onDataChannel(d: DataChannel) {}
            override fun onRenegotiationNeeded() {}
        })
        pistaAudio = f.createAudioTrack("audio0", f.createAudioSource(MediaConstraints()))
        pc?.addTrack(pistaAudio, listOf("asuna"))
        if (video) {
            val enum = Camera2Enumerator(this)
            val nombre = enum.deviceNames.firstOrNull { enum.isFrontFacing(it) } ?: enum.deviceNames.firstOrNull()
            if (nombre != null) {
                camara = enum.createCapturer(nombre, eventosCamara)
                ayudante = SurfaceTextureHelper.create("camara", ctx)
                val fuente = f.createVideoSource(false)
                fuente.setVideoProcessor(filtro)
                camara!!.initialize(ayudante, applicationContext, fuente.capturerObserver)
                // 🎥 HD 720p a 30 cuadros por defecto: nítido y sin calentar el celular (1080p y 4K se eligen con ✨ HD)
                val formatos = try { enum.getSupportedFormats(nombre) } catch (_: Exception) { null }
                val mejor = formatos?.filter { it.width <= 1280 && it.height <= 720 && it.framerate.max >= 30000 }?.maxByOrNull { it.width * it.height }
                camara!!.startCapture(mejor?.width ?: 1280, mejor?.height ?: 720, 30)
                pistaVideo = f.createVideoTrack("video0", fuente)
                pistaVideo?.addSink(contadorMio)
                ponerVistas()
                val emisor = pc?.addTrack(pistaVideo, listOf("asuna"))
                // Hasta 2,5 Mbps en HD (más solo si eliges 1080p/4K) y, si la red se pone lenta, baja la nitidez antes que congelarse
                try { emisor?.let { e -> val p = e.parameters
                    p.encodings.forEach { it.maxBitrateBps = 2_500_000; it.minBitrateBps = 300_000; it.maxFramerate = 30 }
                    p.degradationPreference = org.webrtc.RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
                    e.parameters = p } } catch (_: Exception) { }
                cerca.visibility = View.VISIBLE; cercaMarco?.visibility = View.VISIBLE
            }
        }
    }

    private fun alConectar() {
        conectada = true; pararTimbre(); activarVentanita(); inicio = System.currentTimeMillis()
        if (video) dejarDeVigilar = Calor.vigilar(this) { enfriar() }
        ServicioLlamada.conectada(this)   // empieza el contador en la notificación y la barra verde
        estado.text = if (video) "" else "En llamada"
        h.post(object : Runnable { override fun run() {
            if (terminada) return
            val s = (System.currentTimeMillis() - inicio) / 1000
            tiempo.text = "%d:%02d".format(s / 60, s % 60); h.postDelayed(this, 1000)
        } })
    }

    private fun sdp(listo: () -> Unit = {}, creado: ((SessionDescription) -> Unit)? = null) = object : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) { creado?.invoke(d) }
        override fun onSetSuccess() { runOnUiThread { listo() } }
        override fun onCreateFailure(e: String?) {}
        override fun onSetFailure(e: String?) {}
    }

    private fun colgar() {
        if (!terminada && llamada != 0) {
            val id = llamada; val dur = if (conectada) (System.currentTimeMillis() - inicio) / 1000 else 0
            Api.enFondoSimple { Api.post("/api/llamadas/$id/fin", "duracion" to dur) }
        }
        terminada = true
        ServicioLlamada.terminar(this)
        if (estado.text.isNullOrEmpty() || conectada) estado.text = "Llamada finalizada"
        h.postDelayed({ cerrar() }, 700)
    }

    private fun cerrar() { if (!isFinishing) finish() }

    override fun onDestroy() {
        if (!terminada && llamada != 0) { val id = llamada; Api.enFondoSimple { Api.post("/api/llamadas/$id/fin", "duracion" to 0) } }
        terminada = true
        ServicioLlamada.terminar(this)
        dejarDeVigilar()
        h.removeCallbacksAndMessages(null)
        Eventos.dejar(oyente); pararTimbre()
        if (llamada != 0) Llamadas.quitarAviso(this, llamada)
        if (Llamadas.activa == llamada) Llamadas.activa = 0
        try { camara?.stopCapture() } catch (_: Exception) { }
        camara?.dispose(); ayudante?.dispose()
        pc?.close(); pc?.dispose(); fabrica?.dispose()
        lejos.release(); cerca.release(); egl?.release()
        ponerAltavoz(false); audio.mode = AudioManager.MODE_NORMAL
        ServicioMusica.enLlamada = false
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (entrante && bajar.visibility != View.VISIBLE) colgar() else minimizar() }
}
