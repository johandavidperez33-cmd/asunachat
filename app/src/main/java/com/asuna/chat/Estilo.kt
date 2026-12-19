package com.asuna.chat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/** Personalización del chat: burbujas, fondo, chulitos y letra. Se guarda en el celular. */
object Estilo {
    /** forma: 0 clásica · 1 pastilla · 2 cuadrada · 3 hoja · 4 nube.  tipo: 0 sólido · 1 degradado · 2 contorno · 3 vidrio */
    /** tipo 5 = degradado lateral (de izquierda a derecha). */
    /** tipo 4 = punteado. deco = adorno (emoji) en la esquina; deco2 = otro adorno en la esquina contraria. */
    class Burbuja(val nombre: String, val cat: String, val c1: Int, val c2: Int, val tipo: Int, val forma: Int, val deco: String = "", val deco2: String = "", val borde: Int = 0) {
        val texto: Int get() = if (tipo == 2 || tipo == 3 || tipo == 4) Color.WHITE else if (claro(c1) && claro(c2)) 0xFF111111.toInt() else Color.WHITE
    }

    private fun claro(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return (0.299 * r + 0.587 * g + 0.114 * b) > 160
    }
    private fun c(h: String) = Color.parseColor(h)

    // Paletas: nombre, color 1, color 2
    private val hombre = listOf(
        Triple("Marino", "#1B2A49", "#2E4A7D"), Triple("Acero", "#3A4652", "#5B6B7A"), Triple("Carbón", "#1E1E1E", "#3A3A3A"),
        Triple("Bosque", "#1F3B2C", "#2F5D43"), Triple("Militar", "#3B4430", "#5A6646"), Triple("Petróleo", "#0F3B44", "#16606E"),
        Triple("Vino", "#3E1420", "#6A2235"), Triple("Neón azul", "#0066FF", "#00C2FF"), Triple("Cyber", "#00E0B8", "#0077FF"),
        Triple("Océano", "#0A3D62", "#1E6FA8"), Triple("Tormenta", "#2C3E50", "#4B6584"), Triple("Cobre", "#6B3A1E", "#A0582D"),
        Triple("Rojo fuego", "#8B0000", "#D62828"), Triple("Lima", "#4C7A00", "#8BC34A"), Triple("Grafito", "#2B2D31", "#45484E"),
        Triple("Índigo", "#26235C", "#3F3D9E"), Triple("Arena", "#7A6A4F", "#A8946C"), Triple("Hielo", "#9FC9E8", "#D9EEFA"))
    private val mujer = listOf(
        Triple("Rosa", "#FF6FAE", "#FF9CCB"), Triple("Rubor", "#F4C2C2", "#FADADD"), Triple("Lila", "#B28DFF", "#D4BBFF"),
        Triple("Lavanda", "#9B87F5", "#C3B6FF"), Triple("Durazno", "#FFB38A", "#FFD3B6"), Triple("Coral", "#FF6B6B", "#FF9E80"),
        Triple("Menta", "#7FD8BE", "#B8F2E6"), Triple("Cereza", "#C2185B", "#E91E63"), Triple("Oro rosa", "#B76E79", "#E8B4B8"),
        Triple("Magenta neón", "#FF00A8", "#FF5BD6"), Triple("Algodón", "#FFC8DD", "#BDE0FE"), Triple("Uva", "#6A1B9A", "#AB47BC"),
        Triple("Atardecer", "#FF5F6D", "#FFC371"), Triple("Fresa", "#FF4D6D", "#FF8FA3"), Triple("Sakura", "#FFB7C5", "#FFE4EC"),
        Triple("Vino rosa", "#7B2D4E", "#B24C7A"), Triple("Cielo", "#89CFF0", "#C9E9F6"), Triple("Champaña", "#E8D3B9", "#F7EBDD"))
    private val neutro = listOf(
        Triple("Blanco", "#F2F2F2", "#FFFFFF"), Triple("Gris", "#2A2A2A", "#3A3A3A"), Triple("Negro", "#0E0E0E", "#1E1E1E"),
        Triple("Humo", "#6B6B6B", "#8E8E8E"), Triple("Perla", "#E6E1DA", "#F5F2EE"), Triple("Plata", "#A7A9AC", "#D1D3D4"),
        Triple("Noche", "#141E30", "#243B55"), Triple("Aurora", "#00C9A7", "#845EC2"), Triple("Arcoíris", "#FF6B6B", "#4D96FF"),
        Triple("Dorado", "#B8860B", "#F1C40F"), Triple("Mar", "#2193B0", "#6DD5ED"), Triple("Esmeralda", "#11998E", "#38EF7D"))

