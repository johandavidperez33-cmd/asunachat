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

// Posición relativa al espacio disponible, para conservarla en otras pantallas.
private fun colocarCancion(lienzo: FrameLayout, tarjeta: TarjetaMusica, m: JSONObject, editar: Boolean) {
    val ancho = minOf(Ui.dp(lienzo.context, 258), (lienzo.resources.displayMetrics.widthPixels * .67f).toInt())
    lienzo.addView(tarjeta, FrameLayout.LayoutParams(ancho, -2, Gravity.TOP or Gravity.LEFT))
    fun ubicar() {
        tarjeta.x = PosicionEstado.pixel(m.optDouble("x", .5).toFloat(), lienzo.width, tarjeta.width)
        tarjeta.y = PosicionEstado.pixel(m.optDouble("y", .2).toFloat(), lienzo.height, tarjeta.height)
    }
    tarjeta.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ubicar() }
    if (!editar) return
    m.put("x", .5).put("y", .2)
    var dx = 0f
    var dy = 0f
    var moviendo = false
    val umbral = android.view.ViewConfiguration.get(lienzo.context).scaledTouchSlop
    tarjeta.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx = e.rawX - v.x
                dy = e.rawY - v.y
                moviendo = false
                lienzo.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val x = e.rawX - dx
                val y = e.rawY - dy
                if (kotlin.math.abs(x - v.x) > umbral || kotlin.math.abs(y - v.y) > umbral) moviendo = true
                if (moviendo) {
                    m.put("x", PosicionEstado.fraccion(x, lienzo.width, v.width).toDouble())
                    m.put("y", PosicionEstado.fraccion(y, lienzo.height, v.height).toDouble())
                    ubicar()
                }
            }
            MotionEvent.ACTION_UP -> if (!moviendo) v.performClick()
        }
        true
    }
}

