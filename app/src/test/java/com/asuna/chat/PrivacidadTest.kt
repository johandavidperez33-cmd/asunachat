package com.asuna.chat

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.widget.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivacidadTest {
    private val app
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun preparar() {
        app.getSharedPreferences("acceso", 0).edit().clear().commit()
        Api.servidor = "local"
        Api.yo = JSONObject().put("id", 123)
        Api.token = "local"
        Acceso.cerrar()
    }

    @Test
    fun bloqueoAlVolverDelFondo() {
        Acceso.guardar(0, "pin:" + Verificador.crear("140789"))
        val c = Robolectric.buildActivity(Activity::class.java).setup()
        assertFalse(Acceso.bloqueada(c.get()))
        c.pause().stop().restart().start().resume()
        assertTrue(Acceso.bloqueada(c.get()))
        assertEquals(
            AccesoActivity::class.java.name,
            Shadows.shadowOf(c.get()).nextStartedActivity.component?.className,
        )
        c.pause().stop().destroy()
    }

    @Test
    fun bloquearChatSinLeerNiMostrarMensajes() {
        Acceso.guardar(9, "patron:" + Verificador.crear("1234"))
        Acceso.cerrar()
        val c =
            Robolectric.buildActivity(
                    ChatActivity::class.java,
                    Intent(app, ChatActivity::class.java).putExtra("chat", 9),
                )
                .setup()
        assertTrue(Acceso.bloqueada(c.get()))
        assertNotEquals(9, Eventos.chatAbierto)
        assertFalse(Acceso.privado(8))
        Notificaciones.mensaje(
            app,
            JSONObject().put("chat", 9).put("texto", "Secreto"),
            JSONObject().put("nombre", "Remitente"),
        )
        val n =
            app.getSystemService(NotificationManager::class.java)
                .activeNotifications
                .single { it.id == 9 }
                .notification
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertEquals("Nueva actividad privada", n.extras.getString(Notification.EXTRA_TEXT))
        assertNull(n.actions)
        Api.yo = JSONObject().put("id", 124)
        assertFalse(Acceso.protegido(9))
        c.pause().stop().destroy()
    }

    @Test
    fun accesoYEditorArrancan() {
        Api.token = ""
        val a = Robolectric.buildActivity(EntrarActivity::class.java).setup()
        assertNotNull(a.get().window.decorView)
        val job = app.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(8201)
        assertTrue(job != null && job.isPeriodic && job.isPersisted)
        val e = Robolectric.buildActivity(NuevoEstadoActivity::class.java).setup()
        fun campo(v: android.view.View): EditText? {
            if (v is EditText) return v
            if (v is android.view.ViewGroup)
                for (i in 0 until v.childCount) campo(v.getChildAt(i))?.let {
                    return it
                }
            return null
        }
        val texto = campo(e.get().window.decorView)!!
        texto.setText("😀".repeat(301))
        assertEquals("😀".repeat(300), texto.text.toString())
        e.pause().stop().destroy()
        a.pause().stop().destroy()
    }

    private fun vistas(v: android.view.View): List<android.view.View> =
        listOf(v) +
            if (v is android.view.ViewGroup)
                (0 until v.childCount).flatMap { vistas(v.getChildAt(it)) }
            else emptyList()

    @Test
    fun barraNoCubreContenidoYAbreRed() {
        app.getSharedPreferences("musica-123", 0).edit().putString("audio:incompleto", "[").commit()
        val c = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = c.get()
        val raiz = a.findViewById<FrameLayout>(android.R.id.content).getChildAt(0) as FrameLayout
        fun exacto(n: Int) =
            android.view.View.MeasureSpec.makeMeasureSpec(n, android.view.View.MeasureSpec.EXACTLY)
        raiz.measure(exacto(1080), exacto(1920))
        raiz.layout(0, 0, 1080, 1920)
        val textos = vistas(raiz).filterIsInstance<TextView>()
        val dock = vistas(raiz).single { it.contentDescription == "Navegación principal" }
        assertEquals(7, (dock as LinearLayout).childCount)
        assertTrue(
            "dock=" + dock.top + " contenido=" + raiz.getChildAt(0).bottom,
            dock.top >= raiz.getChildAt(0).bottom,
        )
        for (tipo in listOf("Red", "Difusión")) {
            val boton = vistas(dock).single { it.contentDescription == tipo }
            assertTrue(boton.performClick())
            assertEquals(tipo, Shadows.shadowOf(a).nextStartedActivity.getStringExtra("tipo"))
        }
        val solicitudes =
            vistas(raiz).filterIsInstance<BotonRGB>().single {
                it.contentDescription == "Solicitudes"
            }
        val ia =
            vistas(raiz).filterIsInstance<BotonRGB>().single { it.contentDescription == "Asuna IA" }
        assertEquals(ia.top, solicitudes.top)
        assertEquals(ia.width, solicitudes.width)
        assertTrue(solicitudes.right <= raiz.width / 2 - Ui.dp(a, 31))
        assertTrue(ia.left >= raiz.width / 2 + Ui.dp(a, 31))
        assertTrue(solicitudes.bottom <= dock.top)
        assertTrue(textos.none { it.text == "Solicitudes recibidas" })
        c.destroy()
    }

    @Test
    fun paletaPersisteYSeRestaura() {
        val c = Robolectric.buildActivity(Activity::class.java).setup()
        val original = Ui.FONDO
        Paleta.editar(c.get())
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val controles = vistas(d.window!!.decorView)
        val barra = controles.filterIsInstance<SeekBar>().first()
        barra.onKeyDown(22, android.view.KeyEvent(0, 22))
        controles.filterIsInstance<TextView>().first { it.text == "Aplicar" }.performClick()
        assertNotEquals(original, Ui.FONDO)
        Paleta.editar(c.get())
        val d2 = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        vistas(d2.window!!.decorView)
            .filterIsInstance<TextView>()
            .first { it.text == "Restaurar diseño original" }
            .performClick()
        assertEquals(original, Ui.FONDO)
        c.pause().stop().destroy()
    }

    @Test
    fun servicioMusicalSinColaSeDetiene() {
        val c = Robolectric.buildService(ServicioMusica::class.java).create()
        c.get().onTaskRemoved(null)
        assertTrue(Shadows.shadowOf(c.get()).isStoppedBySelf)
        c.destroy()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test
    fun sesionActivaSobreviveRetirarTarea() {
        val c = Robolectric.buildService(ServicioMusica::class.java).create()
        val servicio = c.get()
        val player = servicio.sessions.single().player
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri("file:///audio.mp3"))
        player.playWhenReady = true
        servicio.onTaskRemoved(null)
        assertFalse(Shadows.shadowOf(servicio).isStoppedBySelf)
        assertTrue(player.playWhenReady)
        ServicioMusica.interrumpir()
        assertFalse(player.playWhenReady)
        c.destroy()
    }

    @Test
    fun avisosDeDifusionAbrenElCanal() {
        val evento =
            JSONObject()
                .put("id", 8)
                .put("post", 42)
                .put("nombre", "Noticias")
                .put("seccion", "Difusión")
        Notificaciones.publicacion(app, evento)
        val gestor = app.getSystemService(NotificationManager::class.java)
        val aviso = gestor.activeNotifications.single { it.tag == "espacio" }
        val i = Shadows.shadowOf(aviso.notification.contentIntent).savedIntent
        assertEquals(EspaciosActivity::class.java.name, i.component?.className)
        assertEquals(8, i.getIntExtra("id", 0))
        gestor.cancel("espacio", 8)
        Notificaciones.publicacion(app, evento)
        assertFalse(gestor.activeNotifications.any { it.tag == "espacio" })
    }

    @Test
    fun cacheUsaArchivoLocalYDescartaCaducados() {
        val carpeta = java.io.File(app.cacheDir, "estados").apply { mkdirs() }
        val archivo = java.io.File(carpeta, "prueba.mp4").apply { writeText("contenido") }
        assertEquals(archivo, CacheEstados.obtener(app, "/archivos/prueba.mp4"))
        assertTrue(runCatching { CacheEstados.obtener(app, "/archivos/../privado") }.isFailure)
        archivo.setLastModified(1000)
        val reciente = java.io.File(carpeta, "foto.jpg").apply { writeText("reciente") }
        var total = -1L
        CacheEstados.gestionar(app, false) { total = it }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        for (i in 0..100) {
            if (total >= 0) break
            Thread.sleep(10)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        assertFalse(archivo.exists())
        assertEquals(reciente.length(), total)
    }

    @Test
    fun migrarPinAnteriorSinPermitirCrearOtro() {
        fun pantalla(editar: Boolean) =
            Robolectric.buildActivity(
                    AccesoActivity::class.java,
                    Intent(app, AccesoActivity::class.java)
                        .putExtra("editar", editar)
                        .putExtra("destino", 73),
                )
                .setup()
        fun pulsar(a: Activity, s: String) {
            vistas(a.window.decorView)
                .filterIsInstance<Button>()
                .first { it.text == s }
                .performClick()
        }
        fun escribir(a: Activity, pin: String) {
            vistas(a.window.decorView).filterIsInstance<EditText>().single().setText(pin)
            pulsar(a, "Continuar")
        }
        fun esperar(listo: () -> Boolean) {
            for (i in 0..500) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                if (listo()) return
                Thread.sleep(10)
            }
            fail("La pantalla no terminó la verificación")
        }
        val configuracion = pantalla(true)
        val opciones =
            vistas(configuracion.get().window.decorView).filterIsInstance<Button>().map {
                it.text.toString()
            }
        assertEquals(listOf("Activar bloqueo biométrico"), opciones)
        assertFalse(Acceso.protegido(73))
        Acceso.guardar(73, "pin:" + Verificador.crear("424291"))
        configuracion.pause().stop().destroy()
        Acceso.cerrar()
        val acceso = pantalla(false)
        escribir(acceso.get(), "424290")
        esperar { app.getSharedPreferences("intentos", 0).getInt(Acceso.clave(73), 0) == 1 }
        assertFalse(acceso.get().isFinishing)
        escribir(acceso.get(), "424291")
        esperar {
            vistas(acceso.get().window.decorView).any {
                it is Button && it.text == "Activar bloqueo biométrico"
            }
        }
        assertTrue(Acceso.metodo(73).startsWith("pin:"))
        assertFalse(acceso.get().isFinishing)
        acceso.pause().stop().destroy()
    }
}
