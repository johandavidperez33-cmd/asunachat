package com.asuna.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Paquete de stickers que viene con la app (assets/stickers). No se crean stickers nuevos. */
object Stickers {
    private val cache = HashMap<String, Bitmap>()

    fun todos(c: Context): List<String> = c.assets.list("stickers").orEmpty().filter { it.endsWith(".png") }.sorted().map { it.removeSuffix(".png") }

    fun bytes(c: Context, id: String): ByteArray = c.assets.open("stickers/$id.png").use { it.readBytes() }

    fun imagen(c: Context, id: String): Bitmap? = cache[id] ?: try {
        BitmapFactory.decodeStream(c.assets.open("stickers/$id.png"), null, BitmapFactory.Options().apply { inSampleSize = 2 })?.also { cache[id] = it }
    } catch (e: Exception) { null }

    /** Una reacción con sticker se guarda como "sticker:07". */
    fun deReaccion(r: String) = r.takeIf { it.startsWith("sticker:") }?.removePrefix("sticker:")
}
