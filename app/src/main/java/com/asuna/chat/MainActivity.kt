package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Pantalla principal: pestañas Chats y Estados. */
class MainActivity : Activity() {
    private lateinit var lista: LinearLayout
    private lateinit var tabChats: TextView
    private lateinit var tabEstados: TextView
    private var pestana = 0
    private val oyente: (JSONObject) -> Unit = { e ->
        when (e.optString("tipo")) {
            "mensaje", "leido", "fuera", "borrado", "presencia" -> if (pestana == 0) cargar()
            "estado" -> if (pestana == 1) cargar()
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (!Api.hayCuenta()) { startActivity(Intent(this, EntrarActivity::class.java)); finish(); return }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        val raiz = FrameLayout(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val barra = Ui.fila(this).apply { setBackgroundColor(Ui.PANEL); setPadding(Ui.dp(context, 18), Ui.dp(context, 14), Ui.dp(context, 12), 0) }
        barra.addView(Ui.texto(this, "AsunaChat", 22f, Ui.ROSA, true), LinearLayout.LayoutParams(0, -2, 1f))
        val yo = Api.yo
        barra.addView(Ui.avatar(this, 34, yo.optString("nombre"), yo.optString("foto").ifEmpty { null }).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, PerfilActivity::class.java)) }
        })
        col.addView(barra)
        val tabs = Ui.fila(this).apply { setBackgroundColor(Ui.PANEL) }
        tabChats = pestanaVista("CHATS") { pestana = 0; cargar() }
        tabEstados = pestanaVista("ESTADOS") { pestana = 1; cargar() }
        tabs.addView(tabChats, LinearLayout.LayoutParams(0, -2, 1f)); tabs.addView(tabEstados, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(tabs)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, Ui.dp(context, 90)) }
        col.addView(ScrollView(this).apply { addView(lista) }, LinearLayout.LayoutParams(-1, 0, 1f))
        raiz.addView(col)

        val mas = Ui.texto(this, "+", 30f, Color.WHITE).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.ROSA, Ui.dp(context, 30).toFloat()); elevation = 8f
            setOnClickListener { if (pestana == 0) menuNuevo() else startActivity(Intent(this@MainActivity, NuevoEstadoActivity::class.java)) }
        }
        raiz.addView(mas, FrameLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 24)) })
        setContentView(raiz)
        Eventos.iniciar(this)
        Eventos.escuchar(oyente)
        Actualizador.revisar(this)
    }

    override fun onResume() { super.onResume(); if (Api.hayCuenta()) { Eventos.iniciar(this); cargar() } }
    override fun onDestroy() { super.onDestroy(); Eventos.dejar(oyente) }

    private fun pestanaVista(t: String, accion: () -> Unit) = Ui.texto(this, t, 14f, Ui.GRIS, true).apply {
        gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 14), 0, Ui.dp(context, 12)); setOnClickListener { accion() }
    }

    private fun cargar() {
        tabChats.setTextColor(if (pestana == 0) Ui.ROSA else Ui.GRIS)
        tabEstados.setTextColor(if (pestana == 1) Ui.ROSA else Ui.GRIS)
        if (pestana == 0) enFondo({ Api.get("/api/chats").getJSONArray("chats") }) { pintarChats(it) }
        else enFondo({ Api.get("/api/estados").getJSONArray("estados") }) { pintarEstados(it) }
    }

    private fun pintarChats(chats: JSONArray) {
        if (pestana != 0) return
        lista.removeAllViews()
        if (chats.length() == 0) lista.addView(vacio("Todavía no tienes chats.\nToca + para escribirle a alguien o crear un grupo."))
        for (i in 0 until chats.length()) {
            val c = chats.getJSONObject(i)
            val f = Ui.fila(this).apply { setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 10)) }
            val av = Ui.avatar(this, 50, c.optString("nombre"), c.optString("foto").ifEmpty { null })
            f.addView(av)
            val medio = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 8), 0) }
            val titulo = (if (c.optString("tipo") == "grupo") "👥 " else "") + c.optString("nombre")
            medio.addView(Ui.texto(this, titulo, 16f, negrita = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            val u = c.optJSONObject("ultimo")
            val vista = if (u == null) "" else {
                val mio = u.optJSONObject("de")?.optInt("id") == Api.miId
                val marca = if (mio) (if (u.optInt("id") <= c.optInt("leidoPorTodos")) "✓✓ " else "✓ ") else ""
                val quien = if (c.optString("tipo") == "grupo" && !mio && u.optJSONObject("de") != null) u.getJSONObject("de").optString("nombre") + ": " else ""
                marca + quien + resumen(u)
            }
            medio.addView(Ui.texto(this, vista, 14f, Ui.GRIS).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            f.addView(medio, LinearLayout.LayoutParams(0, -2, 1f))
            val der = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
            val sinLeer = c.optInt("sinLeer")
            der.addView(Ui.texto(this, u?.let { Ui.horaCorta(it.optLong("creado")) } ?: "", 12f, if (sinLeer > 0) Ui.ROSA else Ui.GRIS))
            if (sinLeer > 0) der.addView(Ui.texto(this, "$sinLeer", 12f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; minWidth = Ui.dp(context, 22); background = Ui.fondo(Ui.ROSA, Ui.dp(context, 11).toFloat())
                setPadding(Ui.dp(context, 6), Ui.dp(context, 2), Ui.dp(context, 6), Ui.dp(context, 2))
            })
            f.addView(der)
            f.setOnClickListener { startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", c.optInt("id"))) }
            lista.addView(f)
        }
    }

    private fun pintarEstados(grupos: JSONArray) {
        if (pestana != 1) return
        lista.removeAllViews()
        val tieneMios = (0 until grupos.length()).any { grupos.getJSONObject(it).optBoolean("mio") }
        if (!tieneMios) {
            val yo = Api.yo
            lista.addView(filaEstado(yo.optString("nombre"), yo.optString("foto").ifEmpty { null }, "Mi estado", "Toca para publicar una instantánea", Ui.GRIS) {
                startActivity(Intent(this, NuevoEstadoActivity::class.java))
            })
        }
        var titulo = false
        for (i in 0 until grupos.length()) {
            val g = grupos.getJSONObject(i)
            val u = g.getJSONObject("usuario"); val est = g.getJSONArray("estados")
            val sinVer = (0 until est.length()).any { !est.getJSONObject(it).optBoolean("visto") }
            if (!g.optBoolean("mio") && !titulo) { lista.addView(Ui.texto(this, "Recientes", 13f, Ui.GRIS, true).apply { setPadding(Ui.dp(context, 16), Ui.dp(context, 14), 0, Ui.dp(context, 4)) }); titulo = true }
            val ultimo = est.getJSONObject(est.length() - 1).optLong("creado")
            val nombre = if (g.optBoolean("mio")) "Mi estado" else u.optString("nombre")
            lista.addView(filaEstado(u.optString("nombre"), u.optString("foto").ifEmpty { null }, nombre,
                "${est.length()} · ${Ui.haceCuanto(ultimo)}", if (sinVer || g.optBoolean("mio")) Ui.ROSA else Ui.GRIS) {
                EstadoActivity.grupo = g
                startActivity(Intent(this, EstadoActivity::class.java))
            })
        }
        if (grupos.length() == 0 || (tieneMios && grupos.length() == 1))
            lista.addView(vacio("Aquí salen las instantáneas de las personas con las que chateas.\nDuran 24 horas."))
    }

    private fun filaEstado(nombre: String, foto: String?, titulo: String, sub: String, anillo: Int, accion: () -> Unit): View {
        val f = Ui.fila(this).apply { setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 10)); setOnClickListener { accion() } }
        val marco = FrameLayout(this).apply {
            background = Ui.fondo(Color.TRANSPARENT, Ui.dp(context, 30).toFloat()).apply { setStroke(Ui.dp(context, 3), anillo) }
            setPadding(Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4))
            addView(Ui.avatar(context, 48, nombre, foto))
        }
        f.addView(marco)
        val m = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 14), 0, 0, 0) }
        m.addView(Ui.texto(this, titulo, 16f, negrita = true)); m.addView(Ui.texto(this, sub, 13f, Ui.GRIS))
        f.addView(m)
        return f
    }

    private fun vacio(t: String) = Ui.texto(this, t, 15f, Ui.GRIS).apply { gravity = Gravity.CENTER; setPadding(Ui.dp(context, 30), Ui.dp(context, 60), Ui.dp(context, 30), 0) }

    private fun menuNuevo() {
        AlertDialog.Builder(this).setItems(arrayOf("💬 Nuevo chat", "👥 Nuevo grupo", "🔗 Unirme con enlace")) { _, i ->
            when (i) { 0 -> nuevoChat(); 1 -> nuevoGrupo(); 2 -> unirse() }
        }.show()
    }

    private fun nuevoChat() {
        val col = Ui.columna(this)
        val buscar = Ui.campo(this, "Buscar por usuario o nombre")
        val res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(buscar); col.addView(res)
        val d = AlertDialog.Builder(this).setTitle("Nuevo chat").setView(col).setNegativeButton("Cerrar", null).show()
        buscar.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val t = s.toString().trim()
                if (t.length < 2) { res.removeAllViews(); return }
                enFondo({ Api.get("/api/buscar?q=" + java.net.URLEncoder.encode(t, "UTF-8")).getJSONArray("usuarios") }) { us ->
                    if (buscar.text.toString().trim() != t) return@enFondo
                    res.removeAllViews()
                    if (us.length() == 0) res.addView(Ui.texto(this@MainActivity, "Nadie con ese nombre", 14f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 12), 0, 0) })
                    for (i in 0 until us.length()) {
                        val u = us.getJSONObject(i)
                        val f = Ui.fila(this@MainActivity).apply { setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 4)) }
                        f.addView(Ui.avatar(this@MainActivity, 38, u.optString("nombre"), u.optString("foto").ifEmpty { null }))
                        f.addView(Ui.texto(this@MainActivity, "  ${u.optString("nombre")}  ·  @${u.optString("usuario")}", 15f))
                        f.setOnClickListener {
                            d.dismiss()
                            enFondo({ Api.post("/api/privado", "usuario" to u.optString("usuario")) }) { r ->
                                startActivity(Intent(this@MainActivity, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
                            }
                        }
                        res.addView(f)
                    }
                }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }

    private fun nuevoGrupo() {
        val campo = Ui.campo(this, "Nombre del grupo")
        AlertDialog.Builder(this).setTitle("Nuevo grupo").setView(Ui.columna(this).apply { addView(campo) })
            .setPositiveButton("Crear") { _, _ ->
                enFondo({ Api.post("/api/grupos", "nombre" to campo.text.toString()) }) { r ->
                    startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun unirse() {
        val campo = Ui.campo(this, "Pega el enlace o código")
        AlertDialog.Builder(this).setTitle("Unirme a un grupo").setView(Ui.columna(this).apply { addView(campo) })
            .setPositiveButton("Unirme") { _, _ ->
                enFondo({ Api.post("/api/unirse", "codigo" to campo.text.toString()) }) { r ->
                    startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    companion object {
        fun resumen(m: JSONObject): String = when {
            m.optBoolean("borrado") -> "🚫 Mensaje eliminado"
            m.optBoolean("sistema") -> m.optString("texto")
            !m.isNull("foto") && m.optString("foto").isNotEmpty() -> "📷 " + m.optString("texto").ifEmpty { "Foto" }
            else -> m.optString("texto")
        }
    }
}

