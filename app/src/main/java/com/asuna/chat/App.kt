package com.asuna.chat

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets

/**
 * 📱 Arranque de la app.
 * Desde Android 15 (API 35) las pantallas se dibujan detrás de la barra de arriba y la de abajo (edge-to-edge).
 * Aquí se le pone a cada pantalla el espacio justo para que nada quede tapado, y que el teclado no tape lo que escribes.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT < 35) return   // en Android 14 o menos el sistema ya lo hace solo
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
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
