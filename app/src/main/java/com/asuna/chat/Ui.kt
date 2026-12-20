package com.asuna.chat

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Colores y piezas de pantalla de AsunaChat (blanco y negro, neutros). */
object Ui {
    val FONDO get() = Paleta.color("FONDO",0xFF000000.toInt())   // negro puro
    val PANEL get() = Paleta.color("PANEL",0xFF000000.toInt())   // barras: negro puro
    val PANEL2 get() = Paleta.color("PANEL2",0xFF141414.toInt())
    val ROSA get() = Paleta.color("ROSA",0xFFFFFFFF.toInt())          // acento: blanco
    val ROSA_OSCURO get() = Paleta.color("ROSA_OSCURO",0xFFF2F2F2.toInt())   // burbuja propia: blanca
    val NEGRO get() = Paleta.color("NEGRO",0xFF000000.toInt())         // texto sobre blanco
    val TEXTO get() = Paleta.color("TEXTO",0xFFF2F2F2.toInt())
    val GRIS get() = Paleta.color("GRIS",0xFF8C8C8C.toInt())
    val AZUL get() = Paleta.color("AZUL",0xFF2F80ED.toInt())
    val VERDE get() = Paleta.color("VERDE",0xFF3DDC84.toInt())
    val ROJO get() = Paleta.color("ROJO",0xFFEB5757.toInt())

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    fun dp(c: Context, v: Float) = v * c.resources.displayMetrics.density

    fun fondo(color: Int, radio: Float = 0f, borde: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radio; if (borde != 0) setStroke(2, borde)
    }

    /** ✓✓ Junta las letras (los chulitos quedan montados uno sobre otro, como en WhatsApp). */
    class Pegado(private val espacio: Float = -0.38f) : android.text.style.MetricAffectingSpan() {
        override fun updateDrawState(tp: android.text.TextPaint) { tp.letterSpacing = espacio }
        override fun updateMeasureState(tp: android.text.TextPaint) { tp.letterSpacing = espacio }
    }

    /** ✔️ Nombre con el chulito azul de verificado (solo si la cuenta lo tiene, como Instagram o TikTok). */
    fun conInsignia(c: Context, nombre: CharSequence, u: org.json.JSONObject?, tamSp: Float = 15f): CharSequence {
        if (u?.optBoolean("bot") == true) return android.text.SpannableStringBuilder(nombre).append(" · 🤖 Bot")
        if (u?.optBoolean("verificado") != true) return nombre
        val lado = (tamSp * c.resources.displayMetrics.scaledDensity * 0.95f).toInt()
        val d = c.getDrawable(R.drawable.ic_verificado)!!.apply { setBounds(0, 0, lado, lado) }
        return android.text.SpannableStringBuilder(nombre).append("\u00A0 ").apply {
            setSpan(android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), length - 1, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
    /** 👑 Etiqueta "Creador de AsunaChat" (la ven todos en su perfil y en sus chats). */
    fun etiquetaCreador(c: Context, chica: Boolean = false) = texto(c, "👑 Creador de AsunaChat", if (chica) 11f else 13f, 0xFF1A1A1A.toInt(), true).apply {
        background = fondo(0xFFF5C542.toInt(), dp(c, 12).toFloat())
        setPadding(dp(c, if (chica) 7 else 10), dp(c, 2), dp(c, if (chica) 7 else 10), dp(c, 3))
    }

    fun texto(c: Context, t: String, tam: Float = 15f, color: Int = TEXTO, negrita: Boolean = false) = TextView(c).apply {
        text = t; textSize = tam; setTextColor(color); if (negrita) setTypeface(typeface, Typeface.BOLD)
    }

    fun boton(c: Context, t: String, principal: Boolean = true, accion: () -> Unit) = Button(c).apply {
        text = t; isAllCaps = false; textSize = 15f
        setTextColor(if (principal) NEGRO else ROSA)
        background = fondo(if (principal) ROSA else Color.TRANSPARENT, dp(c, 24).toFloat(), if (principal) 0 else ROSA)
        setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10))
        setOnClickListener { accion() }
    }

