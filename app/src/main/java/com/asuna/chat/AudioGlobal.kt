package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * 🎧 Audios y notas de voz que siguen sonando al salir del chat (dentro de la app), como WhatsApp.
 * Mientras suena, arriba de cada pantalla sale una barrita con la foto, el nombre, ▶/Ⅱ, el avance y ✕.
 * En el mismo chat del audio la barrita no sale (ahí se ve en la burbuja).
 */
object AudioGlobal {
    var mp: MediaPlayer? = null; private set
    var clave = ""; private set          // url del archivo que suena
    var chatId = 0; private set
    var titulo = ""; private set
    var foto: String? = null; private set
    var voz = true; private set
    private var alTerminar: (() -> Unit)? = null
    private val principal = Handler(Looper.getMainLooper())
    private var actual: WeakReference<Activity>? = null

    fun sonando(c: String) = mp != null && clave == c

    /** Empieza a sonar [archivo]. Lo que sonaba antes se para. */
    fun tocar(archivo: java.io.File, clave: String, chatId: Int, titulo: String, foto: String?, voz: Boolean, alTerminar: () -> Unit): MediaPlayer {
        parar()
        val m = MediaPlayer()
        m.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(if (voz) android.media.AudioAttributes.CONTENT_TYPE_SPEECH else android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
        try { m.setDataSource(archivo.absolutePath); m.prepare() } catch (e: Exception) { m.release(); throw e }
        mp = m; this.clave = clave; this.chatId = chatId; this.titulo = titulo; this.foto = foto; this.voz = voz; this.alTerminar = alTerminar
        m.setOnCompletionListener { if (mp === m) terminar() }
        m.setOnErrorListener { _, _, _ -> if (mp === m) terminar(); true }
        m.start()
        refrescar()
        return m
    }

    fun pausarOSeguir() {
        val m = mp ?: return
        try { if (m.isPlaying) m.pause() else m.start() } catch (_: IllegalStateException) { }
        refrescar()
    }

    fun estaSonando() = try { mp?.isPlaying == true } catch (_: IllegalStateException) { false }

    /** Para y suelta el audio (✕ de la barrita, o empezó otro). */
    fun parar() {
        val m = mp ?: return
        val fin = alTerminar
        mp = null; clave = ""; alTerminar = null
        try { m.release() } catch (_: Exception) { }
        try { fin?.invoke() } catch (_: Exception) { }
        refrescar()
    }

    private fun terminar() = parar()

    // ---------- Barrita de arriba ----------
    private const val TAG = "barraAudio"
    private fun alto(a: Activity) = Ui.dp(a, 52)
    /** Espacio que la barrita ocupa arriba en esta pantalla (App.margenes lo suma al espacio de la barra del sistema). */
    fun extra(a: Activity) = if (visibleEn(a) && !App.completa(a)) alto(a) else 0
    private fun visibleEn(a: Activity) = mp != null && !(a is ChatActivity && a.intent.getIntExtra("chat", 0) == chatId)

    fun alMostrar(a: Activity) { actual = WeakReference(a); refrescar() }
    fun alOcultar(a: Activity) { if (actual?.get() === a) { actual = null; principal.removeCallbacks(tic) } }

    private val tic = object : Runnable { override fun run() { pintar(); if (mp != null) principal.postDelayed(this, 300) } }

    fun refrescar() {
        principal.removeCallbacks(tic)
        val a = actual?.get() ?: return
        if (a.isFinishing || a.isDestroyed) return
        val contenido = a.findViewById<FrameLayout>(android.R.id.content) ?: return
        var barra = contenido.findViewWithTag<View>(TAG)
        val ver = visibleEn(a)
        if (barra == null && ver) {
            barra = crear(a)
            val completa = App.completa(a)
            contenido.clipToPadding = false
            contenido.addView(barra, FrameLayout.LayoutParams(-1, alto(a), Gravity.TOP).apply {
                topMargin = if (completa) altoBarraSistema(a) else -alto(a) })
        }
        barra?.visibility = if (ver) View.VISIBLE else View.GONE
        barra?.bringToFront()
        // Deja el espacio de la barrita arriba (empuja la pantalla hacia abajo, como WhatsApp)
        ajustarEspacio(a)
        if (ver) { pintar(); principal.post(tic) }
    }

    /** Espacio de arriba para la barrita del audio y la barra verde de la llamada. */
    fun ajustarEspacio(a: Activity) {
        if (App.completa(a)) return
        val contenido = a.findViewById<FrameLayout>(android.R.id.content) ?: return
        if (Build.VERSION.SDK_INT >= 35) contenido.requestApplyInsets()
        else contenido.setPadding(contenido.paddingLeft, extra(a) + ServicioLlamada.extra(a), contenido.paddingRight, contenido.paddingBottom)
    }

    fun altoBarraSistema(a: Activity): Int {
        val id = a.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) a.resources.getDimensionPixelSize(id) else Ui.dp(a, 24)
    }

