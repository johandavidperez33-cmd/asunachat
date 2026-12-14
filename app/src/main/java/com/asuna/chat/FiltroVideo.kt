package com.asuna.chat

import org.webrtc.JavaI420Buffer
import org.webrtc.VideoFrame
import org.webrtc.VideoProcessor
import org.webrtc.VideoSink

/** 🎨 Filtros de color para la cámara en videollamada (los ve también la otra persona). */
class FiltroVideo : VideoProcessor {
    companion object { val NOMBRES = arrayOf("Normal", "Blanco y negro", "Sepia", "Cálido", "Frío", "Brillo", "Rosa", "Noche") }
    @Volatile var modo = 0
    /** 🔍 Zoom digital (1x a 4x): recorta el centro de la imagen. */
    @Volatile var zoom = 1f
    private var salida: VideoSink? = null

    override fun setSink(s: VideoSink?) { salida = s }
    override fun onCapturerStarted(ok: Boolean) {}
    override fun onCapturerStopped() {}

    override fun onFrameCaptured(original: VideoFrame) {
        val z = zoom
        if (z <= 1.01f) { procesar(original); return }
        val b = original.buffer
        val cw = (b.width / z).toInt() and 1.inv(); val ch = (b.height / z).toInt() and 1.inv()
        val recorte = b.cropAndScale(((b.width - cw) / 2) and 1.inv(), ((b.height - ch) / 2) and 1.inv(), cw, ch, b.width, b.height)
        val f = VideoFrame(recorte, original.rotation, original.timestampNs)
        procesar(f)
        f.release()
    }

    private fun procesar(f: VideoFrame) {
        val m = modo
        if (m == 0) { salida?.onFrame(f); return }
        val ent = f.buffer.toI420() ?: run { salida?.onFrame(f); return }
        val w = ent.width; val h = ent.height
        val out = JavaI420Buffer.allocate(w, h)
        copiar(ent.dataY, ent.strideY, out.dataY, out.strideY, w, h) { y -> when (m) { 5 -> minOf(255, y + 35); 7 -> (y * 0.6).toInt(); else -> y } }
        val cw = (w + 1) / 2; val ch = (h + 1) / 2
        // U (azul-amarillo) y V (rojo-verde): 128 = gris
        val (fu, fv) = when (m) {
            1 -> Pair({ _: Int -> 128 }, { _: Int -> 128 })
            2 -> Pair({ _: Int -> 114 }, { _: Int -> 142 })
            3 -> Pair({ u: Int -> u - 10 }, { v: Int -> v + 12 })
            4 -> Pair({ u: Int -> u + 14 }, { v: Int -> v - 8 })
            6 -> Pair({ u: Int -> u + 8 }, { v: Int -> v + 18 })
            7 -> Pair({ u: Int -> u + 10 }, { v: Int -> v - 4 })
            else -> Pair({ u: Int -> u }, { v: Int -> v })
        }
        copiar(ent.dataU, ent.strideU, out.dataU, out.strideU, cw, ch) { fu(it).coerceIn(0, 255) }
        copiar(ent.dataV, ent.strideV, out.dataV, out.strideV, cw, ch) { fv(it).coerceIn(0, 255) }
        ent.release()
        val nuevo = VideoFrame(out, f.rotation, f.timestampNs)
        salida?.onFrame(nuevo)
        nuevo.release()
    }

    private inline fun copiar(a: java.nio.ByteBuffer, sa: Int, b: java.nio.ByteBuffer, sb: Int, w: Int, h: Int, fn: (Int) -> Int) {
        val fila = ByteArray(w)
        for (y in 0 until h) {
            a.position(y * sa); a.get(fila, 0, w)
            for (x in 0 until w) fila[x] = fn(fila[x].toInt() and 255).toByte()
            b.position(y * sb); b.put(fila, 0, w)
        }
        a.rewind(); b.rewind()
    }
}
