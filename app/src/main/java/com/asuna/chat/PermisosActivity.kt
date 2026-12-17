package com.asuna.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity

/**
 * 🔐 Pantalla obligatoria de permisos: la app NO abre hasta aceptar todos
 * (notificaciones, micrófono, cámara, contactos y fotos).
 * Si alguno se negó "para siempre", el botón lleva a los ajustes de la app para activarlo a mano.
 */
class PermisosActivity : android.app.Activity() {
    companion object {
        fun necesarios(): List<String> = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.POST_NOTIFICATIONS); add(Manifest.permission.READ_MEDIA_IMAGES) }
            else add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        fun faltan(c: Context) = necesarios().filter { c.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        fun todosListos(c: Context) = faltan(c).isEmpty()
    }

    private var intentos = 0

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val col = Ui.columna(this, 28).apply { gravity = Gravity.CENTER }
        col.addView(Ui.texto(this, "🔐 Permisos necesarios", 24f, Ui.ROSA, true).apply { gravity = Gravity.CENTER })
        col.addView(Ui.texto(this, "Para usar AsunaChat debes aceptar TODOS los permisos:\n\n" +
            "🔔 Notificaciones (mensajes y llamadas)\n🎤 Micrófono (audios y llamadas)\n📷 Cámara (fotos y videollamadas)\n" +
            "👥 Contactos (encontrar a tus amigos)\n🖼️ Fotos (enviar imágenes)", 15f).apply { setPadding(0, Ui.dp(context, 16), 0, Ui.dp(context, 20)) })
        col.addView(Ui.boton(this, "Aceptar permisos") { pedir() })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        if (todosListos(this)) seguir()
    }

    private fun pedir() {
        val f = faltan(this)
        if (f.isEmpty()) { seguir(); return }
        // Si ya se pidió y Android no vuelve a mostrar la ventana, se va a los ajustes de la app
        if (intentos > 0 && f.none { shouldShowRequestPermissionRationale(it) }) {
            Ui.aviso(this, "Activa todos los permisos en «Permisos» y vuelve")
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Exception) { }
            return
        }
        intentos++
        requestPermissions(f.toTypedArray(), 7)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (todosListos(this)) seguir() else Ui.aviso(this, "Debes aceptar todos los permisos para entrar")
    }

    private fun seguir() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finishAffinity() }   // sin permisos no se entra: atrás cierra la app
}
