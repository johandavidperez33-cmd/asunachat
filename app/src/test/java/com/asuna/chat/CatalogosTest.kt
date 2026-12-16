package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CatalogosTest {
    @Test fun soloAudioPublico() {
        val json = """{"data":[{"id":"X3","title":"Tema","is_available":true,"is_streamable":true,"user":{"name":"Sol"}},
            {"id":"A","is_stream_gated":true,"title":"Bloqueado","is_available":true,"is_streamable":true},
            {"id":"B","title":"Sin permiso","is_available":true,"is_streamable":false}]}"""
        val p = Catalogos.interpretar(Catalogos.AUDIUS, json).single()
        assertEquals("Sol", p.artista)
        assertEquals("https://api.audius.co/v1/tracks/X3/stream?app_name=AsunaChat", p.url)
    }

    @Test fun radioHttps() {
        val json = """[{"name":"Jazz","url_resolved":"https://radio.example/music","codec":"MP3"},
            {"name":"HTTP","url_resolved":"http://radio.example/music","codec":"MP3"},
            {"name":"Local","url_resolved":"https://127.0.0.1/test","codec":"MP3"}]"""
        assertEquals("Jazz", Catalogos.interpretar(Catalogos.RADIO, json).single().titulo)
    }

    @Test fun bachateoPrimeroYConAudio() {
        val json = """{"data":[{"id":"6EV3xY3","title":"Bachata","is_available":true,"is_streamable":true},
            {"id":"QW6J3","title":"TITI ME BACHATEO","is_available":true,"is_streamable":true}]}"""
        val temas = Catalogos.interpretar(Catalogos.AUDIUS, json)
        val cola = Catalogos.explorar("bachateo", temas, listOf(temas.last()), emptyList())
        assertEquals(2, cola.size)
        assertEquals("https://api.audius.co/v1/tracks/QW6J3/stream?app_name=AsunaChat", cola.first().url)
    }

    @Test fun indiceCompleto() {
        val pistas = File("src/main/assets/incompetech.tsv").useLines { Catalogos.libres(it) }
        assertEquals(1443, pistas.size)
        assertEquals(pistas.size, pistas.map { java.net.URI(it.url) }.distinct().size)
        assertTrue(pistas.containsAll(Pista.catalogo))
    }

    @Test fun sinConexionMantieneMusicaLocal() {
        val tema = Pista("content://audio/2", "Río", "Sol", "Azul")
        assertEquals(listOf(tema), Catalogos.explorar("rio", emptyList(), listOf(tema), Pista.catalogo))
        assertTrue(Catalogos.explorar("xyz123", emptyList(), listOf(tema), Pista.catalogo).isEmpty())
    }
}