    fun campo(c: Context, pista: String) = EditText(c).apply {
        hint = pista; setHintTextColor(GRIS); setTextColor(TEXTO); textSize = 16f
        background = fondo(PANEL2, dp(c, 16).toFloat()).apply { setStroke(dp(c, 1), GRIS) }   // vidrio, como la app
        setPadding(dp(c, 16), dp(c, 13), dp(c, 16), dp(c, 13))
    }

    fun columna(c: Context, relleno: Int = 16) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(c, relleno), dp(c, relleno), dp(c, relleno), dp(c, relleno))
    }
    fun fila(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun margen(v: View, c: Context, arriba: Int = 0, abajo: Int = 0, izq: Int = 0, der: Int = 0, ancho: Int = ViewGroup.LayoutParams.MATCH_PARENT) {
        v.layoutParams = LinearLayout.LayoutParams(ancho, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(c, izq), dp(c, arriba), dp(c, der), dp(c, abajo))
        }
    }

    /** Barra de arriba: ← título (subtítulo opcional). */
    fun barra(a: Activity, titulo: String, atras: Boolean = true): Pair<LinearLayout, TextView> {
        val b = fila(a).apply { setBackgroundColor(PANEL); setPadding(dp(a, 8), dp(a, 10), dp(a, 12), dp(a, 10)) }
        if (atras) b.addView(icono(a, R.drawable.ic_atras, TEXTO, 26).apply {
            setPadding(dp(a, 6), dp(a, 4), dp(a, 14), dp(a, 4)); minimumWidth = dp(a, 48); minimumHeight = dp(a, 48); contentDescription = "Atrás"; setOnClickListener { a.onBackPressed() }
        })
        val t = texto(a, titulo, 19f, negrita = true)
        b.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return b to t
    }

    fun aviso(c: Context, t: String) = Toast.makeText(c, t, Toast.LENGTH_SHORT).show()

    /** Ícono de línea (vector) pintado del color que se pida. */
    fun icono(c: Context, res: Int, color: Int, tam: Int = 24) = ImageView(c).apply {
        setImageResource(res); setColorFilter(color)
        layoutParams = LinearLayout.LayoutParams(-2, -2)
        minimumWidth = dp(c, tam); minimumHeight = dp(c, tam)
    }

    /** Hoja que sube desde abajo con botones redondos blancos (ícono + nombre). */
    /**
     * 💎 Ventana elegante (oscura, bordes redondos, botones tipo píldora) para reemplazar los cuadros grises de Android.
     * Devuelve el diálogo por si hay que cerrarlo desde adentro.
     */
    fun dialogo(a: Activity, titulo: String, contenido: View, primario: String? = null, secundario: String? = "Cancelar",
                alPrimario: (() -> Unit)? = null, subtitulo: String? = null, alto: Int = 0): android.app.Dialog {
        val d = android.app.Dialog(a)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL
            // El fondo es una imagen grande: sin esto la ventana se estiraba a toda la pantalla. Así mide lo que traiga adentro.
            background = fondo(PANEL, dp(a, 26).toFloat()).apply { setStroke(dp(a, 1), GRIS) }
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(a, 26).toFloat()) } }
            clipToOutline = true
            setPadding(dp(a, 22), dp(a, 22), dp(a, 22), dp(a, 18)) }
        col.addView(texto(a, titulo, 20f, TEXTO, true))
        if (subtitulo != null) col.addView(texto(a, subtitulo, 13f, GRIS).apply { setPadding(0, dp(a, 4), 0, 0) })
        col.addView(contenido, LinearLayout.LayoutParams(-1, if (alto > 0) dp(a, alto) else -2).apply {
            topMargin = dp(a, 14)
            // Si falta altura, reducir la lista y conservar los botones visibles.
            if (contenido is android.widget.ScrollView && alto == 0) weight = 1f
        })
        val fila = fila(a).apply { gravity = Gravity.END; setPadding(0, dp(a, 16), 0, 0) }
        fun pildora(t: String, lleno: Boolean, hacer: () -> Unit) = texto(a, t, 15f, if (lleno) NEGRO else TEXTO, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(a, 20), dp(a, 11), dp(a, 20), dp(a, 11))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x44888888),
                fondo(if (lleno) ROSA else 0x00000000, dp(a, 22).toFloat()).apply { if (!lleno) setStroke(dp(a, 1), GRIS) }, null)
            setOnClickListener { hacer() } }
        if (secundario != null) fila.addView(pildora(secundario, false) { d.dismiss() })
        if (primario != null) fila.addView(pildora(primario, true) { d.dismiss(); alPrimario?.invoke() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 10) })
        if (secundario != null || primario != null) col.addView(fila, LinearLayout.LayoutParams(-1, -2))
        d.setContentView(col)
        d.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setLayout((a.resources.displayMetrics.widthPixels * 0.9f).toInt(), -2)
            setDimAmount(0.7f); attributes = attributes.apply { windowAnimations = android.R.style.Animation_Dialog } }
        d.show()
        return d
    }

    // ---------- 💎 Ventanas elegantes listas para usar (en vez de los cuadros grises de Android) ----------
    /** Elegir UNA opción (círculos a la derecha). */
    fun elegir(a: Activity, titulo: String, opciones: List<Pair<String, String?>>, actual: Int, subtitulo: String? = null, alElegir: (Int) -> Unit) {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        var d: android.app.Dialog? = null
        opciones.forEachIndexed { i, (t, sub) -> col.addView(opcion(a, t, sub, marcado = i == actual, radio = true) { d?.dismiss(); if (i != actual) alElegir(i) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 4) }) }
        d = dialogo(a, titulo, col, null, "Cancelar", subtitulo = subtitulo)
    }
    /** Preguntar "¿seguro?" con un botón (rojo si es peligroso). */
    fun confirmar(a: Activity, titulo: String, mensaje: String, boton: String, hacer: () -> Unit) =
        dialogo(a, titulo, texto(a, mensaje, 15f, 0xFFCFCFD4.toInt()), boton, "Cancelar", alPrimario = hacer)
    /** Pedir un texto (nombre, usuario…). */
    fun pedirTexto(a: Activity, titulo: String, pista: String, inicial: String = "", boton: String = "Guardar", subtitulo: String? = null, hacer: (String) -> Unit) {
        val c = campo(a, pista).apply { setText(inicial); setSelection(text.length) }
        dialogo(a, titulo, c, boton, "Cancelar", alPrimario = { hacer(c.text.toString()) }, subtitulo = subtitulo)
        c.postDelayed({ c.requestFocus(); (a.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(c, 0) }, 200)
    }
    /** Lista de acciones con ícono (como un menú). */
    fun acciones(a: Activity, titulo: String, items: List<Triple<Int, String, Int>>, hacer: (Int) -> Unit) {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        var d: android.app.Dialog? = null
        items.forEachIndexed { i, (ic, t, color) -> col.addView(fila(a).apply {
            setPadding(dp(a, 8), dp(a, 13), dp(a, 8), dp(a, 13))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, fondo(android.graphics.Color.WHITE, dp(a, 14).toFloat()))
            addView(icono(a, ic, color, 22)); addView(texto(a, t, 16f, color).apply { setPadding(dp(a, 14), 0, 0, 0) })
            setOnClickListener { d?.dismiss(); hacer(i) } }, LinearLayout.LayoutParams(-1, -2)) }
        d = dialogo(a, titulo, col, null, "Cerrar")
    }

    /** Fila para elegir (círculo o cuadrito a la derecha), con avatar opcional. */
    fun opcion(a: Activity, titulo: String, sub: String? = null, avatarNombre: String? = null, avatarFoto: String? = null, marcado: Boolean, radio: Boolean, alTocar: (View) -> Unit): LinearLayout =
        fila(a).apply {
            setPadding(dp(a, 6), dp(a, 10), dp(a, 6), dp(a, 10)); tag = marcado
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, fondo(android.graphics.Color.WHITE, dp(a, 14).toFloat()))
            if (avatarNombre != null) addView(avatar(a, 40, avatarNombre, avatarFoto), LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)).apply { rightMargin = dp(a, 12) })
            addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL
                addView(texto(a, titulo, 16f, android.graphics.Color.WHITE, avatarNombre != null))
                if (sub != null) addView(texto(a, sub, 13f, GRIS)) }, LinearLayout.LayoutParams(0, -2, 1f))
            val marca = View(a)
            fun pintar(si: Boolean) { isSelected = si; marca.background = fondo(if (si) android.graphics.Color.WHITE else 0, dp(a, if (radio) 11 else 6).toFloat()).apply {
                setStroke(dp(a, 2), if (si) android.graphics.Color.WHITE else 0x77FFFFFF) } }
            pintar(marcado)
            addView(marca, LinearLayout.LayoutParams(dp(a, 22), dp(a, 22)))
            setOnClickListener { v -> if (!radio) { tag = !(tag as Boolean); pintar(tag as Boolean) }; alTocar(v) }
            setTag(R.id.marcar_radio, { si: Boolean -> tag = si; pintar(si) })
        }

    @Suppress("UNCHECKED_CAST")
    fun marcarOpcion(fila: View, marcada: Boolean) {
        (fila.getTag(R.id.marcar_radio) as (Boolean) -> Unit)(marcada)
    }

    /** Campo de búsqueda con lupa (píldora). */
    fun buscador(a: Activity, pista: String, alCambiar: (String) -> Unit) = fila(a).apply {
        background = fondo(0xFF242426.toInt(), dp(a, 22).toFloat()); setPadding(dp(a, 14), 0, dp(a, 10), 0)
        addView(icono(a, R.drawable.ic_buscar, GRIS, 18))
        addView(android.widget.EditText(a).apply { hint = pista; setHintTextColor(GRIS); setTextColor(android.graphics.Color.WHITE); textSize = 15f; background = null; maxLines = 1; inputType = android.text.InputType.TYPE_CLASS_TEXT
            setPadding(dp(a, 10), dp(a, 11), 0, dp(a, 11))
            addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable?) { alCambiar(s.toString().trim().lowercase()) }
                override fun beforeTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}; override fun onTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {} }) },
            LinearLayout.LayoutParams(0, -2, 1f))
    }

    fun hojaCirculos(a: Activity, opciones: List<Triple<Int, String, () -> Unit>>) {
        val d = android.app.Dialog(a)
        val hoja = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF161616.toInt()); val r = dp(a, 24).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(1, 0xFF2A2A2A.toInt())
            }
            setPadding(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 28))
        }
        hoja.addView(View(a).apply { background = fondo(0xFF444444.toInt(), dp(a, 2).toFloat()) },
            LinearLayout.LayoutParams(dp(a, 40), dp(a, 4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(a, 18) })
        val filaOps = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for ((res, nombre, accion) in opciones) {
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { d.dismiss(); accion() } }
            val circ = android.widget.FrameLayout(a).apply { background = fondo(0xFFF2F2F2.toInt(), dp(a, 28).toFloat()) }
            circ.addView(icono(a, res, NEGRO), android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            col.addView(circ, LinearLayout.LayoutParams(dp(a, 56), dp(a, 56)))
            col.addView(texto(a, nombre, 12f, 0xFFCCCCCC.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(a, 8), 0, 0) })
            filaOps.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        hoja.addView(filaOps)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(hoja)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM); setDimAmount(0.55f)
        }
        d.show()
    }

    // ---------- 🕒 Horas ----------
    private val hora = SimpleDateFormat("h:mm a", Locale("es", "CO"))
    private val fecha = SimpleDateFormat("d/M/yy", Locale("es", "CO"))
    fun horaCorta(ms: Long): String {
        val hoy = Calendar.getInstance(); val d = Calendar.getInstance().apply { timeInMillis = ms }
        return if (hoy.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR) && hoy.get(Calendar.YEAR) == d.get(Calendar.YEAR))
            hora.format(Date(ms)) else diaCorto.format(Date(ms)) + " " + hora.format(Date(ms))
    }
    private val diaCorto = SimpleDateFormat("d/M", Locale("es", "CO"))
    /** "hoy a las 3:20 p. m.", "ayer a las…", "12/12 a las…" */
    /** Solo la hora, formato 12 h (para las burbujas). */
    fun hora12(ms: Long): String = hora.format(Date(ms))
    fun ultimaVez(ms: Long): String {
        val hoy = Calendar.getInstance(); val d = Calendar.getInstance().apply { timeInMillis = ms }
        val dias = (hoy.get(Calendar.YEAR) - d.get(Calendar.YEAR)) * 365 + hoy.get(Calendar.DAY_OF_YEAR) - d.get(Calendar.DAY_OF_YEAR)
        val h = hora.format(Date(ms))
        return when (dias) { 0 -> "hoy a las $h"; 1 -> "ayer a las $h"; else -> diaCorto.format(Date(ms)) + " a las $h" }
    }
    fun haceCuanto(ms: Long): String {
        val min = (System.currentTimeMillis() - ms) / 60000
        return when { min < 1 -> "ahora"; min < 60 -> "hace $min min"; min < 1440 -> "hace ${min / 60} h"; else -> horaCorta(ms) }
    }

    // ---------- 👤 Avatar redondo (foto o inicial) ----------
    fun avatar(c: Context, tam: Int, nombre: String, foto0: String?): View {
        val px = dp(c, tam)
        // optString() devuelve "null" (texto) cuando el dato viene vacío: eso no es una foto
        val foto = foto0?.takeIf { it.isNotEmpty() && it != "null" }
        if (foto != null) {
            // Debajo de la foto va la inicial: si la foto no carga, no queda un círculo vacío
            val iv = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = DibujoInicial(inicial(nombre), colorDe(nombre)); layoutParams = LinearLayout.LayoutParams(px, px)
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }
            Imagenes.poner(iv, foto, tam * 3)
            return iv
        }
        return TextView(c).apply {
            text = inicial(nombre); textSize = tam / 2.4f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            background = fondo(colorDe(nombre), px / 2f); layoutParams = LinearLayout.LayoutParams(px, px)
        }
    }
    /** La inicial del nombre: la primera letra o número ("~ Fabian" -> "F"); si no hay, el primer carácter (un emoji entero). */
    fun inicial(nombre: String): String {
        val t = nombre.trim()
        val letra = t.firstOrNull { it.isLetterOrDigit() }
        if (letra != null) return letra.uppercase()
        if (t.isEmpty()) return "?"
        return t.substring(0, t.offsetByCodePoints(0, 1))
    }
    /** Círculo de color con la inicial (fondo del avatar mientras carga la foto, o si no tiene). */
    class DibujoInicial(private val letra: String, color: Int) : android.graphics.drawable.Drawable() {
        private val fondo = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        private val tinta = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE; textAlign = android.graphics.Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        override fun draw(canvas: android.graphics.Canvas) {
            val b = bounds; val r = minOf(b.width(), b.height()) / 2f
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), r, fondo)
            tinta.textSize = r * 0.95f
            canvas.drawText(letra, b.exactCenterX(), b.exactCenterY() - (tinta.descent() + tinta.ascent()) / 2, tinta)
        }
        override fun getOutline(outline: android.graphics.Outline) { outline.setOval(bounds) }
        override fun setAlpha(alpha: Int) { fondo.alpha = alpha; tinta.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { fondo.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
    // Avatar protegido: SurfaceView segura, sin guardar la imagen en la caché habitual.
    fun avatarProtegido(c: Context, tam: Int, nombre: String, ruta: String): View {
        val px = dp(c, tam)
        if (ruta.isBlank() || ruta == "null") return avatar(c, tam, nombre, null)
        return android.view.SurfaceView(c).apply {
            layoutParams = LinearLayout.LayoutParams(px, px)
            setZOrderMediaOverlay(true)
            holder.addCallback(object : android.view.SurfaceHolder.Callback {
                override fun surfaceCreated(h: android.view.SurfaceHolder) {
                    Thread {
                        val bmp = runCatching {
                            val bytes = Api.bytes(ruta)
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }.getOrNull()
                        if (bmp != null) post {
                            if (h.surface.isValid) runCatching {
                                val canvas = h.lockCanvas() ?: return@runCatching
                                try {
                                    canvas.drawColor(android.graphics.Color.BLACK)
                                    val lado = minOf(bmp.width, bmp.height)
                                    val x = (bmp.width-lado)/2
                                    val y = (bmp.height-lado)/2
                                    canvas.drawBitmap(bmp, android.graphics.Rect(x,y,x+lado,y+lado),
                                        android.graphics.Rect(0,0,canvas.width,canvas.height), android.graphics.Paint(3))
                                } finally { h.unlockCanvasAndPost(canvas) }
                            }
                            bmp.recycle()
                        }
                    }.start()
                }
                override fun surfaceChanged(h: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {}
                override fun surfaceDestroyed(h: android.view.SurfaceHolder) {}
            })
        }
    }
    private val paleta = intArrayOf(0xFF3A3A3A.toInt(), 0xFF4A4A4A.toInt(), 0xFF2C2C2C.toInt(), 0xFF555555.toInt(), 0xFF333333.toInt(), 0xFF444444.toInt())
    fun colorDe(s: String) = paleta[Math.abs(s.hashCode()) % paleta.size]
    private val grises = intArrayOf(0xFFFFFFFF.toInt(), 0xFFD6D6D6.toInt(), 0xFFBDBDBD.toInt(), 0xFFE8E8E8.toInt(), 0xFFC8C8C8.toInt())
    /** Color del nombre de cada persona en los grupos (tonos claros de gris). */
    fun colorNombre(s: String) = grises[Math.abs(s.hashCode()) % grises.size]

    // ---------- 📷 Fotos elegidas del celular → JPG en base64 (máx. 1280 px) ----------
    fun fotoEnBase64(c: Context, uri: Uri, lado: Int = 2560): String? = try {
        val op = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, op) }
        var muestra = 1
        while (op.outWidth / muestra > lado * 2 || op.outHeight / muestra > lado * 2) muestra *= 2
        val bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = muestra }) }
        bmp?.let {
            val esc = minOf(1f, lado.toFloat() / maxOf(it.width, it.height))
            var final = if (esc < 1f) Bitmap.createScaledBitmap(it, (it.width * esc).toInt(), (it.height * esc).toInt(), true) else it
            val giro = try { c.contentResolver.openInputStream(uri)?.use { s -> android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } ?: 1 } catch (_: Exception) { 1 }
            final = Imagenes.enderezar(final, giro)
            val out = ByteArrayOutputStream(); final.compress(Bitmap.CompressFormat.JPEG, if (lado >= 1200) 93 else 82, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    } catch (e: Exception) { null }
}

