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
}
