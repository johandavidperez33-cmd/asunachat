package com.asuna.chat

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

object Catalogos {
    const val AUDIUS = "Audius"
    const val RADIO = "Radio"
    const val APPLE = "Apple Music"
    const val LIBRE = "Incompetech"
    val remotos = listOf(AUDIUS, RADIO, APPLE)

    private fun codificar(q: String) = URLEncoder.encode(q, "UTF-8").replace("+", "%20")

    fun libres(lineas: Sequence<String>) = lineas.mapNotNull { linea ->
        val campos = linea.split('\t')
        if (campos.size != 2 || !campos[0].endsWith(".mp3", true)) null else
            Pista("https://incompetech.com/music/royalty-free/mp3-royaltyfree/" + codificar(campos[0]),
                campos[1], "Kevin MacLeod", "Royalty Free")
    }.toList()

    fun enlaces(texto: String): Map<String, String> {
        val q = codificar(texto.trim())
        return linkedMapOf(
            "YouTube Music" to "https://music.youtube.com/search?q=$q",
            "Spotify" to "https://open.spotify.com/search/$q",
            "YouTube" to "https://www.youtube.com/results?search_query=$q",
            "SoundCloud" to "https://soundcloud.com/search/sounds?q=$q",
            "Deezer" to "https://www.deezer.com/search/$q",
            "Bandcamp" to "https://bandcamp.com/search?q=$q",
            "Jamendo" to "https://www.jamendo.com/search?q=$q",
            "Apple Music" to "https://music.apple.com/us/search?term=$q"
        )
    }

    fun consultar(fuente: String, texto: String, pagina: Int): List<Pista> {
        val q = codificar(texto)
        val offset = pagina * 25
        val url = when (fuente) {
            AUDIUS -> "https://api.audius.co/v1/tracks/" +
                (if (q.isEmpty()) "trending?" else "search?query=$q&") +
                "limit=25&offset=$offset&app_name=AsunaChat"
            RADIO -> "https://de1.api.radio-browser.info/json/stations/search?" +
                "name=$q&limit=25&offset=$offset&order=clickcount&reverse=true&hidebroken=true"
            APPLE -> "https://itunes.apple.com/search?media=music&entity=song&limit=25&term=$q"
            else -> error("Fuente desconocida")
        }
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "AsunaChat/Android (Asuna Music)")
            check(c.responseCode == 200)
            return interpretar(fuente, c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }

    fun interpretar(fuente: String, json: String): List<Pista> {
        val datos = when (fuente) {
            RADIO -> JSONArray(json)
            APPLE -> JSONObject(json).getJSONArray("results")
            else -> JSONObject(json).getJSONArray("data")
        }
        return (0 until datos.length()).mapNotNull { i ->
            val t = datos.optJSONObject(i) ?: return@mapNotNull null
            when (fuente) {
                AUDIUS -> {
                    val id = t.optString("id")
                    if (!id.matches(Regex("[a-zA-Z0-9]+")) || !t.optBoolean("is_streamable") ||
                        !t.optBoolean("is_available") || t.optBoolean("is_stream_gated") ||
                        t.optBoolean("is_delete") || t.optBoolean("is_unlisted")) return@mapNotNull null
                    Pista("https://api.audius.co/v1/tracks/$id/stream?app_name=AsunaChat",
                        t.optString("title"), t.optJSONObject("user")?.optString("name").orEmpty(), AUDIUS)
                }
                RADIO -> {
                    val url = t.optString("url_resolved")
                    val host = runCatching { URI(url).host }.getOrNull() ?: return@mapNotNull null
                    if (!url.startsWith("https://") || !host.matches(Regex("[A-Za-z0-9.-]+[.][A-Za-z]{2,}")) ||
                        host.endsWith(".local", true) || t.optInt("hls") != 0 ||
                        t.optString("codec") !in listOf("MP3", "AAC", "AAC+")) return@mapNotNull null
                    Pista(url, t.optString("name").trim(), t.optString("country"), "Radio en vivo")
                }
                APPLE -> {
                    val url = t.optString("trackViewUrl")
                    if (!url.startsWith("https://music.apple.com/")) return@mapNotNull null
                    Pista(url, t.optString("trackName"), t.optString("artistName"), t.optString("collectionName"))
                }
                else -> null
            }
        }.filter { it.titulo.isNotBlank() }.distinctBy { it.url }
    }
}
