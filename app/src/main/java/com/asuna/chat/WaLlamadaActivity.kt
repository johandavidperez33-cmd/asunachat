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
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 📞 Llamada de voz de WhatsApp dentro de AsunaChat (experimental).
 * El servidor habla con WhatsApp; aquí solo se manda el micrófono y se oye a la otra persona
 * (audio PCM 16 kHz mono, el mismo formato que usa el servidor).
 * Extras: "id" (llamada que entra), "chat", "nombre", "llamar" (true = llamar tú a ese chat).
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

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        actual = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        id = intent.getStringExtra("id") ?: ""
        chat = intent.getIntExtra("chat", 0)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xFF0B141A.toInt()); setPadding(Ui.dp(context, 24), Ui.dp(context, 90), Ui.dp(context, 24), Ui.dp(context, 48))
        }
        col.addView(Ui.texto(this, "📞 WhatsApp", 14f, 0xFF25D366.toInt(), true).apply { gravity = Gravity.CENTER })
        col.addView(Ui.texto(this, intent.getStringExtra("nombre") ?: "Llamada", 28f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 12), 0, Ui.dp(context, 8)) })
        estado = Ui.texto(this, "", 16f, 0xFFB0BEC5.toInt()).apply { gravity = Gravity.CENTER }
        col.addView(estado)
        col.addView(android.view.View(this), LinearLayout.LayoutParams(1, 0, 1f))
        botones = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        col.addView(botones, LinearLayout.LayoutParams(-1, -2))
        setContentView(col)
        Notificaciones.finLlamadaWhatsApp(this)
        if (intent.getBooleanExtra("llamar", false)) conPermiso { llamar() } else entrante()
    }

    // ---------- Pantallas ----------
    private fun entrante() {
        estado.text = "te está llamando…"
        botones.removeAllViews()
        boton("Rechazar", 0xFFE53935.toInt()) {
            Api.enFondoSimple { Api.post("/api/owner/whatsapp/rechazar", "id" to id) }; finish()
        }
        boton("Contestar", 0xFF25D366.toInt()) { conPermiso { contestar() } }
    }

    private fun enLlamada() {
        botones.removeAllViews()
        boton("🔇 Silencio", 0xFF37474F.toInt()) { b ->
            silencio = !silencio; b.alpha = if (silencio) 1f else 0.6f
            Api.enFondoSimple { Api.post("/api/owner/whatsapp/llamada/silencio", "id" to id, "silencio" to silencio) }
        }.alpha = 0.6f
        boton("🔊 Altavoz", 0xFF37474F.toInt()) { b ->
            altavoz = !altavoz; b.alpha = if (altavoz) 1f else 0.6f
            @Suppress("DEPRECATION") audio.isSpeakerphoneOn = altavoz
        }.alpha = 0.6f
        boton("Colgar", 0xFFE53935.toInt()) { colgar() }
    }

    private fun boton(t: String, color: Int, accion: (TextView) -> Unit): TextView {
        val b = Ui.texto(this, t, 15f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(color, Ui.dp(context, 32).toFloat())
            setPadding(Ui.dp(context, 14), Ui.dp(context, 16), Ui.dp(context, 14), Ui.dp(context, 16))
        }
        b.setOnClickListener { accion(b) }
        botones.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(Ui.dp(this@WaLlamadaActivity, 6), 0, Ui.dp(this@WaLlamadaActivity, 6), 0) })
        return b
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
        Api.enFondoSimple({ Api.post("/api/owner/whatsapp/llamada/llamar", "chat" to chat) },
            { err -> runOnUiThread { Ui.aviso(this, err); finish() } }) { r -> runOnUiThread { id = r.optString("id"); empezarAudio(); enLlamada() } }
        botones.removeAllViews(); boton("Colgar", 0xFFE53935.toInt()) { colgar() }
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
                "active" -> if (inicio == 0L) { inicio = System.currentTimeMillis(); contar() }
                "ended" -> terminar("Llamada terminada")
            }
        }
    }

    private fun contar() {
        if (inicio == 0L || isFinishing) return
        val seg = (System.currentTimeMillis() - inicio) / 1000
        estado.text = String.format("%d:%02d", seg / 60, seg % 60)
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
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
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
        try { conOido?.disconnect() } catch (_: Exception) { }
        try { conMic?.disconnect() } catch (_: Exception) { }
        audio.mode = AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION") audio.isSpeakerphoneOn = false
    }

    // ---------- Permiso del micrófono ----------
    private fun conPermiso(hacer: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return hacer()
        pendiente = hacer
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 71)
    }

    override fun onRequestPermissionsResult(req: Int, permisos: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(req, permisos, r)
        if (req != 71) return
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) pendiente?.invoke()
        else { Ui.aviso(this, "Sin micrófono no se puede hablar en la llamada"); if (intent.getBooleanExtra("llamar", false)) finish() }
        pendiente = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (!sonando) super.onBackPressed() else moveTaskToBack(true) }

    override fun onDestroy() {
        if (sonando && id.isNotEmpty()) { val este = id; Api.enFondoSimple { Api.post("/api/owner/whatsapp/llamada/colgar", "id" to este) } }
        pararAudio()
        reloj.removeCallbacksAndMessages(null)
        if (actual === this) actual = null
        super.onDestroy()
    }
}

/** Abre la pantalla para llamar por WhatsApp a un chat. */
fun llamarPorWhatsApp(c: Context, chat: Int, nombre: String) =
    c.startActivity(Intent(c, WaLlamadaActivity::class.java).putExtra("llamar", true).putExtra("chat", chat).putExtra("nombre", nombre))
