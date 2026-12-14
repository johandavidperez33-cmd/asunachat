package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/** Info del chat: perfil del otro, o datos del grupo (miembros, admins, enlace, salir). */
class InfoChatActivity : Activity() {
    private var chatId = 0
    private lateinit var col: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        chatId = intent.getIntExtra("chat", 0)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(Ui.barra(this, "Info").first)
        col = Ui.columna(this, 20).apply { gravity = Gravity.CENTER_HORIZONTAL }
        raiz.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        cargar()
    }

    private fun cargar(): Unit = enFondo({ Api.get("/api/chats/$chatId") }) { r -> pintar(r) }

    private fun pintar(r: JSONObject) {
        col.removeAllViews()
        val chat = r.getJSONObject("chat")
        val grupo = chat.optString("tipo") == "grupo"
        val admin = chat.optString("rol") == "admin"
        val av = Ui.avatar(this, 110, chat.optString("nombre"), chat.optString("foto").ifEmpty { null })
        if (grupo && admin) av.setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 6) }
        col.addView(av)
        col.addView(Ui.texto(this, chat.optString("nombre"), 24f, negrita = true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 12), 0, 0) })

        if (!grupo) {
            val o = chat.optJSONObject("otro") ?: return
            col.addView(Ui.texto(this, "@" + o.optString("usuario"), 15f, Ui.GRIS))
            if (o.optString("info").isNotEmpty()) col.addView(Ui.texto(this, o.optString("info"), 15f).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 14), 0, 0) })
            return
        }
        col.addView(Ui.texto(this, "Grupo · ${chat.optInt("miembros")} miembros", 14f, Ui.GRIS))

        if (admin) {
            val cambiar = Ui.boton(this, "✏️ Cambiar nombre", false) {
                val c = Ui.campo(this, "Nombre del grupo").apply { setText(chat.optString("nombre")) }
                AlertDialog.Builder(this).setView(Ui.columna(this).apply { addView(c) }).setPositiveButton("Guardar") { _, _ ->
                    enFondo({ Api.post("/api/chats/$chatId/nombre", "nombre" to c.text.toString()) }) { cargar() }
                }.setNegativeButton("Cancelar", null).show()
            }
            col.addView(cambiar); Ui.margen(cambiar, this, arriba = 16)

            val enlace = "asunachat://unirse/" + r.optString("invitacion")
            col.addView(Ui.texto(this, "🔗 Enlace de invitación", 15f, Ui.ROSA, true).apply { setPadding(0, Ui.dp(context, 20), 0, Ui.dp(context, 4)) })
            col.addView(Ui.texto(this, enlace, 13f, Ui.GRIS).apply { setTextIsSelectable(true) })
            val fila = Ui.fila(this).apply { gravity = Gravity.CENTER }
            fila.addView(Ui.boton(this, "Copiar", false) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("enlace", enlace)); Ui.aviso(this, "Enlace copiado")
            })
            fila.addView(Ui.boton(this, "Compartir", false) {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Únete a mi grupo \"${chat.optString("nombre")}\" en AsunaChat:\n$enlace"), "Compartir enlace"))
            }.also { Ui.margen(it, this, izq = 8, ancho = -2) })
            fila.addView(Ui.boton(this, "Cambiar", false) {
                AlertDialog.Builder(this).setMessage("El enlace viejo dejará de servir. ¿Cambiarlo?").setPositiveButton("Sí") { _, _ ->
                    enFondo({ Api.post("/api/chats/$chatId/invitacion") }) { cargar() }
                }.setNegativeButton("No", null).show()
            }.also { Ui.margen(it, this, izq = 8, ancho = -2) })
            col.addView(fila); Ui.margen(fila, this, arriba = 8)

            val agregar = Ui.boton(this, "➕ Agregar persona") {
                val c = Ui.campo(this, "Usuario (sin @)")
                AlertDialog.Builder(this).setTitle("Agregar al grupo").setView(Ui.columna(this).apply { addView(c) }).setPositiveButton("Agregar") { _, _ ->
                    enFondo({ Api.post("/api/chats/$chatId/agregar", "usuario" to c.text.toString().trim().removePrefix("@")) }) { cargar() }
                }.setNegativeButton("Cancelar", null).show()
            }
            col.addView(agregar); Ui.margen(agregar, this, arriba = 18)
        }

        col.addView(Ui.texto(this, "Miembros", 15f, Ui.ROSA, true).apply { setPadding(0, Ui.dp(context, 22), 0, Ui.dp(context, 6)) }, LinearLayout.LayoutParams(-1, -2))
        val ms = r.getJSONArray("miembros")
        for (i in 0 until ms.length()) {
            val m = ms.getJSONObject(i)
            val f = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
            f.addView(Ui.avatar(this, 42, m.optString("nombre"), m.optString("foto").ifEmpty { null }))
            val yo = m.optInt("id") == Api.miId
            f.addView(Ui.texto(this, "  " + (if (yo) "Tú" else m.optString("nombre")) + "  ·  @" + m.optString("usuario"), 15f), LinearLayout.LayoutParams(0, -2, 1f))
            if (m.optString("rol") == "admin") f.addView(Ui.texto(this, "Admin", 12f, Ui.VERDE, true))
            if (admin && !yo) f.setOnClickListener { opcionesMiembro(m) }
            col.addView(f, LinearLayout.LayoutParams(-1, -2))
        }

        val salir = Ui.boton(this, "🚪 Salir del grupo", false) {
            AlertDialog.Builder(this).setMessage("¿Salir de \"${chat.optString("nombre")}\"?").setPositiveButton("Salir") { _, _ ->
                enFondo({ Api.post("/api/chats/$chatId/salir") }) {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish()
                }
            }.setNegativeButton("Cancelar", null).show()
        }
        salir.setTextColor(Ui.ROJO)
        col.addView(salir); Ui.margen(salir, this, arriba = 24)
    }

    private fun opcionesMiembro(m: JSONObject) {
        val esAdmin = m.optString("rol") == "admin"
        val items = arrayOf(if (esAdmin) "Quitar de admin" else "⭐ Hacer admin", "🚫 Expulsar")
        AlertDialog.Builder(this).setTitle(m.optString("nombre")).setItems(items) { _, i ->
            if (i == 0) enFondo({ Api.post("/api/chats/$chatId/admin", "usuario_id" to m.optInt("id"), "admin" to !esAdmin) }) { cargar() }
            else AlertDialog.Builder(this).setMessage("¿Expulsar a ${m.optString("nombre")}?").setPositiveButton("Expulsar") { _, _ ->
                enFondo({ Api.post("/api/chats/$chatId/expulsar", "usuario_id" to m.optInt("id")) }) { cargar() }
            }.setNegativeButton("Cancelar", null).show()
        }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req == 6 && res == RESULT_OK) enFondo({
            val b64 = Ui.fotoEnBase64(this, uri, 640) ?: throw Api.Error(0, "No pude leer esa foto")
            Api.post("/api/chats/$chatId/foto", "foto" to b64)
        }) { cargar() }
    }
}
