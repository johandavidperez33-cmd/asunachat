package com.asuna.chat

import android.content.Context
import java.io.File

/**
 * 💾 Fotos, videos, audios y documentos de los chats guardados en el celular, con la calidad original.
 * Antes vivían en la caché (Android y la limpieza diaria los borraban). Ahora quedan en el almacenamiento
 * interno de la app hasta que la persona los borre (Ajustes › Almacenamiento), porque el servidor
 * borra la multimedia de más de 90 días para no llenarse.
 */
object Multimedia {
    fun carpeta(c: Context, sub: String) = File(File(c.filesDir, "multimedia"), sub).apply { mkdirs() }

    /** Archivo [nombre] guardado en el celular. Si quedó en la caché vieja, se pasa aquí (sin volver a bajarlo). */
    fun archivo(c: Context, sub: String, nombre: String): File {
        val nuevo = File(carpeta(c, sub), nombre)
        if (!nuevo.exists()) mover(File(File(c.cacheDir, sub), nombre), nuevo)
        return nuevo
    }

    fun mover(viejo: File, nuevo: File) {
        if (!viejo.isFile) return
        try { if (!viejo.renameTo(nuevo)) { viejo.copyTo(nuevo, true); viejo.delete() } } catch (_: Exception) { }
    }

    // ---------- 🧹 Limpiar archivos basura ----------
    /** Grupos que se pueden limpiar (clave → nombre que ve la persona). */
    val GRUPOS = linkedMapOf("temporales" to "Archivos temporales (caché)", "videos" to "Videos", "fotos" to "Fotos",
        "audios" to "Audios y notas de voz", "documentos" to "Documentos")
    private val VIDEO = setOf("mp4", "mov", "3gp", "mkv", "webm", "avi", "m4v")
    private val AUDIO = setOf("m4a", "mp3", "ogg", "opus", "aac", "wav", "amr", "flac")
    private val FOTO = setOf("jpg", "jpeg", "png", "webp", "gif", "heic")

    private fun grupo(f: File): String {
        val ext = f.extension.lowercase()
        return when {
            f.parentFile?.name == "fotos" || ext in FOTO -> "fotos"
            ext in VIDEO -> "videos"
            ext in AUDIO -> "audios"
            else -> "documentos"
        }
    }
    /** Archivos de cada grupo. En la caché no entra la actualización que se está bajando. */
    private fun archivos(c: Context): Map<String, List<File>> {
        val raiz = File(c.filesDir, "multimedia")
        val guardados = raiz.walkTopDown().filter { it.isFile }.groupBy { grupo(it) }
        val temporales = c.cacheDir.walkTopDown().onEnter { it.name != "actualizacion" }.filter { it.isFile }.toList()
        return guardados + ("temporales" to temporales)
    }
    /** Cuánto ocupa cada grupo (bytes). */
    fun resumen(c: Context): Map<String, Long> = archivos(c).let { a -> GRUPOS.keys.associateWith { k -> a[k].orEmpty().sumOf { it.length() } } }

    /** Borra los grupos elegidos (solo lo de más de [dias] días si es > 0). Devuelve los bytes liberados. */
    fun limpiar(c: Context, grupos: Set<String>, dias: Int): Long {
        val limite = if (dias > 0) System.currentTimeMillis() - dias * 86_400_000L else Long.MAX_VALUE
        var libre = 0L
        archivos(c).filterKeys { it in grupos }.values.flatten().forEach { f ->
            if (f.lastModified() < limite) { val t = f.length(); if (f.delete()) libre += t }
        }
        if ("fotos" in grupos) Imagenes.liberar(true)
        return libre
    }

    /** Cuánto ocupa la multimedia guardada (bytes). */
    fun tamano(c: Context): Long = File(c.filesDir, "multimedia").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Borra toda la multimedia guardada en el celular. Los mensajes (texto) no se tocan. */
    fun borrar(c: Context) {
        File(c.filesDir, "multimedia").deleteRecursively()
        File(c.cacheDir, "fotos").deleteRecursively()
        Imagenes.liberar(true)
    }
}
