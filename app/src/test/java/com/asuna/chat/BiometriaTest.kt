package com.asuna.chat

import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.util.concurrent.Executor
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadow.api.Shadow

// Capturar únicamente la llamada al sistema. La aplicación y AndroidX ejecutan su flujo real.
@Implements(BiometricPrompt::class)
class SensorPrueba {
    @RealObject lateinit var lector: BiometricPrompt

    companion object {
        var llamadas = 0
        var metodos = 0
        lateinit var callback: BiometricPrompt.AuthenticationCallback
    }

    @Implementation
    fun authenticate(
        signal: CancellationSignal,
        executor: Executor,
        resultado: BiometricPrompt.AuthenticationCallback,
    ) {
        llamadas++
        metodos = lector.allowedAuthenticators
        callback = resultado
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [SensorPrueba::class])
class BiometriaTest {
    private val app
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun preparar() {
        Api.servidor = "local"
        Api.yo = JSONObject().put("id", 91)
        Api.token = "sesion"
        Acceso.iniciar()
        app.getSharedPreferences("acceso", 0).edit().clear().commit()
        app.getSharedPreferences("panelAcceso", 0).edit().clear().commit()
        val servicio =
            Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(
                app.getSystemService(BiometricManager::class.java)
            )
        servicio.setCanAuthenticate(true)
        servicio.setAuthenticatorType(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        SensorPrueba.llamadas = 0
    }

    private fun procesar() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    private fun abrir(id: Int, editar: Boolean = false) =
        Robolectric.buildActivity(
                AccesoActivity::class.java,
                Intent(app, AccesoActivity::class.java)
                    .putExtra("destino", id)
                    .putExtra("editar", editar),
            )
            .setup()
            .also { procesar() }

    private fun vistas(v: View): List<View> =
        listOf(v) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { vistas(v.getChildAt(it)) }
            else emptyList()

    private fun textos(a: AccesoActivity) = vistas(a.window.decorView).filterIsInstance<TextView>()

    private fun aceptar() {
        SensorPrueba.callback.onAuthenticationSucceeded(
            Shadow.newInstanceOf(BiometricPrompt.AuthenticationResult::class.java)
        )
        procesar()
    }

    @Test
    fun automaticoSinPinNiBotonYCancelacionSegura() {
        Acceso.guardar(0, "bio")
        Acceso.cerrar()
        val c = abrir(0)
        assertEquals(1, SensorPrueba.llamadas)
        assertEquals(BiometricManager.Authenticators.BIOMETRIC_STRONG, SensorPrueba.metodos)
        assertTrue(textos(c.get()).none { it is Button || it is EditText })
        SensorPrueba.callback.onAuthenticationError(
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
            "Cancelado",
        )
        procesar()
        assertFalse(c.get().isFinishing)
        val aviso = textos(c.get()).first { it.text.contains("reintentar") }
        (aviso.parent as View).performClick()
        procesar()
        assertEquals(2, SensorPrueba.llamadas)
        aceptar()
        assertTrue(c.get().isFinishing)
        c.pause().stop().destroy()
    }

    @Test
    fun configuracionVerificadaYPrivadaPorChat() {
        val c = abrir(47, true)
        val campos = textos(c.get()).filterIsInstance<EditText>()
        campos[0].setText("Mi espacio")
        campos[1].setText("Hola")
        textos(c.get()).single { it.contentDescription == "Océano" }.performClick()
        textos(c.get()).single { it.text == "🌙" }.performClick()
        textos(c.get()).single { it.text == "Activar bloqueo biométrico" }.performClick()
        procesar()
        assertFalse(Acceso.protegido(47))
        assertEquals(1, SensorPrueba.llamadas)
        aceptar()
        assertEquals("bio", Acceso.metodo(47))
        c.pause().stop().destroy()
        val bloqueo = abrir(47)
        val contenido = textos(bloqueo.get()).map { it.text.toString() }
        assertTrue(contenido.containsAll(listOf("Mi espacio", "Hola", "🌙")))
        assertFalse(Acceso.protegido(0))
        assertFalse(Acceso.protegido(46))
        bloqueo.pause().stop().destroy()
        val editar = abrir(47, true)
        assertTrue(textos(editar.get()).none { it is EditText })
        aceptar()
        textos(editar.get()).single { it.text == "Restaurar panel original" }.performClick()
        textos(editar.get()).single { it.text == "Guardar diseño" }.performClick()
        editar.pause().stop().destroy()
        val original = abrir(47)
        assertTrue(textos(original.get()).any { it.text == "Chat privado" })
        assertFalse(textos(original.get()).any { it.text == "Mi espacio" })
        original.pause().stop().destroy()
    }

    @Test
    fun noOfrecePinNiDesactivaSiFaltaSensor() {
        val sensor =
            Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(
                app.getSystemService(BiometricManager::class.java)
            )
        sensor.setCanAuthenticate(false)
        sensor.setAuthenticatorType(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
        Acceso.guardar(8, "bio")
        Acceso.cerrar()
        val bloqueo = abrir(8)
        assertTrue(Acceso.protegido(8))
        assertFalse(bloqueo.get().isFinishing)
        assertTrue(textos(bloqueo.get()).none { it is Button || it is EditText })
        assertTrue(textos(bloqueo.get()).any { it.text.contains("reintentar") })
        bloqueo.pause().stop().destroy()
    }
}
