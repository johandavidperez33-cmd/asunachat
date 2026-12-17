package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.widget.LinearLayout

/** ✨ Asuna IA en el chat, 💾 exportar chats y copias, 📲 invitar amigos. */
object Extras {
    // ---------- ✨ Asuna IA dentro del chat (solo la ve quien la pide) ----------
    fun menuIA(a: Activity, chatId: Int, textoEscrito: () -> String, ponerTexto: (String) -> Unit) {
        Ui.elegir(a, "✨ Asuna IA", listOf(
            "📝 Resumir el chat" to "Lo importante de los últimos mensajes",
            "💡 Sugerir respuesta" to "Una respuesta que puedes enviar",
            "✍️ Corregir lo que escribí" to "Ortografía y redacción"), -1, "Solo tú ves lo que responde la IA") { i ->
            val accion = listOf("resumir", "responder", "corregir")[i]
            val escrito = textoEscrito().trim()
            if (accion == "corregir" && escrito.isEmpty()) { Ui.aviso(a, "Primero escribe tu mensaje en la caja de texto"); return@elegir }
            Ui.aviso(a, "✨ Pensando…")
            a.enFondo({ Api.post("/api/chats/$chatId/ia", "accion" to accion, "texto" to escrito).getString("texto") }) { r ->
                val cuerpo = android.widget.ScrollView(a).apply { addView(Ui.texto(a, r, 15f, Ui.TEXTO).apply { setTextIsSelectable(true) }) }
                if (accion == "resumir") Ui.dialogo(a, "📝 Resumen", cuerpo, "Copiar", "Cerrar", alPrimario = { copiar(a, r) })
                else Ui.dialogo(a, if (accion == "corregir") "✍️ Corregido" else "💡 Sugerencia", cuerpo, "Usar", "Cerrar", alPrimario = { ponerTexto(r) })
            }
        }
    }

    private fun copiar(a: Activity, t: String) {
        a.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("AsunaChat", t))
        Ui.aviso(a, "Copiado")
    }

    // ---------- 💾 Exportar un chat a un archivo .txt (se puede guardar en Drive, correo, etc.) ----------
    fun exportarChat(a: Activity, chatId: Int) {
        Ui.aviso(a, "💾 Preparando la copia…")
        a.enFondo({
            val r = Api.get("/api/chats/$chatId/exportar")
            val carpeta = java.io.File(a.cacheDir, "adjuntos").apply { mkdirs() }
            val limpio = r.optString("nombre").replace(Regex("[^A-Za-z0-9áéíóúñÁÉÍÓÚÑ _-]"), "").trim().ifEmpty { "chat" }
            java.io.File(carpeta, "AsunaChat - $limpio.txt").apply { writeText(r.getString("texto")) }
        }) { f ->
            val uri = androidx.core.content.FileProvider.getUriForFile(a, "${a.packageName}.archivos", f)
            a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Guardar copia del chat"))
        }
    }

    // ---------- 📲 Invitar amigos ----------
    fun invitar(a: Activity) {
        val usuario = Api.yo.optString("usuario")
        val enlace = Api.SERVIDOR_POR_DEFECTO + "/invitar/" + usuario
        val texto = "¡Hola! Te invito a AsunaChat 💬: mensajes, grupos, llamadas, estados, música e IA, gratis.\n\n" +
            "📲 Descárgala aquí: $enlace\n\nCuando entres, búscame como @$usuario"
        a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto), "Invitar a AsunaChat"))
    }

    // ---------- 👑 Copias de seguridad del servidor (solo el owner) ----------
    fun copiasOwner(a: Activity): Unit = a.enFondo({ Api.get("/api/owner/copias").getJSONArray("copias") }) { lista ->
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.texto(a, "El servidor guarda solo una copia al día de todas las cuentas y mensajes (las últimas 7). " +
            "Descarga una de vez en cuando y guárdala en tu PC o en Drive: si el servidor se daña, con ella se recupera todo.", 13f, Ui.GRIS))
        if (lista.length() == 0) col.addView(Ui.texto(a, "Todavía no hay copias.", 14f, Ui.TEXTO).apply { setPadding(0, Ui.dp(a, 12), 0, 0) })
        for (i in 0 until lista.length()) {
            val c = lista.getJSONObject(i); val nombre = c.optString("nombre")
            col.addView(Ui.boton(a, "⬇️ $nombre (${c.optLong("tam") / 1024 / 1024 + 1} MB)", false) { descargar(a, nombre) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(a, 8) })
        }
        Ui.dialogo(a, "💾 Copias de seguridad", android.widget.ScrollView(a).apply { addView(col) }, "Hacer copia ahora", "Cerrar", alPrimario = {
            a.enFondo({ Api.post("/api/owner/copias") }) { Ui.aviso(a, "✅ Copia lista"); copiasOwner(a) }
        })
    }

    private fun descargar(a: Activity, nombre: String) {
        val dm = a.getSystemService(android.app.DownloadManager::class.java)
        dm.enqueue(android.app.DownloadManager.Request(android.net.Uri.parse(Api.servidor + "/api/owner/copias/" + nombre))
            .addRequestHeader("Authorization", "Bearer " + Api.token)
            .setTitle(nombre).setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, nombre))
        Ui.aviso(a, "⬇️ Descargando en la carpeta Descargas…")
    }
}
