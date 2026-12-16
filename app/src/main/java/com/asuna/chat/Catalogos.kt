package com.asuna.chat

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class CancionApple(val titulo:String,val artista:String,val imagen:String,val enlace:Uri)

internal object CatalogoApple {
    fun consultar(q:String):List<CancionApple> {
        val top = q.isBlank()
        val url = if(top) "https://rss.marketingtools.apple.com/api/v2/co/music/most-played/50/songs.json"
            else "https://itunes.apple.com/search?media=music&entity=song&country=co&limit=40&term="+Uri.encode(q)
        val c=URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout=7000
            c.readTimeout=10000
            val json=JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val rows=(if(top) json.getJSONObject("feed") else json).getJSONArray("results")
            return (0 until rows.length()).mapNotNull { i ->
                val t=rows.getJSONObject(i)
                val enlace=Uri.parse(t.optString(if(top) "url" else "trackViewUrl"))
                if(enlace.scheme!="https" || enlace.host !in setOf("music.apple.com","itunes.apple.com")) return@mapNotNull null
                CancionApple(t.optString(if(top) "name" else "trackName"),t.optString("artistName"),t.optString("artworkUrl100"),enlace)
            }
        } finally { c.disconnect() }
    }
}
