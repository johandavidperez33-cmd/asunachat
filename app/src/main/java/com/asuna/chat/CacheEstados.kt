package com.asuna.chat

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

object CacheEstados {
    private val cola=Executors.newSingleThreadExecutor()
    private fun carpeta(c:Context)=File(c.cacheDir,"estados").apply { mkdirs() }
    private fun limpiar(c:Context, conservar:File?=null) {
        var bytes=0L
        val limite=System.currentTimeMillis()-86400000L
        carpeta(c).listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
            if(it!=conservar && (it.lastModified()<limite || bytes+it.length()>192L*1024*1024)) it.delete()
            else bytes+=it.length()
        }
    }
    @Synchronized fun obtener(c:Context,ruta:String):File {
        require(Regex("/(archivos|fotos)/[A-Za-z0-9_.-]+").matches(ruta) && !ruta.contains(".."))
        val f=File(carpeta(c),ruta.substringAfterLast('/'))
        if(f.length()==0L) Api.descargar(ruta,f) {}
        f.setLastModified(System.currentTimeMillis())
        limpiar(c,f)
        return f
    }
    fun foto(nombre:String)=Api.contextoApp?.let { File(carpeta(it),nombre).takeIf { f->f.isFile } }
    fun anticipar(c:Context,datos:JSONArray) {
        val cuenta=Api.miId
        cola.execute {
            for(i in 0 until datos.length()) {
                if(cuenta!=Api.miId || !Api.prefs.getBoolean("precargar",true)) break
                val o=datos.optJSONObject(i) ?: continue
                o.optJSONArray("estados")?.let { anticipar(c,it) }
                val video=o.optString("video")
                val foto=o.optString("foto")
                runCatching {
                    if(video.startsWith("/archivos/")) obtener(c,video)
                    else if(!o.isNull("foto") && foto.isNotBlank() && !Imagenes.descargada(foto)) obtener(c,"/fotos/"+foto)
                    Unit
                }
            }
        }
    }
    fun vaciar(c:Context) { cola.execute { synchronized(this) { carpeta(c).listFiles()?.forEach { it.delete() } } } }
}
