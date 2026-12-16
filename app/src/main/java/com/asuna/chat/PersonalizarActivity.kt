package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Personalizar el chat: mi burbuja, la de los demás, fondo, chulitos y letra (con vista previa). */
class PersonalizarActivity : Activity() {
    private lateinit var previa: FrameLayout
    private lateinit var cuerpo: LinearLayout
    private var filtroMia = "Todas"
    private var filtroOtro = "Todas"

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FONDO) }
        raiz.addView(Ui.barra(this, "Personalizar chat").first)
        previa = FrameLayout(this)
        raiz.addView(previa, LinearLayout.LayoutParams(-1, Ui.dp(this, 190)))
        cuerpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 14), Ui.dp(context, 6), Ui.dp(context, 14), Ui.dp(context, 40)) }
        raiz.addView(ScrollView(this).apply { addView(cuerpo) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        pintar()
    }

    private fun pintar() { pintarPrevia(); pintarOpciones() }

    private fun burbujaDemo(texto: String, mio: Boolean, pie: String): View {
        val b = if (mio) Estilo.mia(this) else Estilo.otro(this)
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Estilo.dibujo(context, b, mio)
            setPadding(Ui.dp(context, 11), Ui.dp(context, 6), Ui.dp(context, 11), Ui.dp(context, 5))
        }
        caja.addView(TextView(this).apply { text = texto; setTextColor(b.texto); textSize = Estilo.tamano(context); typeface = Estilo.fuente(context) })
        caja.addView(TextView(this).apply { text = pie; textSize = 11f; gravity = Gravity.END
            setTextColor(if (mio) Estilo.chulito(context).color else (b.texto and 0x00FFFFFF) or 0x99000000.toInt()) })
        return LinearLayout(this).apply { gravity = if (mio) Gravity.END else Gravity.START; setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), 0); addView(Estilo.conDeco(caja, b, mio)) }
    }

    private fun pintarPrevia() {
        previa.removeAllViews()
        Estilo.ponerFondo(previa)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(context, 14), 0, 0) }
        col.addView(burbujaDemo("¡Hola! ¿Cómo quedó? 😄", false, "10:20 p. m."))
        col.addView(burbujaDemo("¡Quedó hermoso! ✨", true, "10:21 p. m.  " + Estilo.chulito(this).leido))
        col.addView(burbujaDemo("Así se verán tus chats", true, "10:21 p. m.  " + Estilo.chulito(this).enviado))
        previa.addView(col)
    }

    private fun titulo(t: String) = cuerpo.addView(Ui.texto(this, t, 15f, Color.WHITE, true).apply { setPadding(0, Ui.dp(context, 18), 0, Ui.dp(context, 8)) })

    private fun chips(opciones: List<String>, elegido: String, alElegir: (String) -> Unit) {
        val f = Ui.fila(this)
        for (o in opciones) f.addView(Ui.texto(this, o, 13f, if (o == elegido) Ui.NEGRO else Ui.TEXTO, o == elegido).apply {
            background = Ui.fondo(if (o == elegido) Color.WHITE else Ui.PANEL2, Ui.dp(context, 14).toFloat())
            setPadding(Ui.dp(context, 12), Ui.dp(context, 5), Ui.dp(context, 12), Ui.dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(context, 6) }
            setOnClickListener { alElegir(o) }
        })
        cuerpo.addView(f)
    }

    private fun grillaBurbujas(clave: String, filtro: String, mio: Boolean) {
        val elegida = getSharedPreferences("asunachat", MODE_PRIVATE).getInt(clave, if (mio) 0 else -1)
        val g = GridLayout(this).apply { columnCount = 4; setPadding(0, Ui.dp(context, 8), 0, 0) }
        val ancho = (resources.displayMetrics.widthPixels - Ui.dp(this, 28)) / 4
        Estilo.burbujas.forEachIndexed { i, b ->
            if (filtro != "Todas" && b.cat != filtro) return@forEachIndexed
            val celda = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6))
                if (i == elegida) background = Ui.fondo(0x22FFFFFF, Ui.dp(context, 10).toFloat()).apply { setStroke(Ui.dp(context, 2), Color.WHITE) }
                layoutParams = GridLayout.LayoutParams().apply { width = ancho }
                addView(Estilo.conDeco(TextView(context).apply {
                    text = "Hola"; textSize = 12f; setTextColor(b.texto); background = Estilo.dibujo(context, b, mio, chico = true)
                    setPadding(Ui.dp(context, 10), Ui.dp(context, 5), Ui.dp(context, 10), Ui.dp(context, 5))
                }, b, mio, chico = true))
                addView(Ui.texto(context, b.nombre, 9.5f, Ui.GRIS).apply { gravity = Gravity.CENTER; maxLines = 2; setPadding(0, Ui.dp(context, 3), 0, 0) })
                setOnClickListener { Estilo.guardar(context, clave, i); pintar() }
            }
            g.addView(celda)
        }
        cuerpo.addView(g)
    }

    private fun pintarOpciones() {
        val y = (cuerpo.parent as? ScrollView)?.scrollY ?: 0
        cuerpo.removeAllViews()
        val cats = listOf("Todas", "Hombre", "Mujer", "Neutro", "Kawaii")
        titulo("💬 Mi burbuja")
        chips(cats, filtroMia) { filtroMia = it; pintarOpciones() }
        grillaBurbujas("burbujaMia", filtroMia, true)
        titulo("💭 Burbuja de los demás")
        chips(cats, filtroOtro) { filtroOtro = it; pintarOpciones() }
        grillaBurbujas("burbujaOtro", filtroOtro, false)

        titulo("🖼️ Fondo del chat")
        val fondos = GridLayout(this).apply { columnCount = 4 }
        val ancho = (resources.displayMetrics.widthPixels - Ui.dp(this, 28)) / 4
        Estilo.fondos.forEachIndexed { i, f ->
            fondos.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; layoutParams = GridLayout.LayoutParams().apply { width = ancho }
                setPadding(Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 6))
                val muestra = FrameLayout(context)
                val ant = Estilo.fondo(context); Estilo.guardar(context, "fondo", i); Estilo.ponerFondo(muestra); Estilo.guardar(context, "fondo", ant)
                if (f.colores?.isEmpty() == true) muestra.addView(Ui.texto(context, "📷", 22f).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                muestra.background = (muestra.background?.mutate() ?: Ui.fondo(Ui.PANEL2, 0f))
                addView(FrameLayout(context).apply {
                    setPadding(Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2))
                    background = Ui.fondo(if (i == Estilo.fondo(context)) Color.WHITE else 0xFF333333.toInt(), Ui.dp(context, 10).toFloat())
                    clipToOutline = true; addView(muestra, FrameLayout.LayoutParams(-1, -1))
                }, LinearLayout.LayoutParams(-1, Ui.dp(context, 96)))
                addView(Ui.texto(context, f.nombre, 10.5f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 3), 0, 0) })
                setOnClickListener {
                    if (f.colores?.isEmpty() == true) startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 30)
                    else { Estilo.guardar(context, "fondo", i); pintar() }
                }
            })
        }
        cuerpo.addView(fondos)

        titulo("✓✓ Chulitos de leído")
        val ch = GridLayout(this).apply { columnCount = 3 }
        val anchoCh = (resources.displayMetrics.widthPixels - Ui.dp(this, 28)) / 3
        val elegido = Estilo.chulitos.indexOf(Estilo.chulito(this))
        Estilo.chulitos.forEachIndexed { i, c ->
            ch.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; layoutParams = GridLayout.LayoutParams().apply { width = anchoCh - Ui.dp(context, 6); setMargins(0, 0, Ui.dp(context, 6), Ui.dp(context, 6)) }
                background = Ui.fondo(if (i == elegido) 0x33FFFFFF else Ui.PANEL2, Ui.dp(context, 12).toFloat()).apply { if (i == elegido) setStroke(Ui.dp(context, 2), Color.WHITE) }
                setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 8))
                addView(TextView(context).apply { text = "${c.enviado}   ${c.leido}"; textSize = 16f; setTextColor(c.color) })
                addView(Ui.texto(context, c.nombre, 11f, Ui.GRIS))
                setOnClickListener { Estilo.guardar(context, "chulito", i); pintar() }
            })
        }
        cuerpo.addView(ch)

        titulo("🔤 Tipo de letra")
        val fu = GridLayout(this).apply { columnCount = 2 }
        val anchoF = (resources.displayMetrics.widthPixels - Ui.dp(this, 28)) / 2
        val fElegida = getSharedPreferences("asunachat", MODE_PRIVATE).getInt("fuente", 0)
        Estilo.fuentes.forEachIndexed { i, (n, fam) ->
            fu.addView(TextView(this).apply {
                text = "$n · Aa"; textSize = 16f; setTextColor(if (i == fElegida) Ui.NEGRO else Color.WHITE)
                typeface = android.graphics.Typeface.create(fam, android.graphics.Typeface.NORMAL)
                background = Ui.fondo(if (i == fElegida) Color.WHITE else Ui.PANEL2, Ui.dp(context, 12).toFloat())
                setPadding(Ui.dp(context, 12), Ui.dp(context, 10), Ui.dp(context, 12), Ui.dp(context, 10))
                layoutParams = GridLayout.LayoutParams().apply { width = anchoF - Ui.dp(context, 6); setMargins(0, 0, Ui.dp(context, 6), Ui.dp(context, 6)) }
                setOnClickListener { Estilo.guardar(context, "fuente", i); pintar() }
            })
        }
        cuerpo.addView(fu)
        titulo("🔠 Tamaño de letra")
        chips(Estilo.tamanos.map { it.first }, Estilo.tamanos.first { it.second == Estilo.tamano(this) }.first) { t ->
            Estilo.guardar(this, "tamano", Estilo.tamanos.indexOfFirst { it.first == t }); pintar() }
        cuerpo.addView(Ui.boton(this, "Volver a lo de antes (original)", false) {
            getSharedPreferences("asunachat", MODE_PRIVATE).edit().remove("burbujaMia").remove("burbujaOtro").remove("fondo").remove("chulito").remove("fuente").remove("tamano").apply(); pintar()
        }.apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 24) } })
        (cuerpo.parent as? ScrollView)?.post { (cuerpo.parent as ScrollView).scrollTo(0, y) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req != 30 || res != RESULT_OK) return
        enFondo({
            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            // Se lee ya achicada (una foto de 50 MP entera gasta más de 150 MB de RAM)
            val tam = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            var m = 1; while (maxOf(tam.outWidth, tam.outHeight) / (m * 2) >= 1600) m *= 2
            val bm = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = m }) ?: throw Api.Error(0, "No pude leer esa imagen")
            val esc = minOf(1f, 1600f / maxOf(bm.width, bm.height))
            val chica = android.graphics.Bitmap.createScaledBitmap(bm, (bm.width * esc).toInt(), (bm.height * esc).toInt(), true)
            Estilo.archivoFoto(this).outputStream().use { chica.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
        }) { Estilo.guardar(this, "fondo", Estilo.fondos.size - 1); pintar() }
    }
}
