package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test

class AsunaBrowserTest {
    @Test fun direcciones() {
        assertEquals("https://example.org/a?q=1", AsunaBrowser.destino(" example.org/a?q=1 "))
        assertEquals("https://example.org", AsunaBrowser.destino("https://example.org"))
        assertEquals("https://www.google.com/search?q=rock%20%26%20pop", AsunaBrowser.destino("rock & pop"))
    }
    @Test fun rechazaEsquemasYCredenciales() {
        listOf("", "javascript:alert(1)", "file:///tmp/a", "content://a.b", "http://example.org",
            "https://usuario@example.org", "https://", "intent://example.org").forEach {
            assertNull(AsunaBrowser.destino(it))
        }
    }
}