    private val tipos = listOf("", " degradado", " contorno", " vidrio")

    /** 100 burbujas: hombre, mujer y neutras, en varias formas y estilos. */
    val burbujas: List<Burbuja> by lazy {
        val l = mutableListOf(Burbuja("AsunaChat", "Neutro", c("#F2F2F2"), c("#F2F2F2"), 0, 0))
        var forma = 0
        fun agregar(cat: String, pal: List<Triple<String, String, String>>, cuantas: Int) {
            var i = 0
            while (l.count { it.cat == cat } < cuantas) {
                val (n, a, b) = pal[i % pal.size]; val t = (i / pal.size) % 4
                l.add(Burbuja(n + tipos[t], cat, c(a), c(if (t == 0) a else b), t, forma % 5)); forma++; i++
            }
        }
        agregar("Hombre", hombre, 35); agregar("Mujer", mujer, 35); agregar("Neutro", neutro, 30)
        // 🎀 Kawaii: pasteles con adornos (moños, fresas, gatitos, nubes…)
        val kawaii = listOf(
            Triple("Moñito", "#FFD1DC", "#FFB6C9") to ("🎀" to ""), Triple("Fresita", "#FF8FAB", "#FFC2D1") to ("🍓" to ""),
            Triple("Gatita", "#FFE5EC", "#FFC8DD") to ("🐱" to "🎀"), Triple("Conejita", "#F8E1F4", "#E9C6F2") to ("🐰" to "💕"),
            Triple("Nube", "#DCEBFF", "#F3F8FF") to ("☁️" to "⭐"), Triple("Mariposa", "#E0C3FC", "#8EC5FC") to ("🦋" to ""),
            Triple("Dulce", "#FFC6FF", "#FFADAD") to ("🍭" to "🍬"), Triple("Arcoíris", "#FFADAD", "#A0C4FF") to ("🌈" to ""),
            Triple("Cerezo", "#FFB7C5", "#FFE4EC") to ("🌸" to "🌸"), Triple("Corazones", "#FF6FAE", "#FF9CCB") to ("💖" to "💕"),
            Triple("Estrellita", "#FFF1A8", "#FFD6E0") to ("⭐" to "✨"), Triple("Cupcake", "#FFD6A5", "#FDFFB6") to ("🧁" to ""),
            Triple("Osita", "#E8D5C4", "#F5E6DA") to ("🧸" to "🎀"), Triple("Unicornio", "#E7C6FF", "#C8B6FF") to ("🦄" to "✨"),
            Triple("Princesa", "#FFC8DD", "#CDB4DB") to ("👑" to "💎"), Triple("Helado", "#BDE0FE", "#FFC8DD") to ("🍦" to ""),
            Triple("Patito", "#FFF3B0", "#FFE66D") to ("🐥" to ""), Triple("Durazno", "#FFDAB9", "#FFC4A3") to ("🍑" to "🌼"),
            Triple("Luna", "#2E2A4F", "#5B4B8A") to ("🌙" to "⭐"), Triple("Sirena", "#A0E7E5", "#B4F8C8") to ("🐚" to "🫧"),
            Triple("Rosa negra", "#1E1E1E", "#3A1C2C") to ("🥀" to ""), Triple("Cereza", "#FF4D6D", "#FF8FA3") to ("🍒" to ""),
            Triple("Flor", "#FBE7C6", "#FFAEBC") to ("🌷" to "🌷"), Triple("Panda", "#F2F2F2", "#DADADA") to ("🐼" to "🎋"),
            Triple("Gatito negro", "#2B2B2B", "#4A4A4A") to ("🐈‍⬛" to "🎀"))
        kawaii.forEachIndexed { i, (pal, d) ->
            val (n, a, b) = pal
            l.add(Burbuja(n, "Kawaii", c(a), c(b), if (i % 3 == 2) 0 else 1, listOf(1, 4, 0, 3)[i % 4], d.first, d.second))
            l.add(Burbuja("$n punteado", "Kawaii", c(a), c(b), 4, listOf(4, 1, 3, 0)[i % 4], d.first, ""))
        }
        // ⚫ Las de entrada (degradado lateral negro y gris): al final para no mover las que ya eligió la gente
        l.add(lateralMia); l.add(lateralOtro)
        l
    }