/** 📸 Ver las instantáneas de una persona (tipo Instagram): barras arriba, avanzan solas, toca para pasar. */
class EstadoActivity : Activity() {
    companion object {
        var grupo: JSONObject? = null; var inicio = -1
        /** ▶️ Personas que siguen al terminar (reproducción continua, como WhatsApp). */
        var cola: List<JSONObject> = emptyList()
        /** 👁 Estados vistos en este celular: la lista los pasa a «Vistos» aunque el servidor aún no responda.
         *  Se guardan en el celular, así al cerrar y abrir la app no vuelven a «Recientes». */
        val vistosLocales: MutableSet<Int> = java.util.Collections.synchronizedSet(LinkedHashSet())
        @Volatile var vistosNuevos = false
        private var vistosCargados = false
        private val reenviados = java.util.Collections.synchronizedSet(mutableSetOf<Int>())

        private fun cargarVistos() {
            if (vistosCargados) return
            vistosCargados = true
            try { Api.prefs.getString("estados_vistos", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.let { vistosLocales.addAll(it) } } catch (_: Exception) { }
        }
        fun marcarVisto(id: Int) {
            cargarVistos()
            if (id <= 0 || !vistosLocales.add(id)) return
            vistosNuevos = true
            // Solo los últimos 400 (los estados duran 24 h)
            val lista = synchronized(vistosLocales) { vistosLocales.toList() }.takeLast(400)
            try { Api.prefs.edit().putString("estados_vistos", lista.joinToString(",")).apply() } catch (_: Exception) { }
        }

        /** Marca como vistos (en los datos) los estados que ya se abrieron en este celular.
         *  Si el servidor todavía no lo tiene como visto, se le vuelve a avisar. */
        fun aplicarVistos(grupos: org.json.JSONArray) {
            cargarVistos()
            if (vistosLocales.isEmpty()) return
            for (i in 0 until grupos.length()) {
                val g = grupos.optJSONObject(i) ?: continue
                if (g.optBoolean("mio")) continue
                val est = g.optJSONArray("estados") ?: continue
                for (k in 0 until est.length()) est.optJSONObject(k)?.let { e ->
                    val id = e.optInt("id")
                    if (id !in vistosLocales) return@let
                    if (!e.optBoolean("visto") && reenviados.add(id)) Thread { try { Api.post("/api/estados/$id/visto") } catch (_: Exception) { } }.start()
                    e.put("visto", true)
                }
            }
        }
    }
    private val reloj = Handler(Looper.getMainLooper())
    private var indice = 0
    private var progreso = 0
    private var pausa = false
    private lateinit var barras: List<ProgressBar>
    private lateinit var foto: ImageView
    private lateinit var texto: android.widget.TextView
    private lateinit var pie: android.widget.TextView
    private lateinit var marcas: android.widget.TextView   // 🏷️ personas marcadas en el estado
    private lateinit var fondo: FrameLayout
    private var clip:android.widget.VideoView?=null
    private var activo=false
    private var revision=0
    private lateinit var abajo: LinearLayout
    private lateinit var cargando: ProgressBar
    private lateinit var extra: View          // 👁 (mío) o reacciones + responder (de otros)
    private var ojo: android.widget.TextView? = null
    private var campoResp: android.widget.EditText? = null   // mientras se escribe una respuesta, el estado se queda quieto
    private val g by lazy { grupo!! }
    private val estados by lazy { g.getJSONArray("estados") }
    private val mio by lazy { g.optBoolean("mio") }

    private val paso = object : Runnable {
        override fun run() {
            if(clip!=null) {
                clip?.let { v ->
                    if(pausa || !activo || campoResp?.hasFocus()==true) { if(v.isPlaying) v.pause() }
                    else if(!v.isPlaying && v.duration>0) v.start()
                }
                clip?.let { if(it.duration>0) barras[indice].progress=(it.currentPosition*100L/it.duration).toInt() }
            } else if (activo && !pausa && campoResp?.hasFocus() != true && campoResp?.text.isNullOrEmpty()) { progreso += if (musicaVista != null) 1 else 2; barras[indice].progress = progreso; if (progreso >= 100) { siguiente(); return } }
            reloj.postDelayed(this, 100)   // 5 segundos por estado
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (grupo == null) { finish(); return }
        fondo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        foto = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }   // ⬛ la foto entera sobre negro (sin recortar ni agrandar)
        foto.background = Ui.fondo(Color.BLACK, Ui.dp(this, if (mio) 48 else 18).toFloat())
        foto.clipToOutline = true
        fondo.addView(foto, FrameLayout.LayoutParams(-1, -1).apply { if (!mio) { topMargin = Ui.dp(this@EstadoActivity, 72); bottomMargin = Ui.dp(this@EstadoActivity, 108); leftMargin = Ui.dp(this@EstadoActivity, 0); rightMargin = Ui.dp(this@EstadoActivity, 0) } })
        texto = Ui.texto(this, "", 28f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(Ui.dp(context, 28), 0, Ui.dp(context, 28), 0) }
        texto.breakStrategy=android.text.Layout.BREAK_STRATEGY_BALANCED
        texto.setLineSpacing(0f,1.1f)
        fondo.addView(texto, FrameLayout.LayoutParams(-1, -1).apply {
            topMargin=Ui.dp(this@EstadoActivity,72)
            bottomMargin=Ui.dp(this@EstadoActivity,if(mio) 100 else 108)
        })
        cargando = ProgressBar(this).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE); visibility = View.GONE }
        fondo.addView(cargando, FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48), Gravity.CENTER))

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
        nombres.addView(Ui.texto(this, if (mio) "Mi estado" else u.optString("nombre"), 15f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); nombres.addView(pie)
        quien.addView(nombres, LinearLayout.LayoutParams(0, -2, 1f))
        if (mio) quien.addView(Ui.texto(this, "🗑️", 20f).apply { setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0); setOnClickListener { borrar() } })
        arriba.addView(quien)
        marcas = Ui.texto(this, "", 13f, Color.WHITE, true).apply {
            background = Ui.fondo(0x66000000, Ui.dp(context, 14).toFloat()); setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE
        }
        arriba.addView(marcas, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(this@EstadoActivity, 8); leftMargin = Ui.dp(this@EstadoActivity, 6) })
        if (!mio) {
            quien.setOnLongClickListener { ancla ->
                val menu = android.widget.PopupMenu(this@EstadoActivity, ancla)
                for (i in 0 until abajo.childCount) {
                    val item = abajo.getChildAt(i) as LinearLayout
                    val etiqueta = (item.getChildAt(1) as android.widget.TextView).text
                    menu.menu.add(etiqueta).setOnMenuItemClickListener { item.performClick(); true }
                }
                menu.show()
                true
            }
        }
        fondo.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Barra de abajo: descargar, reenviar y silenciar (silenciar solo en historias de otros)
        abajo = LinearLayout(this).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 18))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x99000000.toInt(), 0))
        }
        fun accion(icono: Int, nombre: String, hacer: () -> Unit) = abajo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(context, 18), Ui.dp(context, 4), Ui.dp(context, 18), Ui.dp(context, 4))
            addView(Ui.icono(context, icono, Color.WHITE, 26))
            addView(Ui.texto(context, nombre, 12f, Color.WHITE).apply { setPadding(0, Ui.dp(context, 4), 0, 0); maxLines = 1 }, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { hacer() }
        })
        accion(R.drawable.ic_descargar, "Guardar") {
            // Solo se guarda en la galería si la persona lo confirma
            pausa = true
            android.app.AlertDialog.Builder(this).setTitle("¿Guardar en la galería?")
                .setPositiveButton("Guardar") { _, _ -> descargar() }.setNegativeButton("Cancelar", null)
                .setOnDismissListener { pausa = false }.show()
        }
        accion(R.drawable.ic_reenviar, "Reenviar") { reenviar() }
        if (!mio) accion(R.drawable.ic_silenciar, if (Silenciados.esta(this, u.optInt("id"))) "Mostrar" else "Silenciar") { silenciar(u) }
        fondo.addView(abajo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        if (!mio) abajo.visibility = View.GONE
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (mio) {
            // 👁 Quién vio mi estado
            ojo = Ui.texto(this, "👁 0", 15f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = Ui.fondo(0x55000000, Ui.dp(context, 22).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x55FFFFFF) }
                setPadding(Ui.dp(context, 20), Ui.dp(context, 9), Ui.dp(context, 20), Ui.dp(context, 9)); elevation = 4f
                setOnClickListener { verVistos(estados.getJSONObject(indice)) }
            }
            extra = ojo!!
            fondo.addView(extra, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = Ui.dp(this@EstadoActivity, 86) })
        } else {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0) }
            val emojis = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 28).toFloat()).apply { setStroke(Ui.dp(context, 1), Ui.GRIS) }
                setPadding(Ui.dp(context, 4), Ui.dp(context, 3), Ui.dp(context, 4), Ui.dp(context, 3))
            }
            for (em in listOf("❤️", "😍", "😂", "😮", "😢", "🔥", "＋")) {
                emojis.addView(Ui.texto(this, em, 22f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    contentDescription = if (em == "＋") "Más reacciones" else em
                    setOnClickListener { v ->
                        if (em == "＋") {
                            pausa = true
                            val opciones = arrayOf("🥰","👏","💜","🫶","🥺","😎","💯","✨","🤣","🙌","😘","🤍")
                            val cuadrilla = android.widget.GridLayout(this@EstadoActivity).apply { columnCount = 4 }
                            val dialogo = AlertDialog.Builder(this@EstadoActivity).setTitle("Reaccionar").setView(cuadrilla).create()
                            for (op in opciones) cuadrilla.addView(Ui.texto(this@EstadoActivity, op, 28f).apply {
                                gravity = Gravity.CENTER
                                setPadding(Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 12))
                                setOnClickListener { reaccionar(op); dialogo.dismiss() }
                            }, android.widget.GridLayout.LayoutParams().apply { width = 0; columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f) })
                            dialogo.setOnDismissListener { pausa = false }
                            dialogo.show()
                        } else {
                            reaccionar(em)
                            v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start()
                        }
                    }
                }, LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f))
            }
            col.addView(emojis)
            val fila = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 6), 0, 0) }
            val campo = android.widget.EditText(this).apply {
                hint = "Responder…"; setHintTextColor(0xAAFFFFFF.toInt()); setTextColor(Color.WHITE); textSize = 15f; maxLines = 3
                background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 24).toFloat())
                setPadding(Ui.dp(context, 18), Ui.dp(context, 10), Ui.dp(context, 18), Ui.dp(context, 10))
                setOnFocusChangeListener { _, f -> pausa = f }
            }
            fun botonEstado(icono: Int, nombre: String, accion: () -> Unit) {
                fila.addView(FrameLayout(this).apply {
                    contentDescription = nombre
                    background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat())
                    addView(Ui.icono(context, icono, Ui.ROSA, 20), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                    setOnClickListener { accion() }
                }, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { rightMargin = Ui.dp(this@EstadoActivity, 4) })
            }
            botonEstado(R.drawable.ic_descargar, "Descargar estado") { abajo.getChildAt(0).performClick() }
            botonEstado(R.drawable.ic_reenviar, "Reenviar estado") { reenviar() }
            campoResp = campo
            fila.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
            fila.addView(FrameLayout(this).apply {
                background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 22).toFloat())
                addView(Ui.icono(context, R.drawable.ic_enviar, Ui.ROSA, 20), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                setOnClickListener { val t = campo.text.toString().trim(); if (t.isNotEmpty()) { campo.setText(""); responder(t); campo.clearFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(campo.windowToken, 0) } }
            }, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { leftMargin = Ui.dp(this@EstadoActivity, 4) })
            col.addView(fila)
            extra = col
            fondo.addView(extra, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = Ui.dp(this@EstadoActivity, 6) })
        }

        // Tocar a la izquierda = anterior, a la derecha = siguiente, mantener = pausa
        fondo.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> pausa = true
                MotionEvent.ACTION_UP -> { pausa = false; if (e.eventTime - e.downTime < 250) { if (e.x < v.width / 3f) anterior() else siguiente() } }
                MotionEvent.ACTION_CANCEL -> pausa = false
            }
            true
        }
        // 🔍 Zoom como WhatsApp: se agranda donde están los dedos, se puede mover mientras pellizcas y al soltar vuelve suave
        var focoX = 0f; var focoY = 0f
        val detectorZoom = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean {
                if (foto.visibility != View.VISIBLE) return false
                foto.animate().cancel()
                foto.pivotX = d.focusX - foto.left; foto.pivotY = d.focusY - foto.top
                focoX = d.focusX; focoY = d.focusY
                return true
            }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                if (foto.visibility != View.VISIBLE) return false
                pausa = true
                val z = (foto.scaleX * d.scaleFactor).coerceIn(1f, 5f)
                foto.scaleX = z; foto.scaleY = z
                foto.translationX += d.focusX - focoX; foto.translationY += d.focusY - focoY
                focoX = d.focusX; focoY = d.focusY
                return true
            }
        }).apply { isQuickScaleEnabled = false }
        fondo.setOnTouchListener { v, e ->
            detectorZoom.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pausa = true; fondo.tag = false }
                MotionEvent.ACTION_POINTER_DOWN -> { pausa = true; fondo.tag = true }
                MotionEvent.ACTION_UP -> {
                    pausa = false
                    if (fondo.tag == true) { foto.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start() }
                    else if (e.eventTime - e.downTime < 250) { if (e.x < v.width / 3f) anterior() else siguiente() }
                }
                MotionEvent.ACTION_CANCEL -> { pausa = false; foto.scaleX = 1f; foto.scaleY = 1f; foto.translationX = 0f; foto.translationY = 0f }
            }
            true
        }
        setContentView(fondo)
        // 📱 La foto o el video ocupan toda la pantalla, pero el nombre y la hora quedan debajo de la barra del celular
        // y los botones de abajo encima de la barra de gestos (sin cortarse), como WhatsApp
        val arribaPad = arriba.paddingTop; val abajoPad = abajo.paddingBottom
        @Suppress("DEPRECATION")
        fondo.setOnApplyWindowInsetsListener { _, ins ->
            val (sup, inf) = if (android.os.Build.VERSION.SDK_INT >= 30)
                ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()).let { it.top to it.bottom }
            else ins.stableInsetTop to ins.stableInsetBottom
            val teclado = if (android.os.Build.VERSION.SDK_INT >= 30) ins.getInsets(android.view.WindowInsets.Type.ime()).bottom > 0 else false
            arriba.setPadding(arriba.paddingLeft, arribaPad + sup, arriba.paddingRight, arriba.paddingBottom)
            abajo.setPadding(abajo.paddingLeft, abajo.paddingTop, abajo.paddingRight, abajoPad + inf)
            if (::extra.isInitialized) (extra.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                // Mi estado: el 👁 va encima de Guardar y Reenviar, sin taparlos
                val m = if (mio) (if (abajo.height > 0) abajo.height else Ui.dp(this, 80) + inf) + Ui.dp(this, 10)
                    else Ui.dp(this, 6) + if (teclado) 0 else inf   // con el teclado abierto ya sube solo
                if (lp.bottomMargin != m) { lp.bottomMargin = m; extra.layoutParams = lp }
            }
            ins
        }
        if (mio) abajo.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) (extra.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val m = (bottom - top) + Ui.dp(this, 10)
                if (lp.bottomMargin != m) { lp.bottomMargin = m; extra.layoutParams = lp }
            }
        }
        fondo.requestApplyInsets()
        indice = (0 until estados.length()).firstOrNull { !estados.getJSONObject(it).optBoolean("visto") && !mio } ?: 0
        if (inicio in 0 until estados.length()) indice = inicio; inicio = -1
        mostrar()
    }

    override fun onDestroy() { revision++; clip?.stopPlayback(); super.onDestroy(); reloj.removeCallbacksAndMessages(null); musicaVista?.parar() }
    override fun onPause() { activo=false; clip?.pause(); super.onPause(); musicaVista?.pausar(true) }
    override fun onResume() { activo=true; clip?.start(); super.onResume(); musicaVista?.pausar(false) }
    private var musicaVista: TarjetaMusica? = null

    private fun mostrar() {
        val turno=++revision
        clip?.let { it.stopPlayback(); fondo.removeView(it) }; clip=null
        reloj.removeCallbacks(paso)
        barras.forEachIndexed { i, b -> b.progress = if (i < indice) 100 else 0 }
        progreso = 0
        val e = estados.getJSONObject(indice)
        val f = e.optString("foto").takeIf { !e.isNull("foto") && it.isNotEmpty() }
        // ⬇️ Los que siguen se van bajando mientras ves este
        if(Api.prefs.getBoolean("precargar",true)) for (k in indice + 1..minOf(indice + 2, estados.length() - 1)) estados.getJSONObject(k).let { n -> if (!n.isNull("foto")) Imagenes.precargar(n.optString("foto"), 1600) }
        val conVideo = e.optString("video").startsWith("/archivos/")   // 🎥 estado de video: fondo negro y texto abajo, como WhatsApp
        if (f != null || conVideo) { foto.visibility = if (f != null) View.VISIBLE else View.GONE; foto.setImageDrawable(null); fondo.setBackgroundColor(Color.BLACK)
            texto.textSize = 18f; texto.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; texto.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 8))
            texto.setShadowLayer(8f, 0f, 0f, Color.BLACK)
        } else { foto.visibility = View.GONE; foto.setImageDrawable(null)
            fondo.setBackgroundColor(try { Color.parseColor(e.optString("color", "#1A1A1A")) } catch (_: Exception) { Ui.PANEL })
            texto.textSize = 28f; texto.gravity = Gravity.CENTER; texto.setPadding(Ui.dp(this, 28), 0, Ui.dp(this, 28), 0)
        }
        texto.setAutoSizeTextTypeUniformWithConfiguration(10,if(f==null && !conVideo) 32 else 20,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        texto.text = e.optString("texto").replace(Regex("\n{3,}"),"\n\n")
        // 🎵 Si el estado tiene canción: suena y la letra avanza (dura 10 s en vez de 5)
        musicaVista?.let { it.parar(); fondo.removeView(it) }; musicaVista = null
        e.optJSONObject("musica")?.let { m ->
            musicaVista = TarjetaMusica(this, m)
            if (m.has("x") && m.has("y")) colocarCancion(fondo, musicaVista!!, m, false)
            else fondo.addView(musicaVista, FrameLayout.LayoutParams(-1, -2, if (f == null && e.optString("texto").isEmpty()) Gravity.CENTER else Gravity.TOP).apply { topMargin = Ui.dp(this@EstadoActivity, 120) })
        }
        val vistas = e.optJSONArray("vistas")
        pie.text = Ui.haceCuanto(e.optLong("creado"))
        val conMarca = e.optJSONArray("marcados")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { p ->
            if (p.optInt("id") == Api.yo.optInt("id")) "Tú" else p.optString("nombre") } } }.orEmpty()
        marcas.text = "🏷️ Con " + conMarca.joinToString(", ")
        marcas.visibility = if (conMarca.isEmpty()) View.GONE else View.VISIBLE
        ojo?.text = (vistas?.length() ?: 0).let { n -> "👁  " + if (n == 1) "1 vista" else "$n vistas" }
        val ruta=e.optString("video")
        if(ruta.startsWith("/archivos/")) {
            cargando.visibility=View.VISIBLE
            val v=android.widget.VideoView(this)
            clip=v
            // Centrado en la pantalla (como WhatsApp): la barra de abajo queda encima, no lo empuja hacia arriba
            fondo.addView(v,0,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
            v.setOnCompletionListener { if(turno==revision) siguiente() }
            v.setOnErrorListener { _,_,_ -> if(turno==revision) { Ui.aviso(this,"Vídeo no compatible"); siguiente() }; true }
            enFondo({ CacheEstados.obtener(this,ruta) }) { archivo ->
                if(turno==revision) {
                    v.setOnPreparedListener {
                        if(turno==revision) {
                            cargando.visibility=View.GONE
                            ServicioMusica.interrumpir()
                            if(activo) v.start()
                            empezar(e)
                        }
                    }
                    v.setVideoPath(archivo.path)
                }
            }
            return
        }
        if (f == null) { empezar(e); return }
        // Como WhatsApp: primero se descarga, y la barra solo avanza cuando la foto ya se ve
        cargando.visibility = View.VISIBLE
        val este = indice
        Imagenes.cargar(f, 1600) { bmp ->
            if (isFinishing || este != indice) return@cargar
            cargando.visibility = View.GONE
            if (bmp == null) { pie.text = "No se pudo descargar este estado"; return@cargar }
            foto.setImageBitmap(bmp); foto.alpha = 0f; foto.animate().alpha(1f).setDuration(180).start()
            empezar(e)
        }
    }

    private fun empezar(e: JSONObject) {
        if (!mio) marcarVisto(e.optInt("id"))
        if (!mio && !e.optBoolean("visto")) { e.put("visto", true); Thread { try { Api.post("/api/estados/${e.optInt("id")}/visto") } catch (_: Exception) {} }.start() }
        reloj.removeCallbacks(paso)
        // 🎵 Con canción: el estado espera a que la música esté descargada y sonando (no avanza antes)
        val mv = musicaVista
        if (mv == null) { reloj.postDelayed(paso, 100); return }
        cargando.visibility = View.VISIBLE
        val este = indice
        mv.iniciar { _ -> if (isFinishing || este != indice) return@iniciar; cargando.visibility = View.GONE; reloj.removeCallbacks(paso); reloj.postDelayed(paso, 100) }
        // ⬇️ La canción del siguiente estado se va bajando de una vez
        if (indice + 1 < estados.length()) estados.getJSONObject(indice + 1).optJSONObject("musica")?.optString("audio")?.let { Musica.precargar(this, it) }
    }

    /** 👁 Lista de quién vio el estado, con su reacción. */
    private fun verVistos(e: JSONObject) {
        pausa = true
        val v = e.optJSONArray("vistos") ?: org.json.JSONArray()
        val col = Ui.columna(this, 18).apply { background = Ui.fondo(0xFF1C1C1E.toInt(), Ui.dp(context, 22).toFloat()) }
        col.addView(Ui.texto(this, "👁 Visto por ${v.length()}", 17f, Color.WHITE, true).apply { setPadding(0, 0, 0, Ui.dp(context, 10)) })
        if (v.length() == 0) col.addView(Ui.texto(this, "Nadie lo ha visto todavía", 14f, Ui.GRIS))
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until v.length()) { val p = v.getJSONObject(i)
            lista.addView(Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8))
                addView(Ui.avatar(context, 42, p.optString("nombre"), p.optString("foto").takeIf { !p.isNull("foto") && it.isNotEmpty() }))
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, 0, 0)
                    addView(Ui.texto(context, p.optString("nombre"), 15f, Color.WHITE, true))
                    addView(Ui.texto(context, Ui.haceCuanto(p.optLong("hora")), 12f, Ui.GRIS)) }, LinearLayout.LayoutParams(0, -2, 1f))
                if (!p.isNull("reaccion")) addView(Ui.texto(context, p.optString("reaccion"), 24f))
            }) }
        col.addView(android.widget.ScrollView(this).apply { addView(lista) }, LinearLayout.LayoutParams(-1, minOf(Ui.dp(this, 420), Ui.dp(this, 66) * maxOf(1, v.length()))))
        android.app.AlertDialog.Builder(this).setView(col).setOnDismissListener { pausa = false }.show().window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private fun reaccionar(emoji: String) {
        val e = estados.getJSONObject(indice)
        Thread { val ok = try { Api.post("/api/estados/${e.optInt("id")}/reaccion", "emoji" to emoji); true } catch (_: Exception) { false }
            runOnUiThread { Ui.aviso(this, if (ok) "$emoji Reacción enviada" else "No se pudo enviar") } }.start()
    }

    private fun responder(t: String) {
        val e = estados.getJSONObject(indice)
        Thread { val ok = try { Api.post("/api/estados/${e.optInt("id")}/responder", "texto" to t); true } catch (_: Exception) { false }
            runOnUiThread { Ui.aviso(this, if (ok) "💬 Respuesta enviada" else "No se pudo enviar") } }.start()
    }

    private fun siguiente() {
        if (indice < estados.length() - 1) { indice++; mostrar(); return }
        // ▶️ Se acabaron los de esta persona: sigue con la próxima de la lista
        val pos = cola.indexOfFirst { it === g }
        if (!mio && pos >= 0 && pos + 1 < cola.size) cambiarPersona(cola[pos + 1], -1, true) else finish()
    }
    private fun anterior() {
        if (indice > 0) { indice--; mostrar(); return }
        val pos = cola.indexOfFirst { it === g }
        if (!mio && pos > 0) cambiarPersona(cola[pos - 1], cola[pos - 1].optJSONArray("estados")?.length()?.minus(1) ?: 0, false)
        else mostrar()
    }

    /** Abre los estados de otra persona con un deslizamiento, como al pasar de historia en WhatsApp. */
    private fun cambiarPersona(otro: JSONObject, desde: Int, adelante: Boolean) {
        if ((otro.optJSONArray("estados")?.length() ?: 0) == 0) { finish(); return }
        reloj.removeCallbacksAndMessages(null); clip?.pause(); musicaVista?.parar()
        grupo = otro; inicio = desde
        startActivity(Intent(this, EstadoActivity::class.java))
        if (adelante) overridePendingTransition(R.anim.entra_derecha, R.anim.sale_izquierda)
        else overridePendingTransition(R.anim.entra_izquierda, R.anim.sale_derecha)
        finish()
    }

    /** Imagen del estado actual: la foto tal cual, o el texto dibujado sobre su color. */
    private fun imagenActual(): android.graphics.Bitmap? {
        (foto.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { if (foto.visibility == View.VISIBLE) return it }
        if (fondo.width == 0) return null
        val bm = android.graphics.Bitmap.createBitmap(fondo.width, fondo.height, android.graphics.Bitmap.Config.ARGB_8888)
        val ocultos = listOf(abajo, fondo.getChildAt(3), extra)   // sin barras ni botones
        ocultos.forEach { it.visibility = View.INVISIBLE }
        fondo.draw(android.graphics.Canvas(bm))
        ocultos.forEach { it.visibility = View.VISIBLE }
        return bm
    }

    private fun descargar() {
        val ruta=estados.getJSONObject(indice).optString("video")
        if(ruta.startsWith("/archivos/")) {
            enFondo({
                val origen=CacheEstados.obtener(this,ruta)
                val nombre="AsunaChat_"+System.currentTimeMillis()+".mp4"
                if(android.os.Build.VERSION.SDK_INT>=29) {
                    val datos=android.content.ContentValues().apply {
                        put("_display_name",nombre); put("mime_type","video/mp4"); put("relative_path","Movies/AsunaChat")
                    }
                    val destino=contentResolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,datos) ?: error("No se pudo guardar")
                    contentResolver.openOutputStream(destino)!!.use { out -> origen.inputStream().use { it.copyTo(out) } }
                    "Vídeo guardado en Movies/AsunaChat"
                } else {
                    val destino=java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES),nombre)
                    origen.copyTo(destino)
                    "Guardado en "+destino.path
                }
            }) { Ui.aviso(this,it) }
            return
        }
        val bm = imagenActual() ?: run { Ui.aviso(this, "Espera a que cargue"); return }
        val nombre = "AsunaChat_${System.currentTimeMillis()}.jpg"
        enFondo({
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val v = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, nombre)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AsunaChat")
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw Api.Error(0, "No pude guardar")
                contentResolver.openOutputStream(uri)!!.use { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                "Guardada en Galería › AsunaChat"
            } else {
                val dir = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "AsunaChat").apply { mkdirs() }
                java.io.FileOutputStream(java.io.File(dir, nombre)).use { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                "Guardada en ${dir.path}"
            }
        }) { Ui.aviso(this, "⬇️ $it") }
    }

    private fun reenviar() {
        pausa = true
        val e = estados.getJSONObject(indice)
        val bm = if (foto.visibility == View.VISIBLE) imagenActual() else null
        val autor = if (mio) "mi historia" else "la historia de " + g.getJSONObject("usuario").optString("nombre")
        enFondo({ Api.get("/api/chats").getJSONArray("chats") }) { chats ->
            if (chats.length() == 0) { Ui.aviso(this, "No tienes chats todavía"); pausa = false; return@enFondo }
            val lista = (0 until chats.length()).map { chats.getJSONObject(it) }
            AlertDialog.Builder(this).setTitle("Reenviar a…")
                .setItems(lista.map { it.optString("nombre") }.toTypedArray()) { _, i ->
                    val chat = lista[i]
                    val t = e.optString("texto").let { if (it.isEmpty()) "📸 De $autor" else "📸 De $autor: $it" }
                    enFondo({
                        val b64 = bm?.let { val o = java.io.ByteArrayOutputStream(); it.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o); android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP) }
                        val subida=e.optString("video").takeIf { it.startsWith("/archivos/") }?.let {
                            val f=CacheEstados.obtener(this,it)
                            Api.subir("archivo",{ f.inputStream() },f.length(),"estado.mp4","video/mp4")
                        }
                        Api.post("/api/chats/${chat.optInt("id")}/mensajes", "texto" to t, "foto" to b64,"archivo_subida" to subida,"tipo" to "video")
                    }) { Ui.aviso(this, "Enviado a ${chat.optString("nombre")}"); pausa = false }
                }
                .setOnCancelListener { pausa = false }.show()
        }
    }

    private fun silenciar(u: JSONObject) {
        val id = u.optInt("id"); val ya = Silenciados.esta(this, id)
        Silenciados.poner(this, id, !ya)
        Ui.aviso(this, if (ya) "Verás otra vez las historias de ${u.optString("nombre")}" else "🔕 Historias de ${u.optString("nombre")} silenciadas")
        finish()
    }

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
    private var video:android.net.Uri?=null
    private var previa:android.widget.VideoView?=null
    private var reproductor: androidx.media3.exoplayer.ExoPlayer? = null   // ✨ video con filtro
    private var vistaReproductor: View? = null
    private var filtro = Filtros.NORMAL
    private var fotoBase: android.graphics.Bitmap? = null    // la foto sin filtro, para poder cambiarlo
    private var tiraFiltros: View? = null
    private val marcados = linkedMapOf<Int, String>()        // 🏷️ id → nombre de las personas marcadas
    private var vistaMarcados: android.widget.TextView? = null

    /** 🏷️ Marcar personas en la historia (como en Instagram): les llega un aviso por chat. */
    private fun elegirMarcados() {
        enFondo({ Api.get("/api/chats").getJSONArray("chats") }) { chats ->
            val gente = (0 until chats.length()).mapNotNull { i -> chats.getJSONObject(i).takeIf { it.optString("tipo") == "privado" }?.optJSONObject("otro") }
                .filter { it.optInt("id") > 0 && !it.optBoolean("bloqueado") }.distinctBy { it.optInt("id") }
            if (gente.isEmpty()) { Ui.aviso(this, "No tienes chats con nadie todavía"); return@enFondo }
            val elegidos = BooleanArray(gente.size) { gente[it].optInt("id") in marcados }
            AlertDialog.Builder(this).setTitle("🏷️ Marcar personas")
                .setMultiChoiceItems(gente.map { it.optString("nombre") }.toTypedArray(), elegidos) { _, i, si -> elegidos[i] = si }
                .setPositiveButton("Listo") { _, _ ->
                    marcados.clear()
                    gente.forEachIndexed { i, p -> if (elegidos[i] && marcados.size < 20) marcados[p.optInt("id")] = p.optString("nombre") }
                    vistaMarcados?.let {
                        it.text = "🏷️ Con " + marcados.values.joinToString(", ")
                        it.visibility = if (marcados.isEmpty()) View.GONE else View.VISIBLE
                    }
                }.setNegativeButton("Cancelar", null).show()
        }
    }

    /** ⬛ Fondo de la foto: negro (por defecto), la misma foto oscurecida, un color o otra foto. */
    private fun elegirFondo() {
        if (fotoBase == null) { Ui.aviso(this, "Primero elige una foto"); return }
        val opciones = listOf("⬛ Negro" to Color.BLACK, "🌫️ La misma foto (oscura)" to 0, "⬜ Blanco" to Color.WHITE,
            "🩷 Rosa" to 0xFFE91E63.toInt(), "💜 Morado" to 0xFF6254D9.toInt(), "💙 Azul" to 0xFF1E88E5.toInt(), "🖼️ Otra foto de la galería…" to 0)
        AlertDialog.Builder(this).setTitle("Fondo de la foto").setItems(opciones.map { it.first }.toTypedArray()) { _, i ->
            when (i) {
                1 -> vistaFoto.ponerFondo(FotoAjustable.FONDO_FOTO)
                opciones.size - 1 -> try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*"), 10) }
                    catch (_: Exception) { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 10) }
                else -> vistaFoto.ponerFondo(if (i == 0) FotoAjustable.FONDO_NEGRO else FotoAjustable.FONDO_COLOR, opciones[i].second)
            }
        }.show()
    }
    private fun soltarPrevia() {
        previa?.let { it.stopPlayback(); lienzo.removeView(it) }
        previa=null
        reproductor?.release(); reproductor=null
        vistaReproductor?.let { lienzo.removeView(it) }; vistaReproductor=null
    }
    private fun quitarVideo() { soltarPrevia(); video=null }

    /** Muestra el video en bucle; con filtro se usa el reproductor de Media3 para verlo ya aplicado. */
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    private fun mostrarVideo(uri: android.net.Uri) {
        soltarPrevia()
        if (filtro == Filtros.NORMAL) {
            previa=android.widget.VideoView(this).also { v ->
                lienzo.addView(v,0,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                v.setOnPreparedListener { it.isLooping=true; v.start() }
                v.setVideoURI(uri)
            }
            return
        }
        val ex = androidx.media3.exoplayer.ExoPlayer.Builder(this).build()
        ex.setVideoEffects(listOf<androidx.media3.common.Effect>(Filtros.Efecto(filtro)))
        val pv = androidx.media3.ui.PlayerView(this).apply {
            useController = false; setShutterBackgroundColor(Color.BLACK)
            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            player = ex
        }
        lienzo.addView(pv, 0, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        ex.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri))
        ex.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
        ex.prepare(); ex.play()
        reproductor = ex; vistaReproductor = pv
    }

    /** ✨ Pone el filtro elegido a la foto o al video de la historia. */
    private fun ponerFiltro(i: Int) {
        filtro = i
        video?.let { mostrarVideo(it); return }
        val base = fotoBase ?: return
        if (i == Filtros.NORMAL) { vistaFoto.poner(base); return }
        Ui.aviso(this, "✨ ${Filtros.NOMBRES[i]}…")
        enFondo({ Filtros.aplicar(base, i) }) { if (filtro == i && fotoBase === base) vistaFoto.poner(it) }
    }

    /** Tira de filtros encima de los botones (se abre y cierra con el botón Filtros). */
    private fun alternarFiltros(raiz: FrameLayout) {
        tiraFiltros?.let { raiz.removeView(it); tiraFiltros = null; return }
        if (video == null && fotoBase == null) { Ui.aviso(this, "Elige una foto o un video para ponerle filtro"); return }
        val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0) }
        val chips = mutableListOf<android.widget.TextView>()
        fun pintar() = chips.forEachIndexed { j, c -> c.background = Ui.fondo(if (j == filtro) 0xE6FFFFFF.toInt() else 0x66000000, Ui.dp(this, 16).toFloat()); c.setTextColor(if (j == filtro) Ui.NEGRO else Color.WHITE) }
        Filtros.NOMBRES.forEachIndexed { i, n ->
            val chip = Ui.texto(this, "${Filtros.EMOJIS[i]} $n", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; setPadding(Ui.dp(context, 14), Ui.dp(context, 8), Ui.dp(context, 14), Ui.dp(context, 8))
                setOnClickListener { if (filtro != i) { ponerFiltro(i); pintar() } }
            }
            chips += chip
            fila.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(this@NuevoEstadoActivity, 6) })
        }
        pintar()
        val tira = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(fila) }
        raiz.addView(tira, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = Ui.dp(this@NuevoEstadoActivity, 122) })
        tiraFiltros = tira
    }
    private var musica: JSONObject? = null           // 🎵 canción elegida
    private var tarjetaMusica: TarjetaMusica? = null
    private lateinit var lienzo: FrameLayout
    private lateinit var vistaFoto: FotoAjustable

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        lienzo = FrameLayout(this).apply { setBackgroundColor(Color.parseColor(colores[0])) }
        vistaFoto = FotoAjustable(this).apply { visibility = View.GONE }   // 🤏 se puede mover y hacer zoom (como Facebook)
        lienzo.addView(vistaFoto, FrameLayout.LayoutParams(-1, -1))
        val campo = Ui.campo(this, "Escribe algo…").apply {
            background = null; gravity = Gravity.CENTER; textSize = 30f; setTextColor(Color.WHITE); setHintTextColor(0x99FFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setShadowLayer(10f, 0f, 2f, 0x88000000.toInt())
        }
        val cuenta=Ui.texto(this,"0 / 300",13f,Color.WHITE,true)
        campo.filters=arrayOf(android.text.InputFilter { src,start,end,dst,a,b ->
            val libres=300-Character.codePointCount(dst,0,a)-Character.codePointCount(dst,b,dst.length)
            val parte=src.subSequence(start,end).toString()
            if(parte.codePointCount(0,parte.length)<=libres) null else parte.substring(0,parte.offsetByCodePoints(0,maxOf(0,libres)))
        })
        campo.maxLines=10
        campo.breakStrategy=android.text.Layout.BREAK_STRATEGY_BALANCED
        campo.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun afterTextChanged(s:android.text.Editable) {
                val n=Character.codePointCount(s,0,s.length)
                cuenta.text="$n / 300"
                campo.textSize=when { n>160 -> 16f; n>70 -> 21f; else -> 30f }
            }
        })
        lienzo.addView(campo, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        lienzo.addView(cuenta,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin=Ui.dp(this@NuevoEstadoActivity,142) })
        var arrastrandoTexto = false
        var inicioTextoX = 0f; var inicioTextoY = 0f
        var baseTextoX = 0f; var baseTextoY = 0f
        campo.isLongClickable = false
        campo.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    inicioTextoX = e.rawX; inicioTextoY = e.rawY
                    baseTextoX = campo.translationX; baseTextoY = campo.translationY
                    arrastrandoTexto = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - inicioTextoX; val dy = e.rawY - inicioTextoY
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > Ui.dp(this, 8)) arrastrandoTexto = true
                    if (arrastrandoTexto) {
                        campo.clearFocus()
                        campo.translationX = (baseTextoX + dx).coerceIn(-lienzo.width / 3f, lienzo.width / 3f)
                        campo.translationY = (baseTextoY + dy).coerceIn(-lienzo.height / 3f, lienzo.height / 3f)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!arrastrandoTexto) {
                        campo.requestFocus()
                        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(campo, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        v.performClick()
                    }
                    arrastrandoTexto = false
                }
                MotionEvent.ACTION_CANCEL -> arrastrandoTexto = false
            }
            true
        }
        raiz.addView(lienzo, FrameLayout.LayoutParams(-1, -1))

        // Arriba: cerrar + título
        val arriba = Ui.fila(this).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 34), Ui.dp(context, 14), Ui.dp(context, 14))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x99000000.toInt(), 0)) }
        arriba.addView(Ui.texto(this, "✕", 20f, Color.WHITE, true).apply { gravity = Gravity.CENTER
            background = Ui.fondo(0x55000000, Ui.dp(context, 21).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x33FFFFFF) }; setOnClickListener { finish() } },
            LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)))
        arriba.addView(Ui.texto(this, "Nueva historia", 18f, Color.WHITE, true).apply { setPadding(Ui.dp(context, 14), 0, 0, 0) })
        raiz.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        vistaMarcados = Ui.texto(this, "", 13f, Color.WHITE, true).apply {
            background = Ui.fondo(0x66000000, Ui.dp(context, 14).toFloat()); setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE
            setOnClickListener { elegirMarcados() }
        }
        raiz.addView(vistaMarcados, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = Ui.dp(this@NuevoEstadoActivity, 96); leftMargin = Ui.dp(this@NuevoEstadoActivity, 16); rightMargin = Ui.dp(this@NuevoEstadoActivity, 16) })

        // Abajo: botones redondos de vidrio + Publicar
        fun redondo(ic: Int, t: String, hacer: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setOnClickListener { hacer() }
            addView(FrameLayout(context).apply { background = Ui.fondo(0x40FFFFFF, Ui.dp(context, 26).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x55FFFFFF) }
                addView(Ui.icono(context, ic, Color.WHITE, 22), FrameLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), Gravity.CENTER)) },
                LinearLayout.LayoutParams(Ui.dp(context, 52), Ui.dp(context, 52)))
            addView(Ui.texto(context, t, 11f, Color.WHITE).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 5), 0, 0) })
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 66), -2) }
        val abajo = Ui.fila(this).apply { setPadding(Ui.dp(context, 12), Ui.dp(context, 30), Ui.dp(context, 14), Ui.dp(context, 24))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xAA000000.toInt(), 0)) }
        abajo.addView(redondo(R.drawable.ic_paleta, "Color") {
            quitarVideo(); color = (color + 1) % colores.size; fotoB64 = null; fotoBase = null; vistaFoto.visibility = View.GONE; lienzo.setBackgroundColor(Color.parseColor(colores[color]))
            tiraFiltros?.let { raiz.removeView(it); tiraFiltros = null } })
        abajo.addView(redondo(R.drawable.ic_filtro, "Filtros") { alternarFiltros(raiz) })
        abajo.addView(redondo(R.drawable.ic_img, "Fondo") { elegirFondo() })
        abajo.addView(redondo(R.drawable.ic_cam, "Cámara") { camara() })
        abajo.addView(redondo(R.drawable.ic_musica, "Música") { Musica.elegir(this) { m -> ponerMusica(m) } })
        abajo.addView(redondo(R.drawable.ic_grupo, "Marcar") { elegirMarcados() })
        abajo.addView(redondo(R.drawable.ic_img, "Galería") {
            try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("image/*","video/*")),8) }
            catch (_: Exception) { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 8) } })
        abajo.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        abajo.addView(Ui.fila(this).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(context, 26).toFloat()); setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 16), 0)
            addView(Ui.texto(context, "Publicar", 15f, Ui.NEGRO, true))
            addView(Ui.icono(context, R.drawable.ic_enviar, Ui.NEGRO, 20), LinearLayout.LayoutParams(Ui.dp(context, 20), Ui.dp(context, 20)).apply { leftMargin = Ui.dp(context, 8) })
            setOnClickListener {
                val t = campo.text.toString().trim()
                val uri=video
                if (uri==null && t.isEmpty() && fotoB64 == null && musica == null) { Ui.aviso(this@NuevoEstadoActivity, "Escribe algo, elige una foto o una canción"); return@setOnClickListener }
                isEnabled = false; alpha = 0.6f
                val publicar=this
                // La foto se publica tal como quedó acomodada en la pantalla (zoom y posición)
                val recorte = if (fotoB64 != null) vistaFoto.recorte() else null
                // ✨ Video con filtro: primero se aplica el filtro y luego se sube
                if (uri != null && filtro != Filtros.NORMAL) {
                    isEnabled = true; alpha = 1f   // la ventana del filtro no deja tocar nada mientras trabaja
                    Convertidor.convertir(this@NuevoEstadoActivity, uri, 0, { u -> subir(u, t, null, publicar) }, filtro = filtro)
                    return@setOnClickListener
                }
                subir(uri, t, recorte, publicar)
            } }, LinearLayout.LayoutParams(-2, Ui.dp(this, 52)))
        raiz.addView(android.widget.HorizontalScrollView(this).apply { isFillViewport=true; addView(abajo) }, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(raiz)
        if (intent.getBooleanExtra("camara", false) && s == null) camara()
    }

    private fun subir(uri: android.net.Uri?, t: String, recorte: android.graphics.Bitmap?, publicar: View) {
        publicar.isEnabled = false; publicar.alpha = 0.6f
                enFondo({
                    try {
                    val f = recorte?.let { b -> java.io.ByteArrayOutputStream().also { o -> b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, o) }
                        .toByteArray().let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) } } ?: fotoB64
                    val subida=uri?.let { u ->
                        val tam=contentResolver.openAssetFileDescriptor(u,"r")?.use { it.length } ?: -1
                        require(tam in 1L..100L*1024*1024) { "Elige un vídeo local de hasta 100 MB" }
                        Api.subir("archivo",{ contentResolver.openInputStream(u)!! },tam,"estado.mp4",contentResolver.getType(u).orEmpty())
                    }
                    Api.post("/api/estados","video_subida" to subida, "texto" to t, "color" to colores[color], "foto" to f, "musica" to musica,
                        "marcados" to org.json.JSONArray(marcados.keys.toList()))
                    } finally { runOnUiThread { publicar.isEnabled=true; publicar.alpha=1f } } }) { Ui.aviso(this@NuevoEstadoActivity, "Publicado ✨"); finish() }
    }

    /** 🎵 Pone la canción en la historia (suena y se ve la letra). Tocar la tarjeta = quitarla. */
    private fun ponerMusica(m: JSONObject) {
        tarjetaMusica?.let { it.parar(); lienzo.removeView(it) }
        musica = m
        tarjetaMusica = TarjetaMusica(this, m).apply {
            setOnClickListener { Ui.confirmar(this@NuevoEstadoActivity, "🎵 Quitar canción", "¿Quitar «${m.optString("titulo")}» de la historia?", "Quitar") {
                parar(); lienzo.removeView(this); tarjetaMusica = null; musica = null } }
        }
        colocarCancion(lienzo, tarjetaMusica!!, m, true)
        Ui.aviso(this, "Arrastra la canción para moverla. Tócala para quitarla.")
        tarjetaMusica?.iniciar()
    }
    override fun onPause() { super.onPause(); tarjetaMusica?.pausar(true); reproductor?.pause() }
    override fun onResume() { super.onResume(); tarjetaMusica?.pausar(false); reproductor?.play() }
    override fun onDestroy() { super.onDestroy(); tarjetaMusica?.parar(); soltarPrevia() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK) return
        // 🖼️ Otra foto como fondo
        if (req == 10) { val u = data?.data ?: return
            enFondo({ Ui.fotoEnBase64(this, u) ?: throw Api.Error(0, "No pude leer esa foto") }) {
                val d = android.util.Base64.decode(it, android.util.Base64.DEFAULT)
                vistaFoto.ponerFondo(FotoAjustable.FONDO_IMAGEN, imagen = android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size))
            }
            return }
        val uri = data?.data ?: (if (req == 9) fotoCamara else null) ?: return
        if (req != 8 && req != 9) return
        quitarVideo()
        // 📷 Lo que llega de la cámara ya trae su filtro puesto: aquí empieza sin filtro
        if (req == 9) filtro = Filtros.NORMAL
        if(contentResolver.getType(uri)?.startsWith("video/")==true) {
            fotoB64=null; fotoBase=null; vistaFoto.visibility=View.GONE; video=uri
            mostrarVideo(uri)
            return
        }
        enFondo({ Ui.fotoEnBase64(this, uri) ?: throw Api.Error(0, "No pude leer esa foto") }) {
            fotoB64 = it
            val datos = android.util.Base64.decode(it, android.util.Base64.DEFAULT)
            fotoBase = android.graphics.BitmapFactory.decodeByteArray(datos, 0, datos.size)
            vistaFoto.poner(fotoBase)
            if (filtro != Filtros.NORMAL) ponerFiltro(filtro)
            vistaFoto.visibility = View.VISIBLE; lienzo.setBackgroundColor(Color.BLACK)
            Ui.aviso(this, "Pellizca y arrastra la foto. Doble toque para restablecer.")
            vistaFoto.alpha = 0f; vistaFoto.scaleX = 1.08f; vistaFoto.scaleY = 1.08f
            vistaFoto.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).start()
        }
    }

    /** 📷 Foto con la cámara a resolución completa (no la miniatura). */
    private var fotoCamara: android.net.Uri? = null
    private fun camara() { startActivityForResult(Intent(this, CamaraActivity::class.java), 9) }
    private fun camaraSistema() {
        val f = java.io.File(java.io.File(cacheDir, "adjuntos").apply { mkdirs() }, "historia_${System.currentTimeMillis()}.jpg")
        fotoCamara = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", f)
        val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, fotoCamara)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivityForResult(i, 9) } catch (_: Exception) { Ui.aviso(this, "No encontré la cámara") }
    }
}

