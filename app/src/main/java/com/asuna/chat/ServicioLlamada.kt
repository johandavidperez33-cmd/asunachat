package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * 📞 Llamada en curso (voz o video, de AsunaChat o de WhatsApp):
 * - Servicio en primer plano de tipo micrófono (y cámara en video): así Android NO corta el micrófono
 *   ni la cámara cuando sales de la app o apagas la pantalla.
 * - Notificación fija de llamada (arriba, como WhatsApp) con "Volver a la llamada" y "Colgar".
 * - Barra verde "Toca para volver a la llamada" arriba en las demás pantallas de la app.
 */
class ServicioLlamada : Service() {
    companion object {
        private const val CANAL = "llamada_en_curso"
        private const val ID = 740100
        private const val COLGAR = "com.asuna.chat.COLGAR_LLAMADA"
        private const val TAG = "barra_llamada"

        @Volatile var activa = false; private set
        private var nombre = ""
        private var video = false
        private var inicio = 0L
        private var pantalla: Class<out Activity>? = null
        private var alColgar: (() -> Unit)? = null
        private var app: Context? = null
        private val principal = Handler(Looper.getMainLooper())

        /** La llamada ya está en curso: arranca el servicio y la notificación. Llamar con la pantalla de llamada al frente. */
        fun empezar(a: Activity, nombre: String, video: Boolean, colgar: () -> Unit) {
            this.nombre = nombre.ifBlank { "Llamada" }; this.video = video; inicio = System.currentTimeMillis()
            pantalla = a.javaClass; alColgar = colgar; app = a.applicationContext; activa = true
            try { a.startForegroundService(Intent(a, ServicioLlamada::class.java)) } catch (_: Exception) { }
        }

        /** Se colgó o terminó: quita el servicio, la notificación y la barra verde. */
        fun terminar(c: Context) {
            if (!activa) return
            activa = false; alColgar = null; pantalla = null
            try { c.stopService(Intent(c, ServicioLlamada::class.java)) } catch (_: Exception) { }
            quitarBarra()
        }

        /** Abre otra vez la pantalla de la llamada (la misma, sin empezar otra). */
        fun volver(c: Context) {
            val p = pantalla ?: return
            c.startActivity(Intent(c, p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }

        private fun tiempo(): String { val s = (System.currentTimeMillis() - inicio) / 1000; return "%d:%02d".format(s / 60, s % 60) }

        // ---------- 🟩 Barra verde dentro de la app ----------
        private var conBarra: WeakReference<Activity>? = null
        private val tic = object : Runnable { override fun run() {
            val t = conBarra?.get()?.findViewById<FrameLayout>(android.R.id.content)?.findViewWithTag<TextView>(TAG) ?: return
            t.text = "${if (video) "📹" else "📞"} Toca para volver a la llamada · ${tiempo()}"
            principal.postDelayed(this, 1000)
        } }

        fun alMostrar(a: Activity) {
            if (!activa || a.javaClass == pantalla || a.isFinishing) return
            val contenido = a.findViewById<FrameLayout>(android.R.id.content) ?: return
            if (contenido.findViewWithTag<View>(TAG) == null) {
                val barra = Ui.texto(a, "", 13f, 0xFFFFFFFF.toInt(), true).apply {
                    tag = TAG; gravity = Gravity.CENTER; setBackgroundColor(0xFF1DAA61.toInt())
                    setPadding(0, Ui.dp(a, 7), 0, Ui.dp(a, 7)); elevation = Ui.dp(a, 8).toFloat()
                    setOnClickListener { volver(a) }
                }
                contenido.addView(barra, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            }
            contenido.findViewWithTag<View>(TAG)?.bringToFront()
            conBarra = WeakReference(a)
            principal.removeCallbacks(tic); principal.post(tic)
        }

        fun alOcultar(a: Activity) { if (conBarra?.get() === a) { principal.removeCallbacks(tic); conBarra = null } }

        private fun quitarBarra() {
            principal.removeCallbacks(tic)
            principal.post {
                val a = conBarra?.get(); conBarra = null
                val contenido = a?.findViewById<FrameLayout>(android.R.id.content) ?: return@post
                contenido.findViewWithTag<View>(TAG)?.let { contenido.removeView(it) }
            }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == COLGAR) { val c = alColgar; principal.post { c?.invoke() }; terminar(this); return START_NOT_STICKY }
        if (!activa) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CANAL, "Llamada en curso", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false); setSound(null, null); enableVibration(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        val p = pantalla ?: MainActivity::class.java
        val abrir = PendingIntent.getActivity(this, ID, Intent(this, p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val colgar = PendingIntent.getService(this, ID + 1, Intent(this, ServicioLlamada::class.java).setAction(COLGAR),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, CANAL)
            .setSmallIcon(if (video) R.drawable.ic_video else R.drawable.ic_llamada)
            .setContentTitle(nombre).setContentText(if (video) "📹 Videollamada en curso · toca para volver" else "📞 Llamada en curso · toca para volver")
            .setContentIntent(abrir).setOngoing(true).setCategory(Notification.CATEGORY_CALL)
            .setUsesChronometer(true).setWhen(inicio).setShowWhen(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(0xFF1DAA61.toInt())
        if (Build.VERSION.SDK_INT >= 31) {
            // Estilo de llamada: Android la pone arriba del todo y muestra el chip verde en la barra de estado
            b.setStyle(Notification.CallStyle.forOngoingCall(Person.Builder().setName(nombre).setImportant(true).build(), colgar))
        } else {
            b.addAction(Notification.Action.Builder(null, "Volver a la llamada", abrir).build())
            b.addAction(Notification.Action.Builder(null, "Colgar", colgar).build())
        }
        val n = b.build()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                var tipos = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (video && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) tipos = tipos or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                try { startForeground(ID, n, tipos) }
                catch (_: Exception) { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
            } else startForeground(ID, n)
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Cerraron la app desde recientes: se cuelga (como WhatsApp)
        val c = alColgar; principal.post { c?.invoke() }
        terminar(this)
        super.onTaskRemoved(rootIntent)
    }
}
