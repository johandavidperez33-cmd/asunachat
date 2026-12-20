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
            var fallos = 0
            while (activo && mia == generacion) {
                try {
                    val (c2, lector) = Api.eventos()
                    con = c2; espera = 300L; fallos = 0
                    while (activo && mia == generacion) {
                        val linea = lector.readLine() ?: break
                        if (!linea.startsWith("data: ")) continue
                        val e = try { JSONObject(linea.substring(6)) } catch (_: Exception) { continue }
                        principal.post { try { repartir(e) } catch (_: Throwable) { } }
                    }
                } catch (e: Api.Error) {
                    if (e.codigo == 401) { activo = false; break }
                } catch (_: Throwable) { }   // (también falta de memoria: el hilo sigue vivo y reconecta)
                // 🎲 Un poco de azar: si el servidor se reinicia, no vuelven todos los celulares en el mismo milisegundo
                try { Thread.sleep(espera / 2 + (Math.random() * espera).toLong()) } catch (_: InterruptedException) { }
                // Se reconecta rápido (máx. 3 s); si sigue fallando un buen rato (servidor caído), espera hasta 15 s para no gastar batería
                fallos++
                espera = minOf(espera * 2, if (fallos < 8) 3000L else 15000L)
            }
        }.apply { isDaemon = true; start() }
    }

    /** 🛡️ El vigilante pregunta: si el hilo de la conexión murió sin avisar, se vuelve a arrancar. */
    fun revisar(c: Context) { if (activo && hilo?.isAlive != true) { activo = false; generacion++ }; iniciar(c) }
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

    private val descargas = java.util.concurrent.Executors.newFixedThreadPool(3)
    private val pendientes = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** ⬇️ ¿Este adjunto se está bajando solo ahora mismo? (para mostrar la barrita en vez del botón) */
    fun bajando(nombre: String) = pendientes.contains(nombre)

    fun descargarAdjunto(c: Context, m: JSONObject) {
        if (m.optBoolean("borrado") || m.optBoolean("unaVez") || m.optJSONObject("de")?.optInt("id") == Api.miId) return
        val contexto = c.applicationContext
        val foto = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotBlank() }
        if (foto != null && !m.optBoolean("sticker")) {
            Imagenes.iniciar(contexto)
            Imagenes.cargar(foto, 1600) { }
        }
        val a = m.optJSONObject("archivo") ?: return
        val nombre = a.optString("url")
        if (nombre.isBlank() || nombre == "." || nombre == ".." || nombre.contains('/') || nombre.contains(92.toChar())) return
        val destino = Multimedia.archivo(contexto, "adjuntos", nombre)   // 💾 queda guardado en el celular
        if (destino.exists() || !pendientes.add(nombre)) return
        val usuario = Api.miId
        descargas.execute {
            try {
                for (intento in 0..5) {
                    if (Api.miId != usuario || !Api.hayCuenta()) break
                    try {
                        if (!destino.exists()) Api.descargar("/archivos/" + nombre, destino) { }
                        principal.post {
                            if (Api.miId == usuario) {
                                val evento = JSONObject().put("tipo", "adjunto_listo").put("chat", m.optInt("chat")).put("id", m.optInt("id"))
                                oyentes.toList().forEach { it(evento) }
                            }
                        }
                        break
                    } catch (_: Exception) { if (intento < 5) Thread.sleep(minOf(15000L, 1000L shl intento)) }
                }
            } finally { pendientes.remove(nombre) }
        }
    }

    fun descargandoAdjunto(nombre: String) = pendientes.contains(nombre)

    private fun repartir(e: JSONObject) {
        when(e.optString("tipo")) {
            "publicacion" -> Notificaciones.publicacion(app,e)
            "wa_llamada" -> Notificaciones.llamadaWhatsApp(app, e)
            "wa_llamada_fin" -> { Notificaciones.finLlamadaWhatsApp(app); WaLlamadaActivity.evento(e) }
            "wa_llamada_estado" -> WaLlamadaActivity.evento(e)
            "instantanea","estado","hola" -> if(Api.prefs.getBoolean("precargar",true)) Api.enFondoSimple {
                CacheEstados.anticipar(app,Api.get("/api/estados").getJSONArray("estados"))
                CacheEstados.anticipar(app,Api.get("/api/instantaneas").getJSONArray("recibidas"))
            }
        }
        if (e.optString("tipo") == "mensaje") e.optJSONObject("mensaje")?.let { descargarAdjunto(app, it) }
        // 🛡️ Si una pantalla falla con un evento, las demás siguen y la app no se cierra
        oyentes.toList().forEach { try { it(e) } catch (_: Throwable) { } }
        if (e.optString("tipo").let { it.startsWith("llamada") || it == "senal" }) Llamadas.evento(app, e)
        if (e.optString("tipo") in listOf("editado", "borrado")) {
            val chat = e.optInt("chat")
            val m = e.optJSONObject("mensaje")
            if (chat != chatAbierto) CacheMensajes.corregir(java.io.File(app.filesDir, "chat_${chat}_mensajes.json"),
                m?.optInt("id") ?: e.optInt("id"), m)
            Notificaciones.actualizarMensaje(app, chat, m?.optInt("id") ?: e.optInt("id"), m)
        }
        if (e.optString("tipo") == "mensaje") {
            val m = e.optJSONObject("mensaje") ?: return
            val de = m.optJSONObject("de")
            if (m.optInt("chat") != chatAbierto && de != null && de.optInt("id") != Api.miId) Notificaciones.mensaje(app, m, de)
        }
        // 🙋 Grupos con aprobación: aviso al admin cuando alguien pide entrar, y al que pidió cuando lo aprueban
        if (e.optString("tipo") == "solicitud") Notificaciones.aviso(app, e.optInt("chat"), "🙋 Solicitud para entrar",
            "${e.optJSONObject("de")?.optString("nombre") ?: "Alguien"} quiere entrar a \"${e.optString("nombre")}\". Ábrelo en Info del grupo para aprobarlo.", e.optInt("chat"))
        // 🚩 Al owner le avisa cada reporte nuevo; 📢 a todos les llegan los anuncios del owner
        if (e.optString("tipo") == "solicitud_mensaje") Notificaciones.aviso(app, 600000 + e.optInt("id"), "Nueva solicitud de mensaje", "Alguien quiere conversar contigo en AsunaChat", 0, abrirSolicitudes = true)
        if (e.optString("tipo") == "reporte") Notificaciones.aviso(app, 400000 + (System.currentTimeMillis() % 1000).toInt(), "🚩 Nuevo reporte",
            "${e.optJSONObject("de")?.optString("nombre") ?: "Alguien"} reportó un ${if (e.optString("que") == "grupo") "grupo" else if (e.optString("que") == "mensaje") "mensaje" else "usuario"}. Ábrelo en el panel 👑", 0)
        // 🚀 Salió una versión nueva: se baja e instala ya mismo (sin esperar la revisión de cada 15 min)
        if (e.optString("tipo") == "actualizacion" && e.optInt("version") > BuildConfig.VERSION_CODE) Actualizador.revisarAvisada(app, e.optInt("version"))
        if (e.optString("tipo") == "grupo_llamada") Notificaciones.llamadaGrupo(app, e)
        if (e.optString("tipo") == "anuncio") Notificaciones.aviso(app, 500000 + (System.currentTimeMillis() % 1000).toInt(), "📢 AsunaChat", e.optString("texto"), 0)
        if (e.optString("tipo") == "aprobado") Notificaciones.aviso(app, e.optInt("chat"), "✅ ¡Te aprobaron!", "Ya eres parte de \"${e.optString("nombre")}\"", e.optInt("chat"))
    }
}
