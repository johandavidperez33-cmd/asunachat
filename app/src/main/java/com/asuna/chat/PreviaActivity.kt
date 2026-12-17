package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** 🖼️ Vista previa antes de enviar (como WhatsApp): girar, recortar, dibujar, texto, HD y ver 1 o 2 veces. */
class PreviaActivity : Activity() {
    private var base: Bitmap? = null
    private lateinit var imagen: ImageView
    private lateinit var lienzo: Dibujo
    private lateinit var campo: android.widget.EditText
    private var veces = 0
    private var calidad = 1          // 📸 0 Estándar · 1 HD · 2 4K
    private var calidadVideo = 0     // 🎬 0 Original · 1 1080p · 2 720p · 3 480p
    private val nombresCalidad = listOf("Estándar", "HD", "4K")
    private val nombresVideo = listOf("Original", "1080p", "720p", "480p")

    /** Botón tipo píldora para elegir la calidad. */
    private fun pildora(t: String, hacer: (android.widget.TextView) -> Unit) = Ui.texto(this, t, 13f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(0x80000000.toInt(), Ui.dp(context, 21).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x88FFFFFF.toInt()) }
        setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0)
        layoutParams = LinearLayout.LayoutParams(-2, Ui.dp(context, 42)).apply { leftMargin = Ui.dp(context, 6) }
        setOnClickListener { hacer(this) }
    }
    private var editorVideo: EditorVideo? = null
    // 🎨 Filtros de la foto
    private var filtro = 0
    private val nombresFiltro = listOf("Original", "Vivo", "Cálido", "Frío", "B/N", "Retro", "Drama")
    private fun matrizFiltro(i: Int): android.graphics.ColorMatrix = android.graphics.ColorMatrix().apply {
        when (i) {
            1 -> setSaturation(1.45f)
            2 -> set(floatArrayOf(1.1f, 0f, 0f, 0f, 12f, 0f, 1.02f, 0f, 0f, 4f, 0f, 0f, 0.88f, 0f, -6f, 0f, 0f, 0f, 1f, 0f))
            3 -> set(floatArrayOf(0.9f, 0f, 0f, 0f, -4f, 0f, 1f, 0f, 0f, 2f, 0f, 0f, 1.12f, 0f, 12f, 0f, 0f, 0f, 1f, 0f))
            4 -> setSaturation(0f)
            5 -> set(floatArrayOf(0.393f, 0.769f, 0.189f, 0f, 0f, 0.349f, 0.686f, 0.168f, 0f, 0f, 0.272f, 0.534f, 0.131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
            6 -> { setSaturation(1.2f); postConcat(android.graphics.ColorMatrix(floatArrayOf(1.25f, 0f, 0f, 0f, -30f, 0f, 1.25f, 0f, 0f, -30f, 0f, 0f, 1.25f, 0f, -30f, 0f, 0f, 0f, 1f, 0f))) }
        }
    }
    private var herramientas2: View? = null
    private var recorte = 0          // 0 original · 1 cuadrado · 2 4:5 · 3 9:16
    private var original: Bitmap? = null
    private val nombresRecorte = listOf("Original", "1:1", "4:5", "9:16")

    /** Capa para dibujar con el dedo encima de la foto. */
    inner class Dibujo(c: android.content.Context) : View(c) {
        val trazos = mutableListOf<Pair<Path, Int>>()
        var color = Color.WHITE
        var activo = false
        private val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Ui.dp(c, 5).toFloat(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        override fun onDraw(cv: Canvas) { for ((p, col) in trazos) { pincel.color = col; cv.drawPath(p, pincel) } }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!activo) return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> trazos.add(Path().apply { moveTo(e.x, e.y) } to color)
                MotionEvent.ACTION_MOVE -> trazos.lastOrNull()?.first?.lineTo(e.x, e.y)
            }
            invalidate(); return true
        }
        fun grosor() = pincel.strokeWidth
    }

    /** 🎨 Capa encima de la foto o el video: dibujo + emojis, stickers y textos que se mueven y agrandan. */
    private lateinit var capa: FrameLayout

    /** Pega algo que se arrastra con un dedo, se agranda/gira con dos y se borra manteniéndolo presionado. */
    private fun pegar(v: View) {
        capa.addView(v, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        v.scaleX = 0.2f; v.scaleY = 0.2f; v.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(android.view.animation.OvershootInterpolator()).start()
        var x0 = 0f; var y0 = 0f; var d0 = 0f; var a0 = 0f; var s0 = 1f; var r0 = 0f
        val borrar = Runnable { v.animate().scaleX(0f).scaleY(0f).setDuration(160).withEndAction { capa.removeView(v) }.start(); Ui.aviso(this, "Quitado") }
        v.setOnTouchListener { _, e ->
            fun dist() = Math.hypot((e.getX(0) - e.getX(1)).toDouble(), (e.getY(0) - e.getY(1)).toDouble()).toFloat()
            fun ang() = Math.toDegrees(Math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX - v.translationX; y0 = e.rawY - v.translationY; v.bringToFront(); v.postDelayed(borrar, 700) }
                MotionEvent.ACTION_POINTER_DOWN -> { v.removeCallbacks(borrar); if (e.pointerCount == 2) { d0 = dist(); a0 = ang(); s0 = v.scaleX; r0 = v.rotation } }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - x0 - v.translationX) > 12 || Math.abs(e.rawY - y0 - v.translationY) > 12) v.removeCallbacks(borrar)
                    if (e.pointerCount >= 2 && d0 > 0) { val s = (s0 * dist() / d0).coerceIn(0.3f, 6f); v.scaleX = s; v.scaleY = s; v.rotation = r0 + ang() - a0 }
                    else if (e.pointerCount == 1) { v.translationX = e.rawX - x0; v.translationY = e.rawY - y0 }
                }
                MotionEvent.ACTION_POINTER_UP -> { d0 = 0f; val q = if (e.actionIndex == 0) 1 else 0; x0 = e.getRawX(q) - v.translationX; y0 = e.getRawY(q) - v.translationY }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.removeCallbacks(borrar)
            }
            true
        }
    }

    private fun ponerEmoji() {
        val grilla = android.widget.GridLayout(this).apply { columnCount = 7 }
        val d = Ui.dialogo(this, "😀 Emojis", android.widget.ScrollView(this).apply { addView(grilla) }, secundario = "Cerrar", alto = 380)
        for (g in Emojis.grupos(this)) for (em in g.emojis) grilla.addView(Ui.texto(this, em, 28f).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 4))
            layoutParams = android.widget.GridLayout.LayoutParams().apply { width = Ui.dp(context, 44) }
            setOnClickListener { d.dismiss(); pegar(Ui.texto(this@PreviaActivity, em, 70f)) } })
    }

    private fun ponerSticker() {
        val grilla = android.widget.GridLayout(this).apply { columnCount = 4 }
        val d = Ui.dialogo(this, "🏷️ Stickers", android.widget.ScrollView(this).apply { addView(grilla) }, secundario = "Cerrar", alto = 380)
        for (id in Stickers.todos(this)) grilla.addView(ImageView(this).apply {
            setImageBitmap(Stickers.imagen(context, id)); setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6))
            layoutParams = android.widget.GridLayout.LayoutParams().apply { width = Ui.dp(context, 70); height = Ui.dp(context, 70) }
            setOnClickListener { d.dismiss(); pegar(ImageView(this@PreviaActivity).apply { setImageBitmap(Stickers.imagen(context, id))
                layoutParams = FrameLayout.LayoutParams(Ui.dp(context, 150), Ui.dp(context, 150), Gravity.CENTER) }) } })
    }

    private fun ponerTexto() {
        val campoT = Ui.campo(this, "Escribe algo…")
        var color = Color.WHITE
        val fila = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 12), 0, 0) }
        for (c in listOf(Color.WHITE, Color.BLACK, 0xFFFF3B30.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(), 0xFF0A84FF.toInt(), 0xFFFF6FAE.toInt()))
            fila.addView(View(this).apply { background = Ui.fondo(c, Ui.dp(context, 13).toFloat(), Color.WHITE); setOnClickListener { color = c; campoT.setTextColor(if (c == Color.BLACK) Color.WHITE else c) } },
                LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)).apply { rightMargin = Ui.dp(this@PreviaActivity, 8) })
        Ui.dialogo(this, "Aa  Texto", Ui.columna(this).apply { addView(campoT); addView(fila) }, "Poner", alPrimario = {
            val t = campoT.text.toString().trim()
            if (t.isNotEmpty()) pegar(Ui.texto(this, t, 34f, color, true).apply { gravity = Gravity.CENTER; setShadowLayer(8f, 0f, 2f, if (color == Color.BLACK) 0x88FFFFFF.toInt() else 0xCC000000.toInt()) })
        })
    }

    /** Pinta la capa (dibujos + pegados) recortada a la zona de la foto/video. */
    private fun capaRecortada(zona: android.graphics.RectF): Bitmap? {
        if (lienzo.trazos.isEmpty() && capa.childCount <= 1) return null
        if (zona.width() < 2 || zona.height() < 2) return null
        val b = Bitmap.createBitmap(zona.width().toInt(), zona.height().toInt(), Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); cv.translate(-zona.left, -zona.top); capa.draw(cv)
        return b
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val uri = intent.data ?: return finish()
        val esVideo = intent.getBooleanExtra("video", false)
        veces = intent.getIntExtra("veces", 0)
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        lienzo = Dibujo(this)
        capa = FrameLayout(this).apply { addView(lienzo, FrameLayout.LayoutParams(-1, -1)) }
        if (esVideo) {
            editorVideo = EditorVideo(this, uri)
            raiz.addView(editorVideo!!.vista, FrameLayout.LayoutParams(-1, -1))
            raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
        } else {
            imagen = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            raiz.addView(imagen, FrameLayout.LayoutParams(-1, -1))
            raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
            enFondo({ cargar(uri) }) { b -> original = b; base = b; imagen.setImageBitmap(b); imagen.alpha = 0f; imagen.animate().alpha(1f).setDuration(250).start() }
        }

        // Barra de arriba: cerrar + herramientas
        val arriba = Ui.fila(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 10), Ui.dp(context, 30), Ui.dp(context, 10), Ui.dp(context, 10))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xAA000000.toInt(), 0))
        }
        arriba.addView(herramienta("✕") { setResult(RESULT_CANCELED); finish() })
        arriba.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val colores = Ui.fila(this).apply { visibility = View.GONE; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 6), 0, 0) }
        editorVideo?.let { ed ->
            // 🎬 Herramientas de video: silenciar y girar (recortar va abajo, en la tira de cuadros)
            val mudo = Ui.icono(this, R.drawable.ic_sonido, Color.WHITE, 22)
            mudo.setPadding(Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9))
            mudo.background = Ui.fondo(0x80000000.toInt(), Ui.dp(this, 21).toFloat())
            mudo.setOnClickListener { ed.mudo = !ed.mudo; mudo.setImageResource(if (ed.mudo) R.drawable.ic_mudo else R.drawable.ic_sonido)
                Ui.aviso(this, if (ed.mudo) "🔇 Sin sonido" else "🔊 Con sonido") }
            arriba.addView(mudo, LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)).apply { leftMargin = Ui.dp(this@PreviaActivity, 10) })
            val giro = Ui.icono(this, R.drawable.ic_girar, Color.WHITE, 22)
            giro.setPadding(Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9))
            giro.background = Ui.fondo(0x80000000.toInt(), Ui.dp(this, 21).toFloat())
            giro.setOnClickListener { ed.girar() }
            arriba.addView(giro, LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)).apply { leftMargin = Ui.dp(this@PreviaActivity, 10) })
            // 🎬 Calidad del video: Original (hasta 4K, sin perder nada) o más liviano
            arriba.addView(pildora("⚙ Original") { v -> calidadVideo = (calidadVideo + 1) % 4; v.text = "⚙ " + nombresVideo[calidadVideo]
                Ui.aviso(this, if (calidadVideo == 0) "Calidad original (como se grabó, hasta 4K)" else "Se enviará en ${nombresVideo[calidadVideo]} (pesa menos)") })
        }
        if (!esVideo) {
            // 📸 Calidad de la foto: Estándar · HD · 4K
            arriba.addView(pildora("HD") { v -> calidad = (calidad + 1) % 3; v.text = nombresCalidad[calidad]
                Ui.aviso(this, when (calidad) { 0 -> "Estándar (pesa menos)"; 1 -> "HD (alta calidad)"; else -> "4K (máxima calidad)" }) })
            val recBtn = herramienta("⛶") { }
            recBtn.setOnClickListener { recorte = (recorte + 1) % 4; aplicarRecorte(); Ui.aviso(this, "Recorte: " + nombresRecorte[recorte]) }
            arriba.addView(recBtn)
            arriba.addView(herramienta("⟳") { girar() })
        }
        run {
            val lapiz = herramienta("✎") { }
            lapiz.setOnClickListener {
                lienzo.activo = !lienzo.activo; lapiz.alpha = if (lienzo.activo) 1f else 0.6f
                colores.visibility = if (lienzo.activo) View.VISIBLE else View.GONE
                if (lienzo.activo) Ui.aviso(this, "Dibuja con el dedo")
            }
            lapiz.alpha = 0.6f
            arriba.addView(lapiz)
            arriba.addView(herramienta("↶") { lienzo.trazos.removeLastOrNull(); lienzo.invalidate() })
            val pegados = Ui.fila(this).apply { gravity = Gravity.END; setPadding(Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 10), 0) }
            pegados.addView(herramienta("😀") { ponerEmoji() }); pegados.addView(herramienta("🏷") { ponerSticker() }); pegados.addView(herramienta("Aa") { ponerTexto() })
            herramientas2 = pegados
            for (c in listOf(Color.WHITE, Color.BLACK, 0xFFFF3B30.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(), 0xFF0A84FF.toInt(), 0xFFFF6FAE.toInt(), 0xFFAF52DE.toInt())) {
                colores.addView(View(this).apply {
                    background = Ui.fondo(c, Ui.dp(context, 13).toFloat(), Color.WHITE)
                    setOnClickListener { lienzo.color = c; for (i in 0 until colores.childCount) colores.getChildAt(i).animate().scaleX(1f).scaleY(1f).start(); animate().scaleX(1.3f).scaleY(1.3f).start() }
                }, LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)).apply { setMargins(Ui.dp(this@PreviaActivity, 5), 0, Ui.dp(this@PreviaActivity, 5), 0) })
            }
        }
        val cabeza = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(arriba, LinearLayout.LayoutParams(-1, -2))
            herramientas2?.let { addView(it, LinearLayout.LayoutParams(-1, -2)) }; addView(colores, LinearLayout.LayoutParams(-1, -2)) }
        raiz.addView(cabeza, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Abajo: texto + 1/2 veces + enviar
        val abajo = Ui.fila(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 18))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0))
        }
        campo = Ui.campo(this, "Añade un comentario…").apply {
            setText(intent.getStringExtra("texto") ?: ""); maxLines = 4
            background = Ui.fondo(0xCC1C1C1E.toInt(), Ui.dp(context, 22).toFloat()); setPadding(Ui.dp(context, 16), Ui.dp(context, 11), Ui.dp(context, 16), Ui.dp(context, 11))
        }
        abajo.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        if (!esVideo) {
            val vecesBtn = Ui.texto(this, "", 15f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = Ui.fondo(0xCC1C1C1E.toInt(), Ui.dp(context, 22).toFloat())
            }
            fun pintarVeces() { vecesBtn.text = when (veces) { 1 -> "①"; 2 -> "②"; else -> "∞" }; vecesBtn.setTextColor(if (veces > 0) Ui.NEGRO else Color.WHITE)
                vecesBtn.background = Ui.fondo(if (veces > 0) Color.WHITE else 0xCC1C1C1E.toInt(), Ui.dp(this, 22).toFloat()) }
            pintarVeces()
            vecesBtn.setOnClickListener {
                veces = (veces + 1) % 3; pintarVeces()
                vecesBtn.animate().scaleX(1.2f).scaleY(1.2f).setDuration(90).withEndAction { vecesBtn.animate().scaleX(1f).scaleY(1f).setDuration(90).start() }.start()
                Ui.aviso(this, when (veces) { 1 -> "Se podrá ver 1 vez"; 2 -> "Se podrá ver 2 veces"; else -> "Foto normal" })
            }
            abajo.addView(vecesBtn, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)).apply { leftMargin = Ui.dp(this@PreviaActivity, 8) })
        }
        val enviar = FrameLayout(this).apply {
            background = Ui.fondo(Color.WHITE, Ui.dp(context, 25).toFloat())
            addView(Ui.icono(context, R.drawable.ic_enviar, Ui.NEGRO, 24), FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), Gravity.CENTER))
            setOnClickListener { listo(esVideo) }
        }
        abajo.addView(enviar, LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50)).apply { leftMargin = Ui.dp(this@PreviaActivity, 8) })
        val pie = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (!esVideo) {
            // 🎨 Tira de filtros, como en los estados de WhatsApp/Instagram
            val tira = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 10), 0, Ui.dp(context, 10), Ui.dp(context, 4)) }
            val chips = mutableListOf<android.widget.TextView>()
            nombresFiltro.forEachIndexed { i, n ->
                val chip = Ui.texto(this, n, 13f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER; setPadding(Ui.dp(context, 14), Ui.dp(context, 7), Ui.dp(context, 14), Ui.dp(context, 7))
                    background = Ui.fondo(if (i == 0) 0xE6FFFFFF.toInt() else 0x66000000, Ui.dp(context, 16).toFloat()); if (i == 0) setTextColor(Ui.NEGRO)
                }
                chip.setOnClickListener {
                    filtro = i
                    imagen.colorFilter = if (i == 0) null else android.graphics.ColorMatrixColorFilter(matrizFiltro(i))
                    chips.forEachIndexed { j, c -> c.background = Ui.fondo(if (j == i) 0xE6FFFFFF.toInt() else 0x66000000, Ui.dp(this, 16).toFloat()); c.setTextColor(if (j == i) Ui.NEGRO else Color.WHITE) }
                }
                chips += chip
                tira.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(this@PreviaActivity, 6) })
            }
            pie.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tira) }, LinearLayout.LayoutParams(-1, -2))
        }
        editorVideo?.let { pie.addView(it.tira, LinearLayout.LayoutParams(-1, -2)) }
        pie.addView(abajo, LinearLayout.LayoutParams(-1, -2))
        raiz.addView(pie, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(raiz)
        abajo.translationY = Ui.dp(this, 80).toFloat(); abajo.animate().translationY(0f).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun herramienta(t: String, hacer: () -> Unit) = Ui.texto(this, t, 20f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(0x66000000, Ui.dp(context, 21).toFloat())
        layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 42), Ui.dp(context, 42)).apply { leftMargin = Ui.dp(context, 6) }
        setOnClickListener { hacer() }
    }

    /** Carga la foto en alta resolución (hasta 4096 px) respetando la rotación de la cámara. */
    private fun cargar(uri: android.net.Uri): Bitmap {
        val op = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, op) }
        var m = 1; while (op.outWidth / m > 4096 * 2 || op.outHeight / m > 4096 * 2) m *= 2
        var b = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = m }) } ?: throw Api.Error(0, "No pude leer la foto")
        val giro = try { contentResolver.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } ?: 1 } catch (_: Exception) { 1 }
        val grados = when (giro) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        if (grados != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(grados) }, true)
        val esc = minOf(1f, 4096f / maxOf(b.width, b.height))
        return if (esc < 1f) Bitmap.createScaledBitmap(b, (b.width * esc).toInt(), (b.height * esc).toInt(), true) else b
    }

    private fun girar() {
        val o = original ?: return
        original = Bitmap.createBitmap(o, 0, 0, o.width, o.height, Matrix().apply { postRotate(90f) }, true)
        lienzo.trazos.clear(); lienzo.invalidate()
        imagen.animate().rotationBy(90f).setDuration(200).withEndAction { imagen.rotation = 0f; aplicarRecorte() }.start()
    }

    private fun aplicarRecorte() {
        val o = original ?: return
        val prop = when (recorte) { 1 -> 1f; 2 -> 4f / 5f; 3 -> 9f / 16f; else -> 0f }
        base = if (prop == 0f) o else {
            var w = o.width; var h = (w / prop).toInt()
            if (h > o.height) { h = o.height; w = (h * prop).toInt() }
            Bitmap.createBitmap(o, (o.width - w) / 2, (o.height - h) / 2, w, h)
        }
        lienzo.trazos.clear(); lienzo.invalidate()
        imagen.setImageBitmap(base)
    }

    private fun listo(esVideo: Boolean) {
        val res = Intent().putExtra("texto", campo.text.toString().trim())
        if (esVideo) {
            val ed = editorVideo ?: return
            Ui.aviso(this, if (ed.cambiado()) "Preparando video…" else "Enviando…")
            val dibujo = capaRecortada(ed.rectVisible())
            enFondo({ ed.exportar() }) { u ->
                val fin = { v: android.net.Uri -> setResult(RESULT_OK, res.setData(v).putExtra("video", true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() }
                if (calidadVideo == 0 && dibujo == null) fin(u) else Convertidor.convertir(this, u, listOf(0, 1080, 720, 480)[calidadVideo], fin, dibujo)
            }
            return
        }
        val b = base ?: return
        Ui.aviso(this, "Preparando…")
        // Zona donde se ve la foto en la pantalla → ahí se recorta la capa y se estira al tamaño real
        val zona = android.graphics.RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()).also { imagen.imageMatrix.mapRect(it); it.offset(imagen.left.toFloat(), imagen.top.toFloat()) }
        val dibujo = capaRecortada(zona)
        enFondo({
            var final = b.copy(Bitmap.Config.ARGB_8888, true)
            if (filtro > 0) Canvas(final).drawBitmap(b, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(matrizFiltro(filtro)) })
            if (dibujo != null) Canvas(final).drawBitmap(dibujo, null, android.graphics.Rect(0, 0, final.width, final.height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            val lado = listOf(1600f, 2560f, 3840f)[calidad]
            val e = minOf(1f, lado / maxOf(final.width, final.height)); if (e < 1f) final = Bitmap.createScaledBitmap(final, (final.width * e).toInt(), (final.height * e).toInt(), true)
            val f = java.io.File(cacheDir, "previa_${System.currentTimeMillis()}.jpg")
            val tope = if (Api.esLocal) 11L * 1024 * 1024 else 38L * 1024 * 1024
            var q = listOf(85, 93, 97)[calidad]
            do { f.outputStream().use { final.compress(Bitmap.CompressFormat.JPEG, q, it) }; q -= 6 } while (f.length() > tope && q > 50)
            f.absolutePath
        }) { ruta -> setResult(RESULT_OK, res.putExtra("archivo", ruta).putExtra("veces", veces)); finish() }
    }

    override fun onDestroy() { editorVideo?.soltar(); super.onDestroy() }
    override fun onPause() { editorVideo?.pausar(); super.onPause() }
    override fun onResume() { editorVideo?.seguir(); super.onResume() }

    override fun finish() { super.finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
}
