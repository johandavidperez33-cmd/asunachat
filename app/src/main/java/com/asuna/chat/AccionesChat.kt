package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import org.json.JSONObject

/** Acciones de un chat que se usan desde el menú ⋮ y desde la Info (silenciar, vaciar, archivar, bloquear, borrar). */
object AccionesChat {
    private fun prefs(a: Activity) = a.getSharedPreferences("asunachat", Activity.MODE_PRIVATE)
    private fun set(a: Activity, clave: String) = (prefs(a).getStringSet(clave, emptySet()) ?: emptySet()).toMutableSet()
    fun esta(a: Activity, clave: String, id: Int) = id.toString() in set(a, clave)
    fun alternar(a: Activity, clave: String, id: Int): Boolean {
        val s = set(a, clave); val ahora = s.add(id.toString()); if (!ahora) s.remove(id.toString())
        prefs(a).edit().putStringSet(clave, s).apply(); return ahora
    }

    /** Hasta qué mensaje se vació el chat (solo en este celular). */
    fun vaciadoHasta(a: Activity, id: Int) = prefs(a).getInt("vaciado_$id", 0)
    fun vaciar(a: Activity, id: Int, listo: () -> Unit) {
        AlertDialog.Builder(a).setMessage("¿Vaciar este chat? Los mensajes se borran solo de tu celular.").setPositiveButton("Vaciar") { _, _ ->
            a.enFondo({ Api.get("/api/chats/$id/mensajes").getJSONArray("mensajes") }) { ms ->
                val ult = (0 until ms.length()).maxOfOrNull { ms.getJSONObject(it).optInt("id") } ?: 0
                prefs(a).edit().putInt("vaciado_$id", ult).apply(); Ui.aviso(a, "🧹 Chat vaciado"); listo()
            }
        }.setNegativeButton("Cancelar", null).show()
    }

    fun silenciar(a: Activity, id: Int) = Ui.aviso(a, if (alternar(a, "silenciadosChats", id)) "🔕 Silenciado" else "🔔 Notificaciones activadas")
    fun archivar(a: Activity, id: Int) = Ui.aviso(a, if (alternar(a, "archivados", id)) "🗄️ Chat archivado" else "📤 Desarchivado")

    fun bloquear(a: Activity, otro: JSONObject, listo: () -> Unit) {
        val ya = otro.optBoolean("bloqueado")
        AlertDialog.Builder(a).setMessage(if (ya) "¿Desbloquear a ${otro.optString("nombre")}?" else "¿Bloquear a ${otro.optString("nombre")}? No podrán escribirse hasta que lo desbloquees.")
            .setPositiveButton(if (ya) "Desbloquear" else "Bloquear") { _, _ ->
                a.enFondo({ Api.post("/api/bloquear", "usuario_id" to otro.optInt("id"), "bloquear" to !ya) }) {
                    Ui.aviso(a, if (ya) "✅ Desbloqueado" else "🚫 Bloqueado"); listo()
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    /** 🚩 Reportar persona o grupo con un motivo. */
    fun reportar(a: Activity, tipo: String, id: Int, nombre: String) {
        val motivos = listOf("Spam o publicidad", "Acoso o amenazas", "Contenido inapropiado", "Se hace pasar por otra persona", "Estafa o fraude", "Otro")
        val titulo = "🚩 Reportar " + when (tipo) { "grupo" -> "el grupo $nombre"; "mensaje" -> nombre; else -> "a $nombre" }
        Ui.elegir(a, titulo, motivos.map { it to null }, -1, subtitulo = "Tu reporte es privado: solo lo ve el equipo de AsunaChat") { i ->
            a.enFondo({ Api.post("/api/reportar", "tipo" to tipo, "id" to id, "motivo" to motivos[i]) }) { Ui.aviso(a, "🚩 Reporte enviado. Gracias") }
        }
    }

    fun eliminar(a: Activity, id: Int) {
        AlertDialog.Builder(a).setMessage("¿Eliminar este chat de tu lista?").setPositiveButton("Eliminar") { _, _ ->
            val s = set(a, "ocultos"); s.removeAll { it.substringBefore(':') == id.toString() }; s.add("$id:" + System.currentTimeMillis())
            prefs(a).edit().putStringSet("ocultos", s).apply()
            a.startActivity(Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); a.finish()
        }.setNegativeButton("Cancelar", null).show()
    }

    /** Menú flotante oscuro con íconos (reemplaza el menú gris del sistema). */
    class Op(val icono: Int, val texto: String, val rojo: Boolean = false, val hacer: () -> Unit)
    fun menu(a: Activity, ancla: View, ops: List<Op>) {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6))
            background = Ui.fondo(0xF01C1C1E.toInt(), Ui.dp(a, 16).toFloat()).apply { setStroke(1, 0x22FFFFFF) }
            elevation = 24f
        }
        val pw = PopupWindow(col, Ui.dp(a, 236), -2, true).apply { elevation = 24f; isOutsideTouchable = true; animationStyle = android.R.style.Animation_Dialog }
        ops.forEachIndexed { i, o ->
            if (i > 0 && o.rojo && !ops[i - 1].rojo) col.addView(View(a).apply { setBackgroundColor(0x1AFFFFFF) }, LinearLayout.LayoutParams(-1, 1).apply { setMargins(0, Ui.dp(a, 4), 0, Ui.dp(a, 4)) })
            val color = if (o.rojo) Ui.ROJO else Color.WHITE
            col.addView(Ui.fila(a).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(a, 16), Ui.dp(a, 11), Ui.dp(a, 16), Ui.dp(a, 11))
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, null)
                addView(Ui.icono(a, o.icono, color, 20).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)) })
                addView(Ui.texto(a, o.texto, 15f, color).apply { setPadding(Ui.dp(a, 14), 0, 0, 0) })
                setOnClickListener { pw.dismiss(); o.hacer() }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        pw.showAsDropDown(ancla, -Ui.dp(a, 196), -Ui.dp(a, 4))
    }
}
