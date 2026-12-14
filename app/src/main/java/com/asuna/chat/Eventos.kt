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
    @Volatile private var generacion = 0   // cada arranque tiene su número: un hilo viejo se apaga solo
    private var vigilandoRed = false
    private lateinit var app: Context

    fun escuchar(f: (JSONObject) -> Unit) { oyentes.add(f) }
    fun dejar(f: (JSONObject) -> Unit) { oyentes.remove(f) }

    fun iniciar(c: Context) {
        app = c.applicationContext
        if (activo || !Api.hayCuenta() || Api.esLocal) return  // en modo prueba los eventos llegan directo (repartirLocal)
        activo = true
        val mia = ++generacion
        vigilarRed()
        hilo = Thread {
            var espera = 300L
            while (activo && mia == generacion) {
                try {
                    val (c2, lector) = Api.eventos()
                    con = c2; espera = 300L
                    while (activo && mia == generacion) {
                        val linea = lector.readLine() ?: break
                        if (!linea.startsWith("data: ")) continue
                        val e = JSONObject(linea.substring(6))
                        principal.post { repartir(e) }
                    }
                } catch (e: Api.Error) {
                    if (e.codigo == 401) { activo = false; break }
                } catch (_: Exception) { }
                try { Thread.sleep(espera) } catch (_: InterruptedException) { }
                espera = minOf(espera * 2, 3000L)   // se reconecta rápido (máx. 3 s)
            }
        }.apply { isDaemon = true; start() }
    }

    fun parar() { activo = false; generacion++; try { con?.disconnect() } catch (_: Exception) { }; hilo?.interrupt() }

    /** 📶 Al cambiar de red (wifi ↔ datos) o volver el internet, reconecta al instante (sin esperar 25 s). */
    private fun vigilarRed() {
        if (vigilandoRed) return
        try {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                private var anterior: android.net.Network? = null
                override fun onAvailable(red: android.net.Network) {
                    val primera = anterior == null; val igual = red == anterior; anterior = red
                    if (primera || igual || !activo) return   // la primera vez es la red actual: no hace falta reconectar
                    try { con?.disconnect() } catch (_: Exception) { }   // suelta la conexión vieja (de la red anterior)
                    hilo?.interrupt()                                    // y no espera: reconecta ya
                }
            })
            vigilandoRed = true
        } catch (_: Exception) { }
    }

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
