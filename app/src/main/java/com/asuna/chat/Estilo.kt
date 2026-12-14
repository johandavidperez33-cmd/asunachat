package com.asuna.chat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/** Personalización del chat: burbujas, fondo, chulitos y letra. Se guarda en el celular. */
object Estilo {
    /** forma: 0 clásica · 1 pastilla · 2 cuadrada · 3 hoja · 4 nube.  tipo: 0 sólido · 1 degradado · 2 contorno · 3 vidrio */
    class Burbuja(val nombre: String, val cat: String, val c1: Int, val c2: Int, val tipo: Int, val forma: Int) {
        val texto: Int get() = if (tipo == 2 || tipo == 3) Color.WHITE else if (claro(c1) && claro(c2)) 0xFF111111.toInt() else Color.WHITE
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
        l.take(100)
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
                2 -> { setColor(0x14FFFFFF); setStroke(Ui.dp(ctx, 2), b.c1) }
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
    val chulitos = listOf(
        Chulito("Clásico azul", "✓", "✓✓", c("#2F80ED")), Chulito("Blanco", "✓", "✓✓", Color.WHITE), Chulito("Verde", "✓", "✓✓", c("#25D366")),
        Chulito("Rosa", "✓", "✓✓", c("#FF6FAE")), Chulito("Dorado", "✓", "✓✓", c("#F1C40F")), Chulito("Puntos", "•", "••", c("#2F80ED")),
        Chulito("Corazones", "♡", "♥♥", c("#FF4D6D")), Chulito("Estrellas", "☆", "★★", c("#F1C40F")), Chulito("Círculos", "○", "●", c("#2F80ED")),
        Chulito("Palabras", "Enviado", "Visto", c("#2F80ED")), Chulito("Ojo", "✓", "👁", c("#FFFFFF")), Chulito("Rayo", "✓", "⚡", c("#F1C40F")))

    // ---- Tipos de letra del sistema ----
    val fuentes = listOf("Normal" to "sans-serif", "Media" to "sans-serif-medium", "Ligera" to "sans-serif-light", "Fina" to "sans-serif-thin",
        "Negra" to "sans-serif-black", "Condensada" to "sans-serif-condensed", "Clásica" to "serif", "Máquina" to "monospace",
        "Máquina clásica" to "serif-monospace", "Casual" to "casual", "Cursiva" to "cursive", "Versalitas" to "sans-serif-smallcaps")
    val tamanos = listOf("Pequeña" to 14f, "Normal" to 16f, "Grande" to 18f, "Muy grande" to 21f)

    // ---- Lo elegido ----
    private fun p(ctx: Context) = ctx.getSharedPreferences("asunachat", Context.MODE_PRIVATE)
    fun mia(ctx: Context) = burbujas.getOrElse(p(ctx).getInt("burbujaMia", 0)) { burbujas[0] }
    fun otro(ctx: Context) = burbujas.getOrElse(p(ctx).getInt("burbujaOtro", -1)) { Burbuja("Gris", "Neutro", Ui.PANEL2, Ui.PANEL2, 0, 0) }
    fun fondo(ctx: Context) = p(ctx).getInt("fondo", 0)
    fun chulito(ctx: Context) = chulitos.getOrElse(p(ctx).getInt("chulito", 0)) { chulitos[0] }
    fun fuente(ctx: Context): Typeface = Typeface.create(fuentes.getOrElse(p(ctx).getInt("fuente", 0)) { fuentes[0] }.second, Typeface.NORMAL)
    fun tamano(ctx: Context) = tamanos.getOrElse(p(ctx).getInt("tamano", 1)) { tamanos[1] }.second
    fun guardar(ctx: Context, clave: String, v: Int) = p(ctx).edit().putInt(clave, v).apply()
    fun archivoFoto(ctx: Context) = java.io.File(ctx.filesDir, "fondo_chat.jpg")

    /** Pone el fondo elegido en una vista. */
    fun ponerFondo(v: android.view.View) {
        val ctx = v.context
        val f = fondos.getOrElse(fondo(ctx)) { fondos[0] }
        v.background = when {
            f.colores == null -> android.graphics.drawable.BitmapDrawable(ctx.resources, android.graphics.BitmapFactory.decodeResource(ctx.resources, R.drawable.fondo_chat)).apply {
                setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT) }
            f.colores.isEmpty() -> archivoFoto(ctx).takeIf { it.exists() }?.let { android.graphics.drawable.BitmapDrawable(ctx.resources, it.path).apply { gravity = android.view.Gravity.FILL } }
                ?: GradientDrawable().apply { setColor(Ui.FONDO) }
            f.colores.size == 1 -> GradientDrawable().apply { setColor(f.colores[0]) }
            else -> GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, f.colores)
        }
    }
}
