package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** 🔎 Buscador elegante: píldora de vidrio, filtros y resultados por secciones (chats, personas, mensajes). */
class BuscarActivity : Activity() {
    companion object { var chats = JSONArray() }
    private lateinit var campo: EditText
    private lateinit var res: LinearLayout
    private var filtro = 0
    private val filtros = listOf("Todo", "Personas", "Grupos", "Mensajes")
    private val chips = mutableListOf<TextView>()
    private val espera = Handler(Looper.getMainLooper())
    private var ultimo = JSONObject()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0B0B0E.toInt()); setPadding(0, Ui.dp(context, 16), 0, 0) }
        // Píldora de vidrio con la lupa, el texto y la ✕
        val pildora = Ui.fila(this).apply {
            background = Ui.fondo(0x17FFFFFF, Ui.dp(context, 26).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x26FFFFFF) }
            setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 6), 0)
        }
        pildora.addView(Ui.icono(this, R.drawable.ic_atras, Color.WHITE, 22).apply { setOnClickListener { finish() } })
        pildora.addView(Ui.icono(this, R.drawable.ic_buscar, 0xFFAAAAAA.toInt(), 18).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 18), Ui.dp(context, 18)).apply { leftMargin = Ui.dp(context, 10) } })
        campo = EditText(this).apply {
            hint = "Buscar chats, personas y mensajes"; setHintTextColor(0xFF777777.toInt()); setTextColor(Color.WHITE); textSize = 16f
            background = null; isSingleLine = true; setPadding(Ui.dp(context, 10), Ui.dp(context, 13), Ui.dp(context, 6), Ui.dp(context, 13))
        }
        pildora.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        val borrar = Ui.icono(this, R.drawable.ic_cerrar, 0xFFAAAAAA.toInt(), 18).apply {
            setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)); visibility = View.INVISIBLE; setOnClickListener { campo.setText("") } }
        pildora.addView(borrar, LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)))
        raiz.addView(pildora, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = Ui.dp(this@BuscarActivity, 14); rightMargin = Ui.dp(this@BuscarActivity, 14) })
        // Filtros
        val fila = Ui.fila(this).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14), Ui.dp(context, 4)) }
        filtros.forEachIndexed { i, n ->
            val chip = Ui.texto(this, n, 13f).apply {
                setPadding(Ui.dp(context, 14), Ui.dp(context, 7), Ui.dp(context, 14), Ui.dp(context, 7))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(context, 8) }
                setOnClickListener { filtro = i; pintarChips(); pintar() }
            }
            chips.add(chip); fila.addView(chip)
        }
        raiz.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(fila) })
        res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, Ui.dp(context, 30)) }
        raiz.addView(ScrollView(this).apply { addView(res) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        pintarChips()
        campo.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) {
                borrar.visibility = if (e.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
                espera.removeCallbacksAndMessages(null)
                pintar()
                val t = e.toString().trim()
                if (t.length >= 2) espera.postDelayed({ buscarEnServidor(t) }, 250)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        pintar()
        campo.requestFocus()
        campo.postDelayed({ (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(campo, 0) }, 150)
    }

    private fun pintarChips() = chips.forEachIndexed { i, c ->
        val si = i == filtro
        c.setTextColor(if (si) Ui.NEGRO else 0xFFDDDDDD.toInt())
        c.background = Ui.fondo(if (si) Color.WHITE else 0xFF2C2C2E.toInt(), Ui.dp(this, 16).toFloat())
    }

    private fun buscarEnServidor(t: String) = enFondo({ Api.get("/api/buscar?q=" + java.net.URLEncoder.encode(t, "UTF-8")) }) {
        if (campo.text.toString().trim() == t) { ultimo = it; pintar() }
    }

    private fun lista() = (0 until chats.length()).map { chats.getJSONObject(it) }

    private fun pintar() {
        res.removeAllViews()
        val t = campo.text.toString().trim().lowercase()
        if (t.isEmpty()) {
            // Sin texto: chats recientes para tocar rápido
            seccion("RECIENTES")
            lista().take(8).forEach { filaChat(it) }
            return
        }
        val chs = lista().filter { t in it.optString("nombre").lowercase() }
        val grupos = chs.filter { it.optString("tipo") == "grupo" }
        val privados = chs.filter { it.optString("tipo") != "grupo" }
        val conChat = privados.mapNotNull { it.optJSONObject("otro")?.optInt("id") }.toSet()
        val us = ultimo.optJSONArray("usuarios")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
            .filter { it.optInt("id") !in conChat && (t in it.optString("nombre").lowercase() || t in it.optString("usuario").lowercase()) }
        val ms = ultimo.optJSONArray("mensajes")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
            .filter { !Acceso.protegido(it.optInt("chat")) && t in it.optString("texto").lowercase() }
        var algo = false
        if (filtro == 0 && privados.isNotEmpty()) { seccion("CHATS"); privados.forEach { filaChat(it) }; algo = true }
        if ((filtro == 0 || filtro == 2) && grupos.isNotEmpty()) { seccion("GRUPOS"); grupos.forEach { filaChat(it) }; algo = true }
        if (filtro == 1 && privados.isNotEmpty()) { seccion("CHATS"); privados.forEach { filaChat(it) }; algo = true }
        if ((filtro == 0 || filtro == 1) && us.isNotEmpty()) { seccion("PERSONAS"); us.forEach { filaPersona(it) }; algo = true }
        if ((filtro == 0 || filtro == 3) && ms.isNotEmpty()) { seccion("MENSAJES"); ms.forEach { filaMensaje(it, t) }; algo = true }
        if (!algo) res.addView(Ui.texto(this, if (t.length < 2) "Escribe al menos 2 letras" else "Sin resultados para “$t”", 14f, 0xFF888888.toInt()).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 50), 0, 0) })
    }

    private fun seccion(t: String) = res.addView(Ui.texto(this, t, 11.5f, 0xFF8A8A8A.toInt(), true).apply {
        letterSpacing = 0.1f; setPadding(Ui.dp(context, 18), Ui.dp(context, 16), 0, Ui.dp(context, 6)) })

    private fun fila(nombre: String, foto: String?, titulo: CharSequence, sub: CharSequence, accion: () -> Unit) {
        val f = Ui.fila(this).apply {
            setPadding(Ui.dp(context, 18), Ui.dp(context, 9), Ui.dp(context, 18), Ui.dp(context, 9))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, null)
            setOnClickListener { accion() }
        }
        f.addView(Ui.avatar(this, 44, nombre, foto))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 14), 0, 0, 0) }
        col.addView(TextView(this).apply { text = titulo; textSize = 15.5f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(TextView(this).apply { text = sub; textSize = 13f; setTextColor(0xFF9A9A9A.toInt()); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        f.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        res.addView(f)
        f.alpha = 0f; f.translationY = Ui.dp(this, 8).toFloat(); f.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    private fun filaChat(c: JSONObject) {
        val otro = c.optJSONObject("otro")
        fila(c.optString("nombre"), c.optString("foto").ifEmpty { null }, resaltar(c.optString("nombre")),
            if (c.optString("tipo") == "grupo") "Grupo" else "@" + (otro?.optString("usuario") ?: "")) { abrir(c.optInt("id")) }
    }

    private fun filaPersona(u: JSONObject) = fila(u.optString("nombre"), u.optString("foto").ifEmpty { null }, resaltar(u.optString("nombre")),
        resaltar("@" + u.optString("usuario"))) {
        enFondo({ Api.post("/api/privado", "usuario" to u.optString("usuario")) }) { r -> abrir(r.getJSONObject("chat").optInt("id")) }
    }

    private fun filaMensaje(m: JSONObject, t: String) {
        val c = lista().firstOrNull { it.optInt("id") == m.optInt("chat") }
        val de = m.optJSONObject("de")
        val quien = if (de?.optInt("id") == Api.miId) "Tú" else de?.optString("nombre") ?: ""
        fila(c?.optString("nombre") ?: quien, c?.optString("foto")?.ifEmpty { null }, (c?.optString("nombre") ?: quien) + "  ·  " + Ui.horaCorta(m.optLong("creado")),
            resaltar("$quien: " + m.optString("texto"))) { abrir(m.optInt("chat")) }
    }

    /** Pone en negrita y con fondo suave lo que coincide con lo buscado. */
    private fun resaltar(texto: String): CharSequence {
        val t = campo.text.toString().trim()
        val i = if (t.isEmpty()) -1 else texto.lowercase().indexOf(t.lowercase())
        if (i < 0) return texto
        return SpannableString(texto).apply {
            setSpan(StyleSpan(android.graphics.Typeface.BOLD), i, i + t.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(BackgroundColorSpan(0x40FFFFFF), i, i + t.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun abrir(id: Int) { startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", id)); finish() }
}
