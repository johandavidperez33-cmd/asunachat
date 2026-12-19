package com.asuna.chat

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * 🌡️ Si el celular se pone muy caliente en una videollamada, avisa una vez para bajar la calidad
 * (Android 10+). Devuelve con qué dejar de vigilar.
 */
object Calor {
    fun vigilar(c: Context, alCalentar: () -> Unit): () -> Unit {
        if (Build.VERSION.SDK_INT < 29) return {}
        val pm = c.getSystemService(PowerManager::class.java) ?: return {}
        var avisado = false
        val oyente = PowerManager.OnThermalStatusChangedListener { s ->
            if (!avisado && s >= PowerManager.THERMAL_STATUS_SEVERE) { avisado = true; alCalentar() }
        }
        return try {
            pm.addThermalStatusListener(c.mainExecutor, oyente)
            if (pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) { avisado = true; alCalentar() }
            ({ try { pm.removeThermalStatusListener(oyente) } catch (_: Exception) { } })
        } catch (_: Exception) { {} }
    }
}
