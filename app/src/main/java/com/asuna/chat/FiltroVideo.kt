package com.asuna.chat

import org.webrtc.JavaI420Buffer
import org.webrtc.VideoFrame
import org.webrtc.VideoProcessor
import org.webrtc.VideoSink
import java.nio.ByteBuffer

/**
 * 🎨 Filtros para la cámara en videollamada (como los de WhatsApp). La otra persona también los ve.
 * Trabaja sobre la imagen en formato YUV: Y = brillo, U = azul/amarillo, V = rojo/verde (128 = gris).
 */
class FiltroVideo : VideoProcessor {
    companion object {
        val NOMBRES = arrayOf("Normal", "Cálido", "Frío", "Blanco y negro", "Destello de luz", "Soñador", "Prisma", "Ojo de pez",
            "TV antigua", "Vidrio esmerilado", "Duotono", "Retocar", "Poca luz", "Sepia", "Rosa", "Noche", "Cine", "Vívido", "Retro")
        val EMOJIS = arrayOf("⭕", "🌅", "🧊", "⚫", "✨", "☁️", "🌈", "🐟", "📺", "❄️", "🎭", "💄", "🌙", "📜", "🌸", "🌌", "🎬", "☀️", "📷")
    }
    @Volatile var modo = 0
    @Volatile var intensidad = 0.7f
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

    private fun enviar(buf: VideoFrame.Buffer, f: VideoFrame) { val n = VideoFrame(buf, f.rotation, f.timestampNs); salida?.onFrame(n); n.release() }

