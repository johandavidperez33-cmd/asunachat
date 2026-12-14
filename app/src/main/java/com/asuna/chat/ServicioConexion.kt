package com.asuna.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * ⚡ Mantiene la conexión con el servidor aunque la app esté cerrada o en segundo plano,
 * para que los mensajes y las llamadas lleguen al instante (deja una notificación fija y discreta).
 */
class ServicioConexion : Service() {
    companion object {
        fun iniciar(c: Context) {
            if (!Api.hayCuenta() || Api.esLocal) return
            try { c.startForegroundService(Intent(c, ServicioConexion::class.java)) } catch (_: Exception) { }
        }
        fun parar(c: Context) { c.stopService(Intent(c, ServicioConexion::class.java)) }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        // 🙈 Android obliga a tener esta notificación para seguir conectado; se deja escondida (sin icono arriba,
        // sin sonido, oculta en la pantalla de bloqueo y, en Android 13+, se puede quitar deslizándola)
        try { nm.deleteNotificationChannel("conexion") } catch (_: Exception) { }   // el canal viejo que se veía
        nm.createNotificationChannel(NotificationChannel("conexion_oculta", "Conexión en segundo plano", NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false); setSound(null, null); enableVibration(false); lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET })
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(this, "conexion_oculta").setSmallIcon(R.drawable.ic_app)
            .setContentTitle("AsunaChat").setContentIntent(abrir).setOngoing(false).setShowWhen(false)
            .setVisibility(android.app.Notification.VISIBILITY_SECRET).setCategory(android.app.Notification.CATEGORY_SERVICE)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(android.app.Notification.FOREGROUND_SERVICE_DEFERRED) }
            .build()
        try {
            // Android 14+: tipo "mensajería" (sin el límite de horas que Android 15 le pone a "sincronizar datos")
            if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING) else startForeground(7, n)
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        Api.iniciar(this)
        // 🔒 El celular no "duerme" la conexión: así los mensajes llegan aunque la pantalla esté apagada
        if (despierto == null) despierto = getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "AsunaChat:conexion").apply { setReferenceCounted(false); acquire() }
        Eventos.revisar(this)
        Vigilante.programar(this)
        return START_STICKY
    }

    /** Si cierran la app desde "recientes", la conexión vuelve a arrancar sola. */
    override fun onTaskRemoved(i: Intent?) { super.onTaskRemoved(i); Vigilante.programar(this, pronto = true) }
    /** Si Android para el servicio, el vigilante lo vuelve a prender. */
    private var despierto: android.os.PowerManager.WakeLock? = null
    override fun onDestroy() { super.onDestroy(); try { despierto?.release() } catch (_: Exception) { }; despierto = null; if (Api.hayCuenta()) Vigilante.programar(this, pronto = true) }

    override fun onBind(i: Intent?): IBinder? = null
}

/** Al prender el celular vuelve a conectarse solo. */
class AlEncender : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { Api.iniciar(c); ServicioConexion.iniciar(c) } }
}

/**
 * 🛡️ Vigilante: cada ~15 minutos (aunque el celular esté dormido) revisa que la conexión siga viva y, si no, la prende.
 * Así, con wifi o datos, los mensajes siempre llegan.
 */
class Vigilante : android.content.BroadcastReceiver() {
    companion object {
        fun programar(c: Context, pronto: Boolean = false) {
            if (!Api.hayCuenta() || Api.esLocal) return
            val am = c.getSystemService(android.app.AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(c, 77, Intent(c, Vigilante::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val cuando = System.currentTimeMillis() + if (pronto) 5_000L else 15 * 60_000L
            try {
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, cuando, pi)
                else am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, cuando, pi)
            } catch (_: Exception) { try { am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, cuando, pi) } catch (_: Exception) { } }
        }
    }
    override fun onReceive(c: Context, i: Intent) {
        Api.iniciar(c)
        ServicioConexion.iniciar(c)   // si ya corre, solo revisa; si murió, lo prende
        Eventos.revisar(c)
        programar(c)
    }
}
