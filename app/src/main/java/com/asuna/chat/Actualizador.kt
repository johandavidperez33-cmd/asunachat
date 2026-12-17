package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Revisa en GitHub si hay una versión nueva de la app y la instala con un toque. */
object Actualizador {
    internal const val BASE = "https://github.com/johandavidperez33-cmd/asunachat/releases/download/apk/"

    /** 🔁 Mientras GitHub publica una versión nueva, el archivo desaparece unos segundos (error 404): se reintenta solo. */
    internal fun descargar(url: String, timeoutLectura: Int = 30000, desde: Long = 0): HttpURLConnection {
        var ultimo: Exception? = null
        repeat(4) { intento ->
            try { return descargarUnaVez(url, timeoutLectura, desde) } catch (e: Exception) { ultimo = e; if (intento < 3) Thread.sleep(5000L) }
        }
        throw IllegalStateException(if (ultimo?.message?.contains("404") == true) "se está publicando una versión nueva, intenta en un minuto" else ultimo?.message ?: "sin conexión")
    }

    private fun descargarUnaVez(url: String, timeoutLectura: Int, desde: Long = 0): HttpURLConnection {
        var direccion = url
        repeat(5) { // GitHub redirige a otro servidor para las descargas
            val con = URL(direccion).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.useCaches = false
            con.connectTimeout = 15000
            con.readTimeout = timeoutLectura
            if (desde > 0) con.setRequestProperty("Range", "bytes=$desde-")   // sigue donde quedó
            val codigo = con.responseCode
            if (codigo in 300..399) {
                direccion = con.getHeaderField("Location") ?: throw IllegalStateException("redirección sin destino")
                con.disconnect()
            } else {
                if (codigo != 200 && codigo != 206) throw IllegalStateException("error $codigo")
                return con
            }
        }
        throw IllegalStateException("demasiadas redirecciones")
    }

    /** 🔎 Última versión publicada en GitHub (0 si no se pudo saber). Se llama en segundo plano. */
    private fun ultimaPublicada(): Int = try {
        val con = descargarUnaVez(BASE + "version.json?t=${System.currentTimeMillis()}", 15000)
        try { JSONObject(con.inputStream.bufferedReader().use { it.readText() }).optInt("version", 0) } finally { con.disconnect() }
    } catch (_: Exception) { 0 }

