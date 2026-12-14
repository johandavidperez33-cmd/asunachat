package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** Una conversación: burbujas, ✓✓, responder, borrar, fotos, "escribiendo…". */
class ChatActivity : Activity() {
    private var chatId = 0
    private var chat = JSONObject()
    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var campo: android.widget.EditText
    private lateinit var barraResp: LinearLayout
    private lateinit var textoResp: TextView
    private val vistas = mutableMapOf<Int, View>()   // id del mensaje → su burbuja
    private val mensajes = mutableMapOf<Int, JSONObject>()
    private var primero = 0
    private var respondeA = 0
    private var ultimoEscribiendo = 0L
    private var subtituloBase = ""
    private val oyente: (JSONObject) -> Unit = { e -> alEvento(e) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        chatId = intent.getIntExtra("chat", 0)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Barra de arriba
        val (barra, t) = Ui.barra(this, "")
        titulo = t
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        barra.removeView(t)
        textos.addView(t)
        subtitulo = Ui.texto(this, "", 12f, Ui.GRIS)
        textos.addView(subtitulo)
        barra.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        barra.setOnClickListener { startActivity(Intent(this, InfoChatActivity::class.java).putExtra("chat", chatId)) }
        col.addView(barra)

        // Mensajes
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)) }
        scroll = ScrollView(this).apply { addView(lista); isFillViewport = true }
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Barra de "respondiendo a…"
        barraResp = Ui.fila(this).apply {
            background = Ui.fondo(Ui.PANEL2, 0f); setPadding(Ui.dp(context, 14), Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8)); visibility = View.GONE
        }
        textoResp = Ui.texto(this, "", 13f, Ui.ROSA).apply { maxLines = 2 }
        barraResp.addView(textoResp, LinearLayout.LayoutParams(0, -2, 1f))
        barraResp.addView(Ui.texto(this, "✕", 18f, Ui.GRIS).apply { setPadding(Ui.dp(context, 10), 0, 0, 0); setOnClickListener { responder(null) } })
        col.addView(barraResp)

        // Escribir
        val abajo = Ui.fila(this).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 8)) }
        abajo.addView(Ui.texto(this, "📷", 22f).apply { setPadding(Ui.dp(context, 10), 0, Ui.dp(context, 8), 0); setOnClickListener { elegirFoto() } })
        campo = Ui.campo(this, "Mensaje").apply { maxLines = 5; background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat()) }
        campo.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val t2 = System.currentTimeMillis()
                if (!s.isNullOrBlank() && t2 - ultimoEscribiendo > 3000) { ultimoEscribiendo = t2; Thread { try { Api.post("/api/chats/$chatId/escribiendo") } catch (_: Exception) {} }.start() }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        abajo.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        abajo.addView(Ui.texto(this, "➤", 20f, Color.WHITE).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.ROSA, Ui.dp(context, 24).toFloat())
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48)).apply { leftMargin = Ui.dp(context, 6) }
            setOnClickListener { enviar(campo.text.toString().trim(), null) }
        })
        col.addView(abajo)
        setContentView(col)

        Eventos.escuchar(oyente)
        cargarInfo()
        cargarMensajes()
    }

    override fun onResume() { super.onResume(); Eventos.chatAbierto = chatId; Eventos.iniciar(this); marcarLeido() }
    override fun onPause() { super.onPause(); if (Eventos.chatAbierto == chatId) Eventos.chatAbierto = 0 }
    override fun onDestroy() { super.onDestroy(); Eventos.dejar(oyente) }

    private fun cargarInfo(): Unit = enFondo({ Api.get("/api/chats/$chatId") }) { r ->
        chat = r.getJSONObject("chat")
        titulo.text = chat.optString("nombre")
        subtituloBase = if (chat.optString("tipo") == "grupo") {
            val ms = r.getJSONArray("miembros")
            (0 until ms.length()).joinToString(", ") { ms.getJSONObject(it).optString("nombre") }
        } else presencia(chat.optJSONObject("otro"))
        subtitulo.text = subtituloBase
        pintarChecks()
    }

    private fun presencia(o: JSONObject?): String = when {
        o == null -> ""
        o.optBoolean("enLinea") -> "en línea"
        o.optLong("ultimaVez") > 0 -> "últ. vez " + Ui.haceCuanto(o.optLong("ultimaVez"))
        else -> "@" + o.optString("usuario")
    }

    private fun cargarMensajes(antes: Int = 0): Unit = enFondo({ Api.get("/api/chats/$chatId/mensajes" + if (antes > 0) "?antes=$antes" else "").getJSONArray("mensajes") }) { ms ->
        val alto = lista.height
        val nuevos = (0 until ms.length()).map { ms.getJSONObject(it) }
        if (antes == 0) { lista.removeAllViews(); vistas.clear(); mensajes.clear() }
        lista.findViewWithTag<View>("mas")?.let { lista.removeView(it) }
        nuevos.reversed().forEach { agregar(it, alInicio = true) }
        if (nuevos.isNotEmpty()) primero = nuevos.first().optInt("id")
        if (nuevos.size >= 50) lista.addView(Ui.texto(this, "Cargar mensajes anteriores", 13f, Ui.ROSA).apply {
            tag = "mas"; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 12)); setOnClickListener { cargarMensajes(primero) }
        }, 0)
        if (antes == 0) bajar() else scroll.post { scroll.scrollTo(0, lista.height - alto) }
        pintarChecks()
    }

    private fun bajar() = scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

    private fun agregar(m: JSONObject, alInicio: Boolean = false) {
        val id = m.optInt("id")
        if (vistas.containsKey(id)) return
        mensajes[id] = m
        val v = burbuja(m)
        vistas[id] = v
        if (alInicio) lista.addView(v, 0) else lista.addView(v)
    }

    private fun burbuja(m: JSONObject): View {
        if (m.optBoolean("sistema")) return Ui.texto(this, m.optString("texto"), 12f, Ui.GRIS).apply {
            gravity = Gravity.CENTER; setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val de = m.optJSONObject("de")
        val mio = de?.optInt("id") == Api.miId
        val envoltura = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = if (mio) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 3) }
        }
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.fondo(if (mio) Ui.ROSA_OSCURO else Ui.PANEL2, Ui.dp(context, 14).toFloat())
            setPadding(Ui.dp(context, 10), Ui.dp(context, 6), Ui.dp(context, 10), Ui.dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { if (mio) leftMargin = Ui.dp(context, 50) else rightMargin = Ui.dp(context, 50) }
        }
        if (!mio && chat.optString("tipo") == "grupo" && de != null) caja.addView(Ui.texto(this, de.optString("nombre"), 13f, Ui.colorDe(de.optString("nombre")), true))
        m.optJSONObject("responde")?.let { r ->
            caja.addView(Ui.texto(this, r.optString("nombre") + "\n" + r.optString("texto"), 13f, Ui.TEXTO).apply {
                maxLines = 3; background = Ui.fondo(0x33000000, Ui.dp(context, 8).toFloat())
                setPadding(Ui.dp(context, 8), Ui.dp(context, 4), Ui.dp(context, 8), Ui.dp(context, 4))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(context, 4) }
            })
        }
        if (m.optBoolean("borrado")) caja.addView(Ui.texto(this, "🚫 Mensaje eliminado", 15f, Ui.GRIS))
        else {
            val foto = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() }
            if (foto != null) caja.addView(ImageView(this).apply {
                adjustViewBounds = true; maxHeight = Ui.dp(context, 320); scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 240), -2)
                minimumHeight = Ui.dp(context, 140)
                Imagenes.poner(this, foto, 720)
                setOnClickListener { startActivity(Intent(this@ChatActivity, FotoActivity::class.java).putExtra("foto", foto)) }
            })
            if (m.optString("texto").isNotEmpty()) caja.addView(Ui.texto(this, m.optString("texto"), 16f).apply { setTextIsSelectable(false) })
        }
        val pie = Ui.texto(this, Ui.horaCorta(m.optLong("creado")), 11f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.END; tag = "pie" }
        caja.addView(pie, LinearLayout.LayoutParams(-1, -2))
        envoltura.addView(caja)
        caja.setOnLongClickListener { opciones(m); true }
        return envoltura
    }

    /** ✓ enviado, ✓✓ azul = leído por todos. */
    private fun pintarChecks() {
        val hasta = chat.optInt("leidoPorTodos")
        for ((id, m) in mensajes) {
            if (m.optJSONObject("de")?.optInt("id") != Api.miId || m.optBoolean("borrado")) continue
            val pie = vistas[id]?.findViewWithTag<TextView>("pie") ?: continue
            val leido = id <= hasta
            pie.text = Ui.horaCorta(m.optLong("creado")) + if (leido) "  ✓✓" else "  ✓"
            pie.setTextColor(if (leido) Ui.AZUL else 0xCCFFFFFF.toInt())
        }
    }

    private fun opciones(m: JSONObject) {
        val mio = m.optJSONObject("de")?.optInt("id") == Api.miId
        val puedeBorrar = !m.optBoolean("borrado") && (mio || chat.optString("rol") == "admin")
        val items = mutableListOf("↩️ Responder", "📋 Copiar")
        if (puedeBorrar) items.add("🗑️ Borrar para todos")
        AlertDialog.Builder(this).setItems(items.toTypedArray()) { _, i ->
            when (items[i]) {
                "↩️ Responder" -> responder(m)
                "📋 Copiar" -> { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mensaje", m.optString("texto"))); Ui.aviso(this, "Copiado") }
                else -> enFondo({ Api.post("/api/mensajes/${m.optInt("id")}/borrar") })
            }
        }.show()
    }

    private fun responder(m: JSONObject?) {
        respondeA = m?.optInt("id") ?: 0
        barraResp.visibility = if (m == null) View.GONE else View.VISIBLE
        if (m != null) { textoResp.text = "↩️ " + (m.optJSONObject("de")?.optString("nombre") ?: "") + ": " + MainActivity.resumen(m); campo.requestFocus() }
    }

    private fun enviar(texto: String, foto: String?) {
        if (texto.isEmpty() && foto == null) return
        if (foto == null) campo.setText("")
        val resp = respondeA
        responder(null)
        enFondo({ Api.post("/api/chats/$chatId/mensajes", "texto" to texto, "foto" to foto, "responde_a" to (if (resp > 0) resp else null)) }) { r ->
            agregar(r.getJSONObject("mensaje")); pintarChecks(); bajar()
        }
    }

    private fun elegirFoto() = startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 5)
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req != 5 || res != RESULT_OK) return
        Ui.aviso(this, "Enviando foto…")
        enFondo({ Ui.fotoEnBase64(this, uri) ?: throw Api.Error(0, "No pude leer esa foto") }) { enviar(campo.text.toString().trim().also { campo.setText("") }, it) }
    }

    private fun marcarLeido() = Thread { try { Api.post("/api/chats/$chatId/leido") } catch (_: Exception) {} }.start()

    private fun alEvento(e: JSONObject) {
        when (e.optString("tipo")) {
            "mensaje" -> {
                val m = e.getJSONObject("mensaje")
                if (m.optInt("chat") != chatId) return
                val abajo = !scroll.canScrollVertically(1)
                agregar(m); pintarChecks()
                if (abajo || m.optJSONObject("de")?.optInt("id") == Api.miId) bajar()
                subtitulo.text = subtituloBase
                if (m.optJSONObject("de")?.optInt("id") != Api.miId) marcarLeido()
            }
            "leido" -> if (e.optInt("chat") == chatId && e.optInt("usuario") != Api.miId) cargarInfo()
            "borrado" -> if (e.optInt("chat") == chatId) {
                val id = e.optInt("id")
                mensajes[id]?.let { m ->
                    m.put("borrado", true).put("texto", "").put("foto", JSONObject.NULL)
                    val viejo = vistas[id] ?: return@let
                    val pos = lista.indexOfChild(viejo)
                    lista.removeView(viejo); val nuevo = burbuja(m); vistas[id] = nuevo; lista.addView(nuevo, pos)
                }
            }
            "escribiendo" -> if (e.optInt("chat") == chatId) {
                subtitulo.text = if (chat.optString("tipo") == "grupo") "${e.optString("nombre")} está escribiendo…" else "escribiendo…"
                subtitulo.setTextColor(Ui.ROSA)
                subtitulo.postDelayed({ subtitulo.text = subtituloBase; subtitulo.setTextColor(Ui.GRIS) }, 4000)
            }
            "presencia" -> if (chat.optJSONObject("otro")?.optInt("id") == e.optInt("usuario")) cargarInfo()
            "fuera" -> if (e.optInt("chat") == chatId) { Ui.aviso(this, "Ya no estás en este grupo"); finish() }
        }
    }
}

/** Foto en pantalla completa. */
class FotoActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.BLACK); setOnClickListener { finish() } }
        Imagenes.poner(iv, intent.getStringExtra("foto") ?: "", 1600)
        setContentView(FrameLayout(this).apply { addView(iv, FrameLayout.LayoutParams(-1, -1)) })
    }
}
