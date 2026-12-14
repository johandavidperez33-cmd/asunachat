package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import org.json.JSONObject

/** 📸 Ver las instantáneas de una persona (tipo Instagram): barras arriba, avanzan solas, toca para pasar. */
class EstadoActivity : Activity() {
    companion object { var grupo: JSONObject? = null }
    private val reloj = Handler(Looper.getMainLooper())
    private var indice = 0
    private var progreso = 0
    private var pausa = false
    private lateinit var barras: List<ProgressBar>
    private lateinit var foto: ImageView
    private lateinit var texto: android.widget.TextView
    private lateinit var pie: android.widget.TextView
    private lateinit var fondo: FrameLayout
    private val g by lazy { grupo!! }
    private val estados by lazy { g.getJSONArray("estados") }
    private val mio by lazy { g.optBoolean("mio") }

    private val paso = object : Runnable {
        override fun run() {
            if (!pausa) { progreso += 2; barras[indice].progress = progreso; if (progreso >= 100) { siguiente(); return } }
            reloj.postDelayed(this, 100)   // 5 segundos por estado
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (grupo == null) { finish(); return }
        fondo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        foto = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        fondo.addView(foto, FrameLayout.LayoutParams(-1, -1))
        texto = Ui.texto(this, "", 28f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(Ui.dp(context, 28), 0, Ui.dp(context, 28), 0) }
        fondo.addView(texto, FrameLayout.LayoutParams(-1, -1))

        val arriba = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8), 0) }
        val filaBarras = LinearLayout(this)
        barras = (0 until estados.length()).map {
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
            }.also { b -> filaBarras.addView(b, LinearLayout.LayoutParams(0, Ui.dp(this, 4), 1f).apply { setMargins(Ui.dp(this@EstadoActivity, 2), 0, Ui.dp(this@EstadoActivity, 2), 0) }) }
        }
        arriba.addView(filaBarras)
        val u = g.getJSONObject("usuario")
        val quien = Ui.fila(this).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 10), 0, 0) }
        quien.addView(Ui.avatar(this, 36, u.optString("nombre"), u.optString("foto").ifEmpty { null }))
        pie = Ui.texto(this, "", 13f, 0xDDFFFFFF.toInt())
        val nombres = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0) }
        nombres.addView(Ui.texto(this, if (mio) "Mi estado" else u.optString("nombre"), 15f, Color.WHITE, true)); nombres.addView(pie)
        quien.addView(nombres, LinearLayout.LayoutParams(0, -2, 1f))
        if (mio) quien.addView(Ui.texto(this, "🗑️", 20f).apply { setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0); setOnClickListener { borrar() } })
        quien.addView(Ui.texto(this, "✕", 22f, Color.WHITE).apply { setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 8), 0); setOnClickListener { finish() } })
        arriba.addView(quien)
        fondo.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Tocar a la izquierda = anterior, a la derecha = siguiente, mantener = pausa
        fondo.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> pausa = true
                MotionEvent.ACTION_UP -> { pausa = false; if (e.eventTime - e.downTime < 250) { if (e.x < v.width / 3f) anterior() else siguiente() } }
                MotionEvent.ACTION_CANCEL -> pausa = false
            }
            true
        }
        setContentView(fondo)
        indice = (0 until estados.length()).firstOrNull { !estados.getJSONObject(it).optBoolean("visto") && !mio } ?: 0
        mostrar()
    }

    override fun onDestroy() { super.onDestroy(); reloj.removeCallbacksAndMessages(null) }

    private fun mostrar() {
        reloj.removeCallbacks(paso)
        barras.forEachIndexed { i, b -> b.progress = if (i < indice) 100 else 0 }
        progreso = 0
        val e = estados.getJSONObject(indice)
        val f = e.optString("foto").takeIf { !e.isNull("foto") && it.isNotEmpty() }
        if (f != null) { foto.visibility = View.VISIBLE; Imagenes.poner(foto, f, 1600); fondo.setBackgroundColor(Color.BLACK)
            texto.textSize = 18f; texto.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; texto.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 60))
            texto.setShadowLayer(8f, 0f, 0f, Color.BLACK)
        } else { foto.visibility = View.GONE; foto.setImageDrawable(null)
            fondo.setBackgroundColor(try { Color.parseColor(e.optString("color", "#1A1A1A")) } catch (_: Exception) { Ui.PANEL })
            texto.textSize = 28f; texto.gravity = Gravity.CENTER; texto.setPadding(Ui.dp(this, 28), 0, Ui.dp(this, 28), 0)
        }
        texto.text = e.optString("texto")
        val vistas = e.optJSONArray("vistas")
        pie.text = Ui.haceCuanto(e.optLong("creado")) + if (mio) "  ·  👁 ${vistas?.length() ?: 0}" + (if ((vistas?.length() ?: 0) > 0) ": " + (0 until vistas!!.length()).joinToString(", ") { vistas.getString(it) } else "") else ""
        if (!mio && !e.optBoolean("visto")) { e.put("visto", true); Thread { try { Api.post("/api/estados/${e.optInt("id")}/visto") } catch (_: Exception) {} }.start() }
        reloj.postDelayed(paso, 100)
    }

    private fun siguiente() { if (indice < estados.length() - 1) { indice++; mostrar() } else finish() }
    private fun anterior() { if (indice > 0) indice--; mostrar() }

    private fun borrar() {
        pausa = true
        AlertDialog.Builder(this).setMessage("¿Borrar este estado?").setPositiveButton("Borrar") { _, _ ->
            enFondo({ Api.post("/api/estados/${estados.getJSONObject(indice).optInt("id")}/borrar") }) { finish() }
        }.setNegativeButton("Cancelar") { _, _ -> pausa = false }.setOnCancelListener { pausa = false }.show()
    }
}

