package com.asuna.chat

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * ✨ Selector premium del ícono de la app (Perfil › Apariencia).
 * Cada ícono es un <activity-alias> del manifiesto: se prende el elegido y se apagan los demás.
 */
class IconosActivity : Activity() {
    companion object {
        const val ORIGINAL = ".IconoOriginal"
        fun actual(a: Activity) = Api.prefs.getString("icono_app", ORIGINAL) ?: ORIGINAL
        fun nombreActual(a: Activity) = ListaIconos.todos.firstOrNull { it.alias == actual(a) }?.nombre ?: "Predeterminado"
    }

    private lateinit var grande: ImageView
    private lateinit var nombre: android.widget.TextView
    private lateinit var aplicar: View
    private var elegido = ORIGINAL
    private val celdas = mutableMapOf<String, FrameLayout>()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        elegido = actual(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FONDO) }
        raiz.addView(Ui.barra(this, "Ícono de la app").first)

        // Vista previa grande del elegido
        val previa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 18), 0, Ui.dp(context, 10)) }
        grande = ImageView(this).apply { elevation = Ui.dp(context, 10).toFloat()
            clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.27f) } } }
        previa.addView(grande, LinearLayout.LayoutParams(Ui.dp(this, 104), Ui.dp(this, 104)))
        nombre = Ui.texto(this, "", 17f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 12), 0, 0) }
        previa.addView(nombre)
        previa.addView(Ui.texto(this, "${ListaIconos.todos.size + 1} diseños · toca uno para verlo", 12.5f, Ui.GRIS).apply { gravity = Gravity.CENTER })
        raiz.addView(previa)

        // Cuadrícula de íconos
        val malla = GridLayout(this).apply { columnCount = 4; setPadding(Ui.dp(context, 10), Ui.dp(context, 4), Ui.dp(context, 10), Ui.dp(context, 20)) }
        val lado = (resources.displayMetrics.widthPixels - Ui.dp(this, 20)) / 4
        malla.addView(celda(ORIGINAL, R.mipmap.ic_launcher, lado))
        for (ic in ListaIconos.todos) malla.addView(celda(ic.alias, ic.imagen, lado))
        raiz.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(malla) }, LinearLayout.LayoutParams(-1, 0, 1f))

        aplicar = Ui.boton(this, "✨ Usar este ícono", true) { usar() }
        raiz.addView(aplicar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(Ui.dp(this@IconosActivity, 16), Ui.dp(this@IconosActivity, 6), Ui.dp(this@IconosActivity, 16), Ui.dp(this@IconosActivity, 16)) })
        setContentView(raiz)
        marcar(elegido, animar = false)
    }

    private fun imagen(alias: String) = if (alias == ORIGINAL) R.mipmap.ic_launcher else ListaIconos.todos.first { it.alias == alias }.imagen
    private fun nombreDe(alias: String) = if (alias == ORIGINAL) "Predeterminado" else ListaIconos.todos.first { it.alias == alias }.nombre

    private fun celda(alias: String, img: Int, lado: Int) = FrameLayout(this).apply {
        val pad = Ui.dp(context, 9)
        setPadding(pad, pad, pad, pad)
        background = Ui.fondo(Color.TRANSPARENT, Ui.dp(context, 22).toFloat())
        addView(ImageView(context).apply {
            setImageResource(img)
            clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.27f) } }
        }, FrameLayout.LayoutParams(-1, -1))
        layoutParams = GridLayout.LayoutParams().apply { width = lado; height = lado }
        setOnClickListener { marcar(alias, animar = true) }
        celdas[alias] = this
    }

    /** Resalta el elegido con un borde dorado y lo muestra en grande. */
    private fun marcar(alias: String, animar: Boolean) {
        elegido = alias
        for ((k, v) in celdas) v.background = Ui.fondo(if (k == alias) 0x22E9CF8F else Color.TRANSPARENT, Ui.dp(this, 22).toFloat())
            .apply { if (k == alias) setStroke(Ui.dp(this@IconosActivity, 2), 0xFFE9CF8F.toInt()) }
        grande.setImageResource(imagen(alias))
        nombre.text = nombreDe(alias) + if (alias == actual(this)) "  ·  en uso" else ""
        aplicar.alpha = if (alias == actual(this)) 0.45f else 1f
        if (animar) grande.animate().cancel().also {
            grande.scaleX = 0.86f; grande.scaleY = 0.86f
            grande.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start() }
    }

    private fun usar() {
        if (elegido == actual(this)) { Ui.aviso(this, "Ya tienes este ícono"); return }
        Ui.confirmar(this, "✨ Cambiar ícono", "El ícono de AsunaChat cambiará a «${nombreDe(elegido)}».\n\nEn algunos celulares el ícono tarda unos segundos en aparecer y puede que debas volver a ponerlo en tu pantalla de inicio.", "Cambiar") {
            val pm = packageManager
            val todos = listOf(ORIGINAL) + ListaIconos.todos.map { it.alias }
            try {
                // Primero se prende el nuevo y después se apagan los demás (así la app nunca queda sin ícono)
                pm.setComponentEnabledSetting(ComponentName(packageName, packageName + elegido), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                for (a in todos) if (a != elegido) pm.setComponentEnabledSetting(ComponentName(packageName, packageName + a), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                Api.prefs.edit().putString("icono_app", elegido).apply()
                Ui.aviso(this, "✨ Ícono cambiado"); marcar(elegido, animar = true)
            } catch (e: Exception) { Ui.aviso(this, "No se pudo cambiar el ícono") }
        }
    }
}
