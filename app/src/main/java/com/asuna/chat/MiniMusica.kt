package com.asuna.chat

import android.app.Activity
import android.content.ComponentName
import android.graphics.*
import android.net.Uri
import android.view.Gravity
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.io.ByteArrayOutputStream

internal fun Pista.portada(a: Activity): Bitmap {
    val file = java.io.File(a.filesDir, "art-${url.hashCode()}.jpg")
    if (file.exists())
        BitmapFactory.decodeFile(file.path)?.let {
            return it
        }
    val b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val hue = (titulo.hashCode() and 0xffff) % 360f
    p.shader =
        LinearGradient(
            0f,
            0f,
            144f,
            144f,
            Color.HSVToColor(floatArrayOf(hue, .65f, .95f)),
            Ui.PANEL,
            Shader.TileMode.CLAMP,
        )
    c.drawPaint(p)
    p.shader = null
    p.color = 0x99000000.toInt()
    c.drawCircle(102f, 96f, 67f, p)
    p.color = Color.WHITE
    p.textSize = 56f
    c.drawText(titulo.take(1).uppercase(), 16f, 70f, p)
    c.drawCircle(102f, 96f, 10f, p)
    return b
}

class MiniMusica(private val a: Activity, abrir: (() -> Unit)? = null) :
    LinearLayout(a), Player.Listener {
    private val onda = object : android.view.View(a) {
        var activa = false
        private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val t = android.os.SystemClock.uptimeMillis() / 180.0
            pincel.color = Ui.ROSA
            val paso = width / 72f
            for (i in 0 until 72) {
                val amplitud = if (activa) (0.18 + 0.82 * kotlin.math.abs(kotlin.math.sin(t + i * 0.47) * kotlin.math.cos(t * 0.61 - i * 0.19))).toFloat() else 0.12f
                val h = height * amplitud / 2f
                val x = i * paso + paso / 2f
                canvas.drawRoundRect(x - paso * .28f, height / 2f - h, x + paso * .28f, height / 2f + h, paso / 2f, paso / 2f, pincel)
            }
            if (activa && isShown) postInvalidateDelayed(40)
        }
    }
    private val art = ImageView(a)
    private val nombre =
        Ui.texto(a, "", 13f, Ui.TEXTO, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
    private val play =
        control("Pausa", "Ⅱ") {
            player?.let {
                if (it.playWhenReady && it.playbackState != Player.STATE_ENDED && (it.playbackState != Player.STATE_IDLE || ServicioMusica.recuperando!=null)) it.pause()
                else {
                    if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition(0)
                    if (it.playbackState == Player.STATE_IDLE) it.prepare()
                    it.play()
                }
            }
        }
    private var player: MediaController? = null
    private var liberar: (() -> Unit)? = null

    private fun dp(n: Int) = Ui.dp(a, n)

    private fun control(desc: String, simbolo: String, accion: () -> Unit) =
        Ui.texto(a, simbolo, 20f).apply {
            contentDescription = desc
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(dp(44), dp(48))
            setOnClickListener { accion() }
        }

    init {
        visibility = GONE
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.fondo(Ui.PANEL2, dp(16).toFloat())
        addView(onda, LayoutParams(-1, dp(10)).apply { setMargins(dp(10), dp(2), dp(10), 0) })
        val fila = LinearLayout(a).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        addView(fila, LayoutParams(-1, -2))
        fila.addView(art, LayoutParams(dp(38), dp(38)).apply { setMargins(dp(6), 0, dp(10), 0) })
        fila.addView(nombre, LayoutParams(0, -2, 1f))
        fila.addView(control("Anterior", "❮") { player?.seekToPrevious() })
        fila.addView(play)
        fila.addView(control("Siguiente", "❯") { player?.seekToNext() })
        fila.addView(
            control("Cerrar reproductor", "×") {
                conexion++
                pedido++
                player?.run {
                    stop()
                    clearMediaItems()
                }
            }
        )
        setOnClickListener { abrir?.invoke() ?: detalle() }
    }

    private fun detalle() {
        val p = player ?: return
        val barra =
            SeekBar(a).apply {
                max = p.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                progress = p.currentPosition.toInt()
                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(v: SeekBar, n: Int, user: Boolean) {}

                        override fun onStartTrackingTouch(v: SeekBar) {}

                        override fun onStopTrackingTouch(v: SeekBar) {
                            p.seekTo(v.progress.toLong())
                        }
                    }
                )
            }
        Ui.dialogo(
            a,
            nombre.text.toString(),
            Ui.columna(a).apply {
                addView(
                    ImageView(a).apply { setImageDrawable(art.drawable) },
                    LayoutParams(-1, dp(180)),
                )
                addView(barra)
            },
            secundario = "Cerrar",
        )
    }

    private var conexion = 0

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val conex = ++conexion
        val token = SessionToken(a, ComponentName(a, ServicioMusica::class.java))
        val future = MediaController.Builder(a, token).buildAsync()
        liberar = { MediaController.releaseFuture(future) }
        future.addListener(
            {
                if (!future.isCancelled && isAttachedToWindow && conex == conexion) {
                    player = runCatching { future.get() }.getOrNull()
                    player?.addListener(this)
                    actualizar()
                }
            },
            ContextCompat.getMainExecutor(a),
        )
        art.setOnClickListener { detalle() }
    }

    override fun onDetachedFromWindow() {
        conexion++
        pedido++
        player?.removeListener(this)
        player = null
        liberar?.invoke()
        liberar = null
        super.onDetachedFromWindow()
    }

    @Volatile private var pedido = 0

    fun detenerAudio() {
        pedido++
        player?.run { stop(); clearMediaItems() }
    }

    fun reproducir(cola: List<Pista>, inicio: Int) {
        if (inicio !in cola.indices) return
        val p = player ?: return Ui.aviso(a, "Reproductor no disponible")
        if (ServicioMusica.enLlamada) return Ui.aviso(a, "Termina la llamada para escuchar música")
        val numero = ++pedido
        val cuenta = Api.miId
        val copia = cola.toList()
        Thread {
                val items =
                    copia.mapIndexed { i, pista ->
                        if (numero != pedido) return@Thread
                        val bytes = ByteArrayOutputStream()
                        if (i == inicio)
                            runCatching {
                                pista.portada(a).compress(Bitmap.CompressFormat.JPEG, 80, bytes)
                            }
                        MediaItem.Builder()
                            .setMediaId(pista.url)
                            .setUri(Uri.parse(pista.url))
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(pista.titulo)
                                    .setArtist(pista.artista)
                                    .setAlbumTitle(pista.album)
                                    .apply {
                                        if (bytes.size() > 0)
                                            setArtworkData(
                                                bytes.toByteArray(),
                                                MediaMetadata.PICTURE_TYPE_FRONT_COVER,
                                            )
                                    }
                                    .build()
                            )
                            .build()
                    }
                a.runOnUiThread {
                    if (
                        numero == pedido &&
                            player === p &&
                            cuenta == Api.miId &&
                            !ServicioMusica.enLlamada
                    ) {
                        runCatching {
                                p.setMediaItems(items, inicio, 0L)
                                p.prepare()
                                p.play()
                            }
                            .onFailure { Ui.aviso(a, "No se pudo iniciar la reproducción") }
                    }
                }
            }
            .start()
    }

    override fun onEvents(player: Player, events: Player.Events) = actualizar()

    override fun onPlayerError(error: PlaybackException) {
        if (ServicioMusica.recuperando!=null) { actualizar(); return }
        if (a.hasWindowFocus())
            Ui.aviso(a, if(player?.currentMediaItem?.mediaId?.startsWith("asuna-music:")==true)
                "Audio no disponible (${error.errorCode}). Usa ⋯ para ver el video."
                else "No se pudo reproducir el archivo.")
    }

    private var ultimaPortada:ByteArray?=null
    private fun actualizar() {
        val p = player ?: return
        visibility = if (p.currentMediaItem == null) GONE else VISIBLE
        val m = p.mediaMetadata
        val espera=ServicioMusica.recuperando!=null && ServicioMusica.recuperando==p.currentMediaItem?.mediaId
        val detalle=when {
            espera -> "Reconectando…"
            p.playbackState==Player.STATE_BUFFERING -> "Cargando…"
            p.playerError!=null -> "Pulsa ▶ para reintentar"
            else -> m.artist?.toString().orEmpty()
        }
        nombre.text = "${m.title?.toString().orEmpty()}\n$detalle"
        val bytes=m.artworkData
        if(!bytes.contentEquals(ultimaPortada)){
            ultimaPortada=bytes
            art.setImageBitmap(bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) })
        }
        val activo = p.playWhenReady && p.playbackState != Player.STATE_ENDED && (p.playbackState != Player.STATE_IDLE || espera)
        onda.activa = p.isPlaying
        onda.invalidate()
        play.text = if (activo) "Ⅱ" else "▶"
        play.contentDescription = if (activo) "Pausar" else "Reproducir"
    }
}
