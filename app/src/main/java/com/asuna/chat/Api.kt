package com.asuna.chat

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** Conversación con el servidor de AsunaChat. */
object Api {
    /** "local" = modo prueba: el servidor vive dentro del celular (sin internet). */
    const val SERVIDOR_POR_DEFECTO = "https://chat.162-35-44-231.sslip.io"
    lateinit var prefs: SharedPreferences
    private var contexto: Context? = null
    val contextoApp get() = contexto

    private var presenciaInstalada = false
    private val presenciaHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val presenciaExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val visibles = mutableSetOf<Activity>()
    /** La pantalla de AsunaChat que se está viendo ahora (o null si la app está en segundo plano). */
    fun actividadVisible(): Activity? = visibles.lastOrNull { !it.isFinishing && !it.isDestroyed }
    private var activa = false
    private fun anunciarPresencia(valor: Boolean) {
        if (!hayCuenta() || esLocal) return
        val sesion = token
        presenciaExecutor.execute { try { if (token == sesion) post("/api/presencia", "activa" to valor) } catch (e: Exception) { android.util.Log.w("AsunaPresencia", "No se pudo actualizar presencia", e) } }
    }
    private val latidoPresencia = object : Runnable {
        override fun run() { if (activa) { anunciarPresencia(true); presenciaHandler.postDelayed(this, 10000) } }
    }
    private val salirPresencia = Runnable {
        if (visibles.isEmpty() && activa) { activa = false; presenciaHandler.removeCallbacks(latidoPresencia); anunciarPresencia(false) }
    }
    private fun instalarPresencia(c: Context) {
        if (presenciaInstalada) return
        val app = c.applicationContext as? android.app.Application ?: return
        presenciaInstalada = true
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                visibles.add(a); presenciaHandler.removeCallbacks(salirPresencia)
                activa = true; presenciaHandler.removeCallbacks(latidoPresencia); latidoPresencia.run()
            }
            override fun onActivityPaused(a: Activity) { visibles.remove(a); if (visibles.isEmpty()) { presenciaHandler.postDelayed(salirPresencia, 200)
                // 🔄 Si hay una actualización lista, se instala cuando la persona sale de la app (no mientras la usa)
                val ctx = a.applicationContext
                presenciaHandler.postDelayed({ if (visibles.isEmpty()) try { Actualizador.alSalirDeLaApp(ctx) } catch (_: Exception) { } }, 3000) } }
            override fun onActivityCreated(a: Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: Activity) { visibles.remove(a) }
        })
    }

    fun iniciar(c: Context) {
        if (!::prefs.isInitialized) prefs = c.applicationContext.getSharedPreferences("asunachat", Context.MODE_PRIVATE)
        contexto = c.applicationContext
        instalarPresencia(c)
        Imagenes.iniciar(c.applicationContext)
        ServidorLocal.iniciar(c.applicationContext)
        // La versión 1 traía una dirección de ejemplo que no existe: pasa al modo prueba
        if (prefs.getString("servidor", "") == "http://192.168.1.10:8200") prefs.edit().putString("servidor", "local").apply()
        // Ya hay servidor de verdad: quien estaba en modo prueba pasa al servidor (una sola vez) y entra de nuevo
        if (!prefs.getBoolean("migradoReal", false)) {
            val e = prefs.edit().putBoolean("migradoReal", true)
            if (prefs.getString("servidor", SERVIDOR_POR_DEFECTO) != SERVIDOR_POR_DEFECTO) e.remove("servidor").remove("token")
            e.apply()
        }
    }
    val esLocal get() = servidor.equals("local", true)

    var servidor: String
        get() = prefs.getString("servidor", SERVIDOR_POR_DEFECTO)!!.trimEnd('/')
        set(v) = prefs.edit().putString("servidor", v.trim().trimEnd('/')).apply()
    var token: String
        get() = prefs.getString("token", "")!!
        set(v) = prefs.edit().putString("token", v).apply()
    var yo: JSONObject
        get() = JSONObject(prefs.getString("yo", "{}")!!)
        set(v) = prefs.edit().putString("yo", v.toString()).apply()
    val miId get() = yo.optInt("id", 0)
    fun hayCuenta() = token.isNotEmpty()

    /** Hace una petición en un hilo aparte sin necesitar una pantalla (llamadas). */
    fun enFondoSimple(trabajo: () -> Any?) { Thread { try { trabajo() } catch (_: Throwable) { } }.start() }
    fun enFondoSimple(trabajo: () -> JSONObject, error: (String) -> Unit, listo: (JSONObject) -> Unit) {
        Thread { val r = try { trabajo() } catch (e: Throwable) { error(e.message ?: "Error"); return@Thread }; listo(r) }.start()
    }

    class Error(val codigo: Int, mensaje: String) : Exception(mensaje)

    private fun abrir(ruta: String, metodo: String, conectar: Int = 10000, leer: Int = 30000): HttpURLConnection =
        (URL(servidor + ruta).openConnection() as HttpURLConnection).apply {
            requestMethod = metodo; connectTimeout = conectar; readTimeout = leer
            if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
        }

    /** Hace una petición. Llamar SIEMPRE fuera del hilo de la pantalla. */
    /** ¿Es un error de "el servidor no está" (apagado, reiniciando o sin red)? */
    fun esCaida(e: Error) = e.codigo == 0 || e.codigo == 502 || e.codigo == 503 || e.codigo == 504

    /** ¿Hay alguna red (wifi o datos)? Sin red no se espera: se falla al instante y la app usa lo guardado. */
    fun hayRed(): Boolean = try {
        val cm = contexto?.getSystemService(android.net.ConnectivityManager::class.java)
        cm == null || cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) { true }

    fun pedir(metodo: String, ruta: String, cuerpo: JSONObject? = null): JSONObject {
        if (!esLocal && !hayRed()) throw Error(0, if (metodo == "GET") "Sin internet" else "📴 Sin internet: no se envió. Intenta cuando vuelva la conexión")
        if (metodo != "GET" || esLocal) return pedirUnaVez(metodo, ruta, cuerpo)
        // 🔁 Reintenta solo antes de rendirse. Los primeros intentos esperan poco: con datos móviles la operadora corta
        // conexiones guardadas sin avisar y antes se esperaban 30 s a una conexión muerta; ahora se abre otra enseguida.
        for ((leer, pausa) in listOf(8000 to 300L, 15000 to 1500L))
            try { return pedirUnaVez(metodo, ruta, cuerpo, 6000, leer) } catch (e: Error) { if (!esCaida(e)) throw e; Thread.sleep(pausa) }
        return pedirUnaVez(metodo, ruta, cuerpo)
    }

    private fun pedirUnaVez(metodo: String, ruta: String, cuerpo: JSONObject? = null, conectar: Int = 10000, leer: Int = 30000): JSONObject {
        if (esLocal) return try { ServidorLocal.pedir(metodo, ruta, cuerpo) } catch (e: Error) { throw e } catch (e: Exception) { throw Error(0, e.message ?: "Error") }
        val con = abrir(ruta, metodo, conectar, leer)
        try {
            if (cuerpo != null) {
                con.doOutput = true; con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                con.outputStream.use { it.write(cuerpo.toString().toByteArray()) }
            }
            val codigo = con.responseCode
            val flujo = if (codigo in 200..299) con.inputStream else con.errorStream
            val texto = flujo?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(texto) } catch (e: Exception) { JSONObject() }
            if (codigo in 502..504) throw Error(codigo, "El servidor se está reiniciando. Reconectando…")
            if (codigo !in 200..299) throw Error(codigo, json.optString("error", "Error $codigo"))
            return json
        } catch (e: Error) { throw e
        } catch (e: Exception) { throw Error(0, motivo(e))
        } finally { con.disconnect() }
    }

    /** Explica en palabras simples por qué falló la conexión. */
    fun motivo(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "Sin internet (revisa tus datos o el wifi)"
        is java.net.SocketTimeoutException -> "El servidor tardó mucho en responder. Intenta de nuevo"
        is java.net.ConnectException -> "El servidor no responde (puede estar apagado o reiniciándose)"
        is javax.net.ssl.SSLException -> "Error de seguridad con el servidor (certificado)"
        else -> "No hay conexión con el servidor"
    }

    /**
     * 📤 Sube una foto o archivo tal cual (sin base64), por partes: sirve para fotos 4K y videos grandes.
     * Devuelve el id de la subida para mandarlo en el mensaje.
     */
    fun subir(tipo: String, entrada: () -> java.io.InputStream, largo: Long, nombre: String = "archivo", mime: String = "", progreso: ((Int) -> Unit)? = null): String {
        val ruta = "/api/subir?tipo=$tipo&nombre=" + java.net.URLEncoder.encode(nombre, "UTF-8") + "&mime=" + java.net.URLEncoder.encode(mime, "UTF-8")
        val con = abrir(ruta, "POST").apply {
            doOutput = true; connectTimeout = 15000; readTimeout = 180000
            setRequestProperty("Content-Type", "application/octet-stream")
            setFixedLengthStreamingMode(largo)
        }
        try {
            entrada().use { inp -> con.outputStream.use { out ->
                val buf = ByteArray(64 * 1024); var enviado = 0L; var ultimo = -1
                while (true) { val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n); enviado += n
                    val pct = (enviado * 100 / maxOf(1, largo)).toInt(); if (pct != ultimo) { ultimo = pct; progreso?.invoke(pct) } }
            } }
            val codigo = con.responseCode
            val texto = (if (codigo in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(texto) } catch (_: Exception) { JSONObject() }
            if (codigo !in 200..299) throw Error(codigo, json.optString("error", "Error $codigo al subir"))
            return json.getString("subida")
        } catch (e: Error) { throw e
        } catch (e: Exception) { throw Error(0, motivo(e))
        } finally { con.disconnect() }
    }
    fun get(ruta: String) = pedir("GET", ruta)
    fun post(ruta: String, vararg datos: Pair<String, Any?>) = pedir("POST", ruta, JSONObject().apply { datos.forEach { (k, v) -> put(k, v) } })

    /** ⬇️ Baja un archivo a disco por partes, avisando el % (para la barra de descarga). */
    fun descargar(ruta: String, destino: java.io.File, progreso: (Int) -> Unit) {
        if (esLocal) { destino.writeBytes(ServidorLocal.foto(ruta)); progreso(100); return }
        val parte = java.io.File(destino.path + ".part")
        val con = abrir(ruta, "GET").apply { readTimeout = 60000 }
        try {
            if (con.responseCode !in 200..299) throw Error(con.responseCode, "No se pudo descargar")
            val total = con.contentLengthLong; var leido = 0L; var ultimo = -1
            con.inputStream.use { ent -> parte.outputStream().use { sal ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = ent.read(buf); if (n < 0) break; sal.write(buf, 0, n); leido += n
                    if (total > 0) { val p = (leido * 100 / total).toInt(); if (p != ultimo) { ultimo = p; progreso(p) } } }
            } }
            if (!parte.renameTo(destino)) { parte.copyTo(destino, true); parte.delete() }
            progreso(100)
        } catch (e: Error) { parte.delete(); throw e
        } catch (e: Exception) { parte.delete(); throw Error(0, motivo(e))
        } finally { con.disconnect() }
    }

    fun bytes(ruta: String): ByteArray {
        if (esLocal) return ServidorLocal.foto(ruta)
        val con = abrir(ruta, "GET")
        try {
            // Si ya no está (p. ej. multimedia de más de 90 días), se muestra el motivo que manda el servidor
            if (con.responseCode !in 200..299) throw Error(con.responseCode,
                try { JSONObject(con.errorStream?.bufferedReader()?.use { it.readText() } ?: "{}").optString("error") } catch (_: Exception) { "" }.ifEmpty { "No se pudo descargar" })
            return con.inputStream.use { it.readBytes() }
        } finally { con.disconnect() }
    }

    /** Lector de eventos en tiempo real (devuelve líneas "data: …"). */
    /** Conexión de eventos que se está abriendo o ya está abierta (para soltarla al cambiar de red). */
    @Volatile var conEventos: HttpURLConnection? = null; private set
    fun eventos(): Pair<HttpURLConnection, BufferedReader> {
        val con = abrir("/eventos", "GET").apply { readTimeout = 25000 }   // el servidor manda latido cada 10 s; si calla, se reconecta
        conEventos = con
        if (con.responseCode == 401) { con.disconnect(); throw Error(401, "Sesión vencida") }
        return con to BufferedReader(InputStreamReader(con.inputStream))
    }

    fun cerrarSesion() {
        Acceso.cerrar()
        contexto?.let { c ->
            androidx.credentials.CredentialManager.create(c).clearCredentialStateAsync(
                androidx.credentials.ClearCredentialStateRequest(), null, androidx.core.content.ContextCompat.getMainExecutor(c),
                object: androidx.credentials.CredentialManagerCallback<Void?,androidx.credentials.exceptions.ClearCredentialException> {
                    override fun onResult(result:Void?) {}
                    override fun onError(e:androidx.credentials.exceptions.ClearCredentialException) {}
                })
        }
        ServicioMusica.vaciar(); prefs.edit().remove("token").remove("yo").remove("miTelefono").apply(); Eventos.parar(); contexto?.let { ServicioConexion.parar(it) } }
}

