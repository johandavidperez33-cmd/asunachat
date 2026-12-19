package com.asuna.chat

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import android.view.TextureView
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.CapturerObserver
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 📹 Videollamadas de WhatsApp (experimental).
 * El celular comprime su cámara en H.264 (con el chip del celular, no el servidor) y la manda al servidor,
 * que la pasa tal cual a WhatsApp. El video de la otra persona llega igual de comprimido y aquí se dibuja.
 * Cuadros (ida y vuelta): [largo 4 bytes][giro 0-3 en cuartos de vuelta][1 = cuadro clave][H.264 Annex-B].
 */
object WaVideo {
    const val FPS = 24   // (24 cuadros se ven fluidos y calientan menos que 30)

    fun ruta(id: String) = Api.servidor + "/api/wa-video/" + java.net.URLEncoder.encode(id, "UTF-8")

    fun cabecera(largo: Int, giro: Int, clave: Boolean) = byteArrayOf(
        (largo ushr 24).toByte(), (largo ushr 16).toByte(), (largo ushr 8).toByte(), largo.toByte(), giro.toByte(), if (clave) 1 else 0)
}

/** 🎥 Mi cámara → H.264 → servidor. La vista previa (recuadro chiquito) es opcional. */
class CamaraWa(private val ctx: Context, private val egl: EglBase, private val vista: SurfaceViewRenderer?, private val id: String) {
    @Volatile private var vivo = false
    @Volatile var enviando = true
    var frontal = true; private set
    /** Calidad que se manda: 480 = normal (por defecto, no calienta), 720 = HD 720p (lo máximo que acepta WhatsApp). */
    var calidad = 480; private set
    private var capturador: CameraVideoCapturer? = null
    private var ayudante: SurfaceTextureHelper? = null
    @Volatile private var dibujo: EglRenderer? = null
    private var codec: MediaCodec? = null
    private var hilo: Thread? = null
    @Volatile private var con: HttpURLConnection? = null

    private fun ancho() = if (calidad >= 720) 720 else 480
    private fun alto() = if (calidad >= 720) 1280 else 640
    private fun bitrate() = if (calidad >= 720) 2_000_000 else 900_000
    // La cámara se pide justo del tamaño que se manda (no más grande): menos trabajo para el celular
    private fun captura() = if (calidad >= 720) 1280 to 720 else 640 to 480

    /** false = no hay cámara o el celular no pudo comprimir video. */
    fun empezar(): Boolean {
        if (vivo) return true
        if (!arrancarCodificador()) return false
        val en = Camera2Enumerator(ctx)
        val nombre = en.deviceNames.firstOrNull { en.isFrontFacing(it) } ?: en.deviceNames.firstOrNull()
        if (nombre == null) { detener(); return false }
        frontal = en.isFrontFacing(nombre)
        vista?.setMirror(frontal)
        val cap = en.createCapturer(nombre, null)
        capturador = cap
        ayudante = SurfaceTextureHelper.create("camara-wa", egl.eglBaseContext)
        cap.initialize(ayudante, ctx.applicationContext, object : CapturerObserver {
            override fun onCapturerStarted(ok: Boolean) {}
            override fun onCapturerStopped() {}
            override fun onFrameCaptured(f: VideoFrame) { vista?.onFrame(f); if (enviando) dibujo?.onFrame(f) }
        })
        captura().let { (w, h) -> cap.startCapture(w, h, 30) }
        return true
    }

    /** ✨ Cambia la calidad en plena llamada (rearma solo el compresor; la cámara sigue). */
    fun cambiarCalidad(c: Int) {
        if (c == calidad || codec == null) return
        pararCodificador()
        calidad = c
        captura().let { (w, h) -> try { capturador?.changeCaptureFormat(w, h, 30) } catch (_: Exception) { } }
        arrancarCodificador()
    }

    private fun arrancarCodificador(): Boolean {
        val c = crearCodificador() ?: return false
        codec = c
        val superficie = c.createInputSurface()
        c.start()
        // La cámara se dibuja derecha (ya girada) y recortada a vertical en la entrada del compresor
        dibujo = EglRenderer("camara-wa").apply {
            init(egl.eglBaseContext, EglBase.CONFIG_RECORDABLE, GlRectDrawer())
            setLayoutAspectRatio(ancho() / alto().toFloat())
            setFpsReduction(WaVideo.FPS.toFloat())
            createEglSurface(superficie)
        }
        vivo = true
        hilo = Thread { while (vivo) { try { mandar(c) } catch (_: Exception) { }; if (vivo) try { Thread.sleep(700) } catch (_: InterruptedException) { } } }
            .apply { name = "camara-wa"; start() }
        return true
    }

