package com.asuna.chat

import org.json.JSONObject

object Menciones {
    fun reservado(u: String) = u == "todos" || u.startsWith("eliminada_") || u.endsWith('.') || u.matches(Regex("[0-9.]{8,20}"))
    private val patron = Regex("(?<![\\p{L}\\p{N}_.@])@([a-z0-9_.]+)(?![\\p{L}\\p{N}_])")
    fun nombres(texto: String) = patron.findAll(texto.lowercase()).map { it.groupValues[1].trimEnd('.') }.toSet()

    fun paraMi(m: JSONObject): Boolean {
        if (m.optBoolean("borrado") || m.optJSONObject("de")?.optInt("id") == Api.miId) return false
        val ids = m.optJSONArray("menciones") ?: return false
        val yo = Api.miId
        return (0 until ids.length()).any { ids.optString(it) == "todos" || ids.optInt(it) == yo }
    }

    fun insertar(texto: String, cursor: Int, usuarios: List<String>): String {
        val previo = texto.take(cursor)
        val base = previo.removeSuffix("@")
        val espacio = if (base.isNotEmpty() && !base.last().isWhitespace()) " " else ""
        return espacio + usuarios.distinct().joinToString(" ") { "@$it" } + " "
    }
}
