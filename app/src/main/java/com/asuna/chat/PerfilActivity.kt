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

        val serv = Ui.boton(this, "🌐 Servidor: ${Api.servidor}", false) {
            val c = Ui.campo(this, "http://…:8200").apply { setText(Api.servidor) }
            AlertDialog.Builder(this).setTitle("Servidor").setView(Ui.columna(this).apply { addView(c) })
                .setPositiveButton("Guardar") { _, _ -> Api.servidor = c.text.toString(); Eventos.parar(); Eventos.iniciar(this); pintar() }
                .setNegativeButton("Cancelar", null).show()
        }
        col.addView(serv); Ui.margen(serv, this, arriba = 28)
        if (Api.esLocal) {
            val borrar = Ui.boton(this, "🧪 Reiniciar modo prueba (borra todo)", false) {
                AlertDialog.Builder(this).setMessage("Se borran las cuentas, chats y estados del modo prueba. ¿Seguir?").setPositiveButton("Borrar") { _, _ ->
                    ServidorLocal.reiniciar(); Api.cerrarSesion()
                    startActivity(Intent(this, EntrarActivity::class.java)); finishAffinity()
                }.setNegativeButton("Cancelar", null).show()
            }
            col.addView(borrar); Ui.margen(borrar, this, arriba = 10)
        }
        val act = Ui.boton(this, "🔄 Buscar actualización (v${BuildConfig.VERSION_NAME})", false) { Actualizador.revisar(this, true) }
        col.addView(act); Ui.margen(act, this, arriba = 10)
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
