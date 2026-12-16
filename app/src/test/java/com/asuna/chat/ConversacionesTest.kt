package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test

class ConversacionesTest {
    @Test fun menciones() {
        assertEquals(setOf("ana.2", "beto_1", "todos"),
            Menciones.nombres("Hola @Ana.2, @BETO_1. @todos! @ana.2 correo@dominio.com"))
    }
    @Test fun insertar() {
        assertEquals("@ana @beto ", Menciones.insertar("Hola @", 6, listOf("ana", "beto", "ana")))
        assertEquals(" @todos ", Menciones.insertar("Hola", 4, listOf("todos")))
    }
    @Test fun cancionEnOtraPantalla() {
        val x = PosicionEstado.fraccion(120f, 400, 200)
        assertEquals(300f, PosicionEstado.pixel(x, 800, 300), .001f)
        assertEquals(0f, PosicionEstado.fraccion(-25f, 200, 200))
        assertEquals(1f, PosicionEstado.fraccion(400f, 400, 100))
    }
    @Test fun movimientoLibre() {
        assertEquals(0f, PosicionEstado.correccion(10f, 30f, 600, 24f))
        assertEquals(0f, PosicionEstado.correccion(150f, 1200f, 600, 24f))
        assertEquals(24f, PosicionEstado.correccion(-100f, 100f, 600, 24f))
        assertEquals(-10f, PosicionEstado.correccion(600f, 10f, 600, 24f))
    }
    @Test fun cacheCorrigeCitasYSoloEliminaElMensajeIndicado() {
        val lista = org.json.JSONArray("""[{"id":1,"texto":"antes","foto":"f"},{"id":2,"texto":"otro","responde":{"id":1,"texto":"antes"}}]""")
        val editado = org.json.JSONObject("""{"id":1,"editado":5,"texto":"nuevo"}""")
        assertTrue(CacheMensajes.aplicar(lista, 1, editado))
        assertEquals("nuevo", lista.getJSONObject(1).getJSONObject("responde").getString("texto"))
        assertTrue(CacheMensajes.aplicar(lista, 1, null))
        assertFalse(CacheMensajes.aplicar(lista, 1, editado))
        assertTrue(lista.getJSONObject(0).getBoolean("borrado"))
        assertEquals("otro", lista.getJSONObject(1).getString("texto"))
        assertEquals("🚫 Mensaje eliminado", lista.getJSONObject(1).getJSONObject("responde").getString("texto"))
    }
    @Test fun nombresReservados() {
        assertTrue(Menciones.reservado("todos"))
        assertTrue(Menciones.reservado("123456789"))
        assertFalse(Menciones.reservado("ana.2"))
    }
}
