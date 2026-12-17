package com.asuna.chat

import android.app.Activity
import android.text.InputType
import android.widget.LinearLayout
import org.json.JSONObject

/** 🔑 Recuperar la cuenta: código de recuperación (se guarda al crear la cuenta) y código por correo. */
object Recuperacion {
    /** Muestra el código de recuperación para que la persona lo guarde. */
    fun mostrarCodigo(a: Activity, codigo: String, listo: () -> Unit = {}) {
        val col = Ui.columna(a, 0)
        col.addView(Ui.texto(a, codigo.uppercase(), 26f, Ui.ROSA, true).apply {
            gravity = android.view.Gravity.CENTER; setTextIsSelectable(true) })
        col.addView(Ui.texto(a, "Si olvidas tu contraseña, con este código puedes poner una nueva. " +
            "Anótalo o tómale captura y guárdalo en un lugar seguro. Sirve una sola vez y no se vuelve a mostrar.", 14f, Ui.GRIS)
            .apply { setPadding(0, Ui.dp(a, 12), 0, 0) })
        col.addView(Ui.boton(a, "📋 Copiar código", false) {
            val cm = a.getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Código AsunaChat", codigo.uppercase()))
            Ui.aviso(a, "Código copiado")
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(a, 12) })
        val d = Ui.dialogo(a, "🔑 Tu código de recuperación", col, "Ya lo guardé", null, alPrimario = listo)
        d.setCancelable(false)
    }

    /** "¿Olvidaste tu contraseña?": pide el código al correo o usa el código de recuperación. */
    fun olvide(a: Activity, datoInicial: String, alEntrar: (JSONObject) -> Unit) {
        Ui.pedirTexto(a, "🔑 Recuperar cuenta", "Usuario, número o correo", datoInicial, "Seguir",
            "Escribe con qué entras a AsunaChat") { t ->
            val dato = t.trim()
            if (dato.isEmpty()) { Ui.aviso(a, "Escribe tu usuario, número o correo"); return@pedirTexto }
            Ui.elegir(a, "¿Cómo quieres recuperarla?", listOf(
                "📧 Enviarme un código al correo" to "Si pusiste tu correo en la cuenta",
                "🔑 Tengo mi código de recuperación" to "El que guardaste al crear la cuenta"), -1) { i ->
                if (i == 0) a.enFondo({ Api.post("/api/recuperar/pedir", "dato" to dato) }) { r ->
                    val correo = r.optString("correo").takeIf { !r.isNull("correo") && it.isNotEmpty() }
                    if (correo == null) Ui.dialogo(a, "📧 Sin correo", Ui.texto(a, "Si esa cuenta tiene correo, ya te llegó un código. " +
                        "Si no te llega en unos minutos (revisa también Spam), usa tu código de recuperación.", 15f, Ui.GRIS), "Entendido", null)
                    pedirCodigoYClave(a, dato, correo?.let { "Te enviamos un código de 6 dígitos a $it" } ?: "Escribe el código de 6 dígitos", true, alEntrar)
                } else pedirCodigoYClave(a, dato, "Escribe tu código de recuperación (ej. ABCD-EFGH-JKMN)", false, alEntrar)
            }
        }
    }

    private fun pedirCodigoYClave(a: Activity, dato: String, sub: String, deCorreo: Boolean, alEntrar: (JSONObject) -> Unit) {
        val col = Ui.columna(a, 0)
        val codigo = Ui.campo(a, if (deCorreo) "Código de 6 dígitos" else "Código de recuperación").apply {
            inputType = if (deCorreo) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val clave = Ui.campo(a, "Contraseña nueva (mínimo 6)").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        col.addView(codigo); col.addView(clave); Ui.margen(clave, a, arriba = 10)
        Ui.dialogo(a, "🔑 Nueva contraseña", col, "Cambiar", "Cancelar", subtitulo = sub, alPrimario = cambiar@{
            val c = clave.text.toString()
            if (c.length < 6) { Ui.aviso(a, "Contraseña: mínimo 6 caracteres"); return@cambiar }
            a.enFondo({ Api.post("/api/recuperar/cambiar", "dato" to dato, "codigo" to codigo.text.toString().trim(), "clave" to c) }) { r ->
                Ui.aviso(a, "✅ Contraseña cambiada")
                val nuevo = r.optString("codigoRecuperacion")
                if (nuevo.isNotEmpty()) mostrarCodigo(a, nuevo) { alEntrar(r) } else alEntrar(r)
            }
        })
    }

    /** Opciones en el perfil: poner correo o sacar un código de recuperación nuevo. */
    fun opcionesPerfil(a: Activity, alCambiar: () -> Unit) {
        val correo = Api.yo.optString("correo").takeIf { !Api.yo.isNull("correo") && it.isNotEmpty() }
        Ui.elegir(a, "🔑 Recuperar cuenta", listOf(
            (if (correo == null) "📧 Agregar correo" else "📧 Cambiar o quitar correo") to (correo ?: "Para recibir un código si olvidas la contraseña"),
            "🔑 Nuevo código de recuperación" to "El código anterior deja de servir"), -1) { i ->
            if (i == 0) {
                val col = Ui.columna(a, 0)
                val campo = Ui.campo(a, "Correo (vacío = quitarlo)").apply { setText(correo ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
                val clave = Ui.campo(a, "Tu contraseña actual").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
                col.addView(campo); col.addView(clave); Ui.margen(clave, a, arriba = 10)
                Ui.dialogo(a, "📧 Correo de recuperación", col, "Guardar", alPrimario = {
                    a.enFondo({ Api.post("/api/yo/correo", "correo" to campo.text.toString().trim(), "clave" to clave.text.toString()).getJSONObject("yo") }) {
                        Api.yo = it; Ui.aviso(a, "Correo guardado"); alCambiar()
                    }
                })
            } else {
                val clave = Ui.campo(a, "Tu contraseña actual").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
                Ui.dialogo(a, "🔑 Nuevo código", clave, "Crear", subtitulo = "Por seguridad, escribe tu contraseña", alPrimario = {
                    a.enFondo({ Api.post("/api/yo/codigo-recuperacion", "clave" to clave.text.toString()) }) { r ->
                        mostrarCodigo(a, r.getString("codigoRecuperacion"))
                    }
                })
            }
        }
    }
}
