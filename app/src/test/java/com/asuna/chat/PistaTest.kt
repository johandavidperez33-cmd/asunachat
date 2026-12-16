package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test

class PistaTest {
    private val tema = Pista("content://audio/1", "Río azul", "Lucía", "Amanecer")
    @Test fun buscaPorCampos() {
        listOf("RIO", "lucia", "amanecer", "azul lucÍA", "").forEach { assertTrue(tema.coincide(it)) }
        assertFalse(tema.coincide("azul noche"))
    }

    @Test fun favoritosYListasNoMutanElOriginal() {
        val ids = setOf("otro")
        val nuevos = cambiarSeleccion(ids, tema.url)
        assertEquals(2, nuevos.size)
        assertEquals(ids, cambiarSeleccion(nuevos, tema.url))
        assertEquals(1, ids.size)
    }

    @Test fun catalogoDirectoSinDuplicados() {
        val urls = Pista.catalogo.map { java.net.URI(it.url) }
        assertTrue(urls.isNotEmpty())
        assertEquals(urls.distinct(), urls)
        assertTrue(urls.all { it.scheme == "https" && it.host == "incompetech.com" })
    }
}
