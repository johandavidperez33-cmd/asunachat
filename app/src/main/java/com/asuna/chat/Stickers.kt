package com.asuna.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Paquete de stickers que viene con la app (assets/stickers). No se crean stickers nuevos. */
object Stickers {
    private val cache = HashMap<String, Bitmap>()

    private fun guardados(c: Context) = java.io.File(c.filesDir, "stickers_guardados")
    fun todos(c: Context): List<String> {
        val prefs = c.getSharedPreferences("biblioteca_guardada", Context.MODE_PRIVATE)
        val propios = guardados(c).listFiles().orEmpty().filter { it.isFile }
            .sortedWith(compareByDescending<java.io.File> { prefs.getBoolean("stickers_guardados:" + it.name + ":favorito", false) }.thenBy { it.name })
            .map { "local:" + it.name }
        return propios + c.assets.list("stickers").orEmpty().filter { it.endsWith(".png") }.sorted().map { it.removeSuffix(".png") }
    }

    fun bytes(c: Context, id: String): ByteArray = if (id.startsWith("local:")) {
        val nombre = id.removePrefix("local:")
        require(nombre == java.io.File(nombre).name && nombre != ".." && nombre != ".")
        java.io.File(guardados(c), nombre).readBytes()
    } else c.assets.open("stickers/$id.png").use { it.readBytes() }

    fun imagen(c: Context, id: String): Bitmap? = cache[id] ?: try {
        bytes(c, id).let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 2 }) }?.also { cache[id] = it }
    } catch (e: Exception) { null }

    /** Una reacción con sticker se guarda como "sticker:07". */
    fun deReaccion(r: String) = r.takeIf { it.startsWith("sticker:") }?.removePrefix("sticker:")
}
