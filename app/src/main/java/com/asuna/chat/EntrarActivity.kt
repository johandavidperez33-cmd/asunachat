package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ScrollView

/** Entrar o crear cuenta (usuario + contraseña). */
class EntrarActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        var registro = false
        val col = Ui.columna(this, 28).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val logo = android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_app) }
        col.addView(logo, android.widget.LinearLayout.LayoutParams(Ui.dp(this, 90), Ui.dp(this, 90)))
        col.addView(Ui.texto(this, "AsunaChat", 30f, Ui.ROSA, true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 12), 0, 0) })
        val sub = Ui.texto(this, "Entra a tu cuenta", 15f, Ui.GRIS).apply { gravity = Gravity.CENTER }
        col.addView(sub)

        val usuario = Ui.campo(this, "Usuario").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val nombre = Ui.campo(this, "Tu nombre (el que ven los demás)")
        val clave = Ui.campo(this, "Contraseña (mínimo 6)").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val servidor = Ui.campo(this, "Servidor").apply { setText(Api.servidor); textSize = 13f }
        for (v in listOf(usuario, nombre, clave)) { col.addView(v); Ui.margen(v, this, arriba = 12) }
        nombre.visibility = android.view.View.GONE

        val entrar = Ui.boton(this, "Entrar") {
            val u = usuario.text.toString().trim(); val c = clave.text.toString()
            if (u.isEmpty() || c.isEmpty()) { Ui.aviso(this, "Escribe usuario y contraseña"); return@boton }
            Api.servidor = servidor.text.toString().ifBlank { Api.SERVIDOR_POR_DEFECTO }
            enFondo({
                if (registro) Api.post("/api/registro", "usuario" to u, "nombre" to nombre.text.toString().trim(), "clave" to c)
                else Api.post("/api/entrar", "usuario" to u, "clave" to c)
            }) { r ->
                Api.token = r.getString("token"); Api.yo = r.getJSONObject("yo")
                startActivity(Intent(this, MainActivity::class.java)); finish()
            }
        }
        col.addView(entrar); Ui.margen(entrar, this, arriba = 20)
        val cambiar = Ui.texto(this, "¿No tienes cuenta? Crear una", 14f, Ui.ROSA).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 16), 0, Ui.dp(context, 24)) }
        cambiar.setOnClickListener {
            registro = !registro
            nombre.visibility = if (registro) android.view.View.VISIBLE else android.view.View.GONE
            entrar.text = if (registro) "Crear cuenta" else "Entrar"
            sub.text = if (registro) "Crea tu cuenta gratis" else "Entra a tu cuenta"
            cambiar.text = if (registro) "¿Ya tienes cuenta? Entrar" else "¿No tienes cuenta? Crear una"
        }
        col.addView(cambiar)
        // El servidor ya viene puesto. Oculto: mantener presionado el logo lo muestra (para pruebas, "local" = modo prueba)
        val avisoServ = Ui.texto(this, "Servidor  (\"local\" = modo prueba dentro del celular, sin internet)", 12f, Ui.GRIS)
        avisoServ.visibility = android.view.View.GONE; servidor.visibility = android.view.View.GONE
        col.addView(avisoServ); col.addView(servidor)
        logo.setOnLongClickListener { avisoServ.visibility = android.view.View.VISIBLE; servidor.visibility = android.view.View.VISIBLE; true }
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
