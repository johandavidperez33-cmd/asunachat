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

    fun proveedor(filtro: String, texto: String): String? = when {
        texto.isBlank() -> null
        filtro == "" || filtro == VIDEO -> VIDEO
        filtro == MUSICA -> MUSICA
        else -> null
    }
}
