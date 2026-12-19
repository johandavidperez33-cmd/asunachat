package com.asuna.chat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FiltrosTest {
    private val s = DoubleArray(2)

    @Test fun centroNoSeMueve() {
        for (t in listOf(Filtros.ESPIRAL, Filtros.OJO_PEZ)) {
            Filtros.origen(t, 50.0, 50.0, 100, 100, s)
            assertEquals(50.0, s[0], 0.01); assertEquals(50.0, s[1], 0.01)
        }
    }

    @Test fun espiralGiraDentroYNoFuera() {
        Filtros.origen(Filtros.ESPIRAL, 60.0, 50.0, 100, 100, s)
        assertTrue(Math.abs(s[1] - 50.0) > 0.5)                       // dentro: gira
        assertEquals(10.0, Math.hypot(s[0] - 50, s[1] - 50), 0.001)   // pero conserva la distancia
        Filtros.origen(Filtros.ESPIRAL, 0.0, 0.0, 100, 100, s)
        assertEquals(0.0, s[0], 0.001); assertEquals(0.0, s[1], 0.001) // esquina: fuera del radio
    }

    @Test fun ojoDePezAgrandaElCentro() {
        Filtros.origen(Filtros.OJO_PEZ, 70.0, 50.0, 100, 100, s)
        assertTrue(s[0] < 70.0 && s[0] > 50.0)
    }

    @Test fun desplazamientoEsPequeno() {
        Filtros.origen(Filtros.DESPLAZAMIENTO, 30.0, 40.0, 100, 200, s)
        assertTrue(Math.abs(s[0] - 30.0) <= 2.3 && Math.abs(s[1] - 40.0) <= 2.3)
    }

    @Test fun vintageOscureceBordes() {
        val centro = Filtros.vintage(200, 200, 200, 50, 50, 100, 100, 0)
        val borde = Filtros.vintage(200, 200, 200, 0, 0, 100, 100, 0)
        assertTrue((borde shr 16 and 255) < (centro shr 16 and 255))
    }

    @Test fun shaderPorFiltro() {
        for (t in 0..4) assertTrue(Filtros.fragmento(t).contains("gl_FragColor"))
        assertTrue(Filtros.fragmento(Filtros.DESPLAZAMIENTO).contains("uTiempo"))
        assertFalse(Filtros.fragmento(Filtros.ESPIRAL).contains("uTiempo"))
    }

    @Test fun vistosLocalesPasanAVistos() {
        val g = JSONArray().put(JSONObject().put("estados", JSONArray().put(JSONObject().put("id", 901).put("visto", false))))
        EstadoActivity.vistosLocales.add(901)
        EstadoActivity.aplicarVistos(g)
        assertTrue(g.getJSONObject(0).getJSONArray("estados").getJSONObject(0).getBoolean("visto"))
        EstadoActivity.vistosLocales.remove(901)
    }
}
