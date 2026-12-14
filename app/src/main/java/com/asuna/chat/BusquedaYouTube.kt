package com.asuna.chat

import java.net.URLEncoder

object BusquedaYouTube {
    const val VIDEO = "YouTube"
    const val MUSICA = "YouTube Music"

    fun url(consulta: String, musica: Boolean): String {
        val q = URLEncoder.encode(consulta.trim(), "UTF-8").replace("+", "%20")
        return if (musica) "https://music.youtube.com/search?q=$q"
            else "https://m.youtube.com/results?search_query=$q"
    }

    fun integrada(esquema: String?, host: String?) = esquema == "https" &&
        host in setOf("m.youtube.com", "www.youtube.com", "music.youtube.com",
            "youtube.com", "consent.youtube.com", "consent.google.com")

    fun videoId(texto: String): String? {
        val u = runCatching { java.net.URI(texto.trim()) }.getOrNull() ?: return null
        if (u.scheme != "https" || u.rawUserInfo != null || u.port != -1) return null
        val path = u.rawPath ?: return null
        val id = when {
            u.host == "youtu.be" -> path.removePrefix("/")
            u.host !in setOf("youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com") -> null
            path == "/watch" -> u.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.drop(2)
            path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/") ->
                path.substringAfter('/', "").substringAfter('/')
            else -> null
        }
        return id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
    }

    fun proveedor(filtro: String, texto: String): String? = when {
        texto.isBlank() -> null
        filtro == "" || filtro == VIDEO -> VIDEO
        filtro == MUSICA -> MUSICA
        else -> null
    }
}
