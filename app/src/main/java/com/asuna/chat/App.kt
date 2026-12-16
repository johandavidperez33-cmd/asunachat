package com.asuna.chat

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets

/**
 * 📱 Ayudas de arranque (las llama AsunaApp):
 * - Desde Android 15 (API 35) las pantallas se dibujan detrás de la barra de arriba y la de abajo (edge-to-edge).
 *   Aquí se le pone a cada pantalla el espacio justo para que nada quede tapado, y que el teclado no tape lo que escribes.
 * - Guarda los cierres de golpe para mandárselos al owner.
 * - Suelta memoria cuando Android la pide.
 */
object App {
    private lateinit var app: Application

    fun iniciar(a: Application) {
        app = a
        guardarFallos()
        if (Build.VERSION.SDK_INT < 35) return   // en Android 14 o menos el sistema ya lo hace solo
        a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPostCreated(a: Activity, b: Bundle?) { margenes(a) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    // 🧠 Cuando Android pide memoria (o la app se va al fondo) se sueltan las fotos guardadas en RAM
    @Suppress("DEPRECATION")
    fun memoria(nivel: Int) {
        when {
            nivel >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || nivel == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> Imagenes.liberar(true)
            nivel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || nivel == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> Imagenes.liberar(false)
        }
    }

    /** 🐞 Si la app se cierra de golpe, se guarda qué pasó; al abrirla otra vez se le manda al owner (panel 👑). */
    private fun guardarFallos() {
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { hilo, e ->
            try {
                val pila = android.util.Log.getStackTraceString(e).take(6000)
                java.io.File(app.filesDir, "ultimo_fallo.txt").writeText(
                    "v${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} · hilo ${hilo.name}\n$pila")
            } catch (_: Throwable) { }
            anterior?.uncaughtException(hilo, e)
        }
    }

    /** Manda el último fallo guardado (si hay) y lo borra. Se llama al abrir la pantalla principal. */
    fun enviarFallo(c: android.content.Context) {
        val f = java.io.File(c.filesDir, "ultimo_fallo.txt")
        if (!f.exists() || Api.esLocal) return
        Thread { try { Api.post("/api/fallos", "texto" to f.readText()); f.delete() } catch (_: Exception) { } }.start()
    }

    private fun margenes(a: Activity) {
        val contenido = a.findViewById<View>(android.R.id.content) ?: return
        // Las pantallas negras de pantalla completa (llamada, estados, cámara, fotos, video) usan toda la pantalla
        val completa = a is LlamadaActivity || a is EstadoActivity || a is CamaraActivity || a is FotoActivity || a is VideoActivity
        contenido.setOnApplyWindowInsetsListener { v, ins ->
            val barras = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val teclado = ins.getInsets(WindowInsets.Type.ime())
            if (completa) v.setPadding(0, 0, 0, teclado.bottom)
            else v.setPadding(barras.left, barras.top, barras.right, maxOf(barras.bottom, teclado.bottom))
            ins
        }
        contenido.requestApplyInsets()
    }
}