/** Publicar una instantánea: texto sobre color o una foto con texto. Dura 24 horas. */
class NuevoEstadoActivity : Activity() {
    private val colores = listOf("#1A1A1A", "#000000", "#2E2E2E", "#3F3F3F", "#545454", "#6B6B6B")
    private var color = 0
    private var fotoB64: String? = null
    private lateinit var lienzo: FrameLayout
    private lateinit var vistaFoto: ImageView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(Ui.barra(this, "Nueva instantánea").first)
        lienzo = FrameLayout(this).apply { setBackgroundColor(Color.parseColor(colores[0])) }
        vistaFoto = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        lienzo.addView(vistaFoto, FrameLayout.LayoutParams(-1, -1))
        val campo = Ui.campo(this, "Escribe algo…").apply {
            background = null; gravity = Gravity.CENTER; textSize = 26f; setTextColor(Color.WHITE); setHintTextColor(0x99FFFFFF.toInt())
        }
        lienzo.addView(campo, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        raiz.addView(lienzo, LinearLayout.LayoutParams(-1, 0, 1f))

        val abajo = Ui.fila(this).apply { setBackgroundColor(Ui.PANEL); setPadding(Ui.dp(context, 12), Ui.dp(context, 10), Ui.dp(context, 12), Ui.dp(context, 12)) }
        abajo.addView(Ui.texto(this, "🎨", 24f).apply { setPadding(0, 0, Ui.dp(context, 16), 0); setOnClickListener {
            color = (color + 1) % colores.size; fotoB64 = null; vistaFoto.visibility = View.GONE; lienzo.setBackgroundColor(Color.parseColor(colores[color]))
        } })
        abajo.addView(Ui.texto(this, "📷", 24f).apply { setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 8) } })
        abajo.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        abajo.addView(Ui.boton(this, "Publicar") {
            val t = campo.text.toString().trim()
            if (t.isEmpty() && fotoB64 == null) { Ui.aviso(this, "Escribe algo o elige una foto"); return@boton }
            enFondo({ Api.post("/api/estados", "texto" to t, "color" to colores[color], "foto" to fotoB64) }) { Ui.aviso(this, "Publicado ✨"); finish() }
        })
        raiz.addView(abajo)
        setContentView(raiz)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req != 8 || res != RESULT_OK) return
        enFondo({ Ui.fotoEnBase64(this, uri) ?: throw Api.Error(0, "No pude leer esa foto") }) {
            fotoB64 = it; vistaFoto.setImageURI(uri); vistaFoto.visibility = View.VISIBLE; lienzo.setBackgroundColor(Color.BLACK)
        }
    }
}
