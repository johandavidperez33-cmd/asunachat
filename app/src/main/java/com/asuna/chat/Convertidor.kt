package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File

/** 🎬 Pasa un video a 1080p / 720p / 480p para que pese menos (con barra de progreso). */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
object Convertidor {
    fun convertir(a: Activity, uri: Uri, lado: Int, listo: (Uri) -> Unit) {
        // Medidas reales del video (con su giro) para no agrandarlo nunca
        val (w, h) = try {
            val r = android.media.MediaMetadataRetriever(); r.setDataSource(a, uri)
            val ww = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val hh = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val giro = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            r.release(); if (giro == 90 || giro == 270) hh to ww else ww to hh
        } catch (_: Exception) { 0 to 0 }
        if (w <= 0 || h <= 0 || minOf(w, h) <= lado) { listo(uri); return }   // ya es igual o más pequeño
        val esc = lado.toFloat() / minOf(w, h)
        val nw = (w * esc).toInt() and 1.inv(); val nh = (h * esc).toInt() and 1.inv()
        val sal = File(File(a.cacheDir, "adjuntos").apply { mkdirs() }, "video_${lado}p_${System.currentTimeMillis()}.mp4")

        val barra = android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val txt = Ui.texto(a, "Preparando video en ${lado}p… 0%", 15f, android.graphics.Color.WHITE)
        val d = AlertDialog.Builder(a).setTitle("🎬 Ajustando calidad").setView(Ui.columna(a).apply { addView(txt); addView(barra) }).setCancelable(false).create()
        val h0 = Handler(Looper.getMainLooper())
        var t: Transformer? = null
        val poll = object : Runnable { override fun run() {
            val p = ProgressHolder()
            if (t?.getProgress(p) == Transformer.PROGRESS_STATE_AVAILABLE) { barra.progress = p.progress; txt.text = "Preparando video en ${lado}p… ${p.progress}%" }
            h0.postDelayed(this, 300) } }
        t = Transformer.Builder(a).setVideoMimeType(MimeTypes.VIDEO_H264).addListener(object : Transformer.Listener {
            override fun onCompleted(c: Composition, r: ExportResult) {
                h0.removeCallbacks(poll); d.dismiss()
                listo(androidx.core.content.FileProvider.getUriForFile(a, "${a.packageName}.archivos", sal))
            }
            override fun onError(c: Composition, r: ExportResult, e: ExportException) {
                h0.removeCallbacks(poll); d.dismiss()
                Ui.aviso(a, "No pude cambiar la calidad; se envía el original"); listo(uri)
            }
        }).build()
        d.setButton(AlertDialog.BUTTON_NEGATIVE, "Cancelar") { _, _ -> h0.removeCallbacks(poll); t?.cancel(); sal.delete() }
        d.show()
        val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setEffects(Effects(listOf(), listOf(Presentation.createForWidthAndHeight(nw, nh, Presentation.LAYOUT_SCALE_TO_FIT)))).build()
        t.start(item, sal.path)
        h0.post(poll)
    }
}
