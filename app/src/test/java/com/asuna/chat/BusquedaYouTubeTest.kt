package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test

class BusquedaYouTubeTest {
    @Test fun buscarTextoNoAbreYouTube() {
        assertNull(BusquedaYouTube.videoId("bachateo"))
        assertEquals("Audius", Catalogos.fuente("", "bachateo"))
        assertNull(Catalogos.fuente("", "https://youtu.be/abc123_XY-z"))
    }

    @Test fun filtrosLocalesNoConsultanInternet() {
        listOf("fav", "local", "lista:Rock", Catalogos.LIBRE).forEach {
            assertNull(Catalogos.fuente(it, "Rock"))
        }
    }

    @Test fun identificaVideos() {
        val id = "abc123_XY-z"
        for (url in listOf("https://music.youtube.com/watch?list=x&v=$id",
            "https://youtu.be/$id?t=2", "https://www.youtube.com/shorts/$id",
            "https://m.youtube.com/watch?v=$id&list=PL", "https://youtube.com/live/$id")) {
            assertEquals(id, BusquedaYouTube.videoId(url))
        }
    }

    @Test fun rechazaEnlacesAjenos() {
        for (url in listOf("https://youtube.com.example.org/watch?v=abc123_XY-z",
            "https://youtu.be/abc123_XY-z%22", "https://youtube.com/watch?v=123",
            "https://m.youtube.com/results?search_query=abc123_XY-z", "una canción",
            "https://otro@youtube.com/watch?v=abc123_XY-z", "javascript:alert(1)")) {
            assertNull(BusquedaYouTube.videoId(url))
        }
    }
}
