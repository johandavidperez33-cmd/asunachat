package com.asuna.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * 📸 Instantáneas (como en Instagram):
 *  - Pila de fotitos en la esquina de abajo de la lista de chats.
 *  - Se toman con la cámara y se envían al instante (sin editar), con un texto corto opcional.
 *  - Quien la recibe la ve una vez y desaparece; puede reaccionar o responder. Duran 24 h.
 *  - Quien la envía puede deshacerla y ver quién la vio.
 */
class PilaInstantaneas(c: Context) : FrameLayout(c) {
    private val tarjetas = FrameLayout(c).apply { clipChildren = false }
    private val contador = Ui.texto(c, "", 11f, Ui.NEGRO, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(c, 10).toFloat()); visibility = View.GONE; elevation = 12f
        setPadding(Ui.dp(c, 6), 0, Ui.dp(c, 6), 0) }
    init {
        clipChildren = false; clipToPadding = false
        addView(tarjetas, LayoutParams(-1, -1))
        addView(contador, LayoutParams(-2, Ui.dp(c, 20), Gravity.TOP or Gravity.END).apply { topMargin = -Ui.dp(c, 6); rightMargin = -Ui.dp(c, 6) })
        pintar(JSONArray())
    }

    /** Dibuja hasta 3 fotitos apiladas e inclinadas; sin ninguna, una cámara para tomar una. */
    fun pintar(recibidas: JSONArray) {
        tarjetas.removeAllViews()
        val n = recibidas.length()
        if (n == 0) {
            tarjetas.addView(FrameLayout(context).apply {
                background = Ui.fondo(0x33FFFFFF, Ui.dp(context, 14).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x55FFFFFF) }
                rotation = -6f; elevation = 6f
                addView(Ui.icono(context, R.drawable.ic_cam, Color.WHITE, 22), LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), Gravity.CENTER))
            }, LayoutParams(Ui.dp(context, 46), Ui.dp(context, 58), Gravity.CENTER))
            contador.visibility = View.GONE; return
        }
        val giros = listOf(-10f, 7f, -2f)
        val ultimas = (maxOf(0, n - 3) until n).toList()
        ultimas.forEachIndexed { k, i ->
            val o = recibidas.getJSONObject(i)
            tarjetas.addView(FrameLayout(context).apply {
                background = Ui.fondo(0xFF1C1C1E.toInt(), Ui.dp(context, 10).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x66FFFFFF) }
                setPadding(Ui.dp(context, 1), Ui.dp(context, 1), Ui.dp(context, 1), Ui.dp(context, 1))
                rotation = giros[(k + 3 - ultimas.size) % 3]; elevation = 4f + k * 2
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF2A2A2C.toInt())
                    outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 6).toFloat()) } }
                    clipToOutline = true; Imagenes.poner(this, o.optString("foto"), 240) }, LayoutParams(-1, -1))
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 10).toFloat()) } }
            }, LayoutParams(Ui.dp(context, 46), Ui.dp(context, 58), Gravity.CENTER))
        }
        contador.text = n.toString(); contador.visibility = View.VISIBLE
        scaleX = 0.8f; scaleY = 0.8f; animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator()).start()
    }
}