    /** Ancho de la colita de las burbujas estilo WhatsApp. */
    fun cola(ctx: Context) = Ui.dp(ctx, 7)

    /** 💬 Burbuja igual a WhatsApp (esquinas de 8 dp y colita arriba en el primer mensaje), con los colores elegidos. */
    fun whatsapp(ctx: Context, b: Burbuja, mio: Boolean, conCola: Boolean): Drawable = object : Drawable() {
        val relleno = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val borde = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = Ui.dp(ctx, 2).toFloat() }
        override fun draw(c: android.graphics.Canvas) {
            val w = bounds.width().toFloat(); val h = bounds.height().toFloat(); val t = cola(ctx).toFloat(); val r = Ui.dp(ctx, 12).toFloat()
            val L = if (mio) 0f else t; val R = if (mio) w - t else w
            val ra = floatArrayOf(r, r, r, r, r, r, r, r)
            if (conCola) { if (mio) { ra[2] = 0f; ra[3] = 0f } else { ra[0] = 0f; ra[1] = 0f } }
            val p = android.graphics.Path().apply { addRoundRect(android.graphics.RectF(L, 0f, R, h), ra, android.graphics.Path.Direction.CW) }
            if (conCola) {
                val cp = android.graphics.Path()
                // Colita curva y corta como la de WhatsApp (sale de la esquina de arriba)
                val alto = t * 1.4f; val pr = Ui.dp(ctx, 2f).toFloat()
                if (mio) { cp.moveTo(R - 1, 0f); cp.lineTo(w - pr, 0f); cp.quadTo(w, 0f, w - pr * 0.6f, pr * 0.9f); cp.quadTo(R + t * 0.35f, alto * 0.55f, R - 1, alto) }
                else { cp.moveTo(L + 1, 0f); cp.lineTo(pr, 0f); cp.quadTo(0f, 0f, pr * 0.6f, pr * 0.9f); cp.quadTo(L - t * 0.35f, alto * 0.55f, L + 1, alto) }
                cp.close(); p.op(cp, android.graphics.Path.Op.UNION)
            }
            when (b.tipo) {
                1 -> relleno.shader = android.graphics.LinearGradient(0f, 0f, w, h, b.c1, b.c2, android.graphics.Shader.TileMode.CLAMP)
                5 -> relleno.shader = android.graphics.LinearGradient(0f, 0f, w, 0f, b.c1, b.c2, android.graphics.Shader.TileMode.CLAMP)
                2 -> relleno.color = 0x14FFFFFF
                3 -> relleno.shader = android.graphics.LinearGradient(0f, 0f, w, h, (b.c1 and 0x00FFFFFF) or 0x66000000, (b.c2 and 0x00FFFFFF) or 0x33000000, android.graphics.Shader.TileMode.CLAMP)
                4 -> relleno.color = (b.c1 and 0x00FFFFFF) or 0x33000000
                else -> relleno.color = b.c1
            }
            c.drawPath(p, relleno)
            if (b.tipo == 2 || b.tipo == 4) {
                borde.color = if (b.tipo == 2) b.c1 else b.c2
                if (b.tipo == 4) borde.pathEffect = android.graphics.DashPathEffect(floatArrayOf(Ui.dp(ctx, 6).toFloat(), Ui.dp(ctx, 4).toFloat()), 0f)
                c.drawPath(p, borde)
            }
        }
        override fun setAlpha(a: Int) { relleno.alpha = a }
        override fun setColorFilter(f: android.graphics.ColorFilter?) { relleno.colorFilter = f }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    fun dibujo(ctx: Context, b: Burbuja, mio: Boolean, chico: Boolean = false): Drawable {
        val r = Ui.dp(ctx, if (chico) 12 else 18).toFloat(); val p = Ui.dp(ctx, if (chico) 3 else 4).toFloat()
        val radios = when (b.forma) {
            1 -> FloatArray(8) { r * 1.4f }
            2 -> FloatArray(8) { p * 1.5f }
            3 -> if (mio) floatArrayOf(r, r, p, p, r, r, p, p) else floatArrayOf(p, p, r, r, p, p, r, r)
            4 -> if (mio) floatArrayOf(r, r, p, p, r, r, r, r) else floatArrayOf(p, p, r, r, r, r, r, r)
            else -> if (mio) floatArrayOf(r, r, r, r, p, p, r, r) else floatArrayOf(r, r, r, r, r, r, p, p)
        }
        return GradientDrawable().apply {
            cornerRadii = radios
            when (b.tipo) {
                1 -> { orientation = GradientDrawable.Orientation.TL_BR; colors = intArrayOf(b.c1, b.c2) }
                5 -> { orientation = GradientDrawable.Orientation.LEFT_RIGHT; colors = intArrayOf(b.c1, b.c2) }
                2 -> { setColor(0x14FFFFFF); setStroke(Ui.dp(ctx, 2), b.c1) }
                4 -> { setColor((b.c1 and 0x00FFFFFF) or 0x33000000); setStroke(Ui.dp(ctx, 2), b.c2, Ui.dp(ctx, 6).toFloat(), Ui.dp(ctx, 4).toFloat()) }
                3 -> { orientation = GradientDrawable.Orientation.TL_BR; colors = intArrayOf((b.c1 and 0x00FFFFFF) or 0x66000000, (b.c2 and 0x00FFFFFF) or 0x33000000); setStroke(Ui.dp(ctx, 1), 0x55FFFFFF) }
                else -> setColor(b.c1)
            }
        }
    }

