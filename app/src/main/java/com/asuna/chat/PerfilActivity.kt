package com.asuna.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView

/** Mi perfil: foto, nombre, info, servidor, actualizar y cerrar sesión. */
class PerfilActivity : Activity() {
    private lateinit var col: LinearLayout
    private var categoria: String? = null
    private val grupos = listOf(
        Triple("APARIENCIA", R.drawable.ic_img, "Colores y temas"),
        Triple("PRIVACIDAD Y SEGURIDAD", R.drawable.ic_bloquear, "Bloqueo y privacidad de estados"),
        Triple("ALMACENAMIENTO", R.drawable.ic_borrar, "Descargas y caché"),
        Triple("MI CUENTA", R.drawable.ic_info, "Perfil y datos personales"),
        Triple("HERRAMIENTAS", R.drawable.ic_grupo, "Contactos guardados"),
        Triple("SISTEMA", R.drawable.ic_refrescar, "Actualizaciones y notificaciones")
    )
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (categoria != null) { categoria = null; pintar() } else super.onBackPressed()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FONDO) }
        raiz.addView(Ui.barra(this, "⚙  Ajustes").first)
        col = Ui.columna(this, 22).apply { gravity = Gravity.CENTER_HORIZONTAL }
        raiz.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        pintar()
        // 🔄 Por si el owner acaba de dar (o quitar) el permiso de WhatsApp: se pregunta al servidor
        Thread {
            val yo = try { Api.get("/api/yo").getJSONObject("yo") } catch (_: Exception) { return@Thread }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val antes = Api.yo.optBoolean("wa_vincular")
                Api.yo = Api.yo.put("wa_vincular", yo.optBoolean("wa_vincular"))
                if (antes != yo.optBoolean("wa_vincular") && categoria == null) pintar()
            }
        }.start()
    }

    private fun pintar() {
        col.removeAllViews()
        if (categoria == null) {
            grupos.forEach { (titulo, icono, sub) ->
                col.addView(tarjeta(icono, titulo.lowercase().replaceFirstChar { it.uppercase() }, sub) {
                    categoria = titulo; pintar()
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@PerfilActivity, 10) })
            }
            // 📱 Solo si el owner le dio permiso a esta cuenta: vincular SU WhatsApp (sus chats salen aquí, separados)
            if (Api.yo.optBoolean("wa_vincular") && !Api.yo.optBoolean("creador"))
                col.addView(tarjeta(R.drawable.ic_link, "Vincular WhatsApp", "Tus chats de WhatsApp dentro de Asuna") {
                    startActivity(Intent(this, WhatsAppActivity::class.java)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@PerfilActivity, 10) })
            return
        }
        col.addView(Ui.boton(this, "‹ Todas las categorías", false) { categoria = null; pintar() })
        if (categoria == "APARIENCIA") {
        seccion("APARIENCIA")
        col.addView(tarjeta(R.drawable.ic_img, "Colores y temas", "Personaliza la apariencia de Asuna") { Paleta.editar(this) }, LinearLayout.LayoutParams(-1, -2))
        // ✨ Selector premium del ícono de la app
        val ico = tarjeta(R.drawable.ic_paleta, "Ícono de la app", "${ListaIconos.todos.size + 1} diseños · ahora: ${IconosActivity.nombreActual(this)}") { startActivity(Intent(this, IconosActivity::class.java)) }
        col.addView(ico, LinearLayout.LayoutParams(-1, -2)); Ui.margen(ico, this, arriba = 10)
        }
        if (categoria == "PRIVACIDAD Y SEGURIDAD") {
        seccion("PRIVACIDAD Y SEGURIDAD")
        col.addView(tarjeta(R.drawable.ic_bloquear, "Bloqueo de la aplicación", "Protege el acceso a Asuna") { Acceso.configurar(this,0) }, LinearLayout.LayoutParams(-1, -2))
        col.addView(tarjeta(R.drawable.ic_bloquear, "Privacidad de estados", "Quién puede ver tus estados") { privacidad() }, LinearLayout.LayoutParams(-1, -2))
        }
        if (categoria == "ALMACENAMIENTO") {
        seccion("ALMACENAMIENTO")
        col.addView(android.widget.CheckBox(this).apply {
            text="Descargar estados automáticamente"; setTextColor(Ui.TEXTO)
            isChecked=Api.prefs.getBoolean("precargar",true)
            setOnCheckedChangeListener { _,si -> Api.prefs.edit().putBoolean("precargar",si).apply() }
        })
        val espacio=Ui.texto(this,"Estados y canales",13f,Ui.GRIS)
        col.addView(espacio)
        fun cache(vaciar:Boolean)=CacheEstados.gestionar(applicationContext,vaciar) { bytes ->
            espacio.text="Estados y canales · "+android.text.format.Formatter.formatFileSize(this,bytes)
        }
        cache(false)
        col.addView(Ui.boton(this,"Vaciar caché multimedia",false) { cache(true) })
        // 💾 Fotos, videos y audios de los chats guardados en el celular (el servidor borra los de más de 90 días)
        val chats=Ui.texto(this,"Multimedia de los chats",13f,Ui.GRIS)
        col.addView(chats); Ui.margen(chats,this,arriba=16)
        fun medir()=enFondo({ Multimedia.tamano(applicationContext) }) { b -> chats.text="Multimedia de los chats · "+android.text.format.Formatter.formatFileSize(this,b) }
        medir()
        col.addView(Ui.texto(this,"Se guarda oculta en tu celular (no sale en la galería) con la calidad original. El servidor la borra a los 90 días: si la borras aquí y ya pasó ese tiempo, no se puede volver a bajar.",12f,Ui.GRIS))
        col.addView(Ui.boton(this,"🧹 Limpiar archivos basura",true) { limpiarBasura { medir(); cache(false) } })
        }
        if (categoria == "MI CUENTA") {
        seccion("MI CUENTA")
        val yo = Api.yo
        val av = Ui.avatar(this, 120, yo.optString("nombre"), yo.optString("foto").ifEmpty { null })
        val miFoto = yo.optString("foto").takeIf { !yo.isNull("foto") && it.isNotEmpty() }
        av.setOnClickListener {
            // 🖼️ Hoja moderna: ver, tomar con la cámara o elegir de la galería
            Ui.hojaCirculos(this, listOfNotNull(
                miFoto?.let { Triple(R.drawable.ic_borrar, "Quitar foto") {
                    Ui.confirmar(this, "Quitar foto", "¿Eliminar tu foto de perfil?", "Quitar") {
                        enFondo({ Api.post("/api/yo/foto").getJSONObject("yo") }) { Api.yo = it; pintar() }
                    }
                } },
                miFoto?.let { f -> Triple(R.drawable.ic_info, "Ver foto") { startActivity(Intent(this, FotoActivity::class.java).putExtra("foto", f)) } },
                Triple(R.drawable.ic_cam, "Cámara") { startActivityForResult(Intent(this, CamaraActivity::class.java), 7) },
                Triple(R.drawable.ic_img, "Galería") { startActivityForResult(Intent(Intent.ACTION_PICK).setType("image/*"), 7) }))
        }
        col.addView(av)
        col.addView(Ui.texto(this, "Toca la foto para verla o cambiarla", 12f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 16)) })
        col.addView(Ui.texto(this, "@" + yo.optString("usuario"), 15f, Ui.GRIS))

        val nombre = Ui.campo(this, "Nombre").apply { setText(yo.optString("nombre")) }
        val usuario = Ui.campo(this, "@usuario").apply { setSingleLine(); setText(yo.optString("usuario")) }
        val info = Ui.campo(this, "Info (ej: Disponible)").apply { setText(yo.optString("info")) }
        for ((etiqueta, v) in listOf("Nombre" to nombre, "Usuario · 3 a 20 caracteres" to usuario, "Información" to info)) {
            col.addView(Ui.texto(this, etiqueta, 13f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 12), 0, Ui.dp(context, 4)) })
            col.addView(v)
        }
        val guardar = Ui.boton(this, "Guardar") {
            val n = nombre.text.toString().trim()
            val u = usuario.text.toString().trim().removePrefix("@").lowercase()
            val t = info.text.toString().trim()
            when {
                n.length !in 1..40 -> Ui.aviso(this, "Nombre de 1 a 40 caracteres")
                !u.matches(Regex("[a-z0-9_.]{3,20}")) -> Ui.aviso(this, "Usuario de 3 a 20 letras, números, puntos o guiones bajos")
                u != yo.optString("usuario") && Menciones.reservado(u) -> Ui.aviso(this, "Elige otro usuario. Evita números de teléfono y puntos al final.")
                t.length > 140 -> Ui.aviso(this, "La información admite hasta 140 caracteres")
                else -> enFondo({
                    try {
                        Api.post("/api/yo/perfil", "nombre" to n, "usuario" to u, "info" to t).getJSONObject("yo")
                    } catch (e: Api.Error) {
                        if (e.codigo != 404) throw e
                        if (u != yo.optString("usuario")) throw Api.Error(404, "El servidor aún no admite cambiar el usuario")
                        Api.post("/api/yo", "nombre" to n)
                        Api.post("/api/yo/info", "info" to t).getJSONObject("yo")
                    }
                }) { Api.yo = it; pintar(); Ui.aviso(this, "Perfil guardado") }
            }
        }
        col.addView(guardar); Ui.margen(guardar, this, arriba = 16)

        if (Api.esLocal) {
            val borrar = Ui.boton(this, "🧪 Reiniciar modo prueba (borra todo)", false) {
                AlertDialog.Builder(this).setMessage("Se borran las cuentas, chats y estados del modo prueba. ¿Seguir?").setPositiveButton("Borrar") { _, _ ->
                    ServidorLocal.reiniciar(); Api.cerrarSesion()
                    startActivity(Intent(this, EntrarActivity::class.java)); finishAffinity()
                }.setNegativeButton("Cancelar", null).show()
            }
            col.addView(borrar); Ui.margen(borrar, this, arriba = 28)
        }
        }
        if (categoria == "HERRAMIENTAS") {
        seccion("HERRAMIENTAS")
        val contactos = tarjeta(R.drawable.ic_grupo, "Contactos", "Tus contactos guardados en AsunaChat") { verContactos() }
        col.addView(contactos, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(contactos, this, arriba = 28)
        // 📲 Invitar amigos con un enlace de descarga
        val invitar = tarjeta(R.drawable.ic_compartir, "Invitar amigos", "Comparte el enlace para descargar AsunaChat") { Extras.invitar(this) }
        col.addView(invitar, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(invitar, this, arriba = 10)
        }
        if (categoria == "SISTEMA") {
        seccion("SISTEMA")
        // 🔄 Tarjeta moderna de actualización
        val act = Ui.fila(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL; isClickable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                Ui.fondo(Ui.PANEL, Ui.dp(context, 18).toFloat()).apply { setStroke(1, Ui.PANEL2) }, null)
            setPadding(Ui.dp(context, 16), Ui.dp(context, 14), Ui.dp(context, 16), Ui.dp(context, 14))
            addView(android.widget.FrameLayout(context).apply {
                background = Ui.fondo(Ui.ROSA, Ui.dp(context, 14).toFloat())
                addView(Ui.icono(context, R.drawable.ic_refrescar, Ui.NEGRO, 22), android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
            }, android.widget.LinearLayout.LayoutParams(Ui.dp(this@PerfilActivity, 44), Ui.dp(this@PerfilActivity, 44)))
            addView(Ui.columna(context, 0).apply {
                setPadding(Ui.dp(context, 14), 0, 0, 0)
                addView(Ui.texto(context, "Actualizaciones", 16f, Ui.TEXTO, true))
                addView(Ui.texto(context, "Versión ${BuildConfig.VERSION_NAME} · toca para buscar", 13f, Ui.GRIS))
            }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            addView(Ui.texto(context, "›", 26f, Ui.GRIS))
            setOnClickListener { Ui.aviso(this@PerfilActivity, "Buscando…"); Actualizador.revisar(this@PerfilActivity, true) }
            setOnLongClickListener {
                android.app.AlertDialog.Builder(this@PerfilActivity).setTitle("Registro de actualizaciones")
                    .setMessage(Actualizador.registro(this@PerfilActivity).ifBlank { "Todavía no hay nada anotado" }).setPositiveButton("Cerrar", null).show(); true }
        }
        col.addView(act, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(act, this, arriba = 10)
        // 🔔 Que los mensajes lleguen con la app cerrada: revisa batería, inicio automático y burbujas
        col.addView(Ui.boton(this, "🔔 Mensajes con la app cerrada", false) {
            val pm = getSystemService(android.os.PowerManager::class.java)
            when {
                !pm.isIgnoringBatteryOptimizations(packageName) -> try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                Conexion.necesitaInicioAuto() -> Conexion.abrirInicioAuto(this)
                else -> { Ui.aviso(this, "✅ Todo listo: te llegan los mensajes con la app cerrada"); ServicioConexion.iniciar(this) }
            }
        }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@PerfilActivity, 10) })
        // 📥 Página para descargar el APK directo (para pasársela a otros)
        val pagina = tarjeta(R.drawable.ic_descargar, "Página de descarga", "asunabot.com/app · toca para abrir") {
            try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://asunabot.com/app"))) } catch (_: Exception) { Ui.aviso(this, "No se pudo abrir el navegador") } }
        col.addView(pagina, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(pagina, this, arriba = 10)
        }
        if (categoria == "MI CUENTA") {
        // 🔑 Correo y código para recuperar la cuenta si se olvida la contraseña
        val recuperar = tarjeta(R.drawable.ic_info, "Recuperar cuenta", "Correo y código de recuperación") { Recuperacion.opcionesPerfil(this) { pintar() } }
        col.addView(recuperar, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(recuperar, this, arriba = 10)
        val salir = Ui.boton(this, "Cerrar sesión", false) {
            AlertDialog.Builder(this).setMessage("¿Cerrar sesión en este celular?").setPositiveButton("Cerrar") { _, _ ->
                Thread { try { Api.post("/api/salir") } catch (_: Exception) {} }.start()
                Api.cerrarSesion()
                startActivity(Intent(this, EntrarActivity::class.java)); finishAffinity()
            }.setNegativeButton("Cancelar", null).show()
        }
        salir.setTextColor(Ui.ROJO)
        col.addView(salir); Ui.margen(salir, this, arriba = 10)
        }
        // ©️ Créditos (siempre abajo)
        col.addView(Ui.texto(this, "AsunaChat ${BuildConfig.VERSION_NAME}\nCreador, programador y coautor: ${Creditos.AUTOR}", 12.5f, Ui.GRIS).apply {
            gravity = android.view.Gravity.CENTER; setPadding(0, Ui.dp(context, 28), 0, Ui.dp(context, 12))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun seccion(titulo: String) {
        col.addView(Ui.texto(this, titulo, 12f, Ui.GRIS, true).apply {
            setPadding(0, Ui.dp(context, 20), 0, Ui.dp(context, 8))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** Tarjeta moderna: ícono en cuadro blanco, título, texto gris y flecha. */
    /** 🧹 Elegir qué limpiar (con lo que ocupa cada cosa) y de qué antigüedad. Los mensajes no se tocan. */
    private fun limpiarBasura(listo: () -> Unit) = enFondo({ Multimedia.resumen(applicationContext) }) { tam ->
        val claves = Multimedia.GRUPOS.keys.toList()
        val elegidos = BooleanArray(claves.size) { claves[it] == "temporales" }
        val nombres = claves.map { "${Multimedia.GRUPOS[it]} · ${android.text.format.Formatter.formatFileSize(this, tam[it] ?: 0)}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("🧹 Limpiar archivos basura")
            .setMultiChoiceItems(nombres, elegidos) { _, i, si -> elegidos[i] = si }
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Siguiente") { _, _ ->
                val grupos = claves.filterIndexed { i, _ -> elegidos[i] }.toSet()
                if (grupos.isEmpty()) return@setPositiveButton
                val edades = arrayOf("Todo" to 0, "Lo de más de 30 días" to 30, "Lo de más de 90 días" to 90)
                var dias = 0
                AlertDialog.Builder(this).setTitle("¿Qué tan viejo?")
                    .setSingleChoiceItems(edades.map { it.first }.toTypedArray(), 0) { _, i -> dias = edades[i].second }
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Limpiar") { _, _ ->
                        enFondo({ Multimedia.limpiar(applicationContext, grupos, dias) }) { b ->
                            Ui.aviso(this, "🧹 Se liberaron " + android.text.format.Formatter.formatFileSize(this, b)); listo()
                        }
                    }.show()
            }.show()
    }

    private fun tarjeta(icono: Int, titulo: String, sub: String, accion: () -> Unit) = Ui.fila(this).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL; isClickable = true
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
            Ui.fondo(Ui.PANEL, Ui.dp(context, 18).toFloat()).apply { setStroke(1, Ui.PANEL2) }, null)
        setPadding(Ui.dp(context, 16), Ui.dp(context, 14), Ui.dp(context, 16), Ui.dp(context, 14))
        addView(android.widget.FrameLayout(context).apply {
            background = Ui.fondo(Ui.ROSA, Ui.dp(context, 14).toFloat())
            addView(Ui.icono(context, icono, Ui.NEGRO, 22), android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        }, android.widget.LinearLayout.LayoutParams(Ui.dp(this@PerfilActivity, 44), Ui.dp(this@PerfilActivity, 44)))
        addView(Ui.columna(context, 0).apply {
            setPadding(Ui.dp(context, 14), 0, 0, 0)
            addView(Ui.texto(context, titulo, 16f, Ui.TEXTO, true))
            addView(Ui.texto(context, sub, 13f, Ui.GRIS))
        }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        addView(Ui.texto(context, "›", 26f, Ui.GRIS))
        setOnClickListener { accion() }
    }

    // ---------- 📇 Contactos ----------
    private fun verContactos() {
        enFondo({ Api.get("/api/contactos").getJSONArray("contactos") }) { lista ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val filas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            var d: android.app.Dialog? = null
            fun pintar(filtro: String) {
                filas.removeAllViews()
                var hay = false
                for (i in 0 until lista.length()) { val c = lista.getJSONObject(i)
                    val nombre = c.optString("alias").takeIf { !c.isNull("alias") && it.isNotEmpty() } ?: c.optString("nombre")
                    if (filtro.isNotEmpty() && !nombre.lowercase().contains(filtro) && !c.optString("usuario").contains(filtro)) continue
                    hay = true
                    filas.addView(Ui.fila(this).apply {
                        setPadding(Ui.dp(context, 4), Ui.dp(context, 9), Ui.dp(context, 4), Ui.dp(context, 9))
                        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, Ui.fondo(Ui.ROSA, Ui.dp(context, 14).toFloat()))
                        addView(Ui.avatar(context, 46, nombre, c.optString("foto").takeIf { !c.isNull("foto") && it.isNotEmpty() }), LinearLayout.LayoutParams(Ui.dp(context, 46), Ui.dp(context, 46)))
                        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, 0, 0)
                            addView(Ui.texto(context, nombre, 16f, Ui.TEXTO, true))
                            addView(Ui.texto(context, "@" + c.optString("usuario") + (if (c.optBoolean("enLinea")) "  ·  en línea" else ""), 13f, if (c.optBoolean("enLinea")) Ui.VERDE else Ui.GRIS)) },
                            LinearLayout.LayoutParams(0, -2, 1f))
                        addView(Ui.icono(context, R.drawable.ic_chat, Ui.GRIS, 20))
                        setOnClickListener { d?.dismiss(); enFondo({ Api.post("/api/privado", "usuario" to c.optString("usuario")).getJSONObject("chat") }) {
                            startActivity(Intent(this@PerfilActivity, ChatActivity::class.java).putExtra("chat", it.optInt("id"))) } }
                        setOnLongClickListener { Ui.dialogo(this@PerfilActivity, "Quitar contacto", Ui.texto(this@PerfilActivity, "¿Quitar a $nombre de tus contactos?", 15f, Ui.GRIS), "Quitar", alPrimario = {
                            d?.dismiss(); enFondo({ Api.post("/api/contactos/${c.optInt("id")}/borrar") }) { verContactos() } }); true }
                    }) }
                if (!hay) filas.addView(Ui.texto(this, if (lista.length() == 0) "Aún no tienes contactos.\nAgrégalos con su @usuario." else "Nadie con ese nombre", 14f, Ui.GRIS).apply {
                    gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 24), 0, Ui.dp(context, 24)) }, LinearLayout.LayoutParams(-1, -2))
            }
            if (lista.length() > 0) col.addView(Ui.buscador(this, "Buscar contacto") { pintar(it) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@PerfilActivity, 8) })
            col.addView(ScrollView(this).apply { addView(filas) }, LinearLayout.LayoutParams(-1, minOf(Ui.dp(this, 380), Ui.dp(this, 66) * maxOf(2, lista.length()))))
            pintar("")
            d = Ui.dialogo(this, "Contactos", col, "＋ Agregar", "Cerrar", { agregarContacto() }, "${lista.length()} guardado" + if (lista.length() == 1) "" else "s")
        }
    }

    private fun agregarContacto() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val u = Ui.campo(this, "@usuario o número (+57…)"); val n = Ui.campo(this, "Nombre (opcional)")
        col.addView(u); col.addView(n); Ui.margen(n, this, arriba = 10)
        Ui.dialogo(this, "Nuevo contacto", col, "Guardar", "Cancelar", {
            enFondo({ Api.post("/api/contactos", "usuario" to u.text.toString(), "nombre" to n.text.toString()) }) { Ui.aviso(this, "📇 Contacto guardado"); verContactos() }
        }, "Escribe el usuario o el número de la persona en AsunaChat")
    }

    // ---------- 🔒 Privacidad de estados ----------
    private fun privacidad() {
        enFondo({ Triple(Api.get("/api/yo/privacidad"), Api.get("/api/chats").getJSONArray("chats"), Api.get("/api/contactos").getJSONArray("contactos")) }) { (p, chats, cont) ->
            val modos = listOf("todos", "contactos", "excepto", "solo")
            val nombres = listOf("Todos mis chats" to "Cualquiera con quien hablas", "Solo mis contactos" to "Los que guardaste en Contactos",
                "Mis chats, excepto…" to "Eliges a quién ocultárselos", "Solo compartir con…" to "Eliges quién los ve")
            var elegido = modos.indexOf(p.optString("modo", "todos")).coerceAtLeast(0)
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val filas = mutableListOf<LinearLayout>()
            nombres.forEachIndexed { i, (t, sub) ->
                val f = Ui.opcion(this, t, sub, marcado = i == elegido, radio = true) { elegido = i
                    filas.forEachIndexed { k, v -> @Suppress("UNCHECKED_CAST") (v.getTag(R.id.marcar_radio) as (Boolean) -> Unit)(k == i) } }
                filas.add(f); col.addView(f)
            }
            Ui.dialogo(this, "¿Quién ve mis estados?", col, "Siguiente", "Cancelar", {
                if (elegido < 2) { guardarPriv(modos[elegido], null); return@dialogo }
                // Gente para elegir: contactos + personas de mis chats
                val gente = LinkedHashMap<Int, Pair<String, String?>>()
                for (i in 0 until cont.length()) cont.getJSONObject(i).let { gente[it.optInt("id")] = (it.optString("alias").takeIf { a -> a.isNotEmpty() && a != "null" } ?: it.optString("nombre")) to it.optString("foto").takeIf { f -> !it.isNull("foto") && f.isNotEmpty() } }
                for (i in 0 until chats.length()) chats.getJSONObject(i).optJSONObject("otro")?.let { o -> if (o.optString("usuario") != "asunaia") gente.putIfAbsent(o.optInt("id"), o.optString("nombre") to o.optString("foto").takeIf { f -> !o.isNull("foto") && f.isNotEmpty() }) }
                if (gente.isEmpty()) { Ui.aviso(this, "No tienes personas para elegir"); return@dialogo }
                val lista = p.getJSONArray("lista"); val antes = (0 until lista.length()).map { lista.getJSONObject(it).optInt("id") }.toSet()
                val marcados = antes.toMutableSet()
                val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val gfilas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                fun pintar(filtro: String) { gfilas.removeAllViews()
                    for ((id, par) in gente) { if (filtro.isNotEmpty() && !par.first.lowercase().contains(filtro)) continue
                        gfilas.addView(Ui.opcion(this, par.first, null, par.first, par.second, marcado = id in marcados, radio = false) { v -> if (v.tag as Boolean) marcados.add(id) else marcados.remove(id) }) } }
                pintar("")
                caja.addView(Ui.buscador(this, "Buscar") { pintar(it) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@PerfilActivity, 8) })
                caja.addView(ScrollView(this).apply { addView(gfilas) }, LinearLayout.LayoutParams(-1, minOf(Ui.dp(this, 360), Ui.dp(this, 62) * maxOf(2, gente.size))))
                Ui.dialogo(this, if (elegido == 2) "Ocultar mis estados a…" else "Mostrar mis estados solo a…", caja, "Guardar", "Cancelar",
                    { guardarPriv(modos[elegido], marcados.toList()) })
            }, "Elige quién puede ver lo que publicas")
        }
    }

    private fun guardarPriv(modo: String, lista: List<Int>?) = enFondo({
        Api.post("/api/yo/privacidad", "modo" to modo, "lista" to lista?.let { org.json.JSONArray(it) }) }) { Ui.aviso(this, "🔒 Privacidad guardada") }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req == 7 && res == RESULT_OK) enFondo({
            val b64 = Ui.fotoEnBase64(this, uri, 1440) ?: throw Api.Error(0, "No pude leer esa foto")
            Api.post("/api/yo/foto", "foto" to b64).getJSONObject("yo")
        }) { Api.yo = it; pintar() }
    }
}