    private fun crear(a: Activity): View {
        val fila = Ui.fila(a).apply {
            tag = TAG; elevation = Ui.dp(a, 6).toFloat()
            setBackgroundColor(0xFF141414.toInt())
            setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 4), 0)
            setOnClickListener { if (chatId > 0) a.startActivity(Intent(a, ChatActivity::class.java).putExtra("chat", chatId)) }
        }
        val play = Ui.icono(a, R.drawable.ic_pausa, Color.WHITE, 26).apply {
            tag = "play"; setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10)); contentDescription = "Reproducir o pausar"
            setOnClickListener { pausarOSeguir() }
        }
        fila.addView(play, LinearLayout.LayoutParams(Ui.dp(a, 46), Ui.dp(a, 46)))
        val marcoFoto = FrameLayout(a).apply { tag = "foto" }
        fila.addView(marcoFoto, LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)).apply { marginStart = Ui.dp(a, 2); marginEnd = Ui.dp(a, 10) })
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.texto(a, "", 15f, Color.WHITE, true).apply { tag = "titulo"; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        col.addView(Ui.texto(a, "", 12.5f, 0xFF9A9A9A.toInt()).apply { tag = "sub"; maxLines = 1 })
        fila.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        fila.addView(Ui.icono(a, R.drawable.ic_cerrar, 0xFFBBBBBB.toInt(), 22).apply {
            setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12)); contentDescription = "Cerrar audio"
            setOnClickListener { parar() }
        }, LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)))
        // Raya de avance abajo
        return FrameLayout(a).apply {
            tag = TAG; elevation = Ui.dp(a, 6).toFloat()
            addView(fila.apply { tag = "fila" }, FrameLayout.LayoutParams(-1, -1))
            addView(View(a).apply { tag = "avance"; setBackgroundColor(Color.WHITE); pivotX = 0f; scaleX = 0f },
                FrameLayout.LayoutParams(-1, Ui.dp(a, 2), Gravity.BOTTOM))
        }
    }

    private fun pintar() {
        val a = actual?.get() ?: return
        val barra = a.findViewById<FrameLayout>(android.R.id.content)?.findViewWithTag<View>(TAG) ?: return
        val m = mp ?: return
        val (pos, dur) = try { m.currentPosition to maxOf(1, m.duration) } catch (_: IllegalStateException) { return }
        barra.findViewWithTag<ImageView>("play")?.setImageResource(if (estaSonando()) R.drawable.ic_pausa else R.drawable.ic_play)
        barra.findViewWithTag<TextView>("titulo")?.let { if (it.text.toString() != titulo) it.text = titulo }
        fun t(ms: Int) = (ms / 1000).let { "${it / 60}:${"%02d".format(it % 60)}" }
        barra.findViewWithTag<TextView>("sub")?.text = (if (voz) "🎤 Nota de voz · " else "🎵 Audio · ") + t(pos) + " / " + t(dur)
        barra.findViewWithTag<View>("avance")?.scaleX = pos.toFloat() / dur
        barra.findViewWithTag<FrameLayout>("foto")?.let { f ->
            if (f.getTag(R.id.foto_clave) != titulo + foto) {
                f.setTag(R.id.foto_clave, titulo + foto); f.removeAllViews()
                f.addView(Ui.avatar(a, 34, titulo, foto), FrameLayout.LayoutParams(-1, -1))
            }
        }
    }
}