    private fun pararCodificador() {
        vivo = false
        val d = dibujo; dibujo = null
        try { con?.disconnect() } catch (_: Exception) { }
        try { hilo?.join(800) } catch (_: Exception) { }
        try { d?.release() } catch (_: Exception) { }
        try { codec?.stop() } catch (_: Exception) { }
        try { codec?.release() } catch (_: Exception) { }
        codec = null
    }

    private fun crearCodificador(): MediaCodec? {
        fun formato(completo: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ancho(), alto()).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate())
            setInteger(MediaFormat.KEY_FRAME_RATE, WaVideo.FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (completo) {
                // WhatsApp solo entiende H.264 "Baseline" (hasta 720p)
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
        }
        for (completo in listOf(true, false)) {
            var c: MediaCodec? = null
            try {
                c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                c.configure(formato(completo), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return c
            } catch (_: Exception) { try { c?.release() } catch (_: Exception) { } }
        }
        return null
    }

    /** Saca los cuadros comprimidos y los manda por un POST largo (si se cae, se vuelve a conectar). */
    private fun mandar(c: MediaCodec) {
        val k = (URL(WaVideo.ruta(id)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; setChunkedStreamingMode(16 * 1024); connectTimeout = 10000
            setRequestProperty("Authorization", "Bearer " + Api.token); setRequestProperty("Content-Type", "application/octet-stream")
        }
        con = k
        var cabeceras: ByteArray? = null   // SPS y PPS: van delante de cada cuadro clave
        val info = MediaCodec.BufferInfo()
        try {
            k.outputStream.use { out ->
                while (vivo) {
                    val i = c.dequeueOutputBuffer(info, 100_000)
                    if (i < 0) continue
                    val b = c.getOutputBuffer(i)
                    val datos = ByteArray(info.size)
                    if (b != null) { b.position(info.offset); b.limit(info.offset + info.size); b.get(datos) }
                    c.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) { cabeceras = datos; continue }
                    if (datos.isEmpty() || !enviando) continue
                    val clave = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    val cuadro = cabeceras.let { h -> if (clave && h != null && !conSps(datos)) h + datos else datos }
                    out.write(WaVideo.cabecera(cuadro.size, 0, clave)); out.write(cuadro); out.flush()
                }
            }
            try { k.responseCode } catch (_: Exception) { }
        } finally { k.disconnect() }
    }

    /** ¿El cuadro ya trae SPS (tipo 7)? */
    private fun conSps(d: ByteArray): Boolean {
        var i = 0
        while (i + 4 < d.size && i < 64) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) return (d[i + 3].toInt() and 0x1F) == 7
            i++
        }
        return false
    }

    /** Apaga o prende mi cámara para la otra persona; al prender sale un cuadro clave para que se vea de una. */
    fun enviar(si: Boolean) {
        enviando = si
        if (si) try { codec?.setParameters(android.os.Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Exception) { }
    }

    fun girar() { capturador?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
        override fun onCameraSwitchDone(esFrontal: Boolean) { frontal = esFrontal; vista?.post { vista.setMirror(esFrontal) } }
        override fun onCameraSwitchError(e: String?) {}
    }) }

    /** Saliste de la app: la cámara se apaga (el audio sigue). */
    fun pausar() { try { capturador?.stopCapture() } catch (_: Exception) { } }
    fun reanudar() { captura().let { (w, h) -> try { capturador?.startCapture(w, h, 30) } catch (_: Exception) { } }; enviar(enviando) }

    fun detener() {
        enviando = false
        try { capturador?.stopCapture() } catch (_: Exception) { }
        try { capturador?.dispose() } catch (_: Exception) { }
        capturador = null
        pararCodificador()
        try { ayudante?.dispose() } catch (_: Exception) { }
        ayudante = null
    }
}

