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

    internal fun descargar(url: String, timeoutLectura: Int = 30000): HttpURLConnection {
        var direccion = url
        repeat(5) { // GitHub redirige a otro servidor para las descargas
            val con = URL(direccion).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.connectTimeout = 15000
            con.readTimeout = timeoutLectura
            val codigo = con.responseCode
            if (codigo in 300..399) {
                direccion = con.getHeaderField("Location") ?: throw IllegalStateException("redirección sin destino")
                con.disconnect()
            } else {
                if (codigo != 200) throw IllegalStateException("error $codigo")
                return con
            }
        }
        throw IllegalStateException("demasiadas redirecciones")
    }

    /** Llamar al abrir la app. avisarSiNoHay = true cuando el usuario lo pide a mano. */
    fun revisar(act: Activity, avisarSiNoHay: Boolean = false) {
        Thread {
            try {
                val texto = descargar(BASE + "version.json").inputStream.bufferedReader().use { it.readText() }
                val remota = JSONObject(texto)
                val version = remota.optInt("version", 0)
                if (version > BuildConfig.VERSION_CODE) {
                    act.runOnUiThread { preguntar(act, remota.optString("nombre", version.toString())) }
                } else if (avisarSiNoHay) {
                    act.runOnUiThread { Toast.makeText(act, "Ya tienes la última versión (${BuildConfig.VERSION_NAME})", Toast.LENGTH_SHORT).show() }
                }
            } catch (e: Exception) {
                if (avisarSiNoHay) act.runOnUiThread {
                    Toast.makeText(act, "No pude revisar actualizaciones: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun preguntar(act: Activity, nombre: String) {
        if (act.isFinishing) return
        AlertDialog.Builder(act)
            .setTitle("Actualización de AsunaChat")
            .setMessage("Hay una versión nueva ($nombre). Tienes la ${BuildConfig.VERSION_NAME}.\n¿Actualizar ahora? No se borra nada.")
            .setPositiveButton("Actualizar") { _, _ -> instalar(act) }
            .setNegativeButton("Después", null)
            .show()
    }

    private fun instalar(act: Activity) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(act, "Activa \"Permitir de esta fuente\" para AsunaChat y vuelve a intentar", Toast.LENGTH_LONG).show()
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            return
        }
        // Ventana con barra de progreso
        val barra = android.widget.ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val texto = Ui.texto(act, "Conectando…", 14f, Ui.GRIS)
        val col = Ui.columna(act, 22).apply { addView(Ui.texto(act, "⬇️ Descargando AsunaChat", 17f, android.graphics.Color.WHITE, true)); addView(barra, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(act, 14) }); addView(texto) }
        val dialogo = AlertDialog.Builder(act).setView(col).setCancelable(false).show()
        Thread {
            try {
                val con = descargar(BASE + "asunachat.apk", 120000)
                val total = con.contentLengthLong
                val pi = act.packageManager.packageInstaller
                val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (total > 0) params.setSize(total)
                val id = pi.createSession(params)
                pi.openSession(id).use { sesion ->
                    sesion.openWrite("asunachat.apk", 0, if (total > 0) total else -1).use { salida ->
                        con.inputStream.use { entrada ->
                            val buf = ByteArray(64 * 1024); var leido = 0L; var ultimo = -1
                            while (true) {
                                val n = entrada.read(buf); if (n < 0) break
                                salida.write(buf, 0, n); leido += n
                                val pct = if (total > 0) (leido * 100 / total).toInt() else -1
                                if (pct != ultimo) { ultimo = pct; act.runOnUiThread {
                                    barra.isIndeterminate = pct < 0; if (pct >= 0) barra.progress = pct
                                    texto.text = (if (pct >= 0) "$pct %  ·  " else "") + String.format("%.1f", leido / 1048576.0) + (if (total > 0) " de " + String.format("%.1f", total / 1048576.0) else "") + " MB"
                                } }
                            }
                        }
                        sesion.fsync(salida)
                    }
                    act.runOnUiThread { barra.isIndeterminate = true; texto.text = "Instalando…" }
                    val intento = Intent(act, InstaladorReceiver::class.java)
                    val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
                    sesion.commit(android.app.PendingIntent.getBroadcast(act, id, intento, flags).intentSender)
                }
                act.runOnUiThread { act.window.decorView.postDelayed({ try { dialogo.dismiss() } catch (_: Exception) {} }, 1500) }
            } catch (e: Exception) {
                act.runOnUiThread { try { dialogo.dismiss() } catch (_: Exception) {}; Toast.makeText(act, "No pude actualizar: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }
}

/** Recibe la respuesta del instalador: si Android pide confirmar, muestra su ventana. */
class InstaladorReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: android.content.Context, i: Intent) {
        when (i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)) {
            android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmar = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                c.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            android.content.pm.PackageInstaller.STATUS_SUCCESS -> {}
            else -> Toast.makeText(c, "No se pudo instalar: " + (i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""), Toast.LENGTH_LONG).show()
        }
    }
}
