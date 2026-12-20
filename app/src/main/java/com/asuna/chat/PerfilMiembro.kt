package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * 👤 Perfil de alguien del grupo (al tocar su foto en el chat o en la lista de miembros).
 * Desde aquí se le escribe por privado (sin solicitud, porque comparten el grupo) o se le manda una solicitud con mensaje.
 */
object PerfilMiembro {
    fun abrir(a: Activity, persona: JSONObject, grupoId: Int) {
        if (persona.optInt("id") == 0 || persona.optInt("id") == Api.miId) return
        val nombre = persona.optString("nombre").ifEmpty { persona.optString("usuario") }
        val foto = persona.optString("foto").takeIf { it.isNotBlank() && it != "null" }
        var d: android.app.Dialog? = null
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(Ui.avatar(a, 110, nombre, foto).apply {
            contentDescription = "Foto de $nombre"
            setOnClickListener { if (foto != null) a.startActivity(Intent(a, FotoActivity::class.java).putExtra("foto", foto)) else Ui.aviso(a, "Sin foto de perfil") }
        }, LinearLayout.LayoutParams(Ui.dp(a, 110), Ui.dp(a, 110)))
        col.addView(Ui.texto(a, "", 21f, Ui.TEXTO, true).apply { text = Ui.conInsignia(a, nombre, persona, 21f); gravity = Gravity.CENTER; setPadding(0, Ui.dp(a, 12), 0, 0) },
            LinearLayout.LayoutParams(-1, -2))
        if (persona.optString("usuario").isNotEmpty())
            col.addView(Ui.texto(a, "@" + persona.optString("usuario"), 14f, Ui.GRIS).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        persona.optString("info").takeIf { it.isNotBlank() && it != "null" }?.let { info ->
            col.addView(Ui.texto(a, info, 14f, 0xFFCFCFD4.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(a, 8), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
        }
        val lp = { arriba: Int -> LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(a, arriba) } }
        col.addView(Ui.boton(a, "💬  Enviar mensaje") { d?.dismiss(); escribir(a, persona, grupoId) }, lp(18))
        col.addView(Ui.boton(a, "✉️  Enviar solicitud", principal = false) { d?.dismiss(); solicitud(a, persona) }, lp(10))
        d = Ui.dialogo(a, "Perfil", col, null, "Cerrar")
    }

    /** Abre (o crea) el chat privado. Desde un grupo compartido no hace falta solicitud; si es de WhatsApp, sale por WhatsApp. */
    fun escribir(a: Activity, persona: JSONObject, grupoId: Int) {
        a.enFondo({
            val c = Api.post("/api/privado", "usuario" to persona.optString("usuario"),
                "usuario_id" to persona.optInt("id"), "grupo_id" to grupoId).getJSONObject("chat")
            if (c.optJSONObject("otro")?.optInt("id") != persona.optInt("id")) throw Api.Error(409, "Actualiza los miembros del grupo")
            c.optInt("id")
        }) { a.startActivity(Intent(a, ChatActivity::class.java).putExtra("chat", it)) }
    }

    /** Solicitud de mensaje con texto, para quien todavía no es tu contacto. */
    fun solicitud(a: Activity, persona: JSONObject) {
        val nombre = persona.optString("nombre").ifEmpty { persona.optString("usuario") }
        Ui.pedirTexto(a, "Solicitud para $nombre", "Escribe tu mensaje…", boton = "Enviar",
            subtitulo = "Le llega como solicitud; si la acepta, quedan como contactos") { texto ->
            if (texto.isBlank()) { Ui.aviso(a, "Escribe un mensaje"); return@pedirTexto }
            a.enFondo({
                try { Api.post("/api/solicitudes-mensaje", "para" to persona.optInt("id"), "texto" to texto.trim()); "✉️ Solicitud enviada" }
                catch (e: Api.Error) {
                    when (e.codigo) {
                        403 -> "No hace falta solicitud: toca «Enviar mensaje»"
                        409 -> "Ya hay una solicitud pendiente con $nombre"
                        else -> throw e
                    }
                }
            }) { Ui.aviso(a, it) }
        }
    }
}
