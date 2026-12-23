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
        limpiarCache(a)
        // 🎧 Barrita del audio que sigue sonando (en todas las pantallas)
        a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) { AudioGlobal.alMostrar(a); ServicioLlamada.alMostrar(a) }
            override fun onActivityPaused(a: Activity) { AudioGlobal.alOcultar(a); ServicioLlamada.alOcultar(a) }
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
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

    /**
     * 🧹 Limpieza de la caché (una vez al día, en segundo plano): fotos, adjuntos y audios temporales
     * crecían sin límite y con los días la app se ponía lenta. Se borra lo de más de 7 días y,
     * si aún pasa de 400 MB, lo más viejo primero. Los stickers, la música guardada y los chats NO se tocan.
     */
    private fun limpiarCache(c: Application) {
        val prefs = c.getSharedPreferences("asunachat", android.content.Context.MODE_PRIVATE)
        val ahora = System.currentTimeMillis()
        if (ahora - prefs.getLong("ultimaLimpieza", 0) < 24 * 3600_000L) return
        prefs.edit().putLong("ultimaLimpieza", ahora).apply()
        Thread {
            try {
                val limite = ahora - 7 * 24 * 3600_000L
                val archivos = c.cacheDir.walkTopDown().filter { it.isFile }.toMutableList()
                archivos.filter { it.lastModified() < limite }.forEach { it.delete() }
                val quedan = archivos.filter { it.exists() }.sortedBy { it.lastModified() }
                var total = quedan.sumOf { it.length() }
                for (f in quedan) { if (total <= 400L * 1024 * 1024) break; total -= f.length(); f.delete() }
            } catch (_: Exception) { }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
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

    /** Pantallas negras de pantalla completa (llamada, estados, cámara, fotos, video). */
    fun completa(a: Activity) = a is LlamadaActivity || a is EstadoActivity || a is CamaraActivity || a is FotoActivity || a is VideoActivity

    private fun margenes(a: Activity) {
        val contenido = a.findViewById<View>(android.R.id.content) ?: return
        // Las pantallas negras de pantalla completa (llamada, estados, cámara, fotos, video) usan toda la pantalla
        val completa = completa(a)
        contenido.setOnApplyWindowInsetsListener { v, ins ->
            val barras = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val teclado = ins.getInsets(WindowInsets.Type.ime())
            if (completa) v.setPadding(0, 0, 0, teclado.bottom)
            else v.setPadding(barras.left, barras.top + AudioGlobal.extra(a) + ServicioLlamada.extra(a), barras.right, maxOf(barras.bottom, teclado.bottom))   // + la barrita del audio y la de la llamada
            ins
        }
        contenido.requestApplyInsets()
    }
}