/** Corre [trabajo] en otro hilo y entrega el resultado en la pantalla. Los errores salen como aviso. */
/** Hilos de trabajo que se reusan (crear un hilo nuevo en cada pedido gasta más memoria y batería). */
val hilosFondo: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newCachedThreadPool()

fun <T> Activity.enFondo(trabajo: () -> T, alCaer: (() -> Unit)? = null, listo: (T) -> Unit = {}) {
    hilosFondo.execute {
        try {
            val r = trabajo()
            runOnUiThread { if (!isFinishing) listo(r) }
        } catch (e: Api.Error) {
            runOnUiThread {
                if (alCaer != null && Api.esCaida(e)) { if (!isFinishing) alCaer() }
                else if (e.codigo == 401) { Api.cerrarSesion(); startActivity(android.content.Intent(this, EntrarActivity::class.java)); finishAffinity() }
                else Ui.aviso(this, e.message ?: "Error")
            }
        } catch (e: Exception) { runOnUiThread { Ui.aviso(this, e.message ?: "Error") }
        } catch (e: Throwable) {   // 🛡️ Falta de memoria u otro error grave: se avisa en vez de cerrar la app ("se ha detenido")
            runOnUiThread { Ui.aviso(this, if (e is OutOfMemoryError) "Es muy pesado para la memoria del celular" else "Algo falló, intenta otra vez") }
        }
    }
}
