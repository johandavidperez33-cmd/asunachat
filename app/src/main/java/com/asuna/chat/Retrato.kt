package com.asuna.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File

/** 🌸 Modo retrato hecho por AsunaChat: encuentra a la persona y pone el fondo borroso (para celulares que no lo traen). */
object Retrato {
    fun aplicar(f: File) {
        var foto = BitmapFactory.decodeFile(f.absolutePath) ?: return
        val giro = try { android.media.ExifInterface(f.absolutePath).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } catch (_: Exception) { 1 }
        val grados = when (giro) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        if (grados != 0f) foto = Bitmap.createBitmap(foto, 0, 0, foto.width, foto.height, android.graphics.Matrix().apply { postRotate(grados) }, true)
        val w = foto.width; val h = foto.height
        // 1) Máscara de la persona (sobre una copia pequeña, es más rápido)
        val e = minOf(1f, 720f / maxOf(w, h))
        val chica = Bitmap.createScaledBitmap(foto, (w * e).toInt().coerceAtLeast(1), (h * e).toInt().coerceAtLeast(1), true)
        val seg = Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build())
        val mascara = try { Tasks.await(seg.process(InputImage.fromBitmap(chica, 0))) } finally { seg.close() }
        val mw = mascara.width; val mh = mascara.height; val buf = mascara.buffer.apply { rewind() }
        val px = IntArray(mw * mh)
        var persona = 0
        for (i in px.indices) {
            val c = buf.float; if (c > 0.5f) persona++
            // Borde más firme: lo dudoso se decide, así no quedan manchas sueltas
            val t = ((c - 0.35f) / 0.4f).coerceIn(0f, 1f); val a = t * t * (3 - 2 * t)
            px[i] = ((a * 255).toInt() shl 24) or 0xFFFFFF
        }
        if (persona < px.size / 50) return   // no hay nadie en la foto: queda normal
        // 2) Confianza de "persona" suavizada (bordes difuminados, sin manchas)
        val m = FloatArray(mw * mh) { ((px[it] ushr 24) and 0xFF) / 255f }
        desenfocar(m, mw, mh, 2)
        // 3) Fondo borroso: foto chiquita desenfocada, luego se estira suave
        val sw = (w / 14).coerceAtLeast(2); val sh = (h / 14).coerceAtLeast(2)
        val chiquita = Bitmap.createScaledBitmap(foto, sw, sh, true)
        val sp = IntArray(sw * sh).also { chiquita.getPixels(it, 0, sw, 0, 0, sw, sh) }
        val rr = FloatArray(sp.size) { ((sp[it] shr 16) and 0xFF).toFloat() }
        val gg = FloatArray(sp.size) { ((sp[it] shr 8) and 0xFF).toFloat() }
        val bb = FloatArray(sp.size) { (sp[it] and 0xFF).toFloat() }
        for (canal in listOf(rr, gg, bb)) desenfocar(canal, sw, sh, 2)
        // 4) Mezcla fila por fila: persona nítida + fondo borroso
        val salida = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fila = IntArray(w)
        for (y in 0 until h) {
            foto.getPixels(fila, 0, w, 0, y, w, 1)
            val fy = y.toFloat() / h
            for (x in 0 until w) {
                val fx = x.toFloat() / w
                val a = muestra(m, mw, mh, fx, fy)
                if (a >= 0.99f) continue
                val o = fila[x]
                val br = muestra(rr, sw, sh, fx, fy); val bg = muestra(gg, sw, sh, fx, fy); val bbv = muestra(bb, sw, sh, fx, fy)
                val r = (((o shr 16) and 0xFF) * a + br * (1 - a)).toInt().coerceIn(0, 255)
                val g = (((o shr 8) and 0xFF) * a + bg * (1 - a)).toInt().coerceIn(0, 255)
                val b = ((o and 0xFF) * a + bbv * (1 - a)).toInt().coerceIn(0, 255)
                fila[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            salida.setPixels(fila, 0, w, 0, y, w, 1)
        }
        f.outputStream().use { salida.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }

    /** Valor suave (bilineal) en la posición relativa fx, fy (0..1). */
    private fun muestra(v: FloatArray, w: Int, h: Int, fx: Float, fy: Float): Float {
        val x = (fx * w - 0.5f).coerceIn(0f, (w - 1).toFloat()); val y = (fy * h - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val x0 = x.toInt(); val y0 = y.toInt(); val x1 = minOf(x0 + 1, w - 1); val y1 = minOf(y0 + 1, h - 1)
        val dx = x - x0; val dy = y - y0
        val a = v[y0 * w + x0] * (1 - dx) + v[y0 * w + x1] * dx
        val b = v[y1 * w + x0] * (1 - dx) + v[y1 * w + x1] * dx
        return a * (1 - dy) + b * dy
    }

    /** Desenfoque de caja (3 pasadas ≈ desenfoque gaussiano). */
    private fun desenfocar(v: FloatArray, w: Int, h: Int, radio: Int) {
        val t = FloatArray(v.size)
        repeat(3) {
            for (y in 0 until h) for (x in 0 until w) { var s = 0f; var n = 0
                for (k in -radio..radio) { val xx = x + k; if (xx in 0 until w) { s += v[y * w + xx]; n++ } }; t[y * w + x] = s / n }
            for (y in 0 until h) for (x in 0 until w) { var s = 0f; var n = 0
                for (k in -radio..radio) { val yy = y + k; if (yy in 0 until h) { s += t[yy * w + x]; n++ } }; v[y * w + x] = s / n }
        }
    }
}
