package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.widget.*

object Paleta {
    fun color(nombre: String, base: Int) =
        Api.contextoApp?.let { Api.prefs.getInt("color." + nombre, base) } ?: base

    fun editar(a: Activity) {
        val claves =
            listOf(
                "FONDO",
                "PANEL",
                "PANEL2",
                "ROSA",
                "ROSA_OSCURO",
                "NEGRO",
                "TEXTO",
                "GRIS",
                "AZUL",
                "VERDE",
                "ROJO",
            )
        val nombres =
            listOf(
                "Fondo",
                "Panel",
                "Panel secundario",
                "Acento",
                "Burbuja propia",
                "Texto sobre acento",
                "Texto",
                "Texto secundario",
                "Azul",
                "Éxito",
                "Alerta",
            )
        val valores =
            mutableListOf(
                Ui.FONDO,
                Ui.PANEL,
                Ui.PANEL2,
                Ui.ROSA,
                Ui.ROSA_OSCURO,
                Ui.NEGRO,
                Ui.TEXTO,
                Ui.GRIS,
                Ui.AZUL,
                Ui.VERDE,
                Ui.ROJO,
            )
        val inicio = valores.toList()
        val col = Ui.columna(a, 4)
        val vista = Ui.columna(a)
        val muestra = Ui.texto(a, "AsunaChat", 17f)
        val mensaje = Ui.texto(a, "  Vista previa  ", 16f)
        vista.addView(muestra)
        vista.addView(mensaje)
        col.addView(vista)
        val valor = Ui.texto(a, "", 15f)
        val selector = Spinner(a)
        selector.adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, nombres)
        col.addView(Ui.texto(a, "Personalización avanzada", 16f, Ui.TEXTO, true))
        col.addView(selector)
        col.addView(valor)
        val barras =
            List(3) { i ->
                SeekBar(a).apply {
                    max = 255
                    contentDescription = listOf("Rojo", "Verde", "Azul")[i]
                    col.addView(this)
                }
            }
        fun pintar(i: Int) {
            vista.setBackgroundColor(valores[0])
            muestra.setTextColor(valores[6])
            mensaje.setTextColor(valores[5])
            mensaje.background = Ui.fondo(valores[4], Ui.dp(a, 14f))
            valor.text = String.format("  #%06X  ", valores[i] and 0xFFFFFF)
            valor.setBackgroundColor(valores[i])
            valor.setTextColor(
                if (Color.luminance(valores[i]) > 0.18f) Color.BLACK else Color.WHITE
            )
        }
        selector.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(p: AdapterView<*>?) {}

                override fun onItemSelected(
                    p: AdapterView<*>?,
                    v: android.view.View?,
                    i: Int,
                    id: Long,
                ) {
                    barras.forEachIndexed { k, b ->
                        b.progress = (valores[i] shr (16 - 8 * k)) and 255
                    }
                    pintar(i)
                }
            }
        val temas = listOf(
            "Cacao" to listOf("30221F","3D2D28","513B33","E9B5A1","D99391","30221F","FFF5E9","EBD8C3","A8C8F0","9AD6AA","FF9B9B"),
            "Canela" to listOf("281D19","392923","50372D","F1BC91","D9A17D","281D19","FFF5E9","E5C9B4","A8C8F0","9AD6AA","FF9B9B"),
            "Rosa cálido" to listOf("302124","422D32","583B42","F2B9BA","D99391","302124","FFF5E9","EBD8C3","A8C8F0","9AD6AA","FF9B9B"),
            "Amatista" to listOf("171222","241B34","352847","C4A7FF","B69AF0","211631","F5EEFF","B7A8CC","9CB8FF","7CE0B0","FF879A"),
            "Océano" to listOf("0C1822","132737","20394C","80D8F5","8ECDE4","102331","EFFAFF","A4BDCC","79BAFF","75D9AC","FF879A"),
            "Marfil" to listOf("F6F1E8","FFFDF8","E9E1D4","805A36","805A36","FFFFFF","30271E","685C50","245FA4","237447","A52D40")
        )
        val filaTemas = Ui.fila(a)
        temas.forEach { (nombre, colores) ->
            filaTemas.addView(Ui.boton(a, nombre, false) {
                colores.forEachIndexed { i, hex -> valores[i] = Color.parseColor("#" + hex) }
                val i = selector.selectedItemPosition.coerceAtLeast(0)
                barras.forEachIndexed { k, b -> b.progress = (valores[i] shr (16 - 8 * k)) and 255 }
                pintar(i)
            })
        }
        col.addView(Ui.texto(a, "Temas premium", 16f, Ui.TEXTO, true), 0)
        col.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(filaTemas) }, 1)
        barras.forEach { b ->
            b.setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(v: SeekBar) {}

                    override fun onStopTrackingTouch(v: SeekBar) {}

                    override fun onProgressChanged(v: SeekBar, n: Int, user: Boolean) {
                        if (user) {
                            val i = selector.selectedItemPosition.coerceAtLeast(0)
                            valores[i] =
                                Color.rgb(
                                    barras[0].progress,
                                    barras[1].progress,
                                    barras[2].progress,
                                )
                            pintar(i)
                        }
                    }
                }
            )
        }
        fun guardar(restaurar: Boolean) {
            val e = Api.prefs.edit()
            claves.forEachIndexed { i, k ->
                if (restaurar) e.remove("color." + k)
                else if (valores[i] != inicio[i]) e.putInt("color." + k, valores[i])
            }
            e.apply()
            a.startActivity(
                Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }
        col.addView(Ui.boton(a, "Restaurar diseño original", false) { guardar(true) })
        Ui.dialogo(
            a,
            "Colores",
            ScrollView(a).apply { addView(col) },
            "Aplicar",
            alPrimario = { guardar(false) },
        )
    }
}
