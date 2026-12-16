package com.asuna.chat

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONArray

object CacheEstados {
    private const val MAX_BYTES = 192L * 1024 * 1024
    private val bloqueos = Array(32) { Any() }
    private const val VIDA_MS = 86400000L
    private val cola = Executors.newSingleThreadExecutor()

    private fun carpeta(c: Context) = File(c.cacheDir, "estados").apply { mkdirs() }

    @Synchronized
    private fun limpiar(c: Context, conservar: File? = null) {
        var bytes = conservar?.length() ?: 0L
        val limite = System.currentTimeMillis() - VIDA_MS
        carpeta(c)
            .listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.forEach {
                if (it == conservar || (it.name.endsWith(".part") && it.lastModified() >= limite))
                    return@forEach
                if (it.lastModified() < limite || bytes + it.length() > MAX_BYTES) it.delete()
                else bytes += it.length()
            }
    }

    fun obtener(c: Context, ruta: String): File {
        require(Regex("/(archivos|fotos)/[A-Za-z0-9_.-]+").matches(ruta) && !ruta.contains(".."))
        val f = File(carpeta(c), ruta.substringAfterLast('/'))
        synchronized(bloqueos[f.name.hashCode() and 31]) {
            if (f.exists() && System.currentTimeMillis() - f.lastModified() >= VIDA_MS) f.delete()
            if (f.length() == 0L) {
                Api.descargar(ruta, f) {}
                limpiar(c, f)
            }
        }
        return f
    }

    fun foto(nombre: String) =
        Api.contextoApp?.let {
            if (nombre.contains('/') || nombre.contains("..")) null
            else File(carpeta(it), nombre).takeIf { f -> f.isFile && System.currentTimeMillis() - f.lastModified() < VIDA_MS }
        }

    fun anticipar(c: Context, datos: JSONArray) {
        val cuenta = Api.miId
        cola.execute {
            limpiar(c)
            for (i in 0 until datos.length()) {
                if (cuenta != Api.miId || !Api.prefs.getBoolean("precargar", true)) break
                val o = datos.optJSONObject(i) ?: continue
                o.optJSONArray("estados")?.let { anticipar(c, it) }
                val video = o.optString("video")
                val foto = o.optString("foto")
                runCatching {
                    if (video.startsWith("/archivos/")) obtener(c, video)
                    else if (!o.isNull("foto") && foto.isNotBlank() && !Imagenes.descargada(foto))
                        obtener(c, "/fotos/" + foto)
                    Unit
                }
            }
        }
    }

    fun programar(c: Context) {
        val tarea = androidx.work.PeriodicWorkRequest.Builder(LimpiezaEstados::class.java, 24, java.util.concurrent.TimeUnit.HOURS).build()
        androidx.work.WorkManager.getInstance(c).enqueueUniquePeriodicWork("limpieza-estados", androidx.work.ExistingPeriodicWorkPolicy.KEEP, tarea)
    }

    fun limpiarCaducados(c: Context) { limpiar(c) }

    fun gestionar(c: Context, vaciar: Boolean, resultado: (Long) -> Unit) {
        cola.execute {
            if (vaciar)
                carpeta(c)
                    .listFiles()
                    ?.filterNot { it.name.endsWith(".part") }
                    ?.forEach { it.delete() }
            limpiar(c)
            val bytes = carpeta(c).listFiles()?.sumOf { it.length() } ?: 0L
            android.os.Handler(android.os.Looper.getMainLooper()).post { resultado(bytes) }
        }
    }
}

class LimpiezaEstados(c: Context, p: androidx.work.WorkerParameters) : androidx.work.Worker(c,p) {
    override fun doWork(): Result = try {
        CacheEstados.limpiarCaducados(applicationContext)
        Result.success()
    } catch (_: Exception) { Result.retry() }
}
