package com.asuna.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File

/** Mis stickers: imagen cuadrada PNG (con transparencia) y, si quiero, un audio. Se guardan en el celular. */
object Stickers {
    class Sticker(val id: String, val imagen: File, val audio: File?, val audioNombre: String, val audioMime: String)

    private fun carpeta(c: Context) = File(c.filesDir, "stickers").apply { mkdirs() }

    fun todos(c: Context): List<Sticker> = carpeta(c).listFiles { f -> f.name.endsWith(".png") }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .map { png ->
            val id = png.nameWithoutExtension
            val meta = File(carpeta(c), "$id.meta").takeIf { it.exists() }?.readText()?.split('|')
            val audio = File(carpeta(c), "$id.audio").takeIf { it.exists() }
            Sticker(id, png, audio, meta?.getOrNull(0) ?: "audio.mp3", meta?.getOrNull(1) ?: "audio/mpeg")
        }

    /** Recorta al centro, deja 512×512 y lo guarda. Devuelve el id. */
    fun crear(c: Context, imagen: Uri): String {
        val bytes = c.contentResolver.openInputStream(imagen)!!.use { it.readBytes() }
        val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw Api.Error(0, "No pude leer esa imagen")
        val lado = minOf(bm.width, bm.height)
        val cuadro = Bitmap.createBitmap(bm, (bm.width - lado) / 2, (bm.height - lado) / 2, lado, lado)
        val final = Bitmap.createScaledBitmap(cuadro, 512, 512, true)
        val id = System.currentTimeMillis().toString()
        File(carpeta(c), "$id.png").outputStream().use { final.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return id
    }

    fun ponerAudio(c: Context, id: String, audio: Uri) {
        val bytes = c.contentResolver.openInputStream(audio)!!.use { it.readBytes() }
        if (bytes.size > 2 * 1024 * 1024) throw Api.Error(0, "El audio es muy largo (máximo 2 MB)")
        val nombre = c.contentResolver.query(audio, null, null, null, null)?.use { cur ->
            val i = cur.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (i >= 0 && cur.moveToFirst()) cur.getString(i) else null
        } ?: "audio.mp3"
        File(carpeta(c), "$id.audio").writeBytes(bytes)
        File(carpeta(c), "$id.meta").writeText(nombre.replace("|", "_") + "|" + (c.contentResolver.getType(audio) ?: "audio/mpeg"))
    }

    fun borrar(c: Context, id: String) { listOf("png", "audio", "meta").forEach { File(carpeta(c), "$id.$it").delete() } }
}