    // ---- Fondos de chat ----
    class Fondo(val nombre: String, val colores: IntArray?)   // null = constelación; vacío = tu foto
    val fondos = listOf(
        Fondo("Constelación", null), Fondo("Negro", intArrayOf(c("#0A0A0A"), c("#0A0A0A"))), Fondo("Grafito", intArrayOf(c("#1C1C1E"), c("#2C2C2E"))),
        Fondo("Medianoche", intArrayOf(c("#0F2027"), c("#203A43"), c("#2C5364"))), Fondo("Aurora", intArrayOf(c("#0B132B"), c("#1C7C7D"), c("#5BC0BE"))),
        Fondo("Rosa", intArrayOf(c("#2B0F1E"), c("#6D214F"), c("#B33771"))), Fondo("Lila", intArrayOf(c("#1A1033"), c("#3E2A72"), c("#6C4AB6"))),
        Fondo("Bosque", intArrayOf(c("#0B1F14"), c("#1E4D2B"))), Fondo("Océano", intArrayOf(c("#041C32"), c("#04293A"), c("#064663"))),
        Fondo("Atardecer", intArrayOf(c("#2D1B3D"), c("#8E3B46"), c("#E07A5F"))), Fondo("Vino", intArrayOf(c("#1A0A0F"), c("#4A1525"))),
        Fondo("Arena", intArrayOf(c("#2B2620"), c("#5C5040"))), Fondo("Blanco", intArrayOf(c("#EDEDED"), c("#FFFFFF"))),
        Fondo("Tu foto", IntArray(0)))

