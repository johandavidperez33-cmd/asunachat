package com.asuna.chat

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ScrollView
import androidx.credentials.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class EntrarActivity : androidx.activity.ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        var registro = false
        val col = Ui.columna(this, 28).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val logo = android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_app) }
        col.addView(
            logo,
            android.widget.LinearLayout.LayoutParams(Ui.dp(this, 90), Ui.dp(this, 90)),
        )
        col.addView(
            Ui.texto(this, "AsunaChat", 30f, Ui.ROSA, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(context, 12), 0, 0)
            }
        )
        val sub =
            Ui.texto(this, "Entra a tu cuenta", 15f, Ui.GRIS).apply { gravity = Gravity.CENTER }
        col.addView(sub)

        val usuario =
            Ui.campo(this, "Usuario, número de teléfono o correo").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
        val nombre = Ui.campo(this, "Tu nombre (el que ven los demás)")
        // 📱 Número con código de país (como WhatsApp). Una cuenta por número.
        val telefono =
            Ui.campo(this, "Tu número, ej. +57 300 123 4567").apply {
                inputType = InputType.TYPE_CLASS_PHONE
                setText("+57 ")
            }
        // 📧 Correo obligatorio: sirve para entrar y para recuperar la contraseña si se olvida
        val correo =
            Ui.campo(this, "Tu correo, ej. nombre@gmail.com").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            }
        val clave =
            Ui.campo(this, "Contraseña (mínimo 6)").apply {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        val servidor =
            Ui.campo(this, "Servidor").apply {
                setText(Api.servidor)
                textSize = 13f
            }
        for (v in listOf(usuario, telefono, nombre, correo, clave)) {
            col.addView(v)
            Ui.margen(v, this, arriba = 12)
        }
        nombre.visibility = android.view.View.GONE
        telefono.visibility = android.view.View.GONE
        correo.visibility = android.view.View.GONE

        val gestor = CredentialManager.create(this)
        val guardar =
            android.widget.CheckBox(this).apply {
                text = "Guardar en mi gestor de contraseñas"
                setTextColor(Ui.TEXTO)
            }
        clave.isSaveEnabled = false
        col.addView(guardar)
        // Entra a la app (y guarda la contraseña en el gestor si se pidió)
        fun seguir(u: String, c: String) {
            lifecycleScope.launch {
                if (guardar.isChecked && Api.servidor == Api.SERVIDOR_POR_DEFECTO) {
                    try {
                        gestor.createCredential(this@EntrarActivity, CreatePasswordRequest(u, c))
                    } catch (_: androidx.credentials.exceptions.CreateCredentialException) {
                        Ui.aviso(this@EntrarActivity, "Se inició sesión sin guardar la contraseña")
                    }
                }
                startActivity(Intent(this@EntrarActivity, MainActivity::class.java))
                finish()
            }
        }
        val entrar =
            Ui.boton(this, "Entrar") {
                val u = usuario.text.toString().trim()
                val c = clave.text.toString()
                if (u.isEmpty() || c.isEmpty()) {
                    Ui.aviso(
                        this,
                        if (registro) "Escribe usuario y contraseña"
                        else "Escribe tu usuario, número o correo y la contraseña",
                    )
                    return@boton
                }
                val tel = telefono.text.toString().trim()
                if (registro && tel.count { it.isDigit() } < 8) {
                    Ui.aviso(this, "Escribe tu número de teléfono con el código de país")
                    return@boton
                }
                if (registro && !android.util.Patterns.EMAIL_ADDRESS.matcher(correo.text.toString().trim()).matches()) {
                    Ui.aviso(this, "Escribe tu correo, ej. nombre@gmail.com")
                    return@boton
                }
                Api.servidor = servidor.text.toString().ifBlank { Api.SERVIDOR_POR_DEFECTO }
                enFondo({
                    if (registro)
                        Api.post(
                            "/api/registro",
                            "usuario" to u,
                            "nombre" to nombre.text.toString().trim(),
                            "clave" to c,
                            "telefono" to tel,
                            "correo" to correo.text.toString().trim(),
                        )
                    else Api.post("/api/entrar", "usuario" to u, "clave" to c)
                }) { r ->
                    Api.token = r.getString("token")
                    Api.yo = r.getJSONObject("yo")
                    clave.text.clear()
                    // 🔑 Al crear la cuenta se muestra el código de recuperación antes de seguir
                    val codigoRec = r.optString("codigoRecuperacion")
                    if (codigoRec.isNotEmpty()) Recuperacion.mostrarCodigo(this, codigoRec) { seguir(u, c) }
                    else seguir(u, c)
                }
            }
        col.addView(entrar)
        Ui.margen(entrar, this, arriba = 20)
        // 🔑 ¿Olvidaste tu contraseña? → código al correo o código de recuperación
        val olvide =
            Ui.texto(this, "¿Olvidaste tu contraseña?", 14f, Ui.GRIS).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(context, 14), 0, 0)
                setOnClickListener {
                    Api.servidor = servidor.text.toString().ifBlank { Api.SERVIDOR_POR_DEFECTO }
                    Recuperacion.olvide(this@EntrarActivity, usuario.text.toString().trim()) { r ->
                        Api.token = r.getString("token")
                        Api.yo = r.getJSONObject("yo")
                        startActivity(Intent(this@EntrarActivity, MainActivity::class.java))
                        finish()
                    }
                }
            }
        col.addView(olvide)
        val cambiar =
            Ui.texto(this, "¿No tienes cuenta? Crear una", 14f, Ui.ROSA).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(context, 16), 0, Ui.dp(context, 24))
            }
        cambiar.setOnClickListener {
            registro = !registro
            nombre.visibility = if (registro) android.view.View.VISIBLE else android.view.View.GONE
            telefono.visibility = nombre.visibility
            correo.visibility = nombre.visibility
            olvide.visibility = if (registro) android.view.View.GONE else android.view.View.VISIBLE
            usuario.hint = if (registro) "Usuario (ej. juan_23)" else "Usuario, número de teléfono o correo"
            entrar.text = if (registro) "Crear cuenta" else "Entrar"
            sub.text = if (registro) "Crea tu cuenta gratis" else "Entra a tu cuenta"
            cambiar.text =
                if (registro) "¿Ya tienes cuenta? Entrar" else "¿No tienes cuenta? Crear una"
        }
        col.addView(cambiar)
        col.addView(
            Ui.boton(this, "Usar contraseña guardada", false) {
                if (registro || servidor.text.toString().trim() != Api.SERVIDOR_POR_DEFECTO) {
                    Ui.aviso(this, "Usa el inicio de sesión con el servidor oficial")
                    return@boton
                }
                lifecycleScope.launch {
                    try {
                        val solicitud = GetCredentialRequest(listOf(GetPasswordOption()))
                        val cred =
                            gestor.getCredential(this@EntrarActivity, solicitud).credential
                                as? PasswordCredential
                        if (
                            cred != null &&
                                !registro &&
                                servidor.text.toString().trim() == Api.SERVIDOR_POR_DEFECTO
                        ) {
                            usuario.setText(cred.id)
                            clave.setText(cred.password)
                            guardar.isChecked = false
                            entrar.performClick()
                        }
                    } catch (_: androidx.credentials.exceptions.GetCredentialException) {
                        Ui.aviso(
                            this@EntrarActivity,
                            "Sin credencial seleccionada. Puedes entrar manualmente.",
                        )
                    }
                }
            }
        )
        // El servidor ya viene puesto. Oculto: mantener presionado el logo lo muestra (para
        // pruebas, "local" = modo prueba)
        val avisoServ =
            Ui.texto(
                this,
                "Servidor  (\"local\" = modo prueba dentro del celular, sin internet)",
                12f,
                Ui.GRIS,
            )
        avisoServ.visibility = android.view.View.GONE
        servidor.visibility = android.view.View.GONE
        col.addView(avisoServ)
        col.addView(servidor)
        logo.setOnLongClickListener {
            avisoServ.visibility = android.view.View.VISIBLE
            servidor.visibility = android.view.View.VISIBLE
            true
        }
        setContentView(ScrollView(this).apply { addView(col) })
        Actualizador.revisar(this)
    }
}
