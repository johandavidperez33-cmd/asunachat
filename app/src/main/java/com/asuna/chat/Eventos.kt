package com.asuna.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection

/**
 * 📡 Mantiene una conexión abierta con el servidor mientras la app está viva.
 * Cada pantalla se suscribe para enterarse de mensajes nuevos, "escribiendo…", leídos, etc.
 * Si llega un mensaje de un chat que no está abierto, sale una notificación.
 */
object Eventos {
    private val oyentes = mutableSetOf<(JSONObject) -> Unit>()
    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var hilo: Thread? = null
    @Volatile private var con: HttpURLConnection? = null
    @Volatile private var activo = false
    @Volatile var chatAbierto = 0
    private lateinit var app: Context

    fun escuchar(f: (JSONObject) -> Unit) { oyentes.add(f) }
    fun dejar(f: (JSONObject) -> Unit) { oyentes.remove(f) }

    fun iniciar(c: Context) {
        app = c.applicationContext
        if (activo || !Api.hayCuenta() || Api.esLocal) return  // en modo prueba los eventos llegan directo (repartirLocal)
        activo = true
        hilo = Thread {
            var espera = 1000L
            while (activo) {
                try {
                    val (c2, lector) = Api.eventos()
                    con = c2; espera = 1000L
                    while (activo) {
                        val linea = lector.readLine() ?: break
                        if (!linea.startsWith("data: ")) continue
                        val e = JSONObject(linea.substring(6))
                        principal.post { repartir(e) }
                    }
                } catch (e: Api.Error) {
                    if (e.codigo == 401) { activo = false; break }
                } catch (_: Exception) { }
                try { Thread.sleep(espera) } catch (_: InterruptedException) { }
                espera = minOf(espera * 2, 5000L)   // se reconecta rápido (máx. 5 s)
            }
        }.apply { isDaemon = true; start() }
    }

    fun parar() { activo = false; try { con?.disconnect() } catch (_: Exception) { }; hilo?.interrupt() }

    /** Modo prueba: el servidor interno entrega aquí sus eventos. */
    fun repartirLocal(e: JSONObject) { if (::app.isInitialized) repartir(e) else oyentes.toList().forEach { it(e) } }

    private fun repartir(e: JSONObject) {
        oyentes.toList().forEach { it(e) }
        if (e.optString("tipo").let { it.startsWith("llamada") || it == "senal" }) Llamadas.evento(app, e)
        if (e.optString("tipo") == "mensaje") {
            val m = e.getJSONObject("mensaje")
            val de = m.optJSONObject("de")
            if (m.optInt("chat") != chatAbierto && de != null && de.optInt("id") != Api.miId) notificar(m, de)
        }
    }

    private fun notificar(m: JSONObject, de: JSONObject) {
        // Chats silenciados desde la lista: sin notificación
        if (m.optInt("chat").toString() in (app.getSharedPreferences("asunachat", android.content.Context.MODE_PRIVATE).getStringSet("silenciadosChats", emptySet()) ?: emptySet())) return
        val nm = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("mensajes", "Mensajes", NotificationManager.IMPORTANCE_HIGH))
        val chat = m.optInt("chat")
        val abrir = PendingIntent.getActivity(app, chat, Intent(app, ChatActivity::class.java).putExtra("chat", chat)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val texto = m.optString("texto").ifEmpty { if (!m.isNull("foto")) "📷 Foto" else "" }
        val b = (if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(app, "mensajes") else android.app.Notification.Builder(app))
            .setSmallIcon(R.drawable.ic_app).setContentTitle(de.optString("nombre")).setContentText(texto)
            .setAutoCancel(true).setContentIntent(abrir)
        try { nm.notify(chat, b.build()) } catch (_: SecurityException) { }
    }
}