/** Descarga y guarda en memoria las fotos (perfil, chats, estados). */
object Imagenes {
    // 🧠 Memoria para fotos: 1/8 de lo que Android le da a la app (entre 12 y 48 MB), así no se pasa en celulares chicos
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceIn(12 shl 20, 48 shl 20)) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    /** Suelta las fotos guardadas en memoria (cuando Android pide memoria o la app se va al fondo). */
    fun liberar(todo: Boolean) { if (todo) cache.evictAll() else cache.trimToSize(cache.maxSize() / 2) }
    private val hilos = Executors.newFixedThreadPool(3)
    private val principal = android.os.Handler(android.os.Looper.getMainLooper())
    private val esperando = mutableMapOf<String, MutableList<(Bitmap?) -> Unit>>()
    private var carpeta: java.io.File? = null
    private var carpetaVieja: java.io.File? = null   // caché de antes (se va pasando a la carpeta nueva)

    /** Carpeta donde quedan las fotos ya bajadas (no se vuelven a descargar). */
    fun iniciar(c: android.content.Context) { if (carpeta == null) { carpetaVieja = java.io.File(c.cacheDir, "fotos"); carpeta = Multimedia.carpeta(c, "fotos") } }
    private fun archivo(foto: String) = carpeta?.let { dir ->
        val nombre = foto.replace(Regex("[^A-Za-z0-9._-]"), "_")
        java.io.File(dir, nombre).also { f -> if (!f.exists()) carpetaVieja?.let { Multimedia.mover(java.io.File(it, nombre), f) } }
    }
    fun descargada(foto: String) = archivo(foto)?.exists() == true
    fun destino(foto: String) = archivo(foto)

    /** Baja (o lee de la memoria / del celular) la foto y avisa cuando está lista. Nunca bloquea la pantalla. */
    fun cargar(foto: String, ladoMax: Int = 1080, listo: (Bitmap?) -> Unit) {
        if (foto.isEmpty() || foto == "null") { listo(null); return }
        val clave = "$foto@$ladoMax"
        cache.get(clave)?.let { listo(it); return }
        synchronized(esperando) {
            esperando[clave]?.let { it.add(listo); return }
            esperando[clave] = mutableListOf(listo)
        }
        hilos.execute {
            val bmp = try {
                val f = CacheEstados.foto(foto) ?: archivo(foto)
                val op = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val bmp0 = if (f != null && f.exists()) {
                    // 🧠 Ya está en el celular: se lee directo del archivo (sin copiar la foto entera a la memoria antes)
                    BitmapFactory.decodeFile(f.path, op)
                    var m = 1; while (op.outWidth / m > ladoMax * 2 || op.outHeight / m > ladoMax * 2) m *= 2
                    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = m })
                } else {
                    val bytes = Api.bytes("/fotos/$foto").also { b -> try { f?.writeBytes(b) } catch (_: Exception) { } }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
                    var m = 1; while (op.outWidth / m > ladoMax * 2 || op.outHeight / m > ladoMax * 2) m *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = m })
                }
                bmp0?.also { cache.put(clave, it) }
            } catch (_: OutOfMemoryError) { cache.evictAll(); null   // 🛡️ sin memoria: se suelta lo guardado y la app sigue
            } catch (_: Exception) { null }
            val l = synchronized(esperando) { esperando.remove(clave) } ?: emptyList()
            principal.post { l.forEach { it(bmp) } }
        }
    }

    /** Descarga por adelantado (estados que van a salir, fotos de una vez). */
    fun precargar(foto: String, ladoMax: Int = 1080) = cargar(foto, ladoMax) { }

    fun poner(iv: ImageView, foto: String, ladoMax: Int = 1080) {
        if (foto.isEmpty() || foto == "null") { iv.setImageDrawable(null); return }
        val clave = "$foto@$ladoMax"
        iv.tag = clave
        cache.get(clave)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        cargar(foto, ladoMax) { bmp -> if (bmp != null && iv.tag == clave) iv.setImageBitmap(bmp) }
    }

    /** Aplica la orientación EXIF completa (giros y espejo de la cámara frontal) a los píxeles. */
    fun enderezar(b: Bitmap, exif: Int): Bitmap {
        val m = android.graphics.Matrix()
        when (exif) {
            2 -> m.postScale(-1f, 1f); 3 -> m.postRotate(180f); 4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }; 6 -> m.postRotate(90f)
            7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }; 8 -> m.postRotate(270f)
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }
}
