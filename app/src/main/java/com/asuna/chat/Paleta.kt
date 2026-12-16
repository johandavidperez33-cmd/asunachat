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
        col.addView(Ui.texto(a, "Personalizar color", 17f, Ui.TEXTO, true))
        col.addView(selector)
        col.addView(valor)
        val hsv = floatArrayOf(0f, 0f, 1f)
        var cambiar: () -> Unit = {}
        val cuadro = object : android.view.View(a) {
            val p = android.graphics.Paint(3)
            override fun onDraw(canvas: android.graphics.Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                if (w <= 0 || h <= 0) return
                val rect = android.graphics.RectF(0f,0f,w,h)
                val ruta = android.graphics.Path().apply { addRoundRect(rect, Ui.dp(a,16f), Ui.dp(a,16f), android.graphics.Path.Direction.CW) }
                canvas.save(); canvas.clipPath(ruta)
                p.shader = android.graphics.LinearGradient(0f,0f,w,0f,Color.WHITE,Color.HSVToColor(floatArrayOf(hsv[0],1f,1f)),android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRect(rect,p)
                p.shader = android.graphics.LinearGradient(0f,0f,0f,h,Color.TRANSPARENT,Color.BLACK,android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRect(rect,p); p.shader = null
                canvas.restore()
                p.color = Color.WHITE; p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = Ui.dp(a,3f)
                canvas.drawCircle((hsv[1]*w).coerceIn(10f,w.coerceAtLeast(20f)-10f),((1f-hsv[2])*h).coerceIn(10f,h.coerceAtLeast(20f)-10f),Ui.dp(a,8f),p)
                p.style = android.graphics.Paint.Style.FILL
            }
            override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
                if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN || e.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    hsv[1]=(e.x/width.coerceAtLeast(1)).coerceIn(0f,1f)
                    hsv[2]=(1f-e.y/height.coerceAtLeast(1)).coerceIn(0f,1f)
                    cambiar(); invalidate(); return true
                }
                parent.requestDisallowInterceptTouchEvent(false)
                if(e.actionMasked == android.view.MotionEvent.ACTION_UP) performClick()
                return true
            }
            override fun performClick(): Boolean { super.performClick(); return true }
        }
        cuadro.contentDescription = "Saturación e intensidad"
        col.addView(cuadro, LinearLayout.LayoutParams(-1,Ui.dp(a,180)))
        val tonos = Ui.fila(a)
        (0 until 12).forEach { n ->
            tonos.addView(android.view.View(a).apply {
                background = Ui.fondo(Color.HSVToColor(floatArrayOf(n*30f,0.85f,0.95f)),Ui.dp(a,20f))
                contentDescription = "Tono " + (n*30)
                setOnClickListener { hsv[0]=n*30f; cambiar(); cuadro.invalidate() }
            },LinearLayout.LayoutParams(0,Ui.dp(a,36),1f).apply { marginEnd=Ui.dp(a,3) })
        }
        col.addView(tonos)
        fun sincronizar(i: Int) { Color.colorToHSV(valores[i],hsv); cuadro.invalidate() }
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
                    sincronizar(i)
                    pintar(i)
                }
            }
        val temas = listOf(
            "Durazno" to listOf("33231F","432F29","593E34","FFD0B5","E8AA91","33231F","FFF5EB","EAC9B7","A8C8F0","9AD6AA","FF9B9B"),
            "Caramelo" to listOf("30241B","423125","594332","F0C58E","D6AC78","30241B","FFF5E9","EBD8C3","A8C8F0","9AD6AA","FF9B9B"),
            "Vino rosado" to listOf("302025","412A33","573744","F1B6C5","D99BAE","302025","FFF0F3","E9C5D0","A8C8F0","9AD6AA","FF9B9B"),
            "Cacao" to listOf("30221F","3D2D28","513B33","E9B5A1","D99391","30221F","FFF5E9","EBD8C3","A8C8F0","9AD6AA","FF9B9B"),
            "Canela" to listOf("281D19","392923","50372D","F1BC91","D9A17D","281D19","FFF5E9","E5C9B4","A8C8F0","9AD6AA","FF9B9B"),
            "Rosa cálido" to listOf("302124","422D32","583B42","F2B9BA","D99391","302124","FFF5E9","EBD8C3","A8C8F0","9AD6AA","FF9B9B"),
            "Amatista" to listOf("171222","241B34","352847","C4A7FF","B69AF0","211631","F5EEFF","B7A8CC","9CB8FF","7CE0B0","FF879A"),
            "Océano" to listOf("0C1822","132737","20394C","80D8F5","8ECDE4","102331","EFFAFF","A4BDCC","79BAFF","75D9AC","FF879A"),
            "Marfil" to listOf("F6F1E8","FFFDF8","E9E1D4","805A36","805A36","FFFFFF","30271E","685C50","245FA4","237447","A52D40")
        )
        val familias = listOf("Cálidos" to 24f, "Tierra" to 42f, "Románticos" to 345f, "Pastel" to 285f, "Bosque" to 135f, "Océano" to 205f, "Elegantes" to 260f)
        fun hex(h: Float, s: Float, v: Float): String =
            String.format("%06X", Color.HSVToColor(floatArrayOf((h + 360f) % 360f, s, v)) and 0xFFFFFF)
        val catalogo = temas.map { Triple("Originales", it.first, it.second) } + familias.flatMap { (familia, base) ->
            (0 until 80).map { n ->
                val h = base + (n % 10 - 5) * 3f
                val claro = n >= 40
                val s = 0.18f + (n / 10 % 4) * 0.12f
                val fondo = hex(h, s * 0.55f, if (claro) 0.97f else 0.14f)
                val panel = hex(h, s * 0.48f, if (claro) 1f else 0.21f)
                val panel2 = hex(h, s * 0.60f, if (claro) 0.89f else 0.30f)
                val acento = hex(h, if (claro) 0.70f else s, if (claro) 0.43f else 0.96f)
                Triple(familia, "$familia %02d".format(n + 1), listOf(fondo, panel, panel2, acento, acento,
                    if (claro) "FFFFFF" else "20191A", if (claro) "30251F" else "FFF5ED",
                    if (claro) "60554F" else "D9C9BF", if (claro) "245FA4" else "A8C8F0",
                    if (claro) "237447" else "9AD6AA", if (claro) "A52D40" else "FF9B9B"))
            }
        }
        val categoria = Spinner(a)
        categoria.adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, listOf("Todos", "Originales") + familias.map { it.first })
        val buscar = EditText(a).apply { hint = "Buscar tema"; setSingleLine(); setTextColor(Ui.TEXTO); setHintTextColor(Ui.GRIS) }
        val tarjetas = Ui.columna(a, 0)
        val pagina = Ui.fila(a)
        val contador = Ui.texto(a, "", 13f, Ui.GRIS)
        var actual = 0
        var elegido = ""
        fun listar() {
            val filtro = buscar.text.toString().trim()
            val cat = categoria.selectedItem?.toString() ?: "Todos"
            val lista = catalogo.filter { (f, n, _) -> (cat == "Todos" || cat == f) && n.contains(filtro, true) }
            actual = actual.coerceIn(0, maxOf(0, (lista.size - 1) / 12))
            contador.text = "${lista.size} temas · Página ${actual + 1} de ${maxOf(1, (lista.size + 11) / 12)}"
            tarjetas.removeAllViews()
            lista.drop(actual * 12).take(12).forEach { (_, nombre, colores) ->
                val tarjeta = Ui.columna(a, 14)
                tarjeta.background = Ui.fondo(Ui.PANEL2, Ui.dp(a, 16f)).apply { if (elegido == nombre) setStroke(Ui.dp(a, 2), Ui.ROSA) }
                tarjeta.addView(Ui.texto(a, nombre, 15f, Ui.TEXTO, true))
                val muestras = Ui.fila(a).apply { setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 4)) }
                listOf(0, 1, 2, 3, 4, 6).forEach { k ->
                    muestras.addView(android.view.View(a).apply {
                        background = Ui.fondo(Color.parseColor("#" + colores[k]), Ui.dp(a, 24f)).apply { setStroke(Ui.dp(a, 1), Ui.GRIS) }
                    }, LinearLayout.LayoutParams(0, Ui.dp(a, 40), 1f).apply { marginEnd = Ui.dp(a, 8) })
                }
                tarjeta.addView(muestras)
                tarjeta.contentDescription = "Elegir tema " + nombre
                tarjeta.setOnClickListener {
                    elegido = nombre
                    colores.forEachIndexed { i, h -> valores[i] = Color.parseColor("#" + h) }
                    val i = selector.selectedItemPosition.coerceAtLeast(0)
                    sincronizar(i)
                    pintar(i)
                    listar()
                }
                tarjetas.addView(tarjeta, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(a, 14) })
            }
        }
        pagina.addView(Ui.boton(a, "Anterior", false) { actual--; listar() }, LinearLayout.LayoutParams(0, -2, 1f))
        pagina.addView(Ui.boton(a, "Siguiente", false) { actual++; listar() }, LinearLayout.LayoutParams(0, -2, 1f))
        categoria.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p: AdapterView<*>?) {}
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, i: Int, id: Long) { actual = 0; listar() }
        }
        buscar.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { actual = 0; listar() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        col.addView(Ui.texto(a, "569 temas de Asuna", 17f, Ui.TEXTO, true), 0)
        col.addView(categoria, 1)
        col.addView(buscar, 2)
        col.addView(contador, 3)
        col.addView(tarjetas, 4)
        col.addView(pagina, 5)
        listar()
        cambiar = {
            val i = selector.selectedItemPosition.coerceAtLeast(0)
            valores[i] = Color.HSVToColor(hsv)
            pintar(i)
        }
        sincronizar(0)
        pintar(0)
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
