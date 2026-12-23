package com.asuna.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

object CacheMensajes {
    private val cola = Executors.newSingleThreadExecutor()

    /** El chat ya no existe: se borran sus copias (chat_<id>_….json). */
    fun borrarChat(carpeta: File, chat: Int) {
        cola.execute { carpeta.listFiles { f -> f.name.startsWith("chat_${chat}_") && f.name.endsWith(".json") }?.forEach { it.delete() } }
    }

    fun corregir(archivo: File, id: Int, nuevo: JSONObject?) {
        val copia = nuevo?.toString()
        cola.execute {
            if (!archivo.exists()) return@execute
            try {
                val lista = JSONArray(archivo.readText())
                if (aplicar(lista, id, copia?.let { JSONObject(it) })) archivo.writeText(lista.toString())
            } catch (_: Exception) {
                // Si no se puede limpiar la copia, no mostrar el contenido anterior.
                archivo.delete()
            }
        }
    }

    fun aplicar(lista: JSONArray, id: Int, nuevo: JSONObject?): Boolean {
        var cambio = false
        for (i in 0 until lista.length()) {
            val m = lista.getJSONObject(i)
            if (m.optInt("id") == id) {
                if (m.optBoolean("borrado") || (nuevo != null && nuevo.optLong("editado") < m.optLong("editado"))) return false
                lista.put(i, nuevo ?: eliminado(m))
                cambio = true
            }
            val cita = m.optJSONObject("responde")
            if (cita?.optInt("id") == id) {
                cita.put("texto", nuevo?.optString("texto") ?: "🚫 Mensaje eliminado")
                cambio = true
            }
        }
        return cambio
    }

    fun eliminado(m: JSONObject) = JSONObject().put("id", m.optInt("id")).put("chat", m.optInt("chat"))
        .put("de", m.opt("de")).put("creado", m.optLong("creado")).put("borrado", true).put("texto", "")
}
