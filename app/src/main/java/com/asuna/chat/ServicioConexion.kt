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
            if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, n)
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        Api.iniciar(this)
        Eventos.iniciar(this)
        return START_STICKY
    }

    override fun onBind(i: Intent?): IBinder? = null
}

/** Al prender el celular vuelve a conectarse solo. */
class AlEncender : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { Api.iniciar(c); ServicioConexion.iniciar(c) } }
}
