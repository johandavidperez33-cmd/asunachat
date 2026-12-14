package com.asuna.chat

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.nio.ByteBuffer

/**
 * 🎬 Editor de video como WhatsApp: recortar (tira de cuadros con dos agarraderas), silenciar y girar.
 * Al enviar copia el video sin volver a comprimirlo (no pierde calidad): solo corta, quita el audio o cambia el giro.
 */
class EditorVideo(private val a: Activity, private val uri: Uri) {
    private val textura = TextureView(a)
    private val boton = android.widget.ImageView(a).apply {
        setImageResource(R.drawable.ic_play); setColorFilter(Color.WHITE); alpha = 0f
        setPadding(Ui.dp(a, 18), Ui.dp(a, 18), Ui.dp(a, 18), Ui.dp(a, 18)); background = Ui.fondo(0x88000000.toInt(), Ui.dp(a, 36).toFloat()) }
    var pausadoPorUsuario = false
    val vista = FrameLayout(a).apply {
        addView(textura, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        addView(boton, FrameLayout.LayoutParams(Ui.dp(a, 72), Ui.dp(a, 72), Gravity.CENTER))
        setOnClickListener { alternar() }
    }

    /** ▶️ / ⏸️ al tocar el video. */
    fun alternar() {
        val j = jugador ?: return
        try {
            if (j.isPlaying) { j.pause(); pausadoPorUsuario = true; boton.setImageResource(R.drawable.ic_play); boton.animate().alpha(1f).setDuration(150).start() }
            else { j.start(); pausadoPorUsuario = false; boton.setImageResource(R.drawable.ic_pausa); boton.alpha = 1f; boton.animate().alpha(0f).setStartDelay(500).setDuration(250).start() }
        } catch (_: Exception) { }
    }

    /** Dónde se ve el video en la pantalla (para pegarle dibujos y stickers). */
    fun rectVisible(): android.graphics.RectF {
        val lp = textura.layoutParams; val w = (if (giro % 180 != 0) lp.height else lp.width).toFloat(); val h = (if (giro % 180 != 0) lp.width else lp.height).toFloat()
        val l = (vista.width - w) / 2f; val t = (vista.height - h) / 2f
        return android.graphics.RectF(l, t, l + w, t + h)
    }
    private var jugador: MediaPlayer? = null
    private var duracion = 0L; private var anchoV = 0; private var altoV = 0; private var giroOriginal = 0
    var inicio = 0L; var fin = 0L
    var giro = 0
    var mudo = false
        set(v) { field = v; jugador?.setVolume(if (v) 0f else 1f, if (v) 0f else 1f) }
    private val reloj = Handler(Looper.getMainLooper())
    private val info = TextView(a).apply { setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, Ui.dp(a, 6), 0, 0) }
    private val rango = Rango()
    val tira = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 14), 0)
        addView(rango, LinearLayout.LayoutParams(-1, Ui.dp(a, 50)))
        addView(info)
    }

    init {
        try {
            MediaMetadataRetriever().apply {
                setDataSource(a, uri)
                duracion = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                anchoV = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                altoV = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                giroOriginal = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                release()
            }
        } catch (_: Exception) { }
        fin = duracion
        textura.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { preparar(Surface(st)) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { ajustar() }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { soltar(); return true }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        vista.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ajustar() }
        cuadros()
        pintarInfo()
    }

    private fun preparar(s: Surface) {
        try {
            jugador = MediaPlayer().apply {
                setDataSource(a, uri); setSurface(s); isLooping = false
                setOnPreparedListener { it.seekTo(inicio.toInt()); it.start(); ajustar(); vigilar() }
                setOnCompletionListener { it.seekTo(inicio.toInt()); if (!pausadoPorUsuario) it.start() }
                setOnErrorListener { _, _, _ -> Ui.aviso(a, "No pude mostrar este video"); true }
                prepareAsync()
            }
            mudo = mudo
        } catch (_: Exception) { Ui.aviso(a, "No pude abrir este video") }
    }

    /** El video se repite solo dentro del tramo elegido. */
    private fun vigilar() {
        reloj.removeCallbacksAndMessages(null)
        reloj.postDelayed(object : Runnable {
            override fun run() {
                val j = jugador ?: return
                try { if (j.isPlaying && j.currentPosition >= fin) j.seekTo(inicio.toInt()) } catch (_: Exception) { }
                rango.cabeza = try { j.currentPosition.toLong() } catch (_: Exception) { 0L }; rango.invalidate()
                reloj.postDelayed(this, 60)
            }
        }, 60)
    }

    /** Escala el video para que quepa (también girado). */
    private fun ajustar() {
        val W = vista.width.toFloat(); val H = vista.height.toFloat()
        if (W == 0f || anchoV == 0) return
        val rot = (giroOriginal % 180 != 0)
        val vw = (if (rot) altoV else anchoV).toFloat(); val vh = (if (rot) anchoV else altoV).toFloat()
        val lado = giro % 180 != 0
        val (cw, ch) = if (lado) H to W else W to H
        val e = minOf(cw / vw, ch / vh)
        textura.layoutParams = FrameLayout.LayoutParams((vw * e).toInt(), (vh * e).toInt(), Gravity.CENTER)
        textura.animate().rotation(giro.toFloat()).setDuration(200).start()
    }

    fun girar() { giro = (giro + 90) % 360; ajustar(); pintarInfo() }
    fun cambiado() = inicio > 0 || fin < duracion - 50 || mudo || giro != 0
    fun pausar() { try { jugador?.pause() } catch (_: Exception) { } }
    fun seguir() { try { if (!pausadoPorUsuario) jugador?.start() } catch (_: Exception) { } }
    fun soltar() { reloj.removeCallbacksAndMessages(null); try { jugador?.release() } catch (_: Exception) { }; jugador = null }

    private fun pintarInfo() {
        fun t(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
        val tam = a.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.SIZE); if (i >= 0 && c.moveToFirst()) c.getLong(i) else 0L } ?: 0L
        val mb = if (duracion > 0) tam * (fin - inicio) / duracion / 1048576.0 else 0.0
        info.text = "${t(inicio)} – ${t(fin)}  ·  ${t(fin - inicio)}" + (if (mb > 0) "  ·  ≈ %.1f MB".format(mb) else "") +
            (if (mudo) "  ·  🔇" else "") + (if (giro != 0) "  ·  ${giro}°" else "")
    }

    /** Cuadros del video para la tira de recorte. */
    private fun cuadros() = Thread {
        val lista = mutableListOf<Bitmap>()
        try {
            val r = MediaMetadataRetriever(); r.setDataSource(a, uri)
            for (i in 0 until 9) {
                val f = r.getFrameAtTime(duracion * 1000 * i / 9 + 1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                lista.add(Bitmap.createScaledBitmap(f, 96, (96f * f.height / f.width).toInt().coerceAtLeast(1), true)); f.recycle()
            }
            r.release()
        } catch (_: Exception) { }
        a.runOnUiThread { rango.fotos = lista; rango.invalidate() }
    }.start()

    /** Tira con agarraderas: arrastra los bordes blancos para recortar. */
    inner class Rango : View(a) {
        var fotos: List<Bitmap> = emptyList()
        var cabeza = 0L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ag = Ui.dp(a, 14).toFloat()
        private var tocando = 0
        private fun x(ms: Long) = ag + (width - 2 * ag) * (if (duracion > 0) ms.toFloat() / duracion else 0f)
        private fun ms(x: Float) = (((x - ag) / (width - 2 * ag)).coerceIn(0f, 1f) * duracion).toLong()
        override fun onDraw(c: Canvas) {
            val h = height.toFloat(); val r = Ui.dp(a, 6).toFloat()
            val w = (width - 2 * ag) / 9f
            fotos.forEachIndexed { i, b ->
                val dst = RectF(ag + i * w, 0f, ag + (i + 1) * w, h)
                c.save(); c.clipRect(dst); val e = maxOf(dst.width() / b.width, h / b.height)
                c.drawBitmap(b, null, RectF(dst.centerX() - b.width * e / 2, dst.centerY() - b.height * e / 2, dst.centerX() + b.width * e / 2, dst.centerY() + b.height * e / 2), p); c.restore()
            }
            if (fotos.isEmpty()) { p.color = 0xFF2C2C2E.toInt(); c.drawRect(ag, 0f, width - ag, h, p) }
            p.style = Paint.Style.FILL; p.color = 0xA0000000.toInt()
            c.drawRect(ag, 0f, x(inicio), h, p); c.drawRect(x(fin), 0f, width - ag, h, p)
            p.color = Color.WHITE
            c.drawRoundRect(RectF(x(inicio) - ag, 0f, x(inicio), h), r, r, p)
            c.drawRoundRect(RectF(x(fin), 0f, x(fin) + ag, h), r, r, p)
            c.drawRect(x(inicio), 0f, x(fin), Ui.dp(a, 3).toFloat(), p); c.drawRect(x(inicio), h - Ui.dp(a, 3), x(fin), h, p)
            p.color = Ui.NEGRO; val m = h / 2; val lw = Ui.dp(a, 2).toFloat()
            c.drawRect(x(inicio) - ag / 2 - lw / 2, m - h / 6, x(inicio) - ag / 2 + lw / 2, m + h / 6, p)
            c.drawRect(x(fin) + ag / 2 - lw / 2, m - h / 6, x(fin) + ag / 2 + lw / 2, m + h / 6, p)
            p.color = Color.WHITE; c.drawRect(x(cabeza) - lw / 2, 0f, x(cabeza) + lw / 2, h, p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { tocando = if (Math.abs(e.x - x(inicio)) < Math.abs(e.x - x(fin))) 1 else 2; parent.requestDisallowInterceptTouchEvent(true); pausar() }
                MotionEvent.ACTION_MOVE -> {
                    val t = ms(e.x)
                    if (tocando == 1) inicio = t.coerceAtMost(fin - 1000).coerceAtLeast(0) else fin = t.coerceAtLeast(inicio + 1000).coerceAtMost(duracion)
                    try { jugador?.seekTo((if (tocando == 1) inicio else fin).toInt()) } catch (_: Exception) { }
                    pintarInfo(); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { try { jugador?.seekTo(inicio.toInt()) } catch (_: Exception) { }; seguir() }
            }
            return true
        }
    }

    /** Copia el tramo elegido sin recomprimir (misma calidad). Si no hubo cambios, devuelve el original. */
    fun exportar(): Uri {
        if (!cambiado()) return uri
        val sal = File(File(a.cacheDir, "adjuntos").apply { mkdirs() }, "video_${System.currentTimeMillis()}.mp4")
        val ex = MediaExtractor(); ex.setDataSource(a, uri, null)
        val mux = MediaMuxer(sal.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val pistas = HashMap<Int, Int>(); var maxBuf = 1 shl 20
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i); val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/") && mudo) continue
            if (!mime.startsWith("audio/") && !mime.startsWith("video/")) continue
            if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxBuf = maxOf(maxBuf, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            ex.selectTrack(i); pistas[i] = mux.addTrack(f)
        }
        if (pistas.isEmpty()) throw Api.Error(0, "No pude leer este video")
        mux.setOrientationHint((giroOriginal + giro) % 360)
        mux.start()
        val buf = ByteBuffer.allocate(maxBuf); val info = MediaCodec.BufferInfo()
        val desde = inicio * 1000; val hasta = fin * 1000
        ex.seekTo(desde, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var base = -1L
        while (true) {
            val n = ex.readSampleData(buf, 0); if (n < 0) break
            val t = ex.sampleTime
            if (t > hasta) { ex.advance(); if (ex.sampleTrackIndex < 0) break; continue }
            if (base < 0) base = t
            val destino = pistas[ex.sampleTrackIndex]
            if (destino != null) {
                info.offset = 0; info.size = n; info.presentationTimeUs = (t - base).coerceAtLeast(0)
                info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                mux.writeSampleData(destino, buf, info)
            }
            if (!ex.advance()) break
        }
        mux.stop(); mux.release(); ex.release()
        return androidx.core.content.FileProvider.getUriForFile(a, "${a.packageName}.archivos", sal)
    }
}
