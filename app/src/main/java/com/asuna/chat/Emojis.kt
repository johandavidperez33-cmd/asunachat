package com.asuna.chat

import android.content.Context
import android.graphics.Paint
import org.json.JSONArray

/** Todos los emojis de Unicode (los mismos de iPhone y WhatsApp), por categoría. Solo los que el celular sabe dibujar. */
object Emojis {
    class Grupo(val nombre: String, val icono: String, val emojis: List<String>)
    private var cache: List<Grupo>? = null
    private val iconos = mapOf("Caras" to "😀", "Personas" to "🧑", "Animales" to "🐶", "Comida" to "🍔", "Viajes" to "✈️",
        "Actividades" to "⚽", "Objetos" to "💡", "Símbolos" to "❤️", "Banderas" to "🏳️")

    fun grupos(c: Context): List<Grupo> = cache ?: run {
        val p = Paint()
        val a = JSONArray(c.assets.open("emojis.json").bufferedReader().use { it.readText() })
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i); val es = o.getJSONArray("e")
            val nombre = o.getString("g")
            Grupo(nombre, iconos[nombre] ?: "•", (0 until es.length()).map { es.getString(it) }.filter { p.hasGlyph(it) })
        }.also { cache = it }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("asunachat", Context.MODE_PRIVATE)
    fun recientes(c: Context): List<String> = prefs(c).getString("emojisRecientes", "")!!.split('\u0001').filter { it.isNotEmpty() }
    fun usar(c: Context, e: String) {
        val l = (listOf(e) + recientes(c).filter { it != e }).take(40)
        prefs(c).edit().putString("emojisRecientes", l.joinToString("\u0001")).apply()
    }
}