/** 🖼️ Video de la otra persona: llega comprimido del servidor y lo descomprime el chip del celular. */
class PantallaWa(ctx: Context, private val id: String) : TextureView(ctx), TextureView.SurfaceTextureListener {
    var alPrimerCuadro: (() -> Unit)? = null
    @Volatile private var vivo = false
    @Volatile private var con: HttpURLConnection? = null
    private var hilo: Thread? = null
    private var superficie: Surface? = null
    private var vw = 0
    private var vh = 0
    private var giro = 0

    init { surfaceTextureListener = this }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        val s = Surface(st); superficie = s; vivo = true
        hilo = Thread { while (vivo) { try { recibir(s) } catch (_: Exception) { }; if (vivo) try { Thread.sleep(700) } catch (_: InterruptedException) { } } }
            .apply { name = "pantalla-wa"; start() }
    }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { ajustar() }
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { parar(); return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    fun parar() {
        vivo = false
        try { con?.disconnect() } catch (_: Exception) { }
        try { hilo?.join(500) } catch (_: Exception) { }
        superficie?.release(); superficie = null
    }

    private fun recibir(s: Surface) {
        val k = (URL(WaVideo.ruta(id)).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 10000; readTimeout = 0
            setRequestProperty("Authorization", "Bearer " + Api.token)
        }
        con = k
        val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            fun formato(rapido: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
                if (rapido && Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            try { dec.configure(formato(true), s, null, 0) } catch (_: Exception) { dec.reset(); dec.configure(formato(false), s, null, 0) }
            dec.start()
            if (k.responseCode != 200) throw IOException("sin video")
            val ent = DataInputStream(BufferedInputStream(k.inputStream, 64 * 1024))
            val info = MediaCodec.BufferInfo()
            var listo = false; var t = 0L; var primero = true
            while (vivo) {
                val largo = ent.readInt(); val g = ent.readUnsignedByte() and 3; val clave = ent.readUnsignedByte() == 1
                if (largo <= 0 || largo > 4 * 1024 * 1024) throw IOException("cuadro malo")
                val datos = ByteArray(largo); ent.readFully(datos)
                if (!listo && !clave) continue
                listo = true
                if (g != giro) { giro = g; post { ajustar() } }
                val i = dec.dequeueInputBuffer(50_000)
                if (i >= 0) {
                    val b = dec.getInputBuffer(i)
                    if (b != null && b.capacity() >= largo) { b.clear(); b.put(datos); dec.queueInputBuffer(i, 0, largo, t, 0) }
                    else dec.queueInputBuffer(i, 0, 0, t, 0)
                    t += 1_000_000L / WaVideo.FPS
                }
                while (true) {
                    val o = dec.dequeueOutputBuffer(info, 0)
                    if (o >= 0) { dec.releaseOutputBuffer(o, true); if (primero) { primero = false; post { alPrimerCuadro?.invoke() } } }
                    else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = dec.outputFormat
                        val w = if (of.containsKey("crop-right")) of.getInteger("crop-right") - of.getInteger("crop-left") + 1 else of.getInteger(MediaFormat.KEY_WIDTH)
                        val h = if (of.containsKey("crop-bottom")) of.getInteger("crop-bottom") - of.getInteger("crop-top") + 1 else of.getInteger(MediaFormat.KEY_HEIGHT)
                        post { vw = w; vh = h; ajustar() }
                    } else break
                }
            }
        } finally {
            try { dec.stop() } catch (_: Exception) { }
            try { dec.release() } catch (_: Exception) { }
            k.disconnect()
        }
    }

    /** Llena la pantalla sin estirar, girando el video si la cámara de la otra persona venía de lado. */
    private fun ajustar() {
        val W = width.toFloat(); val H = height.toFloat()
        if (vw == 0 || vh == 0 || W == 0f || H == 0f) return
        // WhatsApp manda cuánto está girada la cámara de la otra persona: se gira al revés para verla derecha
        val grados = -giro * 90f
        val (rw, rh) = if (giro % 2 == 1) vh.toFloat() to vw.toFloat() else vw.toFloat() to vh.toFloat()
        val escala = maxOf(W / rw, H / rh)
        setTransform(Matrix().apply {
            setScale(vw / W, vh / H)
            postTranslate(-vw / 2f, -vh / 2f)
            postRotate(grados)
            postScale(escala, escala)
            postTranslate(W / 2f, H / 2f)
        })
    }
}