class InstantaneasActivity : Activity() {
    private lateinit var raiz: FrameLayout
    private var recibidas = JSONArray()
    private var indice = 0

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        raiz = FrameLayout(this).apply { background = resources.getDrawable(R.drawable.fondo_inicio, theme) }
        setContentView(raiz)
        if (intent.getBooleanExtra("camara", false) && s == null) tomar()
        cargar()
    }

    private fun cargar() = enFondo({ Api.get("/api/instantaneas") }) { r ->
        recibidas = r.optJSONArray("recibidas") ?: JSONArray(); indice = 0
        mias = r.optJSONArray("mias") ?: JSONArray()
        if (recibidas.length() > 0) mostrar() else fin()
    }
    private var mias = JSONArray()

    private fun barraArriba(titulo: String, sub: String?, foto: String? = null, nombre: String? = null): View = Ui.fila(this).apply {
        setPadding(Ui.dp(context, 14), Ui.dp(context, 36), Ui.dp(context, 14), Ui.dp(context, 10))
        addView(Ui.texto(context, "✕", 20f, Color.WHITE, true).apply { gravity = Gravity.CENTER
            background = Ui.fondo(0x40000000, Ui.dp(context, 20).toFloat()); setOnClickListener { finish() } }, LinearLayout.LayoutParams(Ui.dp(context, 40), Ui.dp(context, 40)))
        if (nombre != null) addView(Ui.avatar(this@InstantaneasActivity, 36, nombre, foto), LinearLayout.LayoutParams(Ui.dp(context, 36), Ui.dp(context, 36)).apply { leftMargin = Ui.dp(context, 12) })
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0)
            addView(Ui.texto(context, titulo, 16f, Color.WHITE, true)); if (sub != null) addView(Ui.texto(context, sub, 12f, 0xFFBBBBBB.toInt())) }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    /** Una instantánea recibida: foto grande tipo polaroid, reacciones y respuesta. Tocar = siguiente. */
    private fun mostrar() {
        raiz.removeAllViews()
        val o = recibidas.getJSONObject(indice)
        val de = o.optJSONObject("de") ?: JSONObject()
        val cuando = Ui.horaCorta(o.optLong("creado"))
        raiz.addView(barraArriba(de.optString("nombre"), "Instantánea · $cuando  ·  ${indice + 1} de ${recibidas.length()}", de.optString("foto").ifEmpty { null }, de.optString("nombre")).apply {
            elevation = 22f; background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x88000000.toInt(), 0)) },
            FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val tarjeta = FrameLayout(this).apply {
            elevation = 14f
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 22).toFloat()) } }
            clipToOutline = true
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF111114.toInt())
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 22).toFloat()) } }
                clipToOutline = true; Imagenes.poner(this, o.optString("foto"), 1600) }, FrameLayout.LayoutParams(-1, -1))
            val texto = o.optString("texto")
            if (texto.isNotEmpty()) addView(Ui.texto(context, texto, 26f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; setShadowLayer(10f, 0f, 2f, 0xCC000000.toInt()); setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 20), 0) },
                FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
            setOnClickListener { siguiente(null) }
        }
        raiz.addView(tarjeta, 0, FrameLayout.LayoutParams(-1, -1).apply { setMargins(Ui.dp(this@InstantaneasActivity, 8), Ui.dp(this@InstantaneasActivity, 30), Ui.dp(this@InstantaneasActivity, 8), Ui.dp(this@InstantaneasActivity, 86)) })
        tarjeta.alpha = 0f; tarjeta.scaleX = 0.94f; tarjeta.scaleY = 0.94f
        tarjeta.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()

        // Reacciones rápidas (salen al tocar "Enviar mensaje", sobre la foto oscurecida)
        val rapidas = FrameLayout(this).apply { setBackgroundColor(0xB3000000.toInt()); visibility = View.GONE; elevation = 20f }
        val grilla = android.widget.GridLayout(this).apply { columnCount = 4 }
        for (e in listOf("😂", "😮", "😍", "😢", "👏", "🔥", "🎉", "💯")) grilla.addView(Ui.texto(this, e, 40f).apply { gravity = Gravity.CENTER
            layoutParams = android.widget.GridLayout.LayoutParams().apply { width = Ui.dp(context, 76); height = Ui.dp(context, 76) }
            setOnClickListener { animate().scaleX(1.8f).scaleY(1.8f).translationY(-Ui.dp(context, 60).toFloat()).alpha(0f).setDuration(280).withEndAction { siguiente(e) }.start() } })
        rapidas.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(Ui.texto(context, "Reacciones rápidas", 14f, 0xFFDDDDDD.toInt(), true).apply { setPadding(0, 0, 0, Ui.dp(context, 14)) }); addView(grilla) },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        raiz.addView(rapidas, FrameLayout.LayoutParams(-1, -1))

        val fila = Ui.fila(this).apply { setPadding(Ui.dp(context, 12), Ui.dp(context, 10), Ui.dp(context, 12), Ui.dp(context, 22)); elevation = 22f }
        val campo = Ui.campo(this, "Enviar mensaje…").apply {
            background = Ui.fondo(0, Ui.dp(context, 24).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x99FFFFFF.toInt()) }
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND; setSingleLine()
        }
        campo.setOnFocusChangeListener { _, si -> rapidas.visibility = if (si && campo.text.isEmpty()) View.VISIBLE else View.GONE }
        campo.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(t: android.text.Editable?) { rapidas.visibility = if (campo.hasFocus() && t.isNullOrEmpty()) View.VISIBLE else View.GONE }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
        campo.setOnEditorActionListener { _, _, _ -> enviarResp(o, campo); true }
        rapidas.setOnClickListener { campo.clearFocus(); rapidas.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0) }
        fila.addView(campo, LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f))
        // ❤️ Me encanta (un toque)
        fila.addView(Ui.texto(this, "♡", 30f, Color.WHITE).apply { gravity = Gravity.CENTER
            setOnClickListener { text = "❤️"; animate().scaleX(1.5f).scaleY(1.5f).setDuration(140).withEndAction { siguiente("❤️") }.start() } },
            LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)).apply { leftMargin = Ui.dp(this@InstantaneasActivity, 6) })
        fila.addView(Ui.icono(this, R.drawable.ic_enviar, Color.WHITE, 24).apply { setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10))
            setOnClickListener { enviarResp(o, campo) } }, LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)))
        raiz.addView(fila, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun enviarResp(o: JSONObject, campo: android.widget.EditText) {
        val t = campo.text.toString().trim(); if (t.isEmpty()) return
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0)
        enFondo({ Api.post("/api/instantaneas/${o.optInt("id")}/responder", "texto" to t) }) { Ui.aviso(this, "Enviado"); avanzar() }
    }

    /** Marca como vista (se borra de mi pila) y pasa a la siguiente. */
    private fun siguiente(reaccion: String?) {
        val o = recibidas.getJSONObject(indice)
        enFondo({ Api.post("/api/instantaneas/${o.optInt("id")}/visto", "reaccion" to reaccion) }) { if (reaccion != null) Ui.aviso(this, "$reaccion enviado") }
        avanzar()
    }
    private fun avanzar() { indice++; if (indice < recibidas.length()) mostrar() else fin() }

    /** Pantalla final: tomar una instantánea + las mías con quién las vio. */
    private fun fin() {
        raiz.removeAllViews()
        raiz.addView(barraArriba("Instantáneas", if (recibidas.length() > 0) "Ya las viste todas ✨" else "Se borran al verlas · duran 24 h"), FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 18), Ui.dp(context, 100), Ui.dp(context, 18), Ui.dp(context, 160)) }
        if (mias.length() == 0) col.addView(Ui.texto(this, "Toma una foto y se envía al instante a tus chats.\nSin filtros, sin editar: como es. 📸", 15f, 0xFFCCCCCC.toInt()).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 120), 0, 0) })
        else {
            col.addView(Ui.texto(this, "Tus instantáneas de hoy", 15f, Color.WHITE, true).apply { setPadding(0, 0, 0, Ui.dp(context, 10)) })
            for (i in 0 until mias.length()) {
                val m = mias.getJSONObject(i); val vistos = m.optJSONArray("vistos") ?: JSONArray()
                val f = Ui.fila(this).apply { setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10))
                    background = Ui.fondo(0x1AFFFFFF, Ui.dp(context, 16).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x30FFFFFF) } }
                f.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; rotation = -4f
                    background = Ui.fondo(Color.WHITE, Ui.dp(context, 6).toFloat()); setPadding(Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2))
                    Imagenes.poner(this, m.optString("foto"), 240) }, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 56)))
                val quien = (0 until vistos.length()).joinToString("  ") { k -> vistos.getJSONObject(k).let { v -> v.optJSONObject("usuario")?.optString("nombre")?.substringBefore(' ') + (v.optString("reaccion").takeIf { !v.isNull("reaccion") }?.let { " $it" } ?: "") } }
                f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, 0, 0)
                    addView(Ui.texto(context, "👁 ${vistos.length()} · " + Ui.horaCorta(m.optLong("creado")), 14f, Color.WHITE, true))
                    addView(Ui.texto(context, quien.ifEmpty { "Nadie la ha visto aún" }, 12f, 0xFFBBBBBB.toInt()).apply { maxLines = 2 }) }, LinearLayout.LayoutParams(0, -2, 1f))
                f.addView(Ui.texto(this, "Deshacer", 13f, Color.WHITE, true).apply { setPadding(Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8))
                    background = Ui.fondo(0, Ui.dp(context, 16).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x66FFFFFF) }
                    setOnClickListener { enFondo({ Api.post("/api/instantaneas/${m.optInt("id")}/borrar") }) { Ui.aviso(this@InstantaneasActivity, "Instantánea deshecha"); cargar() } } })
                col.addView(f, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@InstantaneasActivity, 10) })
            }
        }
        raiz.addView(android.widget.ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
        // Botón obturador grande para tomar una
        val obturador = FrameLayout(this).apply {
            background = Ui.fondo(0, Ui.dp(context, 40).toFloat()).apply { setStroke(Ui.dp(context, 4), Color.WHITE) }
            addView(View(context).apply { background = Ui.fondo(Color.WHITE, Ui.dp(context, 31).toFloat()) }, FrameLayout.LayoutParams(Ui.dp(context, 62), Ui.dp(context, 62), Gravity.CENTER))
            setOnClickListener { tomar() } }
        raiz.addView(obturador, FrameLayout.LayoutParams(Ui.dp(this, 80), Ui.dp(this, 80), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = Ui.dp(this@InstantaneasActivity, 50) })
        raiz.addView(Ui.texto(this, "Tomar instantánea", 13f, Color.WHITE, true), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = Ui.dp(this@InstantaneasActivity, 20) })
    }

    private fun tomar() { startActivityForResult(Intent(this, CamaraActivity::class.java), 40) }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 40 || res != RESULT_OK) { if (req == 40 && recibidas.length() == 0 && mias.length() == 0 && intent.getBooleanExtra("camara", false)) finish(); return }
        val uri = data?.data ?: return
        enviarVista(uri)
    }

    /** Como Instagram: la foto tal cual, un texto corto opcional y Enviar. */
    private fun enviarVista(uri: android.net.Uri) {
        raiz.removeAllViews()
        raiz.setBackgroundColor(Color.BLACK)
        raiz.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(uri)
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 22).toFloat()) } }
            clipToOutline = true },
            FrameLayout.LayoutParams(-1, -1).apply { setMargins(Ui.dp(this@InstantaneasActivity, 8), Ui.dp(this@InstantaneasActivity, 30), Ui.dp(this@InstantaneasActivity, 8), Ui.dp(this@InstantaneasActivity, 86)) })
        // ✍️ Texto escrito directo sobre la foto
        val escrito = android.widget.EditText(this).apply {
            background = null; gravity = Gravity.CENTER; textSize = 28f; setTextColor(Color.WHITE); setHintTextColor(0xCCFFFFFF.toInt())
            hint = "Toca para escribir"; typeface = android.graphics.Typeface.DEFAULT_BOLD; setShadowLayer(10f, 0f, 2f, 0xCC000000.toInt())
            filters = arrayOf(android.text.InputFilter.LengthFilter(80)); setPadding(Ui.dp(context, 24), 0, Ui.dp(context, 24), 0) }
        raiz.addView(escrito, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        escrito.postDelayed({ escrito.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(escrito, 0) }, 350)
        raiz.addView(barraArriba("Nueva instantánea", "Se borra al verla · 24 h"), FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val fila = Ui.fila(this).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 30), Ui.dp(context, 14), Ui.dp(context, 28))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xAA000000.toInt(), 0)) }
        val campo = escrito
        fila.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val enviar = Ui.fila(this).apply { gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(context, 24).toFloat()); setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 14), 0)
            addView(Ui.texto(context, "Enviar", 15f, Ui.NEGRO, true))
            addView(Ui.icono(context, R.drawable.ic_enviar, Ui.NEGRO, 18), LinearLayout.LayoutParams(Ui.dp(context, 18), Ui.dp(context, 18)).apply { leftMargin = Ui.dp(context, 6) }) }
        enviar.setOnClickListener {
            enviar.isEnabled = false; enviar.alpha = 0.6f
            enFondo({
                val f = java.io.File(cacheDir, "inst_${System.currentTimeMillis()}.jpg")
                val b64 = Ui.fotoEnBase64(this, uri, 1440) ?: throw Api.Error(0, "No pude leer la foto")
                f.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                val id = Api.subir("foto", { f.inputStream() }, f.length(), "inst.jpg", "image/jpeg") { }
                f.delete()
                Api.post("/api/instantaneas", "foto_subida" to id, "texto" to campo.text.toString().trim())
            }) { Ui.aviso(this, "📸 Instantánea enviada"); cargar(); raiz.background = resources.getDrawable(R.drawable.fondo_inicio, theme) }
        }
        fila.addView(enviar, LinearLayout.LayoutParams(-2, Ui.dp(this, 48)).apply { leftMargin = Ui.dp(this@InstantaneasActivity, 8) })
        raiz.addView(fila, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun finish() { super.finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
}
