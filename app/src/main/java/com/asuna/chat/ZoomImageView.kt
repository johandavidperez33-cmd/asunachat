package com.asuna.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.OverScroller

/**
 * 🔍 Foto con zoom como WhatsApp: pellizcar (se agranda donde tienes los dedos), arrastrar,
 * deslizar con impulso y doble toque para acercar/alejar. Un toque normal = performClick().
 */
class ZoomImageView(c: Context) : ImageView(c) {
    private val base = Matrix()        // foto ajustada a la pantalla
    private val extra = Matrix()       // zoom y movimiento del usuario
    private val final = Matrix()
    private val valores = FloatArray(9)
    private val MAX = 6f
    private var animacion: ValueAnimator? = null
    private val impulso = OverScroller(c)
    private var ultX = 0f; private var ultY = 0f

    init { scaleType = ScaleType.MATRIX }

    val zoom: Float get() { extra.getValues(valores); return valores[Matrix.MSCALE_X] }
    val conZoom get() = zoom > 1.01f

    override fun setImageDrawable(d: Drawable?) { super.setImageDrawable(d); ajustar(); extra.reset(); aplicar() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); ajustar(); limitar(); aplicar() }

    private fun ajustar() {
        val d = drawable ?: return
        if (width == 0 || height == 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return
        base.setRectToRect(RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()), RectF(0f, 0f, width.toFloat(), height.toFloat()), Matrix.ScaleToFit.CENTER)
    }

    private fun aplicar() { final.set(base); final.postConcat(extra); imageMatrix = final }

    private fun rectFoto(): RectF {
        val d = drawable ?: return RectF()
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        final.set(base); final.postConcat(extra); final.mapRect(r); return r
    }

    /** No deja que la foto se salga: si es más chica que la pantalla, centrada; si no, sin bordes negros. */
    private fun limitar() {
        if (zoom < 1f) extra.reset()
        val r = rectFoto()
        val dx = when { r.width() <= width -> width / 2f - r.centerX(); r.left > 0 -> -r.left; r.right < width -> width - r.right; else -> 0f }
        val dy = when { r.height() <= height -> height / 2f - r.centerY(); r.top > 0 -> -r.top; r.bottom < height -> height - r.bottom; else -> 0f }
        extra.postTranslate(dx, dy)
    }

    private val escala = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { animacion?.cancel(); impulso.forceFinished(true); return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val f = d.scaleFactor.coerceIn(0.5f, 2f)
            val nuevo = (zoom * f).coerceIn(0.85f, MAX)   // se deja un poquito menos de 1 mientras pellizcas (rebota al soltar)
            val real = nuevo / zoom
            extra.postScale(real, real, d.focusX, d.focusY)
            aplicar(); return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gestos = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { animacion?.cancel(); impulso.forceFinished(true); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { performClick(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { animarA(if (conZoom) 1f else 2.5f, e.x, e.y); return true }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (!conZoom) return false
            val r = rectFoto()
            ultX = 0f; ultY = 0f
            impulso.fling(0, 0, vx.toInt(), vy.toInt(),
                minOf(0, (width - r.right).toInt()), maxOf(0, (-r.left).toInt()),
                minOf(0, (height - r.bottom).toInt()), maxOf(0, (-r.top).toInt()))
            postOnAnimation(object : Runnable { override fun run() {
                if (!impulso.computeScrollOffset()) return
                extra.postTranslate(impulso.currX - ultX, impulso.currY - ultY); ultX = impulso.currX.toFloat(); ultY = impulso.currY.toFloat()
                limitar(); aplicar(); postOnAnimation(this)
            } })
            return true
        }
    })

    private fun animarA(objetivo: Float, px: Float, py: Float) {
        animacion?.cancel()
        val desde = zoom
        var previo = desde
        animacion = ValueAnimator.ofFloat(desde, objetivo).apply {
            duration = 220; interpolator = DecelerateInterpolator()
            addUpdateListener { a -> val z = a.animatedValue as Float; val f = z / previo; previo = z
                extra.postScale(f, f, px, py); limitar(); aplicar() }
            start()
        }
    }

    /** Vuelve al tamaño normal (al cambiar de foto). */
    fun reiniciar() { animacion?.cancel(); extra.reset(); aplicar() }

    private var dedos = 0
    private var px = 0f; private var py = 0f
    override fun onTouchEvent(e: MotionEvent): Boolean {
        escala.onTouchEvent(e)
        gestos.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { px = e.x; py = e.y; dedos = 1 }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // al poner o quitar un dedo, el arrastre sigue desde el centro de los dedos que quedan (sin saltos)
                val salir = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
                var sx = 0f; var sy = 0f; var n = 0
                for (i in 0 until e.pointerCount) if (i != salir) { sx += e.getX(i); sy += e.getY(i); n++ }
                if (n > 0) { px = sx / n; py = sy / n }; dedos = n
            }
            MotionEvent.ACTION_MOVE -> {
                var sx = 0f; var sy = 0f
                for (i in 0 until e.pointerCount) { sx += e.getX(i); sy += e.getY(i) }
                val cx = sx / e.pointerCount; val cy = sy / e.pointerCount
                if (conZoom || escala.isInProgress) { extra.postTranslate(cx - px, cy - py); if (!escala.isInProgress) limitar(); aplicar() }
                px = cx; py = cy
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (zoom < 1f) animarA(1f, width / 2f, height / 2f)
                else { limitar(); aplicar() }
            }
        }
        parent?.requestDisallowInterceptTouchEvent(conZoom || e.pointerCount > 1)
        return true
    }
}