    // ---- Chulitos (enviado, leído, color de leído) ----
    class Chulito(val nombre: String, val enviado: String, val leido: String, val color: Int)
    val chulitos: List<Chulito> by lazy {
        val base = listOf(Chulito("Clásico azul", "✓", "✓✓", c("#2F80ED")), Chulito("Blanco", "✓", "✓✓", Color.WHITE), Chulito("Verde", "✓", "✓✓", c("#25D366")),
            Chulito("Rosa", "✓", "✓✓", c("#FF6FAE")), Chulito("Dorado", "✓", "✓✓", c("#F1C40F")), Chulito("Rojo", "✓", "✓✓", c("#FF4D4D")),
            Chulito("Lila", "✓", "✓✓", c("#B28DFF")), Chulito("Cian", "✓", "✓✓", c("#00E5FF")), Chulito("Naranja", "✓", "✓✓", c("#FF9F1C")))
        // Pares (enviado, leído) con símbolos; cada uno en varios colores
        val simbolos = listOf("Gruesos" to ("✔" to "✔✔"), "Puntos" to ("•" to "••"), "Corazón" to ("♡" to "♥♥"), "Estrella" to ("☆" to "★★"),
            "Círculo" to ("○" to "●"), "Flecha" to ("➤" to "➤➤"), "Avión" to ("✈" to "✈✈"), "Rombo" to ("◇" to "◆◆"), "Nota" to ("♪" to "♫"),
            "Brillo" to ("✧" to "✦✦"), "Flor" to ("✿" to "❀❀"), "Ojo" to ("⊙" to "◉"), "Cuadro" to ("▫" to "▪▪"), "Sol" to ("☁" to "☀"),
            "Palabras" to ("Enviado" to "Visto"), "Inglés" to ("Sent" to "Seen"), "Corto" to ("env" to "visto"))
        val colores = listOf("azul" to "#2F80ED", "rosa" to "#FF6FAE", "verde" to "#25D366", "dorado" to "#F1C40F", "blanco" to "#FFFFFF")
        val conColor = simbolos.flatMap { (n, par) -> colores.map { (cn, ch) -> Chulito("$n $cn", par.first, par.second, c(ch)) } }
        // Con emojis (su color ya viene en el dibujo)
        val emojis = listOf("Corazones" to ("🤍" to "❤️"), "Luna" to ("🌑" to "🌕"), "Flor" to ("🌱" to "🌸"), "Carta" to ("💌" to "💖"),
            "Pollito" to ("🐣" to "🐥"), "Monito" to ("🙈" to "👀"), "Rayo" to ("💤" to "⚡"), "Trébol" to ("🍃" to "🍀"), "Fuego" to ("🔥" to "🔥🔥"),
            "Estrella" to ("⭐" to "🌟"), "Moño" to ("🎀" to "💝"), "Fresa" to ("🍓" to "🍓🍓"), "Mariposa" to ("🐛" to "🦋"), "Gatito" to ("🐱" to "😻"),
            "Corona" to ("👑" to "💎"), "Cohete" to ("🚀" to "🌠"), "Diamante" to ("💎" to "💎💎"), "Ojo" to ("✓" to "👁"), "Pulgar" to ("👍" to "👍👍"),
            "Rosa" to ("🥀" to "🌹"))
        (base + conColor + emojis.map { (n, par) -> Chulito(n, par.first, par.second, Color.WHITE) }).take(100)
    }

    // ---- Tipos de letra del sistema ----
    val fuentes = listOf("Normal" to "sans-serif", "Media" to "sans-serif-medium", "Ligera" to "sans-serif-light", "Fina" to "sans-serif-thin",
        "Negra" to "sans-serif-black", "Condensada" to "sans-serif-condensed", "Clásica" to "serif", "Máquina" to "monospace",
        "Máquina clásica" to "serif-monospace", "Casual" to "casual", "Cursiva" to "cursive", "Versalitas" to "sans-serif-smallcaps")
    val tamanos = listOf("Pequeña" to 14f, "Normal" to 16f, "Grande" to 18f, "Muy grande" to 21f)

    // ---- Lo elegido ----
    private fun p(ctx: Context) = ctx.getSharedPreferences("asunachat", Context.MODE_PRIVATE)
    fun mia(ctx: Context) = if(p(ctx).contains("color.ROSA_OSCURO")) Burbuja("Personalizada","Paleta",Ui.ROSA_OSCURO,Ui.ROSA_OSCURO,0,0) else if (!p(ctx).contains("burbujaMia")) verdeClasica else burbujas.getOrElse(p(ctx).getInt("burbujaMia", 0)) { burbujas[0] }
    /** ⚫ Las de entrada si no has escogido otras: degradado lateral, la mía de gris oscuro a gris y la de los demás de gris a negro. */
    private val lateralMia by lazy { Burbuja("Lateral gris", "Neutro", c("#262626"), c("#4A4A4A"), 5, 0) }
    private val lateralOtro by lazy { Burbuja("Lateral negro", "Neutro", c("#222222"), c("#121212"), 5, 0) }
    private val verdeClasica get() = lateralMia
    fun otro(ctx: Context) = burbujas.getOrElse(p(ctx).getInt("burbujaOtro", -1)) { lateralOtro }
    fun fondo(ctx: Context) = p(ctx).getInt("fondo", 0)
    // De entrada: azules, como WhatsApp. (Antes eran blancos y el "leído" casi no se distinguía del gris:
    // quien tenía guardado el blanco pasa una sola vez al azul; después puede volver a elegirlo.)
    fun chulito(ctx: Context): Chulito {
        val pr = p(ctx)
        if (!pr.getBoolean("chulitoAzul", false)) pr.edit().putBoolean("chulitoAzul", true).apply { if (pr.getInt("chulito", 0) == 1) remove("chulito") }.apply()
        return chulitos.getOrElse(pr.getInt("chulito", 0)) { chulitos[0] }
    }
    fun fuente(ctx: Context): Typeface = Typeface.create(fuentes.getOrElse(p(ctx).getInt("fuente", 0)) { fuentes[0] }.second, Typeface.NORMAL)
    fun tamano(ctx: Context) = tamanos.getOrElse(p(ctx).getInt("tamano", 1)) { tamanos[1] }.second
    fun guardar(ctx: Context, clave: String, v: Int) = p(ctx).edit().putInt(clave, v).apply()
    fun archivoFoto(ctx: Context) = java.io.File(ctx.filesDir, "fondo_chat.jpg")

