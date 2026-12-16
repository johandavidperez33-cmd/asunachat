package com.asuna.chat

import org.junit.Assert.*
import org.junit.Test

class VerificadorTest {
    @Test
    fun pinConSalIndependiente() {
        val dato = Verificador.crear("201015")
        assertNotEquals(dato, Verificador.crear("201015"))
        assertTrue(Verificador.valido("201015", dato))
        assertFalse(Verificador.valido("201016", dato))
    }

    @Test
    fun patronRespetaOrdenYRechazaDatosIncompletos() {
        val dato = Verificador.crear("01378")
        assertTrue(Verificador.valido("01378", dato))
        assertFalse(Verificador.valido("87310", dato))
        assertFalse(Verificador.valido("01378", dato.drop(6)))
        assertFalse(Verificador.valido("01378", "!"))
    }
}
