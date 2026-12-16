package com.asuna.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout

/** Píldora con borde de colores (RGB) que gira y brilla. */
class BotonRGB(c: Context) : FrameLayout(c) {
    // 🎨 Colores del tema actual (acento, azul y verde del tema); se leen al mostrarse el botón
    private var colores = intArrayOf()
    private fun leerTema() {
        val a = Ui.ROSA; val b = Ui.AZUL; val c = Ui.VERDE
        colores = intArrayOf(a, b, c, android.graphics.Color.rgb((android.graphics.Color.red(a) + android.graphics.Color.red(b)) / 2,
            (android.graphics.Color.green(a) + android.graphics.Color.green(b)) / 2, (android.graphics.Color.blue(a) + android.graphics.Color.blue(b)) / 2), a)
        relleno.color = (Ui.PANEL and 0x00FFFFFF) or (0xE6 shl 24)
        tintar(this, Ui.TEXTO)
    }
    private fun tintar(v: android.view.View, color: Int) {
        when (v) {
            is android.widget.TextView -> v.setTextColor(color)
            is android.widget.ImageView -> v.setColorFilter(color)
            is android.view.ViewGroup -> for (i in 0 until v.childCount) tintar(v.getChildAt(i), color)
        }
    }
    private val grosor = Ui.dp(c, 2).toFloat()
    private val margen = Ui.dp(c, 7).toFloat()   // espacio para el brillo
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = grosor }
    private val brillo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = grosor * 3; maskFilter = BlurMaskFilter(Ui.dp(c, 6).toFloat(), BlurMaskFilter.Blur.NORMAL) }
    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6101014.toInt() }
    private val giro = Matrix()
    private var angulo = 0f
    private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 3000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { angulo = it.animatedValue as Float; invalidate() }
    }

    init {
        setWillNotDraw(false); setLayerType(LAYER_TYPE_SOFTWARE, null)   // el brillo difuminado necesita esto
        val m = margen.toInt(); setPadding(m, m, m, m)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); leerTema(); anim.start() }
    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); if (v == VISIBLE) { leerTema(); invalidate() } }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val r = RectF(margen, margen, width - margen, height - margen)
        val radio = r.height() / 2
        if (colores.isEmpty()) leerTema()
        val sweep = SweepGradient(width / 2f, height / 2f, colores, null)
        giro.setRotate(angulo, width / 2f, height / 2f); sweep.setLocalMatrix(giro)
        borde.shader = sweep; brillo.shader = sweep
        canvas.drawRoundRect(r, radio, radio, brillo)
        canvas.drawRoundRect(r, radio, radio, relleno)
        canvas.drawRoundRect(r, radio, radio, borde)
        super.onDraw(canvas)
    }
}
