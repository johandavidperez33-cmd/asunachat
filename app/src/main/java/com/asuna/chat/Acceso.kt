package com.asuna.chat

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import java.util.concurrent.Executors

class AsunaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        App.iniciar(this)
        Api.iniciar(this)
        CacheEstados.programar(this)
        Acceso.iniciar()
        registerActivityLifecycleCallbacks(Acceso)
    }
    override fun onTrimMemory(nivel: Int) { super.onTrimMemory(nivel); App.memoria(nivel) }
    override fun onLowMemory() { super.onLowMemory(); Imagenes.liberar(true) }
}

object Acceso : Application.ActivityLifecycleCallbacks {
    private val visibles = mutableSetOf<Activity>()
    private val cubiertas = mutableSetOf<Activity>()
    private var autorizada = ""
    private var permisoChat = ""
    private val prefs
        get() = Api.contextoApp!!.getSharedPreferences("acceso", 0)

    fun clave(chat: Int) = "${Api.servidor}:${Api.miId}:$chat"

    fun metodo(chat: Int) = prefs.getString(clave(chat), "").orEmpty()

    fun protegido(chat: Int) = metodo(chat).isNotEmpty()

    fun privado(chat: Int) =
        protegido(0) ||
            (chat > 0 &&
                (protegido(chat) ||
                    chat.toString() in
                        Api.prefs.getStringSet("boveda:" + Api.miId, emptySet()).orEmpty()))

    fun configurar(a: Activity, chat: Int) {
        a.startActivity(
            Intent(a, AccesoActivity::class.java).putExtra("destino", chat).putExtra("editar", true)
        )
    }

    fun guardar(chat: Int, dato: String) {
        prefs.edit().putString(clave(chat), dato).apply()
        Notificaciones.ocultar(Api.contextoApp!!, chat)
        conceder(chat)
    }

    fun conceder(chat: Int) {
        if (chat == 0) autorizada = clave(0) else permisoChat = clave(chat)
    }

    fun iniciar() {
        visibles.clear()
        cubiertas.clear()
        cerrar()
    }

    fun cerrar() {
        autorizada = ""
        permisoChat = ""
    }

    private fun chat(a: Activity) =
        if (a is ChatActivity || a is InfoChatActivity || a is GrupoLlamadaActivity)
            a.intent.getIntExtra("chat", 0)
        else 0

    private fun pendiente(a: Activity): Int? {
        if (a is AccesoActivity || !Api.hayCuenta()) return null
        if (protegido(0) && autorizada != clave(0)) return 0
        val c = chat(a)
        if (c > 0 && protegido(c) && permisoChat != clave(c)) return c
        return null
    }

    override fun onActivityCreated(a: Activity, b: Bundle?) {
        if (Api.prefs.contains("color.FONDO") && a !is AccesoActivity) {
            a.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.FONDO))
            a.window.statusBarColor = Ui.FONDO
            a.window.navigationBarColor = Ui.FONDO
        }
    }

    override fun onActivityStarted(a: Activity) {
        visibles.add(a)
        if (pendiente(a) != null) cubrir(a)
    }

    fun bloqueada(a: Activity) = a in cubiertas

    private fun cubrir(a: Activity) {
        a.window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        a.window.decorView.importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        a.window.decorView.alpha = 0f
        cubiertas.add(a)
    }

    override fun onActivityResumed(a: Activity) {
        if (a is AccesoActivity || a.isFinishing) return
        val destino = pendiente(a)
        if (destino != null) {
            cubrir(a)
            a.startActivity(Intent(a, AccesoActivity::class.java).putExtra("destino", destino))
        } else {
            if (cubiertas.remove(a)) {
                a.window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                a.window.decorView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                a.window.decorView.alpha = 1f
            }
            if (chat(a) > 0) permisoChat = ""
        }
    }

    override fun onActivityPaused(a: Activity) {
        if (a !is AccesoActivity && privado(chat(a))) cubrir(a)
    }

    override fun onActivityStopped(a: Activity) {
        visibles.remove(a)
        if (visibles.isEmpty() && !a.isChangingConfigurations) cerrar()
    }

    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}

    override fun onActivityDestroyed(a: Activity) {
        cubiertas.remove(a)
        visibles.remove(a)
    }
}

class AccesoActivity : FragmentActivity() {
    private val chat by lazy { intent.getIntExtra("destino", 0) }
    private val editar by lazy { intent.getBooleanExtra("editar", false) }
    private val col by lazy { Ui.columna(this, 26).apply { gravity = Gravity.CENTER } }
    private val cola = Executors.newSingleThreadExecutor()
    private val intentos by lazy { getSharedPreferences("intentos", 0) }
    private val llave by lazy { Acceso.clave(chat) }
    private var ocupado = false
    private var ciclo = 0

    private val panel by lazy { PanelAcceso(this, llave, chat == 0) }
    private val fondo by lazy {
        ScrollView(this).apply {
            isFillViewport = true
            addView(col)
        }
    }
    private var solicitud: Uso? = null

