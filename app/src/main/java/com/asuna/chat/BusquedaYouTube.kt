package com.asuna.chat

object BusquedaYouTube {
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
}
