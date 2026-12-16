package com.asuna.chat

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.view.Gravity
import android.widget.*
import androidx.core.widget.doAfterTextChanged

/**
 * Preferencias independientes por cuenta, servidor y conversación. Nunca usar el nombre del
 * contacto.
 */
internal class PanelAcceso(private val a: Activity, private val clave: String, app: Boolean) {
    private val prefs = a.getSharedPreferences("panelAcceso", 0)
    private val original = if (app) "Asuna" else "Chat privado"
    private val indicacion = "Usa tu huella o reconocimiento facial"
    private val temas =
        listOf(
            "Nebulosa" to intArrayOf(0xff393265.toInt(), 0xff111224.toInt()),
            "Océano" to intArrayOf(0xff075971.toInt(), 0xff071624.toInt()),
            "Bosque" to intArrayOf(0xff145543.toInt(), 0xff081f1d.toInt()),
            "Cerezo" to intArrayOf(0xff742f56.toInt(), 0xff230f20.toInt()),
            "Medianoche" to intArrayOf(0xff20212a.toInt(), Color.BLACK),
            "Oro" to intArrayOf(0xff62452b.toInt(), 0xff1c1612.toInt()),
            "Lavanda" to intArrayOf(0xff645080.toInt(), 0xff241b36.toInt()),
            "Grafito" to intArrayOf(0xff252525.toInt(), 0xff252525.toInt()),
        )
    private val iconos = listOf("🔒", "🌙", "🌸", "🛡️", "✨", "🦋")
    private var tema = prefs.getInt("$clave.tema", 0).coerceIn(temas.indices)
    private var icono = prefs.getInt("$clave.icono", 0).coerceIn(iconos.indices)
    private var titulo = prefs.getString("$clave.titulo", "").orEmpty()
    private var nota = prefs.getString("$clave.nota", "").orEmpty()
    private lateinit var simbolo: TextView
    private lateinit var encabezado: TextView
    private lateinit var detalle: TextView

    fun borrador() =
        android.os.Bundle().apply {
            putInt("tema", tema)
            putInt("icono", icono)
            putString("titulo", titulo)
            putString("nota", nota)
        }

    fun restaurar(b: android.os.Bundle) {
        tema = b.getInt("tema").coerceIn(temas.indices)
        icono = b.getInt("icono").coerceIn(iconos.indices)
        titulo = b.getString("titulo").orEmpty()
        nota = b.getString("nota").orEmpty()
    }

    fun guardar() {
        prefs
            .edit()
            .putInt("$clave.tema", tema)
            .putInt("$clave.icono", icono)
            .putString("$clave.titulo", titulo)
            .putString("$clave.nota", nota)
            .apply()
    }

    fun fondo() = GradientDrawable(GradientDrawable.Orientation.TL_BR, temas[tema].second)

    private fun texto(t: String, tam: Float, negrita: Boolean = false) =
        Ui.texto(a, t, tam, Color.WHITE, negrita).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6))
        }

    fun vista(col: LinearLayout): TextView {
        simbolo =
            texto(iconos[icono], 36f).apply { background = Ui.fondo(0x22ffffff, Ui.dp(a, 42f)) }
        col.addView(
            simbolo,
            LinearLayout.LayoutParams(Ui.dp(a, 84), Ui.dp(a, 84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = Ui.dp(a, 10)
            },
        )
        encabezado = texto(original, 26f, true)
        detalle = texto(nota.ifBlank { indicacion }, 15f)
        col.addView(encabezado)
        col.addView(detalle)
        return detalle
    }

    fun editor(col: LinearLayout, fondo: ScrollView) {
        col.addView(texto("Panel de desbloqueo", 20f, true))
        val muestra =
            Ui.columna(a).apply {
                gravity = Gravity.CENTER
                background = Ui.fondo(0x28000000, Ui.dp(a, 24f))
            }
        vista(muestra)
        col.addView(muestra)
        fun campo(pista: String, inicial: String, max: Int, cambio: (String) -> Unit) =
            Ui.campo(a, pista).apply {
                setTextColor(Color.WHITE)
                setHintTextColor(0xafffffff.toInt())
                setSingleLine()
                filters = arrayOf(InputFilter.LengthFilter(max))
                setText(inicial)
                doAfterTextChanged { cambio(it.toString().trim()) }
                col.addView(
                    this,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(a, 8) },
                )
            }
        val frase =
            campo("Mensaje", nota, 90) {
                nota = it
                detalle.text = it.ifBlank { indicacion }
            }
        fun fila() =
            Ui.fila(a).apply {
                gravity = Gravity.CENTER
                col.addView(this, LinearLayout.LayoutParams(-1, Ui.dp(a, 54)))
            }
        val colores = fila()
        val filaIconos = fila()
        fun pintar() {
            fondo.background = this@PanelAcceso.fondo()
            simbolo.text = iconos[icono]
            temas.indices.forEach { i ->
                (colores.getChildAt(i) as TextView).apply {
                    text = if (i == tema) "✓" else ""
                    isSelected = i == tema
                }
            }
            iconos.indices.forEach { i ->
                filaIconos.getChildAt(i).apply {
                    isSelected = i == icono
                    alpha = if (isSelected) 1f else .6f
                }
            }
        }
        temas.forEachIndexed { i, t ->
            colores.addView(
                texto("", 18f).apply {
                    contentDescription = t.first
                    background = Ui.fondo(t.second[0], Ui.dp(a, 20f), 0x55ffffff)
                    setOnClickListener {
                        tema = i
                        pintar()
                    }
                },
                LinearLayout.LayoutParams(0, Ui.dp(a, 40), 1f).apply {
                    marginStart = Ui.dp(a, 3)
                    marginEnd = marginStart
                },
            )
        }
        iconos.forEachIndexed { i, s ->
            filaIconos.addView(
                texto(s, 21f).apply {
                    setOnClickListener {
                        icono = i
                        pintar()
                    }
                },
                LinearLayout.LayoutParams(0, -1, 1f),
            )
        }
        col.addView(
            texto("Restaurar panel original", 14f, true).apply {
                setOnClickListener {
                    titulo = ""
                    frase.setText("")
                    tema = 0
                    icono = 0
                    pintar()
                }
            }
        )
        col.addView(
            texto(
                "El mensaje se ve antes de desbloquear. Usa solo texto público.",
                12f,
            )
        )
        pintar()
    }
}
