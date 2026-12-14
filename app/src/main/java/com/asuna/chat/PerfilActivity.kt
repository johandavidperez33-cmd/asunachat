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

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(Ui.barra(this, "Mi perfil").first)
        col = Ui.columna(this, 22).apply { gravity = Gravity.CENTER_HORIZONTAL }
        raiz.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        pintar()
    }

    private fun pintar() {
        col.removeAllViews()
        val yo = Api.yo
        val av = Ui.avatar(this, 120, yo.optString("nombre"), yo.optString("foto").ifEmpty { null })
        val miFoto = yo.optString("foto").takeIf { !yo.isNull("foto") && it.isNotEmpty() }
        av.setOnClickListener {
            AlertDialog.Builder(this).setItems(arrayOf("👁 Ver foto", "📷 Cambiar foto")) { _, i ->
                if (i == 0) { if (miFoto != null) startActivity(Intent(this, FotoActivity::class.java).putExtra("foto", miFoto)) else Ui.aviso(this, "Aún no tienes foto") }
                else startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 7)
            }.show()
        }
        col.addView(av)
        col.addView(Ui.texto(this, "Toca la foto para verla o cambiarla", 12f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 16)) })
        col.addView(Ui.texto(this, "@" + yo.optString("usuario"), 15f, Ui.GRIS))

        val nombre = Ui.campo(this, "Nombre").apply { setText(yo.optString("nombre")) }
        val info = Ui.campo(this, "Info (ej: Disponible)").apply { setText(yo.optString("info")) }
        for (v in listOf(nombre, info)) { col.addView(v); Ui.margen(v, this, arriba = 12) }
        val guardar = Ui.boton(this, "Guardar") {
            enFondo({
                Api.post("/api/yo", "nombre" to nombre.text.toString())
                Api.post("/api/yo/info", "info" to info.text.toString()).getJSONObject("yo")
            }) { Api.yo = it; Ui.aviso(this, "Guardado") }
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
        val contactos = tarjeta(R.drawable.ic_grupo, "Contactos", "Tus contactos guardados en AsunaChat") { verContactos() }
        col.addView(contactos, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(contactos, this, arriba = 28)
        val priv = tarjeta(R.drawable.ic_bloquear, "Privacidad de estados", "Quién puede ver tus estados") { privacidad() }
        col.addView(priv, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(priv, this, arriba = 10)
        // 🔄 Tarjeta moderna de actualización
        val act = Ui.fila(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL; isClickable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                Ui.fondo(0xFF1C1C1E.toInt(), Ui.dp(context, 18).toFloat()).apply { setStroke(1, 0x22FFFFFF) }, null)
            setPadding(Ui.dp(context, 16), Ui.dp(context, 14), Ui.dp(context, 16), Ui.dp(context, 14))
            addView(android.widget.FrameLayout(context).apply {
                background = Ui.fondo(android.graphics.Color.WHITE, Ui.dp(context, 14).toFloat())
                addView(Ui.icono(context, R.drawable.ic_refrescar, Ui.NEGRO, 22), android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
            }, android.widget.LinearLayout.LayoutParams(Ui.dp(this@PerfilActivity, 44), Ui.dp(this@PerfilActivity, 44)))
            addView(Ui.columna(context, 0).apply {
                setPadding(Ui.dp(context, 14), 0, 0, 0)
                addView(Ui.texto(context, "Actualizaciones", 16f, android.graphics.Color.WHITE, true))
                addView(Ui.texto(context, "Versión ${BuildConfig.VERSION_NAME} · toca para buscar", 13f, Ui.GRIS))
            }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            addView(Ui.texto(context, "›", 26f, Ui.GRIS))
            setOnClickListener { Ui.aviso(this@PerfilActivity, "Buscando…"); Actualizador.revisar(this@PerfilActivity, true) }
        }
        col.addView(act, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(act, this, arriba = 10)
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

    /** Tarjeta moderna: ícono en cuadro blanco, título, texto gris y flecha. */
    private fun tarjeta(icono: Int, titulo: String, sub: String, accion: () -> Unit) = Ui.fila(this).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL; isClickable = true
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
            Ui.fondo(0xFF1C1C1E.toInt(), Ui.dp(context, 18).toFloat()).apply { setStroke(1, 0x22FFFFFF) }, null)
        setPadding(Ui.dp(context, 16), Ui.dp(context, 14), Ui.dp(context, 16), Ui.dp(context, 14))
        addView(android.widget.FrameLayout(context).apply {
            background = Ui.fondo(android.graphics.Color.WHITE, Ui.dp(context, 14).toFloat())
            addView(Ui.icono(context, icono, Ui.NEGRO, 22), android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        }, android.widget.LinearLayout.LayoutParams(Ui.dp(this@PerfilActivity, 44), Ui.dp(this@PerfilActivity, 44)))
        addView(Ui.columna(context, 0).apply {
            setPadding(Ui.dp(context, 14), 0, 0, 0)
            addView(Ui.texto(context, titulo, 16f, android.graphics.Color.WHITE, true))
            addView(Ui.texto(context, sub, 13f, Ui.GRIS))
        }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        addView(Ui.texto(context, "›", 26f, Ui.GRIS))
        setOnClickListener { accion() }
    }

    // ---------- 📇 Contactos ----------
    private fun verContactos() {
        enFondo({ Api.get("/api/contactos").getJSONArray("contactos") }) { lista ->
            val col = Ui.columna(this, 4)
            var d: AlertDialog? = null
            if (lista.length() == 0) col.addView(Ui.texto(this, "Aún no tienes contactos. Agrégalos por su @usuario.", 14f, Ui.GRIS).apply { setPadding(0, 0, 0, Ui.dp(context, 10)) })
            for (i in 0 until lista.length()) { val c = lista.getJSONObject(i)
                col.addView(Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8))
                    addView(Ui.avatar(context, 42, c.optString("alias").ifEmpty { c.optString("nombre") }, c.optString("foto").takeIf { !c.isNull("foto") && it.isNotEmpty() }))
                    addView(Ui.columna(context, 0).apply { setPadding(Ui.dp(context, 12), 0, 0, 0)
                        addView(Ui.texto(context, c.optString("alias").takeIf { !c.isNull("alias") && it.isNotEmpty() } ?: c.optString("nombre"), 15f, android.graphics.Color.WHITE, true))
                        addView(Ui.texto(context, "@" + c.optString("usuario"), 12f, Ui.GRIS)) }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
                    setOnClickListener { d?.dismiss(); enFondo({ Api.post("/api/privado", "usuario" to c.optString("usuario")).getJSONObject("chat") }) {
                        startActivity(Intent(this@PerfilActivity, ChatActivity::class.java).putExtra("chat", it.optInt("id"))) } }
                    setOnLongClickListener { AlertDialog.Builder(this@PerfilActivity).setMessage("¿Quitar de tus contactos?").setPositiveButton("Quitar") { _, _ ->
                        d?.dismiss(); enFondo({ Api.post("/api/contactos/${c.optInt("id")}/borrar") }) { verContactos() } }.setNegativeButton("Cancelar", null).show(); true }
                }) }
            d = AlertDialog.Builder(this).setTitle("📇 Contactos").setView(android.widget.ScrollView(this).apply { addView(col) })
                .setPositiveButton("➕ Agregar") { _, _ -> agregarContacto() }.setNegativeButton("Cerrar", null).show()
        }
    }

    private fun agregarContacto() {
        val col = Ui.columna(this)
        val u = Ui.campo(this, "@usuario"); val n = Ui.campo(this, "Nombre (opcional)")
        col.addView(u); col.addView(n); Ui.margen(n, this, arriba = 10)
        AlertDialog.Builder(this).setTitle("➕ Nuevo contacto").setView(col)
            .setPositiveButton("Guardar") { _, _ -> enFondo({ Api.post("/api/contactos", "usuario" to u.text.toString(), "nombre" to n.text.toString()) }) {
                Ui.aviso(this, "📇 Contacto guardado"); verContactos() } }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------- 🔒 Privacidad de estados ----------
    private fun privacidad() {
        enFondo({ Triple(Api.get("/api/yo/privacidad"), Api.get("/api/chats").getJSONArray("chats"), Api.get("/api/contactos").getJSONArray("contactos")) }) { (p, chats, cont) ->
            val modos = arrayOf("todos", "contactos", "excepto", "solo")
            val nombres = arrayOf("Todos mis chats", "Solo mis contactos", "Mis chats, excepto…", "Solo compartir con…")
            var elegido = modos.indexOf(p.optString("modo", "todos")).coerceAtLeast(0)
            AlertDialog.Builder(this).setTitle("🔒 ¿Quién ve mis estados?").setSingleChoiceItems(nombres, elegido) { _, i -> elegido = i }
                .setPositiveButton("Siguiente") { _, _ ->
                    if (elegido < 2) { guardarPriv(modos[elegido], null); return@setPositiveButton }
                    // Gente para elegir: contactos + personas de mis chats
                    val gente = LinkedHashMap<Int, String>()
                    for (i in 0 until cont.length()) cont.getJSONObject(i).let { gente[it.optInt("id")] = it.optString("alias").takeIf { a -> a.isNotEmpty() && a != "null" } ?: it.optString("nombre") }
                    for (i in 0 until chats.length()) chats.getJSONObject(i).optJSONObject("otro")?.let { o -> if (o.optString("usuario") != "asunaia") gente.putIfAbsent(o.optInt("id"), o.optString("nombre")) }
                    val ids = gente.keys.toList()
                    val antes = (0 until p.getJSONArray("lista").length()).map { p.getJSONArray("lista").getJSONObject(it).optInt("id") }.toSet()
                    val marcas = BooleanArray(ids.size) { ids[it] in antes }
                    if (ids.isEmpty()) { Ui.aviso(this, "No tienes personas para elegir"); return@setPositiveButton }
                    AlertDialog.Builder(this).setTitle(if (elegido == 2) "Ocultar mis estados a…" else "Mostrar mis estados solo a…")
                        .setMultiChoiceItems(gente.values.toTypedArray(), marcas) { _, i, si -> marcas[i] = si }
                        .setPositiveButton("Guardar") { _, _ -> guardarPriv(modos[elegido], ids.filterIndexed { i, _ -> marcas[i] }) }
                        .setNegativeButton("Cancelar", null).show()
                }.setNegativeButton("Cancelar", null).show()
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
