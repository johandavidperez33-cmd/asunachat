package com.asuna.chat

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import org.json.JSONObject

private fun JSONObject.filas(key: String) =
    getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }

class EspaciosActivity : Activity() {
    private val tipo by lazy { intent.getStringExtra("tipo") ?: "Difusión" }
    private val id by lazy { intent.getIntExtra("id", 0) }
    private val col by lazy { Ui.columna(this) }
    private val soloAvisos by lazy { intent.getBooleanExtra("avisos", false) }
    private val pie by lazy { Ui.columna(this) }
    private var revision = 0
    private var adjunto: Uri? = null
    private val campo by lazy { Ui.campo(this, "Escribe una publicación") }
    private val adjuntar by lazy {
        Ui.boton(this, "Adjuntar imagen, vídeo o audio", false) {
            if (adjunto != null) seleccionar(null)
            else
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*")
                        .putExtra(
                            Intent.EXTRA_MIME_TYPES,
                            arrayOf("image/*", "video/*", "audio/*"),
                        ),
                    17,
                )
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Api.iniciar(this)
        if (!Api.hayCuenta() || intent.getIntExtra("cuenta", Api.miId) != Api.miId) {
            finish()
            return
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Ui.FONDO)
                addView(Ui.barra(this@EspaciosActivity, if (soloAvisos) "Avisos" else tipo).first)
                addView(ScrollView(context).apply { addView(col); if (tipo == "Difusión" && intent.getIntExtra("id", 0) != 0) Estilo.ponerFondo(this) }, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(pie)
            }
        )
    }

    private val evento: (JSONObject) -> Unit = { e ->
        if (
            e.optString("tipo") == "publicacion" &&
                e.optInt("id") == id &&
                campo.text.isEmpty() &&
                adjunto == null
        )
            cargar()
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || Acceso.bloqueada(this)) return
        Eventos.escuchar(evento)
        cargar()
    }

    override fun onPause() {
        Eventos.dejar(evento)
        super.onPause()
    }

    private fun boton(t: String, principal: Boolean = false, accion: () -> Unit) {
        val v = Ui.boton(this, t, principal, accion)
        col.addView(v)
        Ui.margen(v, this, arriba = 8)
    }

    private fun filaRed(icono: Int, nombre: String, subtitulo: String, foto: String? = null, hora: String = "", accion: () -> Unit) {
        val fila = Ui.fila(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = Ui.fondo(Ui.FONDO, 0f)
            setPadding(Ui.dp(context, 4), Ui.dp(context, 7), Ui.dp(context, 4), Ui.dp(context, 7))
            isClickable = true
            setOnClickListener { accion() }
        }
        val icon = FrameLayout(this).apply {
            background = Ui.fondo(if (icono == R.drawable.ic_avisos_red) Ui.ROSA_OSCURO else Ui.PANEL2, Ui.dp(context, if (icono == R.drawable.ic_avisos_red) 12f else 24f))
            addView(Ui.icono(context, icono, if (icono == R.drawable.ic_avisos_red) Ui.TEXTO else Ui.ROSA, 24), FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), android.view.Gravity.CENTER))
        }
        fila.addView(if (foto.isNullOrBlank()) icon else Ui.avatar(this, 48, nombre, foto), LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)))
        val textos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 8), 0)
            addView(Ui.texto(context, nombre, 16f, Ui.TEXTO, true))
            addView(Ui.texto(context, subtitulo, 13f, Ui.GRIS).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        fila.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))

        if (hora.isNotBlank()) fila.addView(Ui.texto(this, hora, 11f, Ui.GRIS))
        col.addView(fila)
        Ui.margen(fila, this, arriba = 8)
        fila.alpha = 0f
        fila.translationY = Ui.dp(this, 6).toFloat()
        fila.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    private fun crearCanal() {
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FONDO) }
        raiz.addView(Ui.barra(this, "Crear canal").first)
        val contenido = Ui.columna(this)
        raiz.addView(contenido, LinearLayout.LayoutParams(-1, 0, 1f))
        val avatar = Ui.avatar(this, 108, "Difusión", null)
        contenido.addView(avatar, LinearLayout.LayoutParams(Ui.dp(this,108), Ui.dp(this,108)).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(this@EspaciosActivity,28); bottomMargin = Ui.dp(this@EspaciosActivity,40) })
        val nombre = Ui.campo(this, "Nombre del canal")
        contenido.addView(nombre)
        val descripcion = Ui.campo(this, "Añade una descripción de tu canal")
        descripcion.minLines = 3
        contenido.addView(descripcion)
        Ui.margen(descripcion, this, arriba = 20)
        val inferior = Ui.columna(this)
        inferior.addView(Ui.boton(this, "Crear canal", true) {
            val n = nombre.text.toString().trim()
            if (n.isBlank() || n.length > 60 || descripcion.text.length > 500) Ui.aviso(this, "Revisa el nombre y la descripción")
            else ejecutar("crear", "tipo" to tipo, "nombre" to n, "descripcion" to descripcion.text.toString())
        })
        raiz.addView(inferior)
        setContentView(raiz)
    }

    /** 📣 Cabecera como los canales de WhatsApp: foto redonda, nombre, seguidores, botones y descripción. */
    private fun cabeceraCanal(e: JSONObject) {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(context, 12), 0, Ui.dp(context, 8)) }
        val nombre = e.getString("nombre")
        c.addView(Ui.avatar(this, 96, nombre, e.optString("foto").takeIf { it.isNotBlank() && it != "null" }), LinearLayout.LayoutParams(Ui.dp(this, 96), Ui.dp(this, 96)))
        c.addView(Ui.texto(this, nombre, 22f, Ui.TEXTO, true).apply { gravity = android.view.Gravity.CENTER; setPadding(0, Ui.dp(context, 12), 0, 0) })
        c.addView(Ui.texto(this, "Canal · " + e.getInt("total") + if (e.getInt("total") == 1) " seguidor" else " seguidores", 14f, Ui.GRIS).apply { gravity = android.view.Gravity.CENTER })
        val sigo = !e.isNull("admin"); val dueno = e.optInt("propietario") == Api.miId; val admin = e.optInt("admin") == 1
        val botones = Ui.fila(this).apply { gravity = android.view.Gravity.CENTER; setPadding(0, Ui.dp(context, 14), 0, Ui.dp(context, 4)) }
        fun accion(icono: String, texto: String, activo: Boolean, hacer: (View) -> Unit) = botones.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER
            background = Ui.fondo(if (activo) Ui.VERDE else Ui.PANEL, Ui.dp(context, 14f))
            setPadding(Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 8)); isClickable = true
            addView(Ui.texto(context, icono, 18f, if (activo) Ui.NEGRO else Ui.TEXTO).apply { gravity = android.view.Gravity.CENTER })
            addView(Ui.texto(context, texto, 12f, if (activo) Ui.NEGRO else Ui.TEXTO, true).apply { gravity = android.view.Gravity.CENTER })
            setOnClickListener { hacer(this) }
        }, LinearLayout.LayoutParams(Ui.dp(this, 96), -2).apply { setMargins(Ui.dp(this@EspaciosActivity, 5), 0, Ui.dp(this@EspaciosActivity, 5), 0) })
        if (!sigo) accion("＋", "Seguir", true) { ejecutar("seguir") }
        else if (!dueno) accion("✓", "Siguiendo", false) {
            Ui.confirmar(this, "Dejar de seguir", "Ya no verás las publicaciones de $nombre.", "Dejar de seguir") { ejecutar("salir") } }
        accion("↗", "Compartir", false) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$nombre · Canal de Asuna Chat #$id"), "Compartir canal"))
        }
        if (admin || dueno) accion("⋮", "Más", false) { v ->
            PopupMenu(this, v).apply {
                if (admin) menu.add("Editar descripción").setOnMenuItemClickListener {
                    Ui.pedirTexto(this@EspaciosActivity, "Descripción del canal", "Descripción") { ejecutar("perfil", "descripcion" to it) }; true }
                if (dueno) menu.add("Administrar permisos").setOnMenuItemClickListener {
                    enFondo({ pedir("ver") }) { r ->
                        val personas = r.filas("personas")
                        if (personas.isEmpty()) Ui.aviso(this@EspaciosActivity, "Todavía no hay otros seguidores")
                        else Ui.elegir(this@EspaciosActivity, "Cambiar rol", personas.map { it.getString("nombre") to if (it.optInt("admin") == 1) "Retirar administrador" else "Hacer administrador" }, -1) { i ->
                            ejecutar("admin", "uid" to personas[i].getInt("id"), "admin" to (personas[i].optInt("admin") == 0)) }
                    }; true }
                show()
            }
        }
        c.addView(botones)
        e.optString("descripcion").takeIf { it.isNotBlank() && it != "null" }?.let {
            c.addView(Ui.texto(this, it, 14f, Ui.TEXTO).apply { gravity = android.view.Gravity.CENTER; setPadding(Ui.dp(context, 12), Ui.dp(context, 10), Ui.dp(context, 12), 0) })
        }
        col.addView(c, LinearLayout.LayoutParams(-1, -2))
    }

    /** Negro sobre colores claros, blanco sobre oscuros (para que el ícono siempre se vea). */
    private fun contraste(c: Int): Int {
        val l = 0.299 * android.graphics.Color.red(c) + 0.587 * android.graphics.Color.green(c) + 0.114 * android.graphics.Color.blue(c)
        return if (l > 150) 0xFF111111.toInt() else android.graphics.Color.WHITE
    }

    private fun titulo(t: String) {
        col.addView(
            Ui.texto(this, t, 19f, Ui.TEXTO, true).apply {
                setPadding(0, Ui.dp(context, 18), 0, Ui.dp(context, 6))
            }
        )
    }

    private fun pedir(op: String, vararg pares: Pair<String, Any?>) =
        Api.post("/api/espacios", "op" to op, "id" to id, *pares)

    private fun ejecutar(op: String, vararg pares: Pair<String, Any?>) {
        enFondo({ pedir(op, *pares) }) { r ->
            if (op == "crear")
                startActivity(
                    Intent(this, EspaciosActivity::class.java)
                        .putExtra("tipo", tipo)
                        .putExtra("id", r.getInt("id"))
                )
            else cargar()
        }
    }

    private fun cargar() {
        val n = ++revision
        if (col.childCount == 0) titulo("Cargando…")
        enFondo({
            try {
                Api.get("/api/espacios").filas("lista").filter { it.optString("tipo") == tipo }
            } catch (e: Exception) {
                if (e is Api.Error && e.codigo == 401) throw e
                runOnUiThread {
                    if (n == revision && !isFinishing && !isDestroyed) {
                        col.removeAllViews()
                        titulo(
                            if (e is Api.Error && e.codigo == 404)
                                "Este servidor aún no admite Red y Difusión. Hace falta actualizar el servidor."
                            else "No se pudo cargar $tipo. " + Api.motivo(e)
                        )
                        boton("Reintentar", true) { cargar() }
                    }
                }
                null
            }
        }) { lista ->
            if (n != revision || lista == null || isDestroyed) return@enFondo
            col.removeAllViews()
            pie.removeAllViews()
            if (id == 0) {
                val crear = {
                    Ui.pedirTexto(this, "Nuevo espacio público", "Nombre") {
                        ejecutar("crear", "tipo" to tipo, "nombre" to it)
                    }
                }
                if (tipo == "Red") filaRed(R.drawable.ic_grupo, "Nueva comunidad", "Reúne tus grupos en un solo lugar", accion = crear)
                else boton("+ Crear canal", true) { crearCanal() }
                titulo(if (tipo == "Red") "Mis comunidades" else "Canales")
                if (lista.isEmpty())
                    col.addView(
                        Ui.texto(
                            this,
                            if (tipo == "Red") "Crea la primera comunidad para vincular tus grupos."
                            else "Crea el primer canal para compartir publicaciones.",
                            15f,
                            Ui.GRIS,
                        )
                    )
                val ordenadas = if (tipo == "Red") lista.sortedBy { it.isNull("admin") } else lista
                var explorando = false
                ordenadas.forEach { e ->
                    if (tipo == "Red" && e.isNull("admin") && !explorando) { titulo("Explorar comunidades"); explorando = true }
                    val abrir = {
                        startActivity(
                            Intent(this, javaClass)
                                .putExtra("tipo", tipo)
                                .putExtra("id", e.getInt("id"))
                        )
                    }
                    if (tipo == "Red") filaRed(R.drawable.ic_grupo, e.getString("nombre"), e.getInt("total").toString() + " miembros · " + if (e.isNull("admin")) "Explorar" else "Mi comunidad", accion = abrir)
                    else filaRed(R.drawable.ic_avisos_red, e.getString("nombre"), e.getInt("total").toString() + " seguidores" + if (e.isNull("admin")) "" else " · Siguiendo", e.optString("foto").takeIf { it.isNotBlank() && it != "null" }, accion = abrir)
                }
            } else
                lista
                    .find { it.optInt("id") == id }
                    ?.let { e ->
                        if (tipo == "Red" && !soloAvisos) { /* La cabecera se construye con los grupos reales. */ }
                        else if (tipo != "Red") cabeceraCanal(e)
                        if (e.isNull("admin")) {
                            if (tipo == "Red") boton("Unirme", true) { ejecutar("seguir") }
                        }
                        else detalle(e, n)
                    } ?: titulo("Este espacio ya no está disponible")
        }
    }

    private fun detalle(e: JSONObject, n: Int) {
        enFondo({ pedir("ver").apply { if (tipo == "Red" && !soloAvisos) put("misChats", try { Api.get("/api/chats").getJSONArray("chats") } catch (_: Exception) { org.json.JSONArray() }) } }) { r ->
            if (n != revision) return@enFondo
            getSystemService(android.app.NotificationManager::class.java).cancel("espacio", id)
            val admin = e.optInt("admin") == 1
            if (tipo == "Red" && !soloAvisos) {
                val cabecera = Ui.fila(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
                val avatar = Ui.texto(this, e.getString("nombre").take(1).uppercase(), 28f, Ui.ROSA, true).apply { gravity = android.view.Gravity.CENTER; background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 12f)) }
                cabecera.addView(avatar, LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64)))
                val datos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 16), 0, 0, 0); addView(Ui.texto(context, e.getString("nombre"), 21f, Ui.TEXTO, true)); addView(Ui.texto(context, "Comunidad · " + (r.filas("grupos").size + 1) + " grupos", 14f, Ui.GRIS)) }
                cabecera.addView(datos, LinearLayout.LayoutParams(0, -2, 1f))
                col.addView(cabecera)
                val opciones = Ui.texto(this, "⋮", 26f, Ui.TEXTO, true)
                cabecera.addView(opciones, LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 48)))
                opciones.gravity = android.view.Gravity.END
                opciones.setOnClickListener {
                    PopupMenu(this, opciones).apply {
                        if (e.optInt("propietario") == Api.miId) menu.add("Administrar permisos").setOnMenuItemClickListener {
                            val personas = r.filas("personas")
                            if (personas.isEmpty()) Ui.aviso(this@EspaciosActivity, "Todavía no hay otros miembros")
                            else Ui.elegir(this@EspaciosActivity, "Cambiar rol", personas.map { it.getString("nombre") to if (it.optInt("admin") == 1) "Retirar administrador" else "Hacer administrador" }, -1) { i ->
                                ejecutar("admin", "uid" to personas[i].getInt("id"), "admin" to (personas[i].optInt("admin") == 0))
                            }
                            true
                        } else menu.add("Salir de la comunidad").setOnMenuItemClickListener { ejecutar("salir"); true }
                        if (admin) r.filas("grupos").forEach { g ->
                            menu.add("Desvincular " + g.getString("nombre")).setOnMenuItemClickListener { ejecutar("quitar", "chat" to g.getInt("id")); true }
                        }
                        show()
                    }
                }
            }
            if (tipo == "Red" && !soloAvisos) {
                titulo("Tus grupos")
                col.addView(Ui.texto(this, "Grupos vinculados a esta comunidad", 14f, Ui.GRIS))
                filaRed(R.drawable.ic_avisos_red, "Avisos", r.filas("posts").firstOrNull()?.optString("texto")?.take(80)?.ifBlank { "Publicación multimedia" } ?: "Todavía no hay avisos") {
                    startActivity(Intent(this, javaClass).putExtra("tipo", tipo).putExtra("id", id).putExtra("avisos", true))
                }

                if (r.filas("grupos").isEmpty()) col.addView(Ui.texto(this, "Todavía no hay grupos vinculados", 14f, Ui.GRIS))
                r.filas("grupos").forEach { g ->
                    val chat = g.getInt("id")
                    val datosChat = r.optJSONArray("misChats")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.find { it.optInt("id") == chat } }
                    val ultimo = datosChat?.optJSONObject("ultimo")?.takeIf { g.optBoolean("dentro") && !Acceso.protegido(chat) && (AccionesChat.vaciadoHasta(this, chat) == 0 || it.optInt("id") > AccionesChat.vaciadoHasta(this, chat)) }
                    val vista = if (Acceso.protegido(chat)) "Chat protegido" else ultimo?.let { m -> (m.optJSONObject("de")?.optString("nombre")?.let { "$it: " } ?: "") + m.optString("texto").ifBlank { "Archivo multimedia" } } ?: if (g.optBoolean("dentro")) "Abrir conversación" else "Unirme al grupo"
                    filaRed(R.drawable.ic_grupo, g.getString("nombre"), vista, datosChat?.optString("foto")?.takeIf { it.isNotBlank() && it != "null" }, ultimo?.let { Ui.horaCorta(it.optLong("creado")) } ?: "") {
                        if (g.optBoolean("dentro"))
                            startActivity(
                                Intent(this, ChatActivity::class.java).putExtra("chat", chat)
                            )
                        else
                            enFondo({
                                Api.post("/api/unirse", "codigo" to g.getString("invitacion"))
                            }) {
                                Ui.aviso(
                                    this,
                                    if (it.has("chat")) "Ya eres miembro" else "Solicitud enviada",
                                )
                                cargar()
                            }
                    }

                }
                if (admin)
                    pie.addView(Ui.boton(this, "+ Añadir grupo", true) {
                        enFondo({
                            Api.get("/api/chats").filas("chats").filter {
                                it.optString("tipo") == "grupo" && it.optString("rol") == "admin"
                            }
                        }) { grupos ->
                            if (grupos.isEmpty()) Ui.aviso(this, "Debes administrar un grupo")
                            else
                                Ui.elegir(
                                    this,
                                    "Compartir invitación con la comunidad",
                                    grupos.map { it.getString("nombre") to null },
                                    -1,
                                ) {
                                    ejecutar("vincular", "chat" to grupos[it].getInt("id"))
                                }
                        }
                    })
                return@enFondo
            }
            if (tipo == "Difusión") {
                val aviso = Ui.texto(this, "🔒 Solo los administradores pueden publicar en este canal", 12f, Ui.GRIS).apply {
                    gravity = android.view.Gravity.CENTER; background = Ui.fondo(Ui.PANEL, Ui.dp(context, 10f))
                    setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6)) }
                col.addView(aviso, LinearLayout.LayoutParams(-2, -2).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(this@EspaciosActivity, 14) })
                if (admin && r.filas("posts").isEmpty()) {
                    val bienvenida = Ui.columna(this).apply { background = Ui.fondo(Ui.PANEL, Ui.dp(context, 18f)) }
                    bienvenida.addView(Ui.texto(this, "Aumenta los seguidores de " + e.getString("nombre"), 17f, Ui.TEXTO, true))
                    bienvenida.addView(Ui.boton(this, "Añadir descripción", false) {
                        Ui.pedirTexto(this, "Descripción del canal", "Descripción") { ejecutar("perfil", "descripcion" to it) }
                    })
                    col.addView(bienvenida)
                }
            } else titulo("Avisos oficiales")
            if (tipo == "Red") col.getChildAt(col.childCount - 1).tag = "avisos-red"
            if (admin && tipo == "Difusión") {
                (campo.parent as? android.view.ViewGroup)?.removeView(campo)
                // ✍️ Barra de escribir como la del chat: cápsula con + y cámara, y botón redondo de enviar con el color de la app
                val fila = Ui.fila(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 8), Ui.dp(context, 6), Ui.dp(context, 8), Ui.dp(context, 10)) }
                val capsula = Ui.fila(this).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    background = Ui.fondo(Ui.PANEL, Ui.dp(context, 26f))
                    setPadding(Ui.dp(context, 4), 0, Ui.dp(context, 4), 0)
                }
                fun icono(res: Int, desc: String, hacer: () -> Unit) = FrameLayout(this).apply {
                    contentDescription = desc; isClickable = true
                    background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, Ui.fondo(Ui.TEXTO, Ui.dp(context, 22f)))
                    addView(Ui.icono(context, res, Ui.GRIS, 24), FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), android.view.Gravity.CENTER))
                    setOnClickListener { hacer() }
                }
                campo.hint = "Mensaje"
                campo.background = null
                campo.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12))
                campo.maxLines = 5
                capsula.addView(icono(R.drawable.ic_mas, "Adjuntar") { abrirAdjuntos() }, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
                capsula.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
                capsula.addView(icono(R.drawable.ic_cam, "Foto o video") { elegirGaleria() }, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
                fila.addView(capsula, LinearLayout.LayoutParams(0, -2, 1f))
                fila.addView(FrameLayout(this).apply {
                    contentDescription = "Publicar"; isClickable = true; elevation = Ui.dp(context, 3).toFloat()
                    background = Ui.fondo(Ui.ROSA, Ui.dp(context, 25f))
                    addView(Ui.icono(context, R.drawable.ic_enviar, contraste(Ui.ROSA), 22), FrameLayout.LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), android.view.Gravity.CENTER))
                    setOnClickListener { publicar() }
                }, LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50)).apply { leftMargin = Ui.dp(this@EspaciosActivity, 6) })
                pie.addView(fila)
            } else if (admin) {
                col.addView(campo)
                col.addView(adjuntar)
                boton("Publicar", true) { publicar() }
            }
            publicaciones(r, n)
        }
    }

    private fun publicaciones(r: JSONObject, n: Int) {
        val posts = r.filas("posts")
        posts.forEach { p ->
            // 💬 Cada publicación es una burbuja como en los canales de WhatsApp (hora abajo a la derecha, reacciones debajo)
            val r14 = Ui.dp(this, 14).toFloat(); val r4 = Ui.dp(this, 4).toFloat()
            val tarjeta = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = android.graphics.drawable.GradientDrawable().apply { setColor(Ui.PANEL); cornerRadii = floatArrayOf(r4, r4, r14, r14, r14, r14, r14, r14) }
                setPadding(Ui.dp(context, 12), Ui.dp(context, 8), Ui.dp(context, 12), Ui.dp(context, 6))
                isLongClickable = true
            }
            col.addView(tarjeta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@EspaciosActivity, 12); rightMargin = Ui.dp(this@EspaciosActivity, 36) })
            if (p.getString("texto").isNotBlank()) tarjeta.addView(Ui.texto(this, p.getString("texto"), 16f, Ui.TEXTO).apply { setLineSpacing(0f, 1.1f) })
            p.optJSONObject("encuesta")?.let { encuesta ->
                val opciones = encuesta.getJSONArray("opciones")
                val votos = encuesta.filas("votos")
                val total = votos.sumOf { it.optInt("n") }
                val mia = encuesta.optInt("mia", -1)
                val quiz = encuesta.optBoolean("cuestionario")
                tarjeta.addView(Ui.texto(this, if (quiz) "📝 Cuestionario · elige una opción" else "📊 Encuesta · elige una opción", 12f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 6)) })
                for (i in 0 until opciones.length()) {
                    val cantidad = votos.find { it.optInt("opcion") == i }?.optInt("n") ?: 0
                    val porcentaje = if (total == 0) 0 else cantidad * 100 / total
                    val acierto = quiz && mia >= 0 && encuesta.optInt("correcta", -1) == i
                    val fila = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 6)); isClickable = true
                        setOnClickListener { if (!quiz || mia < 0) ejecutar("votarCanal", "post" to p.getInt("id"), "opcion" to i) }
                    }
                    fila.addView(Ui.fila(this).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        addView(View(context).apply { background = Ui.fondo(if (mia == i) Ui.VERDE else 0, Ui.dp(context, 10f)).apply { setStroke(Ui.dp(context, 2), if (mia == i) Ui.VERDE else Ui.GRIS) } },
                            LinearLayout.LayoutParams(Ui.dp(context, 20), Ui.dp(context, 20)).apply { rightMargin = Ui.dp(context, 10) })
                        addView(Ui.texto(context, opciones.getString(i) + if (acierto) "  ✓" else "", 15f, Ui.TEXTO), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(Ui.texto(context, cantidad.toString(), 14f, Ui.GRIS))
                    })
                    fila.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100; progress = porcentaje
                        progressTintList = android.content.res.ColorStateList.valueOf(Ui.VERDE)
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF)
                    }, LinearLayout.LayoutParams(-1, Ui.dp(this, 5)).apply { leftMargin = Ui.dp(this@EspaciosActivity, 30); topMargin = Ui.dp(this@EspaciosActivity, 6) })
                    tarjeta.addView(fila)
                }
                tarjeta.addView(Ui.texto(this, "$total votos", 12f, Ui.GRIS).apply { gravity = android.view.Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
            }
            if (p.optBoolean("pregunta")) {
                tarjeta.addView(Ui.texto(this, "Pregunta del canal", 13f, Ui.ROSA, true))
                tarjeta.addView(Ui.boton(this, if (p.optString("miRespuesta").isBlank()) "Responder" else "Editar mi respuesta", false) {
                    Ui.pedirTexto(this, "Responder pregunta", "Tu respuesta privada") { texto ->
                        if (texto.isNotBlank()) ejecutar("responderPregunta", "post" to p.getInt("id"), "texto" to texto)
                    }
                })
                p.optJSONArray("respuestas")?.let { respuestas ->
                    tarjeta.addView(Ui.boton(this, "Ver respuestas (" + respuestas.length() + ")", false) {
                        val contenido = (0 until respuestas.length()).joinToString("\n\n") { i ->
                            val respuesta = respuestas.getJSONObject(i)
                            respuesta.optString("nombre") + ": " + respuesta.optString("texto")
                        }
                        android.app.AlertDialog.Builder(this).setTitle("Respuestas privadas").setMessage(contenido.ifBlank { "Todavía no hay respuestas" }).setPositiveButton("Cerrar", null).show()
                    })
                }
            }
            val url = p.getString("url")
            when (val medio = p.getString("medio")) {
                "foto" ->
                    tarjeta.addView(
                        ImageView(this).apply {
                            adjustViewBounds = true
                            Imagenes.poner(this, url, 1200)
                        }
                    )
                "video",
                "audio" ->
                    tarjeta.addView(
                        Ui.boton(this, "▶ Reproducir " + medio, false) {
                            enFondo({ CacheEstados.obtener(this, "/archivos/" + url) }) { f ->
                                val d = Dialog(this)
                                val v = VideoView(this)
                                d.setContentView(v)
                                d.window?.setLayout(-1, Ui.dp(this, 320))
                                v.setMediaController(MediaController(this))
                                v.setVideoPath(f.path)
                                v.setOnPreparedListener {
                                    ServicioMusica.interrumpir()
                                    v.start()
                                }
                                d.setOnDismissListener { v.stopPlayback() }
                                d.show()
                            }
                        }
                    )
            }
            tarjeta.addView(Ui.texto(this, Ui.horaCorta(p.getLong("creado")), 11f, Ui.GRIS).apply { gravity = android.view.Gravity.END }, LinearLayout.LayoutParams(-1, -2))
            val reaccionar = {
                val opciones = listOf("❤️", "👍", "😂", "🔥", "😮", "🙏", "Quitar reacción")
                Ui.elegir(this, "Reacción", opciones.map { it to null }, opciones.indexOf(p.optString("mia"))) {
                    ejecutar("reaccion", "post" to p.getInt("id"), "emoji" to if (it == opciones.size - 1) "" else opciones[it])
                }
            }
            tarjeta.setOnLongClickListener { reaccionar(); true }
            val conteo = p.filas("reacciones").joinToString(" ") { it.getString("emoji") + " " + it.getInt("n") }
            col.addView(Ui.texto(this, conteo.ifEmpty { "☺ +" }, 13f, Ui.TEXTO).apply {
                background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 14f)).apply { setStroke(Ui.dp(context, 1), Ui.FONDO) }
                setPadding(Ui.dp(context, 10), Ui.dp(context, 3), Ui.dp(context, 10), Ui.dp(context, 3))
                setOnClickListener { reaccionar() }
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@EspaciosActivity, 10); topMargin = -Ui.dp(this@EspaciosActivity, 6) })
        }
        if (posts.size == 30) {
            val mas =
                Ui.boton(this, "Anteriores", false) {
                    enFondo({ pedir("ver", "antes" to posts.last().getInt("id")) }) {
                        if (n == revision) {
                            col.removeViewAt(col.childCount - 1)
                            publicaciones(it, n)
                        }
                    }
                }
            col.addView(mas)
        }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 17 && res == RESULT_OK) seleccionar(data?.data)
    }

    private fun crearEncuesta(quiz: Boolean) {
        val panel = Ui.columna(this)
        val pregunta = Ui.campo(this, "Pregunta")
        panel.addView(pregunta)
        val opciones = (1..4).map { i -> Ui.campo(this, "Opción " + i).also { panel.addView(it) } }
        val correcta = Ui.campo(this, "Número de respuesta correcta")
        if (quiz) { correcta.inputType = android.text.InputType.TYPE_CLASS_NUMBER; panel.addView(correcta) }
        val d = android.app.AlertDialog.Builder(this).setTitle(if (quiz) "Nuevo cuestionario" else "Nueva encuesta").setView(panel).setNegativeButton("Cancelar", null).setPositiveButton("Publicar", null).create()
        d.setOnShowListener {
            d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val textos = opciones.map { it.text.toString().trim() }.filter { it.isNotEmpty() }
                val indice = if (quiz) (correcta.text.toString().toIntOrNull() ?: 0) - 1 else -1
                if (pregunta.text.isBlank() || textos.size < 2 || textos.distinct().size != textos.size || (quiz && indice !in textos.indices)) Ui.aviso(this, "Revisa la pregunta y las opciones")
                else { d.dismiss(); ejecutar("publicar", "texto" to pregunta.text.toString(), "opciones" to org.json.JSONArray(textos), "correcta" to indice) }
            }
        }
        d.show()
    }

    private fun elegirGaleria() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")), 17)
    }

    private fun abrirAdjuntos() {
        val existente = pie.findViewWithTag<LinearLayout>("adjuntos-canal")
        if (existente != null) { pie.removeView(existente); return }
        val panel = Ui.columna(this).apply { tag = "adjuntos-canal"; background = Ui.fondo(Ui.PANEL, Ui.dp(context, 24f)); setPadding(Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 6)) }
        val nombres = listOf("Cámara", "Galería", "Encuesta", "Cuestionario", "Pregunta")
        val iconos = listOf(R.drawable.ic_cam, R.drawable.ic_img, R.drawable.ic_cuadricula, R.drawable.ic_estrella, R.drawable.ic_info)
        run {
            val fila = Ui.fila(this)
            for (i in nombres.indices) {
                val celda = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10)) }
                fila.addView(celda, LinearLayout.LayoutParams(0, -2, 1f))
                if (i >= nombres.size) continue
                // Círculos con el color de la app (tema elegido)
                celda.addView(FrameLayout(this).apply {
                    background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.ROSA, Ui.ROSA_OSCURO)).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
                    addView(Ui.icono(context, iconos[i], contraste(Ui.ROSA), 24), FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), android.view.Gravity.CENTER))
                }, LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)))
                celda.addView(Ui.texto(this, nombres[i], 11f, Ui.TEXTO).apply { gravity = android.view.Gravity.CENTER; setPadding(0, Ui.dp(context, 6), 0, 0) })
                celda.setOnClickListener {
                    pie.removeView(panel)
                    when (i) {
                        0, 1 -> elegirGaleria()
                        4 -> Ui.pedirTexto(this, "Nueva pregunta", "Escribe la pregunta") { texto ->
                            if (texto.isNotBlank()) ejecutar("publicar", "texto" to texto, "pregunta" to true)
                        }
                        else -> crearEncuesta(i == 3)
                    }
                }
            }
            panel.addView(fila)
        }
        pie.addView(panel, 0, LinearLayout.LayoutParams(-1, -2).apply { setMargins(Ui.dp(this@EspaciosActivity, 10), 0, Ui.dp(this@EspaciosActivity, 10), Ui.dp(this@EspaciosActivity, 4)) })
        panel.alpha = 0f; panel.translationY = Ui.dp(this, 20).toFloat()
        panel.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    private fun seleccionar(uri: Uri?) {
        adjunto = uri
        adjuntar.text =
            if (uri == null) "Adjuntar imagen, vídeo o audio"
            else "Quitar adjunto · " + contentResolver.getType(uri)
    }

    private var enviando = false

    private fun publicar() {
        if (enviando) return
        if (campo.text.length > 4000) return Ui.aviso(this, "Máximo 4000 caracteres")
        val t = campo.text.toString()
        val uri = adjunto
        enviando = true
        enFondo({
            try {
                if (uri == null) pedir("publicar", "texto" to t)
                else {
                    val mime = contentResolver.getType(uri).orEmpty()
                    val medio =
                        when (mime.substringBefore('/')) {
                            "video" -> "video"
                            "audio" -> "audio"
                            "image" -> "foto"
                            else -> error("Formato no admitido")
                        }
                    val tam =
                        contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                    require(tam in 1L..150L * 1024 * 1024) {
                        "Selecciona un archivo local de hasta 150 MB"
                    }
                    val ext =
                        android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                            ?: "bin"
                    val subida =
                        if (Api.esLocal) ServidorLocal.guardarAdjuntoEspacio(uri, ext)
                        else
                            Api.subir(
                                if (medio == "foto") "foto" else "archivo",
                                { contentResolver.openInputStream(uri)!! },
                                tam,
                                "medio." + ext,
                                mime,
                            )
                    pedir("publicar", "texto" to t, "medio" to medio, "subida" to subida)
                }
            } finally {
                runOnUiThread { enviando = false }
            }
        }) {
            campo.setText("")
            seleccionar(null)
            cargar()
        }
    }
}
