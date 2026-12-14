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
    const val FONDO = 0xFF0A0A0A.toInt()
    const val PANEL = 0xFF141414.toInt()
    const val PANEL2 = 0xFF222222.toInt()
    const val ROSA = 0xFFFFFFFF.toInt()          // acento: blanco
    const val ROSA_OSCURO = 0xFFF2F2F2.toInt()   // burbuja propia: blanca
    const val NEGRO = 0xFF0A0A0A.toInt()         // texto sobre blanco
    const val TEXTO = 0xFFF2F2F2.toInt()
    const val GRIS = 0xFF8C8C8C.toInt()
    const val AZUL = 0xFF2F80ED.toInt()
    const val VERDE = 0xFF3DDC84.toInt()
    const val ROJO = 0xFFEB5757.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun fondo(color: Int, radio: Float = 0f, borde: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radio; if (borde != 0) setStroke(2, borde)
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
        background = fondo(PANEL2, dp(c, 12).toFloat())
        setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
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
        if (atras) b.addView(texto(a, "←", 24f).apply { setPadding(dp(a, 8), 0, dp(a, 14), 0); setOnClickListener { a.finish() } })
        val t = texto(a, titulo, 19f, negrita = true)
        b.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return b to t
    }

    fun aviso(c: Context, t: String) = Toast.makeText(c, t, Toast.LENGTH_SHORT).show()

    // ---------- 🕒 Horas ----------
    private val hora = SimpleDateFormat("h:mm a", Locale("es", "CO"))
    private val fecha = SimpleDateFormat("d/M/yy", Locale("es", "CO"))
    fun horaCorta(ms: Long): String {
        val hoy = Calendar.getInstance(); val d = Calendar.getInstance().apply { timeInMillis = ms }
        return if (hoy.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR) && hoy.get(Calendar.YEAR) == d.get(Calendar.YEAR))
            hora.format(Date(ms)) else fecha.format(Date(ms))
    }
    fun haceCuanto(ms: Long): String {
        val min = (System.currentTimeMillis() - ms) / 60000
        return when { min < 1 -> "ahora"; min < 60 -> "hace $min min"; min < 1440 -> "hace ${min / 60} h"; else -> horaCorta(ms) }
    }

    // ---------- 👤 Avatar redondo (foto o inicial) ----------
    fun avatar(c: Context, tam: Int, nombre: String, foto: String?): View {
        val px = dp(c, tam)
        if (!foto.isNullOrEmpty()) {
            val iv = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = fondo(PANEL2, px / 2f); layoutParams = LinearLayout.LayoutParams(px, px)
            }
            Imagenes.poner(iv, foto, tam * 3)
            return iv
        }
        return TextView(c).apply {
            text = nombre.trim().take(1).uppercase().ifEmpty { "?" }; textSize = tam / 2.4f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            background = fondo(colorDe(nombre), px / 2f); layoutParams = LinearLayout.LayoutParams(px, px)
        }
    }
    private val paleta = intArrayOf(0xFF3A3A3A.toInt(), 0xFF4A4A4A.toInt(), 0xFF2C2C2C.toInt(), 0xFF555555.toInt(), 0xFF333333.toInt(), 0xFF444444.toInt())
    fun colorDe(s: String) = paleta[Math.abs(s.hashCode()) % paleta.size]
    private val grises = intArrayOf(0xFFFFFFFF.toInt(), 0xFFD6D6D6.toInt(), 0xFFBDBDBD.toInt(), 0xFFE8E8E8.toInt(), 0xFFC8C8C8.toInt())
    /** Color del nombre de cada persona en los grupos (tonos claros de gris). */
    fun colorNombre(s: String) = grises[Math.abs(s.hashCode()) % grises.size]

    // ---------- 📷 Fotos elegidas del celular → JPG en base64 (máx. 1280 px) ----------
    fun fotoEnBase64(c: Context, uri: Uri, lado: Int = 1280): String? = try {
        val op = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, op) }
        var muestra = 1
        while (op.outWidth / muestra > lado * 2 || op.outHeight / muestra > lado * 2) muestra *= 2
        val bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = muestra }) }
        bmp?.let {
            val esc = minOf(1f, lado.toFloat() / maxOf(it.width, it.height))
            val final = if (esc < 1f) Bitmap.createScaledBitmap(it, (it.width * esc).toInt(), (it.height * esc).toInt(), true) else it
            val out = ByteArrayOutputStream(); final.compress(Bitmap.CompressFormat.JPEG, 82, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    } catch (e: Exception) { null }
}

/** Descarga y guarda en memoria las fotos (perfil, chats, estados). */
object Imagenes {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val hilos = Executors.newFixedThreadPool(3)

    fun poner(iv: ImageView, foto: String, ladoMax: Int = 1080) {
        val clave = "$foto@$ladoMax"
        iv.tag = clave
        cache.get(clave)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        hilos.execute {
            try {
                val bytes = Api.bytes("/fotos/$foto")
                val op = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
                var m = 1; while (op.outWidth / m > ladoMax * 2 || op.outHeight / m > ladoMax * 2) m *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = m }) ?: return@execute
                cache.put(clave, bmp)
                iv.post { if (iv.tag == clave) iv.setImageBitmap(bmp) }
            } catch (_: Exception) { }
        }
    }
}
