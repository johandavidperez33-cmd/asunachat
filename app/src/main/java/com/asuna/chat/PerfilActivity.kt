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
        av.setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 7) }
        col.addView(av)
        col.addView(Ui.texto(this, "Toca la foto para cambiarla", 12f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 16)) })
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
        col.addView(act, android.widget.LinearLayout.LayoutParams(-1, -2)); Ui.margen(act, this, arriba = 28)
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

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req == 7 && res == RESULT_OK) enFondo({
            val b64 = Ui.fotoEnBase64(this, uri, 640) ?: throw Api.Error(0, "No pude leer esa foto")
            Api.post("/api/yo/foto", "foto" to b64).getJSONObject("yo")
        }) { Api.yo = it; pintar() }
    }
}