    /** Pone el fondo elegido en una vista. */
    fun ponerFondo(v: android.view.View) {
        val ctx = v.context
        val f = fondos.getOrElse(fondo(ctx)) { fondos[0] }
        v.background = when {
            // Con colores propios: el mismo fondo de dibujitos, pero pintado con los colores elegidos
            f.colores == null && p(ctx).contains("color.FONDO") -> {
                val t = Ui.TEXTO
                val dibujos = android.graphics.drawable.BitmapDrawable(ctx.resources, android.graphics.BitmapFactory.decodeResource(ctx.resources, R.drawable.fondo_chat)).apply {
                    setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
                    // Lo claro del dibujo se vuelve trazo del color del texto, lo oscuro queda transparente
                    colorFilter = android.graphics.ColorMatrixColorFilter(floatArrayOf(
                        0f, 0f, 0f, 0f, android.graphics.Color.red(t).toFloat(),
                        0f, 0f, 0f, 0f, android.graphics.Color.green(t).toFloat(),
                        0f, 0f, 0f, 0f, android.graphics.Color.blue(t).toFloat(),
                        1.6f, 0f, 0f, 0f, -16f))
                }
                android.graphics.drawable.LayerDrawable(arrayOf(GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Ui.FONDO, Ui.PANEL)), dibujos))
            }
            f.colores == null -> android.graphics.drawable.BitmapDrawable(ctx.resources, android.graphics.BitmapFactory.decodeResource(ctx.resources, R.drawable.fondo_chat)).apply {
                setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT) }
            f.colores.isEmpty() -> archivoFoto(ctx).takeIf { it.exists() }?.let { android.graphics.drawable.BitmapDrawable(ctx.resources, it.path).apply { gravity = android.view.Gravity.FILL } }
                ?: GradientDrawable().apply { setColor(Ui.FONDO) }
            f.colores.size == 1 -> GradientDrawable().apply { setColor(f.colores[0]) }
            else -> GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, f.colores)
        }
    }

    /** Envuelve la burbuja y le pega los adornos (deco arriba, deco2 abajo en la esquina contraria). */
    fun conDeco(v: android.view.View, b: Burbuja, mio: Boolean, chico: Boolean = false): android.view.View {
        if (b.deco.isEmpty() && b.deco2.isEmpty()) return v
        val ctx = v.context
        val tam = if (chico) 11f else 17f
        val m = Ui.dp(ctx, if (chico) 6 else 9)
        // El marco ocupa solo lo que mide la burbuja (y hereda sus márgenes): así las mías quedan a la derecha
        val margenes = v.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        return android.widget.FrameLayout(ctx).apply {
            clipChildren = false; clipToPadding = false
            setPadding(m, m, m, m)
            layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2).apply {
                if (margenes != null) setMargins(margenes.leftMargin, margenes.topMargin, margenes.rightMargin, margenes.bottomMargin) }
            addView(v, android.widget.FrameLayout.LayoutParams(-2, -2))
            fun adorno(t: String, g: Int) = addView(android.widget.TextView(ctx).apply { text = t; textSize = tam },
                android.widget.FrameLayout.LayoutParams(-2, -2, g))
            if (b.deco.isNotEmpty()) adorno(b.deco, android.view.Gravity.TOP or (if (mio) android.view.Gravity.START else android.view.Gravity.END))
            if (b.deco2.isNotEmpty()) adorno(b.deco2, android.view.Gravity.BOTTOM or (if (mio) android.view.Gravity.END else android.view.Gravity.START))
        }
    }
}