    private enum class Uso {
        ABRIR,
        EDITAR,
        ACTIVAR,
    }

    private lateinit var lector: BiometricPrompt
    private var antiguoVerificado = false
    private var pendienteInicio = false
    private var mensaje: TextView? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(fondo)
        lector =
            BiometricPrompt(
                this,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult
                    ) {
                        val uso = solicitud ?: return
                        solicitud = null
                        if (!vigente()) return
                        when (uso) {
                            Uso.ACTIVAR -> {
                                panel.guardar()
                                Acceso.guardar(chat, "bio")
                                finish()
                            }
                            Uso.EDITAR -> ajustes()
                            Uso.ABRIR -> {
                                Acceso.conceder(chat)
                                finish()
                            }
                        }
                    }

                    override fun onAuthenticationError(c: Int, s: CharSequence) {
                        val uso = solicitud ?: return
                        solicitud = null
                        if (!vigente()) return
                        if (uso == Uso.ACTIVAR) {
                            ajustes()
                            Ui.aviso(this@AccesoActivity, s.toString())
                        } else {
                            mensaje?.text = "$s\nToca el panel para reintentar"
                        }
                    }

                    override fun onAuthenticationFailed() {
                        mensaje?.text = "No se reconoció la biometría. Inténtalo de nuevo."
                    }
                },
            )
        // El fragmento de AndroidX conserva el lector durante una rotación. No duplicar el diálogo.
        // Tras una muerte de proceso no hay un lector activo y hay que solicitarlo de nuevo.
        val estado =
            b?.takeIf { lastNonConfigurationInstance != null && it.getString("cuenta") == llave }
        val anterior = estado?.getString("solicitud")?.let { Uso.valueOf(it) }
        estado?.getBundle("panel")?.let { panel.restaurar(it) }
        val metodo = Acceso.metodo(chat)
        when {
            anterior != null -> {
                if (anterior == Uso.ACTIVAR && metodo.isNotEmpty()) {
                    lector.cancelAuthentication()
                    credencialAnterior(metodo.substringBefore(':'))
                } else {
                    solicitud = anterior
                    if (anterior == Uso.ACTIVAR) ajustes() else mostrarBloqueo()
                }
            }
            metodo.isEmpty() -> if (editar) ajustes() else finish()
            metodo == "bio" -> {
                mostrarBloqueo()
                pendienteInicio = true
            }
            else -> credencialAnterior(metodo.substringBefore(':'))
        }
    }

    private fun vigente() =
        !isFinishing && !isDestroyed && llave == Acceso.clave(chat) && Api.hayCuenta()

    override fun onPostResume() {
        super.onPostResume()
        if (pendienteInicio) {
            pendienteInicio = false
            verificar(if (editar) Uso.EDITAR else Uso.ABRIR)
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("cuenta", llave)
        if (editar || antiguoVerificado) out.putBundle("panel", panel.borrador())
        out.putString("solicitud", solicitud?.name)
        super.onSaveInstanceState(out)
    }

    private fun mostrarBloqueo() {
        col.removeAllViews()
        fondo.background = panel.fondo()
        mensaje = panel.vista(col)
        col.setOnClickListener { verificar(if (editar) Uso.EDITAR else Uso.ABRIR) }
    }

    private fun verificar(uso: Uso) {
        if (!vigente() || solicitud != null || supportFragmentManager.isStateSaved) return
        if (uso == Uso.ACTIVAR && Acceso.protegido(chat) && !antiguoVerificado) return
        val fuerte = BiometricManager.Authenticators.BIOMETRIC_WEAK
        val estado = BiometricManager.from(this).canAuthenticate(fuerte)
        if (
            estado != BiometricManager.BIOMETRIC_SUCCESS &&
                estado != BiometricManager.BIOMETRIC_STATUS_UNKNOWN
        ) {
            val motivo =
                when (estado) {
                    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                        "Registra tu huella o rostro compatible en los ajustes de Android."
                    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                        "Este dispositivo no ofrece biometría compatible con Android."
                    else -> "Biometría no disponible. Revisa los ajustes de Android."
                }
            if (uso == Uso.ACTIVAR) Ui.aviso(this, motivo)
            else mensaje?.text = "$motivo\nToca el panel para reintentar"
            return
        }
        solicitud = uso
        lector.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(if (chat == 0) "Asuna" else "Chat privado")
                .setSubtitle(
                    if (uso == Uso.ACTIVAR) "Confirma el bloqueo biométrico"
                    else "Huella o reconocimiento facial"
                )
                .setAllowedAuthenticators(fuerte)
                .setNegativeButtonText("Cancelar")
                .build()
        )
    }

    private fun ajustes() {
        col.removeAllViews()
        fondo.background = panel.fondo()
        col.setOnClickListener(null)
        panel.editor(col, fondo)
        if (Acceso.metodo(chat) == "bio")
            boton("Guardar diseño") {
                if (vigente()) {
                    panel.guardar()
                    Acceso.conceder(chat)
                    finish()
                }
            }
        else boton("Activar bloqueo biométrico") { verificar(Uso.ACTIVAR) }
        if (Acceso.protegido(chat))
            boton("Quitar bloqueo") {
                if (vigente() && solicitud == null)
                    Ui.confirmar(
                        this,
                        "Quitar bloqueo",
                        "El contenido se abrirá sin esta verificación.",
                        "Quitar",
                    ) {
                        if (vigente()) {
                            Acceso.guardar(chat, "")
                            finish()
                        }
                    }
            }
    }

    private fun boton(t: String, accion: () -> Unit) {
        col.addView(
            Button(this).apply {
                text = t
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = Ui.fondo(0xff383854.toInt(), Ui.dp(context, 22f))
                setOnClickListener { accion() }
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@AccesoActivity, 10) },
        )
    }

    // Solo se comprueba la clave anterior para autorizar su sustitución o retirada.
    private fun credencialAnterior(tipo: String) {
        col.removeAllViews()
        fondo.background = panel.fondo()
        val nombre = if (tipo == "pin") "PIN" else "patrón"
        col.addView(Ui.texto(this, "Actualizar bloqueo", 24f, Color.WHITE, true))
        col.addView(
            Ui.texto(
                this,
                "Confirma tu $nombre anterior para cambiar a biometría o quitar el bloqueo.",
                16f,
                Color.LTGRAY,
            )
        )
        val pin =
            EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            }
        val patron = Patron(this)
        if (tipo == "pin") col.addView(pin)
        else col.addView(patron, LinearLayout.LayoutParams(-1, Ui.dp(this, 252)))
        boton("Continuar") {
            if (ocupado) return@boton
            val texto = if (tipo == "pin") pin.text.toString() else patron.valor()
            pin.text.clear()
            patron.limpiar()
            if (texto.length < (if (tipo == "pin") 6 else 4))
                return@boton Ui.aviso(this, "Entrada demasiado corta")
            if (intentos.getLong(llave + "hasta", 0) > System.currentTimeMillis())
                return@boton Ui.aviso(this, "Espera antes de reintentar")
            ocupado = true
            val turno = ciclo
            val guardado = Acceso.metodo(chat)
            cola.execute {
                val ok = Verificador.valido(texto, guardado.substringAfter(':'))
                runOnUiThread {
                    ocupado = false
                    if (turno != ciclo || !vigente() || guardado != Acceso.metodo(chat))
                        return@runOnUiThread
                    if (ok) {
                        intentos.edit().remove(llave).remove(llave + "hasta").apply()
                        antiguoVerificado = true
                        ajustes()
                    } else {
                        val n = intentos.getInt(llave, 0) + 1
                        val e = intentos.edit().putInt(llave, n)
                        if (n >= 5)
                            e.putLong(
                                llave + "hasta",
                                System.currentTimeMillis() + 30000L * minOf(n - 4, 20),
                            )
                        e.apply()
                        Ui.aviso(this, "No coincide")
                    }
                }
            }
        }
        if (tipo == "patron") boton("Borrar trazo") { patron.limpiar() }
    }

    override fun onStop() {
        ciclo++
        super.onStop()
        // No dejar abierta la pantalla de cambio de clave sin supervisión.
        if (!isChangingConfigurations && !isFinishing) {
            solicitud = null
            lector.cancelAuthentication()
            if (editar) finish()
            else if (antiguoVerificado) {
                antiguoVerificado = false
                credencialAnterior(Acceso.metodo(chat).substringBefore(':'))
            } else if (Acceso.metodo(chat) == "bio") pendienteInicio = true
        }
    }

    override fun onBackPressed() {
        if (editar) finish() else finishAffinity()
    }

    override fun onDestroy() {
        cola.shutdown()
        super.onDestroy()
    }
}

private class Patron(a: Activity) : View(a) {
    private val puntos = mutableListOf<Int>()
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 7f }

    fun valor() = puntos.joinToString("")

    fun limpiar() {
        puntos.clear()
        invalidate()
    }

    private fun x(i: Int) = width / 2f + (i % 3 - 1) * minOf(width, height) / 3f

    private fun y(i: Int) = height / 2f + (i / 3 - 1) * minOf(width, height) / 3f

    override fun onDraw(c: Canvas) {
        pincel.color = 0xffab96ff.toInt()
        puntos.zipWithNext { a, b -> c.drawLine(x(a), y(a), x(b), y(b), pincel) }
        for (i in 0..8) {
            pincel.color = if (i in puntos) 0xffab96ff.toInt() else Color.WHITE
            c.drawCircle(x(i), y(i), Ui.dp(context, 8f), pincel)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            limpiar()
            parent.requestDisallowInterceptTouchEvent(true)
        }
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
            limpiar()
            return true
        }
        for (i in 0..8) if (
            i !in puntos && kotlin.math.hypot(e.x - x(i), e.y - y(i)) < minOf(width, height) / 7f
        ) {
            puntos.add(i)
            invalidate()
        }
        return true
    }
}