/** Personas cuyas historias el usuario ocultó (se guarda solo en este celular). */
object Silenciados {
    private fun prefs(c: android.content.Context) = c.getSharedPreferences("asunachat", android.content.Context.MODE_PRIVATE)
    fun todos(c: android.content.Context): Set<String> = prefs(c).getStringSet("silenciados", emptySet()) ?: emptySet()
    fun esta(c: android.content.Context, id: Int) = id.toString() in todos(c)
    fun poner(c: android.content.Context, id: Int, si: Boolean) {
        val n = todos(c).toMutableSet(); if (si) n.add(id.toString()) else n.remove(id.toString())
        prefs(c).edit().putStringSet("silenciados", n).apply()
    }
}

/** ⭕ Anillo partido como WhatsApp: una raya por estado; blanco = sin ver, gris = visto. */
class AnilloEstados(c: android.content.Context, private val total: Int, private val vistos: Int) : View(c) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 2.5f * c.resources.displayMetrics.density; strokeCap = android.graphics.Paint.Cap.ROUND }
    override fun onDraw(cv: android.graphics.Canvas) {
        if (total <= 0) return
        val m = p.strokeWidth; val r = android.graphics.RectF(m, m, width - m, height - m)
        val hueco = if (total > 1) 6f else 0f; val tramo = 360f / total
        for (i in 0 until total) {
            p.color = if (i < vistos) 0xFF5A5A5A.toInt() else Color.WHITE
            cv.drawArc(r, -90f + i * tramo + hueco / 2, tramo - hueco, false, p)
        }
    }
}