    /** El APK que le sirve a este celular (más liviano). */
    private fun archivoApk(): String {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull { it in listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86") }
        return if (abi != null) "asunachat-$abi.apk" else "asunachat.apk"
    }

    private val revisando = java.util.concurrent.atomic.AtomicBoolean(false)
    private val descargando = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var progreso = "empezando"

    private fun archivoPendiente(c: android.content.Context) = File(c.filesDir, "actualizacion-pendiente.apk")

    private fun versionApk(c: android.content.Context, f: File): Int {
        @Suppress("DEPRECATION")
        val info = c.packageManager.getPackageArchiveInfo(f.absolutePath, 0) ?: return 0
        return if (info.packageName == c.packageName) info.versionCode else 0
    }

    /** Descarga la última APK completa sin bloquear la pantalla. */
    fun revisar(act: Activity, avisarSiNoHay: Boolean = false) {
        programar(act)
        pedirPermisoUnaVez(act)
        revisarEnFondo(act.applicationContext, act, avisarSiNoHay)
    }

    fun programar(c: android.content.Context) {
        val scheduler = c.getSystemService(android.app.job.JobScheduler::class.java)
        if ((scheduler.getPendingJob(8201)?.intervalMillis ?: 0L) == 15 * 60 * 1000L) return   // ya está (si era de 30 min, se cambia)
        scheduler.schedule(android.app.job.JobInfo.Builder(8201, android.content.ComponentName(c, ActualizacionJob::class.java))
            .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(15 * 60 * 1000L).setPersisted(true).build())
    }

    /** 🔔 El servidor avisó que salió una versión: se baja ya y, si GitHub aún no terminó de subirla, se reintenta cada 30 s. */
    /** 📝 Registro corto de lo que hizo el actualizador (se ve manteniendo presionado "Actualizaciones" en Perfil). */
    fun anotar(c: android.content.Context, texto: String) {
        try {
            val p = c.getSharedPreferences("actualizador", android.content.Context.MODE_PRIVATE)
            val hora = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            val lineas = (p.getString("registro", "") ?: "").lines().filter { it.isNotBlank() }.takeLast(14) + "$hora  $texto"
            p.edit().putString("registro", lineas.joinToString("\n")).apply()
        } catch (_: Exception) { }
    }
    fun registro(c: android.content.Context) = diagnostico(c) + "\n\n" + (c.getSharedPreferences("actualizador", android.content.Context.MODE_PRIVATE).getString("registro", "") ?: "")

    /** Quién instaló la app: para instalarse sola, Android exige que la última vez la haya instalado AsunaChat misma. */
    fun instaladaPor(c: android.content.Context): String? = try {
        if (Build.VERSION.SDK_INT >= 30) c.packageManager.getInstallSourceInfo(c.packageName).installingPackageName
        else @Suppress("DEPRECATION") c.packageManager.getInstallerPackageName(c.packageName)
    } catch (_: Exception) { null }

    private fun esXiaomi() = Build.MANUFACTURER.lowercase().let { it.contains("xiaomi") || it.contains("redmi") || it.contains("poco") }

    fun diagnostico(c: android.content.Context): String {
        val por = instaladaPor(c)
        return "Celular: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Permiso instalar apps: ${if (c.packageManager.canRequestPackageInstalls()) "sí" else "NO"}\n" +
            "Instalada por: ${por ?: "desconocido"}" + (if (por == c.packageName) " ✅" else " ⚠️ (debe ser AsunaChat para instalarse sola)") +
            (if (esXiaomi()) "\n⚠️ Xiaomi/Redmi/POCO siempre pide confirmar, salvo que se desactive la optimización de MIUI/HyperOS" else "")
    }

    /** ✅ Si la app acaba de actualizarse, avisa al servidor para que borre su copia del APK. */
    fun avisarInstalada(c: android.content.Context) {
        val p = c.getSharedPreferences("actualizador", android.content.Context.MODE_PRIVATE)
        val antes = p.getInt("versionAnterior", 0)
        if (antes == BuildConfig.VERSION_CODE) return
        p.edit().putInt("versionAnterior", BuildConfig.VERSION_CODE).apply()
        if (antes == 0) return
        anotar(c, "Actualizada a la ${BuildConfig.VERSION_CODE} ✅")
        Thread { try { Api.post("/api/apk/instalada", "version" to BuildConfig.VERSION_CODE) } catch (_: Exception) { } }.start()
        try { archivoPendiente(c).delete() } catch (_: Exception) { }
    }

    /** Al volver a la app también se revisa (como máximo una vez por minuto). */
    private var ultimaRevision = 0L
    fun revisarSiToca(act: Activity) {
        if (System.currentTimeMillis() - ultimaRevision < 60_000) return
        ultimaRevision = System.currentTimeMillis()
        revisarEnFondo(act.applicationContext)
    }

    fun revisarAvisada(c: android.content.Context, version: Int, intento: Int = 0) {
        val app = c.applicationContext
        anotar(app, "Aviso del servidor: versión $version (intento ${intento + 1})")
        revisarEnFondo(app) {
            if (BuildConfig.VERSION_CODE < version && versionApk(app, archivoPendiente(app)) < version && intento < 6)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ revisarAvisada(app, version, intento + 1) }, 30_000L)
        }
    }

    fun revisarEnFondo(c: android.content.Context, act: Activity? = null, avisarSiNoHay: Boolean = false, terminado: () -> Unit = {}) {
        if (!Api.hayRed()) { terminado(); return }
        if (!revisando.compareAndSet(false, true)) { if (descargando.get()) anotar(c, "Sigue bajando: $progreso"); terminado(); return }
        Thread {
            try {
                val con = descargar(BASE + "version.json?t=${System.currentTimeMillis()}")
                val remota = try { JSONObject(con.inputStream.bufferedReader().use { it.readText() }) } finally { con.disconnect() }
                val version = remota.optInt("version", 0)
                if (version > BuildConfig.VERSION_CODE) {
                    anotar(c, "Hay versión $version (tengo ${BuildConfig.VERSION_CODE})")
                    val f = archivoPendiente(c)
                    if (versionApk(c, f) < version && descargando.compareAndSet(false, true)) {
                        // El pedazo bajado se guarda con su versión: si se corta, la próxima vez sigue donde quedó
                        val tmp = File(c.filesDir, "actualizacion-$version-parcial.apk")
                        c.filesDir.listFiles()?.filter { it.name.startsWith("actualizacion-") && it.name.endsWith("-parcial.apk") && it != tmp }?.forEach { it.delete() }
                        var listo = false; var completo = false
                        try {
                            // ⚡ Se baja solo el APK de este tipo de celular (~40 MB en vez de 125 MB); si no está, el universal
                            val desde = tmp.length()
                            // 1º del servidor del chat (más rápido); si no lo tiene, de GitHub
                            val delServidor = try { descargarUnaVez("${Api.servidor}/apk/$version/${archivoApk()}", 60000, desde) } catch (_: Exception) { null }
                            if (delServidor != null) anotar(c, "Bajando del servidor del chat")
                            // 📦 Primero el archivo CON su número de versión (nunca se borra mientras se publica); si no está, los nombres viejos
                            val conVersion = archivoApk().replace("asunachat", "asunachat-$version")
                            val apk = delServidor ?: try { descargarUnaVez(BASE + conVersion, 60000, desde) } catch (_: Exception) { null }
                                ?: if (desde > 0) try { descargar(BASE + archivoApk() + "?v=$version", 60000, desde) } catch (e: Exception) { tmp.delete(); throw e } else try { descargar(BASE + archivoApk() + "?v=$version", 60000, desde) } catch (e: Exception) { descargar(BASE + "asunachat.apk?v=$version", 60000, desde) }
                            val sigue = apk.responseCode == 206
                            val total = (if (sigue) desde else 0L) + apk.contentLengthLong.coerceAtLeast(0)
                            anotar(c, if (sigue) "Siguiendo la descarga desde ${desde / 1048576} MB" else "Bajando ${total / 1048576} MB…")
                            val inicio = System.currentTimeMillis(); var bajado = if (sigue) desde else 0L; var marca = 0L
                            try {
                                apk.inputStream.use { entrada -> java.io.FileOutputStream(tmp, sigue).buffered(256 * 1024).use { salida ->
                                    val buf = ByteArray(256 * 1024)
                                    while (true) {
                                        val n = entrada.read(buf); if (n < 0) break
                                        salida.write(buf, 0, n); bajado += n
                                        val seg = maxOf(1L, (System.currentTimeMillis() - inicio) / 1000)
                                        progreso = "${bajado / 1048576} de ${total / 1048576} MB · ${(bajado - (if (sigue) desde else 0L)) / 1024 / seg} KB/s"
                                        if (System.currentTimeMillis() - marca > 30_000) { marca = System.currentTimeMillis(); if (seg > 5) anotar(c, "Bajando: $progreso")
                                            // ⏭️ Si ya salió otra más nueva, no se sigue bajando esta: se va directo a la última
                                            if (ultimaPublicada() > version) { tmp.delete(); throw MasNueva() } }
                                    }
                                } }
                            } finally { apk.disconnect() }
                            completo = true
                            check(versionApk(c, tmp) >= version) { "La publicación aún no está sincronizada" }
                            check(tmp.renameTo(f)) { "No se pudo guardar la actualización" }
                            listo = true
                            anotar(c, "Descargada la $version")
                        } finally { if (listo || completo) tmp.delete(); descargando.set(false) }
                    }
                    // ⏭️ Si mientras bajaba salió otra más nueva, no se instala esta: se va directo a la última
                    if (ultimaPublicada() > version) { anotar(c, "Salió una más nueva que la $version: se baja la última"); revisando.set(false); revisarEnFondo(c, act, avisarSiNoHay); return@Thread }
                    // 📵 Nunca se instala mientras la persona usa la app (la cerraría de golpe): se espera a que salga
                    if (versionApk(c, f) >= version && puedeAutomatica(c, version) && Api.actividadVisible() != null) {
                        anotar(c, "Lista la $version: se instala cuando salgas de la app")
                        return@Thread
                    }
                    if (versionApk(c, f) >= version && intentarAutomatica(c, f, version)) {
                        anotar(c, "Instalando sola la $version")
                        // 🛟 Si Android bloqueó en silencio la instalación sola, a los 90 s se avisa igual.
                        //    Si sí se instaló, la app ya se cerró para actualizarse y esto nunca corre.
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (BuildConfig.VERSION_CODE < version && versionApk(c, f) >= version) {
                                anotar(c, "No se instaló sola: se avisa")
                                Api.actividadVisible()?.let { v -> if (!v.isFinishing) preguntar(v, remota.optString("nombre", version.toString()), version) } ?: avisarLista(c)
                            }
                        }, 90_000L)
                        return@Thread
                    }
                    if (versionApk(c, f) >= version) anotar(c, when {
                        Build.VERSION.SDK_INT < 31 -> "No se instala sola: Android menor a 12"
                        !c.packageManager.canRequestPackageInstalls() -> "No se instala sola: falta permiso Instalar apps desconocidas"
                        else -> "Se pide confirmar la instalación"
                    })
                    if (versionApk(c, f) >= version && act == null) Api.actividadVisible()?.let { v -> v.runOnUiThread { if (!v.isFinishing) preguntar(v, remota.optString("nombre", version.toString()), version) } } ?: avisarLista(c)
                    if (versionApk(c, f) >= version) act?.runOnUiThread {
                        if (act != null && !act.isFinishing && !act.isDestroyed) preguntar(act, remota.optString("nombre", version.toString()), version)
                    }
                } else if (avisarSiNoHay) act?.runOnUiThread {
                    Toast.makeText(c, "Ya tienes la última versión", Toast.LENGTH_SHORT).show()
                }
            } catch (e: MasNueva) {
                anotar(c, "Salió una versión más nueva mientras bajaba: se baja la última")
                revisando.set(false); revisarEnFondo(c, act, avisarSiNoHay); return@Thread
            } catch (e: Exception) {
                anotar(c, "Error: ${e.message ?: e.javaClass.simpleName}")
                if (avisarSiNoHay) act?.runOnUiThread { Toast.makeText(c, "No pude revisar actualizaciones: ${e.message}", Toast.LENGTH_LONG).show() }
            } finally { revisando.set(false); terminado() }
        }.start()
    }

    private class MasNueva : Exception("hay una versión más nueva")

    /** 📲 Instalar con la ventana normal de Android (la misma de abrir un APK a mano). */
    fun instalarConAndroid(c: android.content.Context): Boolean = try {
        val f = archivoPendiente(c)
        val dir = File(c.cacheDir, "actualizacion").apply { mkdirs() }
        val copia = File(dir, "asunachat.apk")
        f.copyTo(copia, overwrite = true)
        val uri = FileProvider.getUriForFile(c, c.packageName + ".archivos", copia)
        @Suppress("DEPRECATION")
        val ver = Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val vista = Api.actividadVisible()
        if (vista != null) vista.startActivity(ver) else avisarLista(c, ver)
        true
    } catch (e: Exception) { anotar(c, "No se pudo abrir el instalador: ${e.message}"); false }

    /** 🔓 Sin el permiso "Instalar apps desconocidas" la app nunca puede actualizarse sola: se pide (cada 3 días como máximo). */
    private fun pedirPermisoUnaVez(act: Activity) {
        if (Build.VERSION.SDK_INT < 26 || act.packageManager.canRequestPackageInstalls()) return
        val p = act.getSharedPreferences("actualizador", android.content.Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong("pidioPermiso", 0L) < 3 * 24 * 3600_000L) return
        p.edit().putLong("pidioPermiso", System.currentTimeMillis()).apply()
        act.window.decorView.postDelayed({
            if (act.isFinishing || act.isDestroyed) return@postDelayed
            AlertDialog.Builder(act)
                .setTitle("🔄 Actualizaciones automáticas")
                .setMessage("Para que AsunaChat se actualice sola, activa \"Permitir de esta fuente\" en la siguiente pantalla y vuelve.")
                .setPositiveButton("Activar") { _, _ -> try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))) } catch (_: Exception) { } }
                .setNegativeButton("Después", null).show()
        }, 2500)
    }

    /** ¿Se puede intentar instalar sola? (Android 12+, con permiso y máximo 3 intentos por versión) */
    private fun puedeAutomatica(c: android.content.Context, version: Int): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !c.packageManager.canRequestPackageInstalls()) return false
        // Android solo deja instalar sin preguntar si la última vez la instaló AsunaChat misma. Si la instalaron
        // desde el navegador o WhatsApp, en segundo plano solo saldría una notificación que casi nadie toca:
        // mejor se pregunta con la app abierta (un toque) y desde ahí las siguientes ya se instalan solas.
        if (instaladaPor(c) != c.packageName) return false
        return c.getSharedPreferences("actualizador", android.content.Context.MODE_PRIVATE).getInt("intentos_$version", 0) < 3
    }

    /** 🚪 La persona salió de la app: si hay una actualización ya bajada, se instala ahora. */
    fun alSalirDeLaApp(c: android.content.Context) {
        val app = c.applicationContext
        val f = archivoPendiente(app)
        val v = versionApk(app, f)
        if (v <= BuildConfig.VERSION_CODE || Api.actividadVisible() != null || !puedeAutomatica(app, v)) return
        Thread {
            // Siempre la ÚLTIMA: si la bajada ya no es la más nueva, se baja la última (y se instala al salir otra vez)
            if (ultimaPublicada() > v) { revisarEnFondo(app); return@Thread }
            if (Api.actividadVisible() == null && intentarAutomatica(app, f, v)) anotar(app, "Instalando sola la $v (saliste de la app)")
        }.start()
    }

    private fun intentarAutomatica(c: android.content.Context, f: File, version: Int): Boolean {
        if (!puedeAutomatica(c, version)) return false
        val prefs = c.getSharedPreferences("actualizador", android.content.Context.MODE_PRIVATE)
        prefs.edit().putInt("intentos_$version", prefs.getInt("intentos_$version", 0) + 1).apply()
        val pi = c.packageManager.packageInstaller
        var id = -1
        return try {
            val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(c.packageName)
            params.setSize(f.length())
            params.setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            id = pi.createSession(params)
            pi.openSession(id).use { session ->
                session.openWrite("asunachat.apk", 0, f.length()).use { out ->
                    f.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(c, InstaladorReceiver::class.java).putExtra("automatica", true)
                session.commit(android.app.PendingIntent.getBroadcast(c, id, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE).intentSender)
            }
            true
        } catch (_: Exception) {
            if (id >= 0) try { pi.abandonSession(id) } catch (_: Exception) {}
            false
        }
    }

    internal fun avisarLista(c: android.content.Context, confirmar: Intent? = null) {
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("actualizaciones", "Actualizaciones de AsunaChat", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val abrir = android.app.PendingIntent.getActivity(c, 8201, (confirmar ?: Intent(c, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        if (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            nm.notify(8201, android.app.Notification.Builder(c, "actualizaciones").setSmallIcon(R.drawable.ic_app)
                .setContentTitle("Actualización lista").setContentText("Toca para instalar la última versión de AsunaChat")
                .setContentIntent(abrir).setAutoCancel(true).setOnlyAlertOnce(true).build())
        }
    }

    private fun preguntar(act: Activity, nombre: String, version: Int) {
        if (act.isFinishing) return
        act.getSystemService(android.app.NotificationManager::class.java).cancel(8201)
        AlertDialog.Builder(act)
            .setTitle("Actualización de AsunaChat")
            .setMessage("La versión $nombre ya está descargada. Tienes la ${BuildConfig.VERSION_NAME}.\n¿Actualizar ahora? No se borra nada.")
            .setPositiveButton("Actualizar") { _, _ -> instalar(act, version) }
            .setNegativeButton("Después", null)
            .show()
    }

    private fun instalar(act: Activity, version: Int) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(act, "Activa \"Permitir de esta fuente\" para AsunaChat y vuelve a intentar", Toast.LENGTH_LONG).show()
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            return
        }
        // Ventana de descarga: ícono, versión, barra redondeada, %, velocidad y tiempo restante
        val cancelado = java.util.concurrent.atomic.AtomicBoolean(false)
        val col = Ui.columna(act, 22).apply { background = Ui.fondo(0xFF151517.toInt(), Ui.dp(act, 24).toFloat()).apply { setStroke(1, 0x22FFFFFF) } }
        col.addView(Ui.fila(act).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(android.widget.ImageView(act).apply { setImageDrawable(act.applicationInfo.loadIcon(act.packageManager)) }, android.widget.LinearLayout.LayoutParams(Ui.dp(act, 46), Ui.dp(act, 46)))
            addView(android.widget.LinearLayout(act).apply {
                orientation = android.widget.LinearLayout.VERTICAL; setPadding(Ui.dp(act, 12), 0, 0, 0)
                addView(Ui.texto(act, "Actualizando AsunaChat", 17f, android.graphics.Color.WHITE, true))
                addView(Ui.texto(act, "Versión ${BuildConfig.VERSION_NAME}  →  nueva", 13f, Ui.GRIS))
            })
        })
        val pct = Ui.texto(act, "0 %", 34f, android.graphics.Color.WHITE, true).apply { setPadding(0, Ui.dp(act, 18), 0, Ui.dp(act, 6)) }
        col.addView(pct)
        val pista = android.widget.FrameLayout(act).apply { background = Ui.fondo(0x22FFFFFF, Ui.dp(act, 4).toFloat()) }
        val relleno = android.view.View(act).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFBFBFBF.toInt(), android.graphics.Color.WHITE)).apply { cornerRadius = Ui.dp(act, 4).toFloat() } }
        pista.addView(relleno, android.widget.FrameLayout.LayoutParams(0, -1))
        col.addView(pista, android.widget.LinearLayout.LayoutParams(-1, Ui.dp(act, 8)))
        val detalle = Ui.texto(act, "Conectando…", 13f, Ui.GRIS).apply { setPadding(0, Ui.dp(act, 10), 0, Ui.dp(act, 14)) }
        col.addView(detalle)
        col.addView(Ui.boton(act, "Cancelar", false) { cancelado.set(true) })
        val dialogo = AlertDialog.Builder(act).setView(col).setCancelable(false).create()
        dialogo.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialogo.show()
        val inicio = System.currentTimeMillis()
        fun pintar(leido: Long, total: Long) {
            val seg = maxOf(0.3, (System.currentTimeMillis() - inicio) / 1000.0)
            val vel = leido / seg
            val p = if (total > 0) (leido * 100 / total).toInt() else -1
            pct.text = if (p >= 0) "$p %" else "…"
            if (p >= 0) relleno.layoutParams = relleno.layoutParams.apply { width = (pista.width * p / 100) }.also { relleno.requestLayout() }
            val falta = if (total > 0 && vel > 0) ((total - leido) / vel).toInt() else -1
            detalle.text = String.format("%.1f", leido / 1048576.0) + (if (total > 0) " de " + String.format("%.1f", total / 1048576.0) else "") + " MB  ·  " +
                String.format("%.1f", vel / 1048576.0) + " MB/s" + (if (falta >= 0) "  ·  faltan ${falta}s" else "")
        }
        Thread {
            try {
                val archivo = archivoPendiente(act)
                check(versionApk(act, archivo) >= version) { "La actualización aún no está lista" }
                // ⏭️ Si ya hay una más nueva, no se instala la vieja: se baja la última y se vuelve a preguntar
                if (ultimaPublicada() > versionApk(act, archivo)) {
                    act.runOnUiThread { try { dialogo.dismiss() } catch (_: Exception) {}; Toast.makeText(act, "Hay una versión más nueva: bajándola…", Toast.LENGTH_LONG).show() }
                    revisarEnFondo(act.applicationContext, act); return@Thread
                }
                val total = archivo.length()
                val pi = act.packageManager.packageInstaller
                val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (total > 0) params.setSize(total)
                val id = pi.createSession(params)
                pi.openSession(id).use { sesion ->
                    sesion.openWrite("asunachat.apk", 0, if (total > 0) total else -1).use { salida ->
                        archivo.inputStream().use { entrada ->
                            val buf = ByteArray(64 * 1024); var leido = 0L; var ultimo = -1
                            while (true) {
                                val n = entrada.read(buf); if (n < 0) break
                                salida.write(buf, 0, n); leido += n
                                val pct = if (total > 0) (leido * 100 / total).toInt() else -1
                                if (cancelado.get()) throw IllegalStateException("cancelado")
                                if (pct != ultimo) { ultimo = pct; act.runOnUiThread { pintar(leido, total) } }
                            }
                        }
                        sesion.fsync(salida)
                    }
                    act.runOnUiThread { pct.text = "100 %"; detalle.text = "Instalando… confirma en la ventana de Android" }
                    val intento = Intent(act, InstaladorReceiver::class.java)
                    val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
                    sesion.commit(android.app.PendingIntent.getBroadcast(act, id, intento, flags).intentSender)
                }
                act.runOnUiThread { act.window.decorView.postDelayed({ try { dialogo.dismiss() } catch (_: Exception) {} }, 1500) }
            } catch (e: Exception) {
                act.runOnUiThread { try { dialogo.dismiss() } catch (_: Exception) {}; Toast.makeText(act, if (cancelado.get()) "Actualización cancelada" else "No pude actualizar: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }
}

/** Recibe la respuesta del instalador: si Android pide confirmar, muestra su ventana. */
class InstaladorReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: android.content.Context, i: Intent) {
        when (i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)) {
            android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Actualizador.anotar(c, "Android pidió confirmar · instalada por: " + (Actualizador.instaladaPor(c) ?: "desconocido"))
                @Suppress("DEPRECATION")
                val confirmar = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                // Android pide confirmar (la app se instaló a mano, no desde AsunaChat): si la app está abierta, sale de una
                // la ventana de "Actualizar"; si no, la notificación abre directo esa ventana (un solo toque)
                val vista = Api.actividadVisible()
                if (!i.getBooleanExtra("automatica", false) || vista != null) (vista ?: c).startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else Actualizador.avisarLista(c, confirmar)
            }
            android.content.pm.PackageInstaller.STATUS_SUCCESS -> Actualizador.anotar(c, "Instalada")
            else -> {
                val msg = i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                // 🛡️ VERIFICATION_FAILURE: Play Protect no dejó instalar por la vía rápida (pasa en TCL y otros).
                //    Se abre el instalador normal de Android, que sí deja "Instalar de todos modos".
                if (msg.contains("VERIFICATION", true) && Actualizador.instalarConAndroid(c)) { Actualizador.anotar(c, "Play Protect bloqueó: se abre el instalador de Android"); return }
                Actualizador.anotar(c, "Falló la instalación: $msg"); if (i.getBooleanExtra("automatica", false)) Actualizador.avisarLista(c) else Toast.makeText(c, "No se pudo instalar: " + (i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""), Toast.LENGTH_LONG).show() }
        }
    }
}


class ActualizacionJob : android.app.job.JobService() {
    override fun onStartJob(params: android.app.job.JobParameters): Boolean {
        Api.iniciar(this)
        Actualizador.revisarEnFondo(applicationContext, terminado = { jobFinished(params, false) })
        return true
    }
    override fun onStopJob(params: android.app.job.JobParameters): Boolean = true
}
