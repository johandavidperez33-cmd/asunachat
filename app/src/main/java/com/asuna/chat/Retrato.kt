package com.asuna.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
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
        for (i in px.indices) { val c = buf.float; if (c > 0.5f) persona++; px[i] = ((c.coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF }
        if (persona < px.size / 50) return   // no hay nadie en la foto: queda normal
        val mBmp = Bitmap.createBitmap(px, mw, mh, Bitmap.Config.ARGB_8888)
        // 2) Fondo borroso: se achica mucho y se agranda suave
        var borroso = Bitmap.createScaledBitmap(foto, (w / 24).coerceAtLeast(1), (h / 24).coerceAtLeast(1), true)
        borroso = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(borroso, (w / 8).coerceAtLeast(1), (h / 8).coerceAtLeast(1), true), w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        // 3) La persona nítida encima
        val nitida = foto.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(nitida).drawBitmap(mBmp, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        Canvas(borroso).drawBitmap(nitida, 0f, 0f, null)
        f.outputStream().use { borroso.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }
}
