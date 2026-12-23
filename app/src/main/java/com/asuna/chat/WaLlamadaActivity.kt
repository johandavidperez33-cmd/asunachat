package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.graphics.Color
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 📞📹 Llamada de voz y videollamada de WhatsApp dentro de AsunaChat (experimental).
 * El servidor habla con WhatsApp; aquí solo se manda el micrófono y se oye a la otra persona
 * (audio PCM 16 kHz mono, el mismo formato que usa el servidor).
 * 📹 Video: ver WaVideo.kt (el celular comprime y descomprime; el servidor solo lo pasa).
 * Extras: "id" (llamada que entra), "chat", "nombre", "llamar" (true = llamar tú a ese chat), "video".
 */
class WaLlamadaActivity : Activity() {
    companion object {
        private const val TASA = 16000
        private const val CUADRO = 1920   // 60 ms de audio
        @Volatile var actual: WaLlamadaActivity? = null

        /** Eventos del servidor: "wa_llamada_estado" y "wa_llamada_fin". */
        fun evento(e: JSONObject) {
            val a = actual ?: return
            a.runOnUiThread { a.alEvento(e) }
        }
    }

    private var id = ""
    private var chat = 0
    private lateinit var estado: TextView
    private lateinit var botones: LinearLayout
    @Volatile private var sonando = false
    private var silencio = false
    private var altavoz = false
    private var inicio = 0L
    private val reloj = Handler(Looper.getMainLooper())
    private var mic: Thread? = null
    private var oido: Thread? = null
    private var conMic: HttpURLConnection? = null
    private var conOido: HttpURLConnection? = null
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var pendiente: (() -> Unit)? = null
    private var video = false
    private var camaraApagada = false
    private var egl: org.webrtc.EglBase? = null
    private var raiz: FrameLayout? = null
    private var mia: org.webrtc.SurfaceViewRenderer? = null
    private var camara: CamaraWa? = null
    private var pantalla: PantallaWa? = null