    private fun procesar(f: VideoFrame) {
        val m = modo
        val fuerza = intensidad.coerceIn(0f,1f)
        if (m == 0 || fuerza == 0f) { salida?.onFrame(f); return }
        val src = f.buffer
        // ❄️ Vidrio esmerilado: se achica mucho y se vuelve a agrandar (queda borroso)
        if (m == 9) {
            val chico = src.cropAndScale(0, 0, src.width, src.height, maxOf(16, src.width / (1+11*fuerza).toInt()) and 1.inv(), maxOf(16, src.height / (1+11*fuerza).toInt()) and 1.inv())
            val grande = chico.cropAndScale(0, 0, chico.width, chico.height, src.width, src.height); chico.release()
            enviar(grande, f); return
        }
        val ent = src.toI420() ?: run { salida?.onFrame(f); return }
        val w = ent.width; val h = ent.height; val cw = (w + 1) / 2; val ch = (h + 1) / 2
        val y = leer(ent.dataY, ent.strideY, w, h); val u = leer(ent.dataU, ent.strideU, cw, ch); val v = leer(ent.dataV, ent.strideV, cw, ch)
        ent.release()
        val oy = ByteArray(w * h); val ou = ByteArray(cw * ch); val ov = ByteArray(cw * ch)
        val cx = w / 2f; val cy = h / 2f; val r2 = cx * cx + cy * cy
        // Brillo
        for (j in 0 until h) for (i in 0 until w) {
            val k = j * w + i
            var p = if (m == 7) y[ojo(i, j, w, h) ] .toInt() and 255 else y[k].toInt() and 255
            p = when (m) {
                4 -> p + (60 * (1f - i.toFloat() / w)).toInt()                         // luz que entra por un lado
                5 -> (p * 0.78f + 48).toInt()                                           // suave, sin sombras duras
                8 -> { val d = ((i - cx) * (i - cx) + (j - cy) * (j - cy)) / r2; ((if (j % 2 == 1) p * 0.72f else p.toFloat()) * (1f - 0.7f * d)).toInt() }
                11 -> (p + (255 - p) * 0.12f + 6).toInt()                               // piel más clara y pareja
                12 -> (255 * Math.pow(p / 255.0, 0.55)).toInt()                         // aclara lo oscuro
                15 -> (p * 0.6f).toInt()
                16 -> ((p-128)*1.18f+118).toInt()
                17 -> ((p-128)*1.12f+134).toInt()
                18 -> (p*0.82f+28).toInt()
                else -> p
            }
            val original = y[k].toInt() and 255
            oy[k] = (original+(p-original)*fuerza).toInt().coerceIn(0,255).toByte()
        }
        // Color
        for (j in 0 until ch) for (i in 0 until cw) {
            val k = j * cw + i
            val kk = if (m == 7) ojo(i, j, cw, ch) else k
            var pu = u[kk].toInt() and 255; var pv = v[kk].toInt() and 255
            when (m) {
                1 -> { pu -= 12; pv += 14 }
                2 -> { pu += 16; pv -= 10 }
                3 -> { pu = 128; pv = 128 }
                4 -> { pv += (40 * (1f - i.toFloat() / cw)).toInt(); pu -= (20 * (1f - i.toFloat() / cw)).toInt() }
                5 -> { pu += 6; pv += 10 }
                6 -> { pu = u[j * cw + (i - 5).coerceIn(0, cw - 1)].toInt() and 255; pv = v[j * cw + (i + 5).coerceIn(0, cw - 1)].toInt() and 255
                       pu += 10; pv += 6 }
                8 -> { pu = 112; pv = 140 }
                10 -> { val l = (oy[(j * 2).coerceAtMost(h - 1) * w + (i * 2).coerceAtMost(w - 1)].toInt() and 255) / 255f
                        pu = (170 - 90 * l).toInt(); pv = (120 + 60 * l).toInt() }        // morado en sombras, naranja en luces
                11 -> { pv += 4 }
                13 -> { pu = 114; pv = 142 }
                14 -> { pu += 8; pv += 18 }
                15 -> { pu += 10; pv -= 4 }
                16 -> { pu += 8; pv += 5 }
                17 -> { pu = ((pu-128)*1.35f+128).toInt(); pv = ((pv-128)*1.35f+128).toInt() }
                18 -> { pu -= 10; pv += 8 }
            }
            val bu=u[k].toInt() and 255; val bv=v[k].toInt() and 255
            ou[k]=(bu+(pu-bu)*fuerza).toInt().coerceIn(0,255).toByte(); ov[k]=(bv+(pv-bv)*fuerza).toInt().coerceIn(0,255).toByte()
        }
        val out = JavaI420Buffer.allocate(w, h)
        escribir(oy, out.dataY, out.strideY, w, h); escribir(ou, out.dataU, out.strideU, cw, ch); escribir(ov, out.dataV, out.strideV, cw, ch)
        enviar(out, f)
    }

    // 🐟 Ojo de pez: el centro se agranda y los bordes se curvan (mapa calculado una vez por tamaño)
    private val mapas = HashMap<Long, IntArray>()
    private fun ojo(i: Int, j: Int, w: Int, h: Int): Int {
        val mapa = mapas.getOrPut((w.toLong() shl 32) or h.toLong()) {
            val cx = w / 2f; val cy = h / 2f; val rmax = Math.hypot(cx.toDouble(), cy.toDouble())
            IntArray(w * h) { k ->
                val dx = (k % w) - cx; val dy = (k / w) - cy
                val r = Math.hypot(dx.toDouble(), dy.toDouble()) / rmax
                val f = if (r < 1e-6) 0.6 else Math.pow(r, 1.6) / r * 0.95
                val sx = (cx + dx * f).toInt().coerceIn(0, w - 1); val sy = (cy + dy * f).toInt().coerceIn(0, h - 1)
                sy * w + sx
            }
        }
        return mapa[j * w + i]
    }

    private fun leer(b: ByteBuffer, stride: Int, w: Int, h: Int): ByteArray {
        val a = ByteArray(w * h)
        for (j in 0 until h) { b.position(j * stride); b.get(a, j * w, w) }
        b.rewind(); return a
    }
    private fun escribir(a: ByteArray, b: ByteBuffer, stride: Int, w: Int, h: Int) {
        for (j in 0 until h) { b.position(j * stride); b.put(a, j * w, w) }
        b.rewind()
    }
}
