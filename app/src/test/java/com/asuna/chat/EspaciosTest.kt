package com.asuna.chat

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EspaciosTest {
    private fun vistas(v: View): List<View> =
        listOf(v) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { vistas(v.getChildAt(it)) }
            else emptyList()

    private fun esperar(a: EspaciosActivity, t: String): TextView {
        repeat(300) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vistas(a.window.decorView)
                .filterIsInstance<TextView>()
                .find { it.text.toString().startsWith(t) }
                ?.let {
                    return it
                }
            Thread.sleep(10)
        }
        error(
            "Falta " +
                t +
                " en " +
                vistas(a.window.decorView).filterIsInstance<TextView>().map { it.text }
        )
    }

    @Test fun crearAbrirPublicarYSeguir() = recorrido("local")

    @Test
    fun recorridoConServidorNode() {
        val datos = java.nio.file.Files.createTempDirectory("espacios-").toFile()
        val directorio = java.io.File("../servidor").canonicalFile
        val script =
            "require('./servidor').servidor.listen(0,'127.0.0.1',function(){console.log(this.address().port)})"
        val proceso =
            ProcessBuilder("node", "-e", script)
                .directory(directorio)
                .apply {
                    environment()["DATOS"] = datos.absolutePath
                    redirectError(ProcessBuilder.Redirect.INHERIT)
                }
                .start()
        try {
            val puerto = proceso.inputStream.bufferedReader().readLine().toInt()
            val cm =
                RuntimeEnvironment.getApplication()
                    .getSystemService(android.net.ConnectivityManager::class.java)
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(caps)
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
            recorrido("http://127.0.0.1:" + puerto)
        } finally {
            proceso.destroy()
            proceso.waitFor()
            datos.deleteRecursively()
        }
    }

    private fun recorrido(servidor: String) {
        val app = RuntimeEnvironment.getApplication()
        Api.servidor = servidor
        Api.token = ""
        fun cuenta(nombre: String): JSONObject =
            Api.post(
                "/api/registro",
                "usuario" to nombre,
                "nombre" to nombre,
                "telefono" to (if (nombre == "ana10") "573005555555" else "573005555556"),
                "clave" to "local123",
            )
        fun activar(u: JSONObject) {
            Api.yo = u.getJSONObject("yo")
            Api.token = u.getString("token")
        }
        val ana = cuenta("ana10")
        val beto = cuenta("beto10")
        for (tipo in listOf("Red", "Difusión")) {
            activar(ana)
            val c =
                Robolectric.buildActivity(
                        EspaciosActivity::class.java,
                        Intent(app, EspaciosActivity::class.java).putExtra("tipo", tipo),
                    )
                    .setup()
            esperar(c.get(), if (tipo == "Red") "+ Crear comunidad" else "+ Crear canal")
                .performClick()
            val dialogo = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val controles = vistas(dialogo.window!!.decorView)
            controles.filterIsInstance<EditText>().single().setText("Prueba " + tipo)
            controles.filterIsInstance<TextView>().first { it.text == "Guardar" }.performClick()
            val shadow = Shadows.shadowOf(c.get())
            for (i in 0..300) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (shadow.peekNextStartedActivity() != null) break
                Thread.sleep(10)
            }
            val destino = shadow.nextStartedActivity
            val id = destino.getIntExtra("id", 0)
            assertTrue(id > 0)
            c.pause().stop().destroy()
            val d = Robolectric.buildActivity(EspaciosActivity::class.java, destino).setup()
            val boton = esperar(d.get(), "Publicar")
            vistas(d.get().window.decorView)
                .filterIsInstance<EditText>()
                .single()
                .setText("Aviso " + tipo)
            boton.performClick()
            esperar(d.get(), "Aviso " + tipo)
            if (tipo == "Red") {
                val chat =
                    Api.post("/api/grupos", "nombre" to "Grupo vinculado")
                        .getJSONObject("chat")
                        .getInt("id")
                Api.post("/api/espacios", "op" to "vincular", "id" to id, "chat" to chat)
                d.pause().resume()
                esperar(d.get(), "Grupo vinculado")
            }
            d.pause().stop().destroy()
            activar(beto)
            fun accion(op: String) = Api.post("/api/espacios", "op" to op, "id" to id)
            assertTrue(accion("seguir").getBoolean("ok"))
            assertEquals(
                "Aviso " + tipo,
                accion("ver").getJSONArray("posts").getJSONObject(0).getString("texto"),
            )
            assertEquals(
                403,
                (runCatching { accion("publicar") }.exceptionOrNull() as Api.Error).codigo,
            )
        }
    }
}
