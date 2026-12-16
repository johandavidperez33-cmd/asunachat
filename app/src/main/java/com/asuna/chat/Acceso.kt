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
        Api.iniciar(this)
        Acceso.iniciar()
        registerActivityLifecycleCallbacks(Acceso)
    }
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
        if (privado(chat(a))) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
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

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(
            ScrollView(this).apply {
                isFillViewport = true
                setBackgroundColor(0xff101117.toInt())
                addView(col)
            }
        )
        val metodo = Acceso.metodo(chat)
        if (metodo.isEmpty() && editar) elegir()
        else if (metodo.isEmpty()) finish() else solicitar(metodo.substringBefore(':'), false)
    }

    private fun encabezado(t: String) {
        col.removeAllViews()
        col.addView(
            Ui.texto(this, if (chat == 0) "AsunaChat" else "Chat privado", 26f, Color.WHITE, true)
        )
        col.addView(Ui.texto(this, t, 16f, Color.LTGRAY).apply { setPadding(0, 36, 0, 40) })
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
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18 },
        )
    }

    private fun elegir() {
        encabezado("Elige cómo desbloquear")
        boton("PIN propio") { solicitar("pin", true) }
        boton("Patrón") { solicitar("patron", true) }
        boton("Huella o biometría fuerte") { solicitar("bio", true) }
        if (Acceso.protegido(chat))
            boton("Quitar bloqueo") {
                Acceso.guardar(chat, "")
                finish()
            }
    }

    private fun exito(nuevo: Boolean, dato: String) {
        if (isDestroyed || isFinishing || llave != Acceso.clave(chat)) return
        intentos.edit().remove(llave).remove(llave + "hasta").apply()
        if (nuevo) {
            Acceso.guardar(chat, dato)
            finish()
        } else if (editar) {
            elegir()
        } else {
            Acceso.conceder(chat)
            finish()
        }
    }

    private fun solicitar(tipo: String, nuevo: Boolean, primero: String? = null) {
        encabezado(
            (if (!nuevo) "Desbloquear" else if (primero == null) "Configurar" else "Confirmar") +
                when (tipo) {
                    "pin" -> " · PIN de 6 a 12 cifras"
                    "patron" -> " · Une al menos 4 puntos"
                    else -> " · Biometría"
                }
        )
        if (tipo == "bio") {
            val fuerte = BiometricManager.Authenticators.BIOMETRIC_STRONG
            val prompt =
                BiometricPrompt(
                    this,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(
                            r: BiometricPrompt.AuthenticationResult
                        ) {
                            exito(nuevo, "bio")
                        }

                        override fun onAuthenticationError(c: Int, s: CharSequence) {
                            Ui.aviso(this@AccesoActivity, s.toString())
                        }
                    },
                )
            boton("Verificar identidad") {
                if (
                    BiometricManager.from(this).canAuthenticate(fuerte) !=
                        BiometricManager.BIOMETRIC_SUCCESS
                )
                    Ui.aviso(this, "Configura una huella compatible en Android")
                else
                    prompt.authenticate(
                        BiometricPrompt.PromptInfo.Builder()
                            .setTitle("AsunaChat")
                            .setAllowedAuthenticators(fuerte)
                            .setNegativeButtonText("Cancelar")
                            .build()
                    )
            }
            return
        }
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
            if (nuevo && primero == null) return@boton solicitar(tipo, true, texto)
            if (nuevo && texto != primero) {
                Ui.aviso(this, "No coincide")
                return@boton solicitar(tipo, true)
            }
            if (intentos.getLong(llave + "hasta", 0) > System.currentTimeMillis())
                return@boton Ui.aviso(this, "Espera antes de reintentar")
            ocupado = true
            val guardado = Acceso.metodo(chat)
            cola.execute {
                val dato = if (nuevo) tipo + ":" + Verificador.crear(texto) else guardado
                val ok = nuevo || Verificador.valido(texto, dato.substringAfter(':'))
                runOnUiThread {
                    ocupado = false
                    if (ok) exito(nuevo, dato)
                    else {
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
        super.onStop()
        // No dejar abierta la pantalla de cambio de clave sin supervisión.
        if (editar && !isChangingConfigurations && !isFinishing) finish()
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
