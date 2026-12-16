package com.asuna.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout

/** Píldora con borde de colores (RGB) que gira y brilla. */
class BotonRGB(c: Context) : FrameLayout(c) {
    private val colores = intArrayOf(0xFFFF3B6B.toInt(), 0xFFFFB020.toInt(), 0xFF3BFF8A.toInt(), 0xFF2FC8FF.toInt(), 0xFF9B5CFF.toInt(), 0xFFFF3B6B.toInt())
    private val grosor = Ui.dp(c, 2).toFloat()
    private val margen = Ui.dp(c, 7).toFloat()   // espacio para el brillo
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = grosor }
    private val brillo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = grosor * 3; maskFilter = BlurMaskFilter(Ui.dp(c, 6).toFloat(), BlurMaskFilter.Blur.NORMAL) }
    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6101014.toInt() }
    var colorRelleno: (() -> Int)? = null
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

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val r = RectF(margen, margen, width - margen, height - margen)
        val radio = r.height() / 2
        val sweep = SweepGradient(width / 2f, height / 2f, colores, null)
        giro.setRotate(angulo, width / 2f, height / 2f); sweep.setLocalMatrix(giro)
        borde.shader = sweep; brillo.shader = sweep
        canvas.drawRoundRect(r, radio, radio, brillo)
        relleno.color = colorRelleno?.invoke() ?: 0xE6101014.toInt()
        canvas.drawRoundRect(r, radio, radio, relleno)
        canvas.drawRoundRect(r, radio, radio, borde)
        super.onDraw(canvas)
    }
}
