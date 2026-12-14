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
    private lateinit var historias: LinearLayout
    private val oyente: (JSONObject) -> Unit = { e ->
        when (e.optString("tipo")) {
            "mensaje", "leido", "fuera", "borrado", "presencia" -> cargarChats()
            "estado" -> cargarHistorias()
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
        barra.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 10))
        // 📸 Historias arriba, en fila (como Instagram / Telegram)
        historias = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Ui.dp(context, 10), Ui.dp(context, 4), Ui.dp(context, 10), Ui.dp(context, 10)) }
        val contenido = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contenido.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setBackgroundColor(Ui.PANEL); addView(historias) })
        contenido.addView(View(this).apply { setBackgroundColor(0xFF1E1E1E.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, Ui.dp(context, 90)) }
        contenido.addView(lista)
        col.addView(ScrollView(this).apply { addView(contenido) }, LinearLayout.LayoutParams(-1, 0, 1f))
        raiz.addView(col)

        val mas = Ui.texto(this, "+", 30f, Ui.NEGRO).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.ROSA, Ui.dp(context, 30).toFloat()); elevation = 8f
            setOnClickListener { menuNuevo() }
        }
        raiz.addView(mas, FrameLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, Ui.dp(this@MainActivity, 20), Ui.dp(this@MainActivity, 24)) })
        setContentView(raiz)
        Eventos.iniciar(this)
        Eventos.escuchar(oyente)
        Actualizador.revisar(this)
    }

    override fun onResume() { super.onResume(); if (Api.hayCuenta()) { Eventos.iniciar(this); cargar() } }
    override fun onDestroy() { super.onDestroy(); Eventos.dejar(oyente) }

    private fun cargar() { cargarHistorias(); cargarChats() }
    private fun cargarChats(): Unit = enFondo({ Api.get("/api/chats").getJSONArray("chats") }) { pintarChats(it) }
    private fun cargarHistorias(): Unit = enFondo({ Api.get("/api/estados").getJSONArray("estados") }) { pintarHistorias(it) }

    private fun pintarChats(chats: JSONArray) {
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
            if (sinLeer > 0) der.addView(Ui.texto(this, "$sinLeer", 12f, Ui.NEGRO, true).apply {
                gravity = Gravity.CENTER; minWidth = Ui.dp(context, 22); background = Ui.fondo(Ui.ROSA, Ui.dp(context, 11).toFloat())
                setPadding(Ui.dp(context, 6), Ui.dp(context, 2), Ui.dp(context, 6), Ui.dp(context, 2))
            })
            f.addView(der)
            f.setOnClickListener { startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", c.optInt("id"))) }
            lista.addView(f)
        }
    }

    /** Fila de círculos: "Tu historia" primero y luego la gente. Anillo blanco = sin ver, gris = ya visto. */
    private fun pintarHistorias(grupos: JSONArray) {
        historias.removeAllViews()
        val todos = (0 until grupos.length()).map { grupos.getJSONObject(it) }
        val mio = todos.firstOrNull { it.optBoolean("mio") }
        val yo = Api.yo
        historias.addView(circulo(yo.optString("nombre"), yo.optString("foto").ifEmpty { null }, "Tu historia",
            if (mio != null) Ui.ROSA else 0, conMas = true, alMas = { startActivity(Intent(this, NuevoEstadoActivity::class.java)) }) {
            if (mio != null) abrirHistoria(mio) else startActivity(Intent(this, NuevoEstadoActivity::class.java))
        })
        // Las silenciadas van al final, apagadas. Mantener presionado = silenciar / mostrar.
        val otros = todos.filter { !it.optBoolean("mio") }.sortedBy { Silenciados.esta(this, it.getJSONObject("usuario").optInt("id")) }
        for (g in otros) {
            val u = g.getJSONObject("usuario"); val est = g.getJSONArray("estados")
            val callado = Silenciados.esta(this, u.optInt("id"))
            val sinVer = (0 until est.length()).any { !est.getJSONObject(it).optBoolean("visto") }
            historias.addView(circulo(u.optString("nombre"), u.optString("foto").ifEmpty { null }, u.optString("nombre").substringBefore(' '),
                if (sinVer && !callado) Ui.ROSA else 0xFF4A4A4A.toInt()) { abrirHistoria(g) }.apply {
                if (callado) alpha = 0.4f
                setOnLongClickListener {
                    Silenciados.poner(this@MainActivity, u.optInt("id"), !callado)
                    Ui.aviso(this@MainActivity, if (callado) "Historias de ${u.optString("nombre")} visibles" else "🔕 Historias de ${u.optString("nombre")} silenciadas")
                    pintarHistorias(grupos); true
                }
            })
        }
    }

    private fun abrirHistoria(g: JSONObject) { EstadoActivity.grupo = g; startActivity(Intent(this, EstadoActivity::class.java)) }

    private fun circulo(nombre: String, foto: String?, etiqueta: String, anillo: Int, conMas: Boolean = false, alMas: (() -> Unit)? = null, accion: () -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(context, 6), 0, Ui.dp(context, 6), 0); setOnClickListener { accion() }
        }
        val marco = FrameLayout(this)
        val aro = FrameLayout(this).apply {
            background = Ui.fondo(Color.TRANSPARENT, Ui.dp(context, 36).toFloat()).apply { if (anillo != 0) setStroke(Ui.dp(context, 2), anillo) }
            setPadding(Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4))
            addView(Ui.avatar(context, 60, nombre, foto))
        }
        marco.addView(aro)
        if (conMas) marco.addView(Ui.texto(this, "+", 16f, Ui.NEGRO, true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.ROSA, Ui.dp(context, 11).toFloat()).apply { setStroke(Ui.dp(context, 2), Ui.PANEL) }
            setOnClickListener { alMas?.invoke() }
        }, FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.BOTTOM or Gravity.END))
        col.addView(marco)
        col.addView(Ui.texto(this, etiqueta, 12f, Ui.TEXTO).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = Ui.dp(context, 70); gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, 0)
        })
        return col
    }

    private fun vacio(t: String) = Ui.texto(this, t, 15f, Ui.GRIS).apply { gravity = Gravity.CENTER; setPadding(Ui.dp(context, 30), Ui.dp(context, 60), Ui.dp(context, 30), 0) }

    private fun menuNuevo() = Ui.hojaCirculos(this, listOf(
        Triple(R.drawable.ic_chat, "Nuevo chat") { nuevoChat() },
        Triple(R.drawable.ic_grupo, "Nuevo grupo") { nuevoGrupo() },
        Triple(R.drawable.ic_link, "Unirme con enlace") { unirse() }))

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
            m.optJSONObject("archivo") != null -> m.getJSONObject("archivo").let { a ->
                (when (a.optString("tipo")) { "video" -> "🎬 "; "audio" -> "🎵 "; else -> "📄 " }) + m.optString("texto").ifEmpty { a.optString("nombre") } }
            else -> m.optString("texto")
        }
    }
}

