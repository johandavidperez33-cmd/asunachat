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

    /** Cuánto ocupa la multimedia guardada (bytes). */
    fun tamano(c: Context): Long = File(c.filesDir, "multimedia").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Borra toda la multimedia guardada en el celular. Los mensajes (texto) no se tocan. */
    fun borrar(c: Context) {
        File(c.filesDir, "multimedia").deleteRecursively()
        File(c.cacheDir, "fotos").deleteRecursively()
        Imagenes.liberar(true)
    }
}