/**
 * 🤏 Foto que se acomoda con los dedos (como al subir una historia en Facebook):
 * pellizcar = zoom, arrastrar = mover, doble toque = volver a como estaba. Nunca deja bordes vacíos.
 */
class FotoAjustable(c: android.content.Context) : ImageView(c) {
    private var foto: android.graphics.Bitmap? = null
    private val m = android.graphics.Matrix()
    private var escalaMin = 1f
    private var escalaMax = 1f
    private var ultX = 0f; private var ultY = 0f
    private val zoom = android.view.ScaleGestureDetector(c, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
            val actual = escala()
            val f = (actual * d.scaleFactor).coerceIn(escalaMin, escalaMax) / actual
            m.postScale(f, f, d.focusX, d.focusY); ajustar(); return true
        }
    })
    private val toques = android.view.GestureDetector(c, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: android.view.MotionEvent): Boolean { inicial(); return true }
    })

    init { scaleType = ScaleType.MATRIX }

    companion object { const val FONDO_NEGRO = 0; const val FONDO_FOTO = 1; const val FONDO_COLOR = 2; const val FONDO_IMAGEN = 3 }
    private var fondoModo = FONDO_NEGRO
    private var fondoColor = Color.BLACK
    private var fondoImagen: android.graphics.Bitmap? = null
    /** ⬛ Lo que se ve detrás de la foto cuando no llena la pantalla: negro por defecto (como WhatsApp). */
    fun ponerFondo(modo: Int, color: Int = Color.BLACK, imagen: android.graphics.Bitmap? = null) {
        fondoModo = modo; fondoColor = color
        if (modo == FONDO_IMAGEN) fondoImagen = imagen
        invalidate()
    }

    fun poner(b: android.graphics.Bitmap?) { foto = b; setImageBitmap(b); post { inicial() } }

    private fun escala(): Float { val v = FloatArray(9); m.getValues(v); return v[android.graphics.Matrix.MSCALE_X] }

    /** Llena la pantalla (centrada), como estaba antes. */
    private fun inicial() {
        val b = foto ?: return
        if (width == 0) return
        // Desde el 5 % de la imagen completa hasta 20 veces el encuadre inicial.
        escalaMin = minOf(width / b.width.toFloat(), height / b.height.toFloat())
        val llena = maxOf(width / b.width.toFloat(), height / b.height.toFloat())
        escalaMin *= .05f
        escalaMax = llena * 20f
        m.reset(); m.postScale(llena, llena)
        m.postTranslate((width - b.width * llena) / 2f, (height - b.height * llena) / 2f)
        imageMatrix = m
    }

    private fun ajustar() {
        val b = foto ?: return
        val r = android.graphics.RectF(0f, 0f, b.width.toFloat(), b.height.toFloat())
        m.mapRect(r)
        val borde = Ui.dp(context, 24).toFloat()
        m.postTranslate(PosicionEstado.correccion(r.left, r.width(), width, borde),
            PosicionEstado.correccion(r.top, r.height(), height, borde))
        imageMatrix = m
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (ow == 0 || oh == 0) inicial() else {
            m.postTranslate((w - ow) / 2f, (h - oh) / 2f)
            ajustar()
        }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        foto?.let { pintarFondo(canvas, it) }
        super.onDraw(canvas)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (foto == null) return false
        zoom.onTouchEvent(e); toques.onTouchEvent(e)
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { ultX = e.x; ultY = e.y; parent?.requestDisallowInterceptTouchEvent(true) }
            android.view.MotionEvent.ACTION_POINTER_UP, android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                val i = if (e.actionIndex == 0 && e.pointerCount > 1) 1 else 0; ultX = e.getX(i); ultY = e.getY(i) }
            android.view.MotionEvent.ACTION_MOVE -> if (!zoom.isInProgress) {
                m.postTranslate(e.x - ultX, e.y - ultY); ajustar(); ultX = e.x; ultY = e.y }
        }
        return true
    }

    private fun pintarFondo(cv: android.graphics.Canvas, foto: android.graphics.Bitmap) {
        when (fondoModo) {
            FONDO_COLOR -> { cv.drawColor(fondoColor); return }
            FONDO_IMAGEN -> fondoImagen?.let { llenar(cv, it, false); return }
            FONDO_FOTO -> { llenar(cv, foto, true); return }
        }
        cv.drawColor(Color.BLACK)
    }

    /** Pinta [b] llenando todo (centrada); oscura = con velo negro encima. */
    private fun llenar(cv: android.graphics.Canvas, b: android.graphics.Bitmap, oscura: Boolean) {
        val llena = maxOf(width / b.width.toFloat(), height / b.height.toFloat())
        val fondo = android.graphics.Matrix().apply { postScale(llena, llena); postTranslate((width - b.width * llena) / 2f, (height - b.height * llena) / 2f) }
        cv.drawBitmap(b, fondo, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            if (oscura) colorFilter = android.graphics.PorterDuffColorFilter(0x99000000.toInt(), android.graphics.PorterDuff.Mode.SRC_ATOP) })
    }

    /** Lo que se ve en pantalla, en buena calidad (1080 de ancho). */
    fun recorte(): android.graphics.Bitmap? {
        val b = foto ?: return null
        if (width == 0 || height == 0) return b
        val ancho = 1080; val alto = (1080f * height / width).toInt()
        val out = android.graphics.Bitmap.createBitmap(ancho, alto, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out)
        cv.drawColor(Color.BLACK)
        cv.scale(ancho / width.toFloat(), ancho / width.toFloat())
        pintarFondo(cv, b)
        cv.drawBitmap(b, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
        return out
    }
}
