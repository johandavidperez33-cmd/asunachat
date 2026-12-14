package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test

class BusquedaYouTubeTest {
    @Test fun explorarPrefiereYouTube() {
        assertEquals("YouTube", BusquedaYouTube.proveedor("", "Karol G"))
        assertEquals("YouTube Music", BusquedaYouTube.proveedor("YouTube Music", "Bach"))
        assertNull(BusquedaYouTube.proveedor("", "  "))
        listOf("Audius", "Radio", "Apple Music", "fav", "local", "lista:Rock").forEach {
            assertNull(BusquedaYouTube.proveedor(it, "Rock"))
        }
    }

    @Test fun preservaConsulta() {
        assertEquals("https://m.youtube.com/results?search_query=R%C3%ADo%20%26%20Sol%2B",
            BusquedaYouTube.url(" Río & Sol+ ", false))
        assertEquals("https://music.youtube.com/search?q=A%23B%3Fx%3D1",
            BusquedaYouTube.url("A#B?x=1", true))
    }

    @Test fun soloSitiosOficiales() {
        assertTrue(BusquedaYouTube.integrada("https", "m.youtube.com"))
        assertTrue(BusquedaYouTube.integrada("https", "music.youtube.com"))
        assertFalse(BusquedaYouTube.integrada("http", "music.youtube.com"))
        assertFalse(BusquedaYouTube.integrada("https", "youtube.com.example.org"))
        assertFalse(BusquedaYouTube.integrada("file", null))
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