    private lateinit var tiempo: TextView
    private lateinit var chips: LinearLayout
    private var info: LinearLayout? = null
    private fun chip(t: String, hacer: () -> Unit) = Ui.texto(this, t, 12f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(0x88000000.toInt(), Ui.dp(context, 15).toFloat()).apply { setStroke(1, 0x33FFFFFF) }
        setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6)); setOnClickListener { hacer() }
    }
    private fun ponerChips() {
        val c = camara ?: return
        chips.removeAllViews(); chips.visibility = android.view.View.VISIBLE
        chips.addView(chip(if (c.calidad >= 720) "✨ HD" else "✨ 480p") {
            CalidadLlamada.elegir(this, c.calidad, listOf(Triple(480, "Normal · 480p", "Fluido, no calienta el celular"), Triple(720, "HD · 720p", "Lo más nítido que acepta WhatsApp (gasta más batería)"))) { h ->
                camara?.cambiarCalidad(h); ponerChips()
                Ui.aviso(this, "Tu video sale en ${h}p. La calidad que tú recibes la decide el WhatsApp de la otra persona.")
            }
        })
    }
    /** Con video: nombre y tiempo arriba a la izquierda, sobre el degradado (como en AsunaChat). */
    private fun infoArriba() {
        val i = info ?: return
        if (i.findViewWithTag<android.view.View>("nombre") != null) return
        i.gravity = Gravity.START
        i.layoutParams = (i.layoutParams as FrameLayout.LayoutParams).apply { topMargin = Ui.dp(this@WaLlamadaActivity, 46); leftMargin = Ui.dp(this@WaLlamadaActivity, 64) }
        i.addView(Ui.texto(this, intent.getStringExtra("nombre") ?: "", 19f, Color.WHITE, true).apply { tag = "nombre" }, 0)
        estado.gravity = Gravity.START; tiempo.gravity = Gravity.START
    }
    private lateinit var cara: LinearLayout
    private lateinit var bajar: android.view.View
    private fun minimizar() { if (sonando) ServicioLlamada.minimizar(this) else finish() }
    private var marcoMia: android.view.View? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        actual = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        id = intent.getStringExtra("id") ?: ""
        chat = intent.getIntExtra("chat", 0)
        video = intent.getBooleanExtra("video", false)
        armarPantalla()
        Notificaciones.finLlamadaWhatsApp(this)
        if (intent.getBooleanExtra("llamar", false)) conPermiso { llamar() } else entrante()
    }

    // ---------- 🖼️ Pantalla (igual que las llamadas de AsunaChat) ----------
    private fun armarPantalla() {
        val nombre = intent.getStringExtra("nombre") ?: "Llamada"
        val r = FrameLayout(this).apply { setBackgroundColor(0xFF0B0B0E.toInt()) }
        raiz = r
        cara = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(context, 110), 0, 0)
            addView(Ui.avatar(context, 120, nombre, intent.getStringExtra("foto")?.takeIf { it.isNotEmpty() && it != "null" }))
            addView(Ui.texto(context, nombre, 28f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 20), 0, 0) })
        }
        r.addView(cara, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        estado = Ui.texto(this, "", 16f, 0xFFCCCCCC.toInt()).apply { gravity = Gravity.CENTER }
        tiempo = Ui.texto(this, "", 15f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        info.addView(estado); info.addView(tiempo)
        r.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = Ui.dp(this@WaLlamadaActivity, 360) })
        r.addView(android.view.View(this).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xAA000000.toInt(), 0)) },
            FrameLayout.LayoutParams(-1, Ui.dp(this, 150), Gravity.TOP))
        botones = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        r.addView(botones, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = Ui.dp(this@WaLlamadaActivity, 22) })
        // ✨ HD: botoncito arriba a la derecha (como en las videollamadas de AsunaChat)
        chips = LinearLayout(this).apply { visibility = android.view.View.GONE }
        r.addView(chips, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = Ui.dp(this@WaLlamadaActivity, 46); rightMargin = Ui.dp(this@WaLlamadaActivity, 14) })
        this.info = info
        // 🔽 Minimizar: vuelve a la app y la llamada sigue
        bajar = ServicioLlamada.botonMinimizar(this) { minimizar() }.apply { visibility = android.view.View.GONE }
        r.addView(bajar, ServicioLlamada.lugarMinimizar(this))
        setContentView(r)
    }

    private fun boton(icono: Int, texto: String, fondo: Int, tam: Int = 72, hacer: () -> Unit): android.view.View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(Ui.dp(context, 2), 0, Ui.dp(context, 2), 0) }
        val b = FrameLayout(this).apply {
            background = Ui.fondo(fondo, Ui.dp(context, tam / 2).toFloat())
            addView(Ui.icono(context, icono, Color.WHITE, 28), FrameLayout.LayoutParams(Ui.dp(context, 28), Ui.dp(context, 28), Gravity.CENTER))
            setOnClickListener { hacer() }
        }
        col.addView(b, LinearLayout.LayoutParams(Ui.dp(this, tam), Ui.dp(this, tam)))
        col.addView(Ui.texto(this, texto, 12f, 0xFFDDDDDD.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 6), 0, 0) })
        return col
    }
    /** Botón redondo solo con ícono, para la barra flotante. */
    private fun redondo(icono: Int, fondo: Int, tinta: Int = Color.WHITE, tam: Int = 46, desc: String, hacer: (android.view.View) -> Unit) = FrameLayout(this).apply {
        contentDescription = desc
        background = Ui.fondo(fondo, Ui.dp(context, tam / 2).toFloat())
        addView(Ui.icono(context, icono, tinta, 22), FrameLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), Gravity.CENTER))
        setOnClickListener { hacer(this) }
    }
    private fun pintarBoton(v: android.view.View, activo: Boolean) = ((v as FrameLayout).apply { background = Ui.fondo(if (activo) Color.WHITE else 0x33FFFFFF, Ui.dp(context, 23).toFloat()) }
        .getChildAt(0) as android.widget.ImageView).setColorFilter(if (activo) Ui.NEGRO else Color.WHITE)

    private fun entrante() {
        estado.text = if (video) "📹 Videollamada entrante" else "📞 Llamada entrante"
        botones.removeAllViews()
        val fila = LinearLayout(this).apply { gravity = Gravity.CENTER }
        botones.addView(fila, LinearLayout.LayoutParams(-1, -2))
        fila.addView(boton(R.drawable.ic_llamada, "Rechazar", 0xFFFF3B30.toInt()) {
            Api.enFondoSimple { Api.post("/api/owner/whatsapp/rechazar", "id" to id) }; finish()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        fila.addView(boton(if (video) R.drawable.ic_video else R.drawable.ic_llamada, "Contestar", 0xFF34C759.toInt()) { conPermiso { contestar() } },
            LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun enLlamada() {
        botones.removeAllViews()
        // 💊 Barra flotante y delgada con solo íconos (como en las llamadas de AsunaChat)
        val fila = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fondo(0xCC1C1C20.toInt(), Ui.dp(context, 30).toFloat()); elevation = Ui.dp(context, 10).toFloat()
            setPadding(Ui.dp(context, 8), Ui.dp(context, 7), Ui.dp(context, 8), Ui.dp(context, 7))
        }
        botones.addView(fila, LinearLayout.LayoutParams(-2, -2))
        val lp = { LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)).apply { setMargins(Ui.dp(this@WaLlamadaActivity, 5), 0, Ui.dp(this@WaLlamadaActivity, 5), 0) } }
        fila.addView(redondo(R.drawable.ic_mic, if (silencio) Color.WHITE else 0x33FFFFFF, if (silencio) Ui.NEGRO else Color.WHITE, desc = "Silenciar") { v ->
            silencio = !silencio; pintarBoton(v, silencio)
            Api.enFondoSimple { Api.post("/api/owner/whatsapp/llamada/silencio", "id" to id, "silencio" to silencio) }
        }, lp())
        fila.addView(redondo(R.drawable.ic_sonido, if (altavoz) Color.WHITE else 0x33FFFFFF, if (altavoz) Ui.NEGRO else Color.WHITE, desc = "Altavoz") { v ->
            altavoz = !altavoz; pintarBoton(v, altavoz)
            @Suppress("DEPRECATION") audio.isSpeakerphoneOn = altavoz
        }, lp())
        if (camara != null) {
            fila.addView(redondo(R.drawable.ic_video, 0x33FFFFFF, desc = "Cámara") { v ->
                camaraApagada = !camaraApagada; pintarBoton(v, camaraApagada)
                camara?.enviar(!camaraApagada)
                marcoMia?.visibility = if (camaraApagada) android.view.View.INVISIBLE else android.view.View.VISIBLE
                Api.enFondoSimple { Api.post("/api/owner/whatsapp/llamada/camara", "id" to id, "encendida" to !camaraApagada) }
            }, lp())
            fila.addView(redondo(R.drawable.ic_girar, 0x33FFFFFF, desc = "Girar") { camara?.girar() }, lp())
        }
        fila.addView(redondo(R.drawable.ic_llamada, 0xFFFF3B5C.toInt(), tam = 52, desc = "Colgar") { colgar() },
            LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)).apply { leftMargin = Ui.dp(this@WaLlamadaActivity, 5) })
    }

    /** 📹 Prende mi cámara (si hay permiso) y la pantalla con el video de la otra persona. */
    private fun empezarVideo() {
        val r = raiz ?: return
        if (pantalla != null || id.isEmpty()) return
        // Video de la otra persona a pantalla completa (aparece con el primer cuadro, como en AsunaChat)
        val p = PantallaWa(this, id).apply { alpha = 0f; alPrimerCuadro = { alpha = 1f; cara.visibility = android.view.View.GONE; infoArriba() } }
        pantalla = p
        r.addView(p, 0, FrameLayout.LayoutParams(-1, -1))
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        try {
            org.webrtc.PeerConnectionFactory.initialize(org.webrtc.PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions())
            val e = org.webrtc.EglBase.create(); egl = e
            val v = org.webrtc.SurfaceViewRenderer(this).apply {
                init(e.eglBaseContext, null); setMirror(true); setZOrderMediaOverlay(true)
                setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            }
            mia = v
            // 🪟 Mi cámara en una ventanita redondeada con borde y sombra (igual que AsunaChat)
            val marco = FrameLayout(this).apply {
                background = Ui.fondo(0xFF000000.toInt(), Ui.dp(context, 20).toFloat()); elevation = Ui.dp(context, 8).toFloat()
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true
                foreground = Ui.fondo(0, Ui.dp(context, 20).toFloat()).apply { setStroke(Ui.dp(context, 2), 0xCCFFFFFF.toInt()) }
            }
            marco.addView(v, FrameLayout.LayoutParams(-1, -1))
            marcoMia = marco
            r.addView(marco, FrameLayout.LayoutParams(Ui.dp(this, 104), Ui.dp(this, 150), Gravity.TOP or Gravity.END).apply {
                topMargin = Ui.dp(this@WaLlamadaActivity, 104); rightMargin = Ui.dp(this@WaLlamadaActivity, 16) })
            val c = CamaraWa(this, e, v, id)
            if (c.empezar()) { camara = c; ponerChips()
                dejarDeVigilar = Calor.vigilar(this) { if (camara?.calidad ?: 0 > 480) { camara?.cambiarCalidad(480); ponerChips(); Ui.aviso(this, "🌡️ El celular está muy caliente: bajé la calidad del video") } }
            } else { r.removeView(marco); marcoMia = null; mia = null; Ui.aviso(this, "Tu celular no pudo prender la cámara para WhatsApp") }
        } catch (_: Exception) { Ui.aviso(this, "No se pudo prender la cámara") }
    }

    private var dejarDeVigilar: () -> Unit = {}
    override fun onStop() { super.onStop(); if (!camaraApagada) camara?.pausar() }
    override fun onStart() { super.onStart(); if (!camaraApagada) camara?.reanudar() }

    private fun pararVideo() {
        dejarDeVigilar(); dejarDeVigilar = {}
        camara?.detener(); camara = null
        pantalla?.parar(); pantalla = null
        try { mia?.release() } catch (_: Exception) { }
        mia = null
        egl?.release(); egl = null
    }

    // ---------- Acciones ----------
    private fun contestar() {
        estado.text = "Conectando…"
        botones.removeAllViews()
        Api.enFondoSimple({ Api.post("/api/owner/whatsapp/llamada/contestar", "id" to id) },
            { err -> runOnUiThread { Ui.aviso(this, err); finish() } }) { r -> runOnUiThread { id = r.optString("id", id); empezarAudio(); enLlamada() } }
    }

    private fun llamar() {
        estado.text = "Llamando…"
        Api.enFondoSimple({ Api.post("/api/owner/whatsapp/llamada/llamar", "chat" to chat, "video" to video) },
            { err -> runOnUiThread { Ui.aviso(this, err); finish() } }) { r -> runOnUiThread { id = r.optString("id"); empezarAudio(); enLlamada() } }
        enLlamada()
        // Sin respuesta en 60 s: se cuelga sola (y no queda nada pegado)
        reloj.postDelayed({ if (inicio == 0L && !isFinishing) colgar() }, 60_000)
    }

    private fun colgar() {
        val este = id
        if (este.isNotEmpty()) Api.enFondoSimple { Api.post("/api/owner/whatsapp/llamada/colgar", "id" to este) }
        terminar("Llamada terminada")
    }

    fun alEvento(e: JSONObject) {
        if (e.optString("id") != id) return
        when (e.optString("tipo")) {
            "wa_llamada_fin" -> if (!sonando) terminar("Llamada terminada")
            "wa_llamada_estado" -> when (e.optString("estado")) {
                "ringing", "offering", "waiting" -> if (inicio == 0L) estado.text = "Timbrando…"
                "connecting" -> if (inicio == 0L) estado.text = "Conectando…"
                "active" -> if (inicio == 0L) { inicio = System.currentTimeMillis(); ServicioLlamada.conectada(this); contar() }
                "ended" -> terminar("Llamada terminada")
            }
        }
    }

    private fun contar() {
        if (inicio == 0L || isFinishing) return
        val seg = (System.currentTimeMillis() - inicio) / 1000
        estado.text = if (video) "" else "En llamada"
        tiempo.text = String.format("%d:%02d", seg / 60, seg % 60)
        reloj.postDelayed({ contar() }, 1000)
    }

    private fun terminar(texto: String) {
        if (isFinishing) return
        pararAudio()
        estado.text = texto
        botones.removeAllViews()
        reloj.removeCallbacksAndMessages(null)
        reloj.postDelayed({ finish() }, 900)
    }

    // ---------- Audio ----------
    private fun empezarAudio() {
        if (sonando || id.isEmpty()) return
        sonando = true
        bajar.visibility = android.view.View.VISIBLE
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (video) { empezarVideo(); altavoz = true; @Suppress("DEPRECATION") audio.isSpeakerphoneOn = true }
        // 🎤 Que el micrófono (y la cámara) sigan aunque salgas de la app; notificación arriba para volver
        ServicioLlamada.empezar(this, intent.getStringExtra("nombre") ?: "WhatsApp", video, conectada = false) { colgar() }
        val ruta = Api.servidor + "/api/wa-audio/" + java.net.URLEncoder.encode(id, "UTF-8")
        // 🎤 Micrófono → servidor
        mic = Thread {
            var grab: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(TASA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                @Suppress("MissingPermission")
                grab = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, TASA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CUADRO * 4))
                val con = (URL(ruta).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; setChunkedStreamingMode(CUADRO); connectTimeout = 10000
                    setRequestProperty("Authorization", "Bearer " + Api.token); setRequestProperty("Content-Type", "application/octet-stream")
                }
                conMic = con
                grab.startRecording()
                val buf = ByteArray(CUADRO)
                con.outputStream.use { out ->
                    while (sonando) {
                        val n = grab.read(buf, 0, buf.size)
                        if (n > 0) { out.write(buf, 0, n); out.flush() }
                    }
                }
                try { con.responseCode } catch (_: Exception) { }
            } catch (_: Exception) {
            } finally { try { grab?.stop() } catch (_: Exception) { }; grab?.release(); conMic?.disconnect() }
        }.apply { start() }
        // 🔈 Servidor → parlante
        oido = Thread {
            var pista: AudioTrack? = null
            try {
                val min = AudioTrack.getMinBufferSize(TASA, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                pista = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(TASA).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(min, CUADRO * 4)).setTransferMode(AudioTrack.MODE_STREAM).build()
                val con = (URL(ruta).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 10000; readTimeout = 0
                    setRequestProperty("Authorization", "Bearer " + Api.token)
                }
                conOido = con
                pista.play()
                val buf = ByteArray(CUADRO)
                con.inputStream.use { ent ->
                    while (sonando) {
                        val n = ent.read(buf)
                        if (n < 0) break
                        if (n > 0) pista.write(buf, 0, n)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { pista?.stop() } catch (_: Exception) { }; pista?.release(); conOido?.disconnect()
                if (sonando) runOnUiThread { terminar("Llamada terminada") }   // el servidor cortó el audio
            }
        }.apply { start() }
    }

    private fun pararAudio() {
        if (!sonando) return
        sonando = false
        ServicioLlamada.terminar(this)
        pararVideo()
        try { conOido?.disconnect() } catch (_: Exception) { }
        try { conMic?.disconnect() } catch (_: Exception) { }
        audio.mode = AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION") audio.isSpeakerphoneOn = false
    }

    // ---------- Permiso del micrófono ----------
    private fun conPermiso(hacer: () -> Unit) {
        val faltan = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (video) Manifest.permission.CAMERA else null)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (faltan.isEmpty()) return hacer()
        pendiente = hacer
        requestPermissions(faltan.toTypedArray(), 71)
    }

    override fun onRequestPermissionsResult(req: Int, permisos: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(req, permisos, r)
        if (req != 71) return
        // (sin cámara igual se puede: tú ves a la otra persona y hablas)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) pendiente?.invoke()
        else { Ui.aviso(this, "Sin micrófono no se puede hablar en la llamada"); if (intent.getBooleanExtra("llamar", false)) finish() }
        pendiente = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (!sonando) super.onBackPressed() else minimizar() }

    override fun onDestroy() {
        if (sonando && id.isNotEmpty()) { val este = id; Api.enFondoSimple { Api.post("/api/owner/whatsapp/llamada/colgar", "id" to este) } }
        pararAudio()
        pararVideo()
        ServicioLlamada.terminar(this)
        reloj.removeCallbacksAndMessages(null)
        if (actual === this) actual = null
        super.onDestroy()
    }
}

/** Abre la pantalla para llamar por WhatsApp a un chat. */
fun llamarPorWhatsApp(c: Context, chat: Int, nombre: String, video: Boolean = false, foto: String? = null) {
    if (ServicioLlamada.ocupada(c)) return
    c.startActivity(Intent(c, WaLlamadaActivity::class.java).putExtra("llamar", true).putExtra("chat", chat).putExtra("nombre", nombre).putExtra("video", video).putExtra("foto", foto))
}
