package com.asuna.chat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Pantalla principal de AsunaChat. */
class MainActivity : Activity() {
    private lateinit var lista: LinearLayout
    private lateinit var historias: LinearLayout
    private lateinit var filaHistorias: View
    private lateinit var raiz: FrameLayout
    private lateinit var botonMas: FrameLayout
    private lateinit var iconoMas: android.widget.ImageView
    private var abanico: FrameLayout? = null
    private val pestanas = mutableListOf<LinearLayout>()
    private lateinit var barraNormal: View
    private lateinit var barraSel: LinearLayout
    private lateinit var cuentaSel: TextView
    private val seleccion = mutableSetOf<Int>()
    private var verArchivados = false
    private val prefs by lazy { getSharedPreferences("asunachat", MODE_PRIVATE) }
    private lateinit var contadorSolicitudes: TextView
    private var consultaSolicitudes = 0
    private var pestana = 0
    private lateinit var musica: PanelMusica
    private lateinit var secciones: ScrollView
    private val orden = listOf(0, 3, 1, 2, 4)
    private lateinit var botonesEstado: LinearLayout
    private var ultimosChats = JSONArray()
    // ⚫ Pantalla principal negro puro: buscador, filtros y filas planas
    private val GRIS_FILA = 0xFF7A7A7A.toInt()
    private val LINEA_FILA = 0xFF161616.toInt()
    private lateinit var buscador: View
    private lateinit var filtros: LinearLayout
    private var filtroChats = 0   // 0 Todos · 1 No leídos · 2 Favoritos (fijados) · 3 Grupos
    private var ultimasHistorias = JSONArray()
    private val oyente: (JSONObject) -> Unit = { e ->
        when (e.optString("tipo")) {
            "mensaje" -> { ponerUltimo(e.optJSONObject("mensaje")); cargarChats() }   // ⚡ la fila sube al instante
            "leido", "entregado", "fuera", "editado", "borrado", "presencia", "hola", "aprobado", "chats_borrados" -> cargarChats()
            "solicitud_mensaje" -> runOnUiThread {
                Ui.aviso(this, "Tienes una nueva solicitud de mensaje")
                actualizarSolicitudes()
            }
            "instantanea" -> cargarInstantaneas()
            "estado" -> cargarHistorias()
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        if (!Api.hayCuenta()) { startActivity(Intent(this, EntrarActivity::class.java)); finish(); return }
        // 🔐 Sin todos los permisos aceptados la app no abre
        if (!PermisosActivity.todosListos(this)) { startActivity(Intent(this, PermisosActivity::class.java)); finish(); return }
        // 📞 Android 14+: para que la llamada salga en pantalla completa con el celular bloqueado hay que dar este permiso (se pide una vez)
        if (Build.VERSION.SDK_INT >= 34 && !getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent()
            && !Api.prefs.getBoolean("pidioPantallaLlamadas", false)) {
            Api.prefs.edit().putBoolean("pidioPantallaLlamadas", true).apply()
            Ui.dialogo(this, "📞 Llamadas con el celular bloqueado", Ui.texto(this, "Activa el permiso para que las llamadas de AsunaChat se vean en pantalla completa y puedas contestar aunque el celular esté bloqueado.", 15f),
                "Activar", "Ahora no", alPrimario = {
                    try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, android.net.Uri.parse("package:$packageName"))) } catch (_: Exception) { }
                })
        } else if (Conexion.necesitaInicioAuto() && !Api.prefs.getBoolean("pidioInicioAuto", false)
            && getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            // 📱 Xiaomi, Huawei, Oppo, Vivo…: además hay que dejar que la app arranque sola
            Api.prefs.edit().putBoolean("pidioInicioAuto", true).apply()
            Ui.dialogo(this, "📱 Un paso más en tu celular", Ui.texto(this, "Tu celular (${android.os.Build.MANUFACTURER}) cierra las apps por su cuenta. Activa «Inicio automático» (o «Ejecución en segundo plano») para AsunaChat y así te llegan los mensajes con la app cerrada.", 15f),
                "Abrir ajustes", "Ahora no", alPrimario = { Conexion.abrirInicioAuto(this) })
        } else if (!getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
            && System.currentTimeMillis() - Api.prefs.getLong("pidioBateria", 0) > 3 * 86_400_000L) {
            // 🔋 Sin esto Android "duerme" la app y los mensajes llegan tarde: se pide (y se recuerda cada 3 días si dice que no)
            Api.prefs.edit().putLong("pidioBateria", System.currentTimeMillis()).apply()
            Ui.dialogo(this, "🔋 Mensajes siempre al instante", Ui.texto(this, "Permite que AsunaChat siga conectada en segundo plano. Así, con wifi o datos, te llegan los mensajes y las llamadas aunque no tengas la app abierta.", 15f),
                "Permitir", "Ahora no", alPrimario = {
                    try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    catch (_: Exception) { try { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) { } }
                })
        }

        // Fondo negro puro (AMOLED)
        raiz = FrameLayout(this).apply { setBackgroundColor(Ui.FONDO) }   // ⚫ negro puro
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val barra = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 12), Ui.dp(context, 18), Ui.dp(context, 10), Ui.dp(context, 8)) }
        val yo = Api.yo
        // 👤 Mi foto arriba a la izquierda (antes de «AsunaChat»), con el chulito azul de verificado en la esquina (si mi cuenta lo tiene)
        barra.addView(FrameLayout(this).apply {
            clipChildren = false
            marcoAvatar = this
            pintarAvatar(yo)
            insigniaYo = android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_verificado); visibility = if (yo.optBoolean("verificado")) View.VISIBLE else View.GONE
                setOnClickListener { Ui.aviso(this@MainActivity, "✔️ Cuenta verificada · 👑 Creador de AsunaChat") }
            }
            // Sello completo y redondo: va DENTRO del recuadro (sin salirse del borde), con un aro oscuro alrededor
            insigniaYo!!.background = Ui.fondo(0xFF141416.toInt(), Ui.dp(context, 11).toFloat())
            insigniaYo!!.setPadding(Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2))
            addView(insigniaYo, FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), Gravity.BOTTOM or Gravity.END))
        }, LinearLayout.LayoutParams(Ui.dp(this, 54), Ui.dp(this, 54)).apply { rightMargin = Ui.dp(this@MainActivity, 10) })
        barra.addView(Ui.texto(this, "AsunaChat", 26f, Color.WHITE, true).apply { typeface = if (Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, 600, false) else android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD); letterSpacing = -0.056f; maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(14,26,1,android.util.TypedValue.COMPLEX_UNIT_SP); setOnClickListener { toqueBoveda() } }, LinearLayout.LayoutParams(0, -2, 1f))
        barra.addView(FrameLayout(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 20f))
            addView(Ui.icono(context, R.drawable.ic_asuna_browser, Ui.TEXTO, 24), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            contentDescription = "Asuna Browser"
            setOnClickListener { startActivity(Intent(this@MainActivity, AsunaBrowserActivity::class.java)) }
        }, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { rightMargin = Ui.dp(this@MainActivity, 10) })
        // 👑 Panel del owner: solo se ve en la cuenta del creador
        botonOwner = FrameLayout(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 20f)); visibility = if (Api.yo.optBoolean("creador")) View.VISIBLE else View.GONE
            addView(Ui.texto(context, "👑", 18f).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { startActivity(Intent(this@MainActivity, PanelOwnerActivity::class.java)) }
        }
        barra.addView(botonOwner, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { rightMargin = Ui.dp(this@MainActivity, 10) })
        barra.addView(FrameLayout(this).apply {
            background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 20f))
            addView(Ui.icono(context, R.drawable.ic_buscar, Color.WHITE, 20), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { BuscarActivity.chats = ultimosChats; startActivity(Intent(this@MainActivity, BuscarActivity::class.java)) }
        }, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { rightMargin = Ui.dp(this@MainActivity, 10) })
        col.addView(barra)
        barraNormal = barra
        barraSel = Ui.fila(this).apply { setPadding(Ui.dp(context, 12), Ui.dp(context, 18), Ui.dp(context, 8), Ui.dp(context, 8)); visibility = View.GONE }
        barraSel.addView(Ui.icono(this, R.drawable.ic_cerrar, Color.WHITE, 24).apply { setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6)); setOnClickListener { salirSeleccion() } })
        cuentaSel = Ui.texto(this, "", 20f, Color.WHITE, true).apply { setPadding(Ui.dp(context, 10), 0, 0, 0) }
        barraSel.addView(cuentaSel, LinearLayout.LayoutParams(0, -2, 1f))
        fun accionSel(ic: Int, que: String, hacer: () -> Unit) = barraSel.addView(Ui.icono(this, ic, Color.WHITE, 22).apply {
            setPadding(Ui.dp(context, 10), Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 8)); contentDescription = que
            setOnClickListener { hacer() }; setOnLongClickListener { Ui.aviso(this@MainActivity, que); true }
        })
        accionSel(R.drawable.ic_pin, "Fijar arriba") { alternar("fijados") }
        accionSel(R.drawable.ic_silenciar, "Silenciar notificaciones") { alternar("silenciadosChats") }
        accionSel(R.drawable.ic_leido, "Marcar como leído") { marcarLeidos() }
        accionSel(R.drawable.ic_archivo, "Archivar / desarchivar") { alternar("archivados") }
        barraSel.addView(Ui.texto(this, "🔒", 22f).apply { setOnClickListener { if (Api.yo.optBoolean("creador")) { val s = chatsBoveda().toMutableSet(); s.addAll(seleccion.map { it.toString() }); prefs.edit().putStringSet(claveBoveda(), s).apply(); salirSeleccion(); pintarHistorias() } }; visibility = if (Api.yo.optBoolean("creador")) View.VISIBLE else View.GONE })
        accionSel(R.drawable.ic_borrar, "Borrar / salir") { borrarSeleccion() }
        col.addView(barraSel, 0)
        val mini = MiniMusica(this) { elegirPestana(4) }
        col.addView(mini)
        // 📸 Historias arriba, en fila
        historias = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Ui.dp(context, 10), Ui.dp(context, 4), Ui.dp(context, 10), Ui.dp(context, 8)) }
        val contenido = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        filaHistorias = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(historias) }
        // 🔎 Buscador y filtros (estilo negro puro)
        buscador = Ui.fila(this).apply {
            background = Ui.fondo(0xFF141414.toInt(), Ui.dp(context, 23).toFloat())
            setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 16), 0)
            addView(Ui.icono(context, R.drawable.ic_buscar, GRIS_FILA, 20))
            addView(Ui.texto(context, "Buscar", 15.5f, GRIS_FILA).apply { setPadding(Ui.dp(context, 12), 0, 0, 0); maxLines = 1 })
            contentDescription = "Buscar"
            setOnClickListener { BuscarActivity.chats = ultimosChats; startActivity(Intent(this@MainActivity, BuscarActivity::class.java)) }
        }
        contenido.addView(buscador, LinearLayout.LayoutParams(-1, Ui.dp(this, 46)).apply { setMargins(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10)) })
        filtros = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 16), Ui.dp(context, 8)) }
        contenido.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(filtros) })
        contenido.addView(filaHistorias)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 72)) }
        contenido.addView(lista)
        val espacioBarra = Ui.dp(this, 84)
        secciones = ScrollView(this).apply {
            addView(contenido)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, espacioBarra)
        }
        musica = PanelMusica(this, mini)
        musica.volverAMusica = { elegirPestana(4) }
        musica.reservarBarra = { visible ->
            (secciones.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val alto=if(visible) Ui.dp(this,56) else 0
                if(lp.topMargin!=alto){ lp.topMargin=alto; secciones.layoutParams=lp }
            }
        }
        val zona = FrameLayout(this)
        zona.addView(secciones,FrameLayout.LayoutParams(-1,-1))
        zona.addView(musica,FrameLayout.LayoutParams(-1,-1).apply { bottomMargin=espacioBarra })
        col.addView(zona, LinearLayout.LayoutParams(-1,0,1f))
        raiz.addView(col, FrameLayout.LayoutParams(-1, -1))
        // Barra inferior
        val dock = LinearLayout(this).apply {
            contentDescription="Navegación principal"
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
            background = Ui.fondo(Ui.FONDO, Ui.dp(context, 30).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x35FFFFFF) }; elevation = Ui.dp(context, 14).toFloat()
            setPadding(Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 4))
        }
        val nombres = listOf(Triple(R.drawable.ic_chat, "Chats", 0), Triple(R.drawable.ic_grupo, "Grupos", 3),
            Triple(R.drawable.ic_estados, "Estados", 1), Triple(R.drawable.ic_llamada, "Llamadas", 2),
            Triple(R.drawable.ic_musica, "Música", 4),
            Triple(R.drawable.ic_red, "Red", 5))
        for ((posicion, n) in nombres.withIndex()) {
            if (posicion == 3) dock.addView(View(this), LinearLayout.LayoutParams(Ui.dp(this, 48), -1))
            val (ic, t, idx) = n
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                // Ícono y nombre centrados, uno encima del otro
                addView(Ui.icono(context, ic, Ui.GRIS, 20).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; minimumWidth = 0
                    layoutParams = LinearLayout.LayoutParams(-1, Ui.dp(context, 22))
                })
                addView(Ui.texto(context, t, 10f, Ui.GRIS).apply {
                    gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
                    setAutoSizeTextTypeUniformWithConfiguration(7,10,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(context, 3) }
                })
                contentDescription = t
                setOnClickListener {
                    if (idx in orden) elegirPestana(idx)
                    else { animate().scaleX(1.15f).scaleY(1.15f).setDuration(100).withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start(); startActivity(Intent(this@MainActivity, EspaciosActivity::class.java).putExtra("tipo",t)) }
                }
            }
            if (idx in orden) pestanas.add(item)
            dock.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
        raiz.addView(dock, FrameLayout.LayoutParams(-1, Ui.dp(this, 60), Gravity.BOTTOM).apply {
            setMargins(Ui.dp(this@MainActivity, 14), 0, Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 16)) })
        // + grande en el medio, sobresale de la barra
        botonMas = FrameLayout(this).apply {
            background = Ui.fondo(0xFFF7F7F7.toInt(), Ui.dp(context, 22).toFloat()); elevation = Ui.dp(context, 20).toFloat()
            iconoMas = Ui.icono(context, R.drawable.ic_mas, Ui.NEGRO, 24)
            addView(iconoMas, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { if (abanico == null) abrirAbanico() else cerrarAbanico() }
        }
        raiz.addView(botonMas, FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = Ui.dp(this@MainActivity, 24) })
        fun lateral(nombre: String, icono: Int, lado: Int, abrir: () -> Unit): BotonRGB {
            val boton = BotonRGB(this).apply {
                contentDescription = nombre
                addView(Ui.fila(context).apply {
                    gravity = Gravity.CENTER
                    val pad = Ui.dp(context, 5)
                    setPadding(pad,0,pad,0)
                    addView(Ui.icono(context, icono, Color.WHITE, 16), LinearLayout.LayoutParams(Ui.dp(context,16),Ui.dp(context,16)))
                    addView(Ui.texto(context,nombre,13f,Color.WHITE,true).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                        setAutoSizeTextTypeUniformWithConfiguration(8,13,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                    },LinearLayout.LayoutParams(0,-1,1f))
                },FrameLayout.LayoutParams(-1,-1))
                setOnClickListener { abrir() }
            }
            val ancho = minOf(Ui.dp(this,136), (resources.displayMetrics.widthPixels - Ui.dp(this,82))/2)
            raiz.addView(boton,FrameLayout.LayoutParams(ancho,Ui.dp(this,52),Gravity.BOTTOM or lado).apply {
                setMargins(Ui.dp(this@MainActivity,6),0,Ui.dp(this@MainActivity,6),Ui.dp(this@MainActivity,81))
            })
            return boton
        }
        botonSolicitudes = FrameLayout(this).apply {
            background = vidrio(Ui.dp(context, 20).toFloat())   // igual de claro que los botones de al lado
            contentDescription = "Solicitudes de mensajes"
            addView(Ui.icono(context, R.drawable.ic_chat, Ui.TEXTO, 20), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { solicitudesMensajes() }
        }
        barra.addView(botonSolicitudes, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { marginEnd = Ui.dp(this@MainActivity, 6) })
        contadorSolicitudes = Ui.texto(this,"",11f,Color.WHITE,true).apply {
            gravity = Gravity.CENTER
            background = Ui.fondo(Ui.TEXTO,Ui.dp(context,12f))
            setTextColor(Ui.FONDO)
            minimumWidth = Ui.dp(context,20)
            setPadding(Ui.dp(context,3),0,Ui.dp(context,3),0)
            visibility = View.GONE
        }
        botonSolicitudes.addView(contadorSolicitudes,FrameLayout.LayoutParams(-2,Ui.dp(this,20),Gravity.TOP or Gravity.END).apply {
            topMargin = Ui.dp(this@MainActivity, 1); marginEnd = Ui.dp(this@MainActivity, 1)
        })
        botonIA = lateral("Asuna IA",R.drawable.ic_ia,Gravity.END) {
                // ✨ Abre el chat con Asuna IA (un contacto más que contesta con inteligencia artificial)
                if (Api.esLocal) { Ui.aviso(this@MainActivity, "Asuna IA solo funciona con el servidor de verdad"); return@lateral }
                enFondo({ Api.post("/api/privado", "usuario" to "asunaia") }) { r ->
                    startActivity(Intent(this@MainActivity, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id"))) }
        }
        // 📸 Instantáneas: pila de fotitos (como Instagram). Toca = verlas; sin ninguna = tomar una
        pila = PilaInstantaneas(this).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, InstantaneasActivity::class.java).putExtra("camara", pilaVacia)) }
            setOnLongClickListener { startActivity(Intent(this@MainActivity, InstantaneasActivity::class.java).putExtra("camara", true)); true }
        }

        // ✎ y 📷 flotantes de la pestaña Estados (como WhatsApp)
        botonesEstado = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE
            addView(FrameLayout(context).apply {
                background = Ui.fondo(0xFF2C2C2E.toInt(), Ui.dp(context, 14).toFloat()); elevation = 8f
                addView(Ui.icono(context, R.drawable.ic_editar, Color.WHITE, 20), FrameLayout.LayoutParams(Ui.dp(context, 20), Ui.dp(context, 20), Gravity.CENTER))
                setOnClickListener { startActivity(Intent(this@MainActivity, NuevoEstadoActivity::class.java)) }
            }, LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 46), Ui.dp(this@MainActivity, 46)).apply { bottomMargin = Ui.dp(this@MainActivity, 12) })
            addView(FrameLayout(context).apply {
                background = Ui.fondo(Color.WHITE, Ui.dp(context, 18).toFloat()); elevation = 8f
                addView(Ui.icono(context, R.drawable.ic_cam, Ui.NEGRO, 24), FrameLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24), Gravity.CENTER))
                setOnClickListener { startActivity(Intent(this@MainActivity, NuevoEstadoActivity::class.java).putExtra("camara", true)) }
            }, LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 58), Ui.dp(this@MainActivity, 58)))
        }
        raiz.addView(botonesEstado, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = Ui.dp(this@MainActivity, 18); bottomMargin = Ui.dp(this@MainActivity, 140) })
        elegirPestana(0, cargarAhora = false)
        setContentView(raiz)
        Eventos.iniciar(this)
        Eventos.escuchar(oyente)
        CacheEstados.gestionar(applicationContext, false) {}
        Actualizador.avisarInstalada(this)
        Actualizador.revisar(this)
        App.enviarFallo(this)
    }

    override fun onPause() { listaActiva = false; pausaRecarga.removeCallbacks(recargaChats); recargaProgramada = false; if (::musica.isInitialized) musica.pausarWeb(); super.onPause(); reintento.removeCallbacks(reintentar) }
    override fun onResume() { super.onResume(); if(Acceso.bloqueada(this)) return; if (::musica.isInitialized) musica.regresarWeb(); listaActiva = true; if (agregandoContacto) { agregandoContacto = false; contactosCelular() }; if (Api.hayCuenta()) {
        // 👁 Volviste de ver estados: pasan a «Vistos» de una vez, sin esperar al servidor
        if (EstadoActivity.vistosNuevos && ultimasHistorias.length() > 0) {
            EstadoActivity.vistosNuevos = false
            EstadoActivity.aplicarVistos(ultimasHistorias)
            cache.edit().putString("estados", ultimasHistorias.toString()).apply()
            pintarHistorias(ultimasHistorias); if (pestana == 1) pintarLista()
        }
        if (cambioSinPintar && ultimosChats.length() > 0) { cambioSinPintar = false; if (pestana == 0 || pestana == 3) pintarLista() }   // ⚡ lo que llegó mientras estabas en el chat
        if (ultimosChats.length() == 0) try {
            cache.getString("chats", null)?.let { ultimosChats = JSONArray(it) }
            cache.getString("estados", null)?.let { ultimasHistorias = JSONArray(it) }
            pintarLista(); pintarHistorias(ultimasHistorias)
        } catch (_: Exception) {}
        Eventos.iniciar(this); ServicioConexion.iniciar(this); Actualizador.revisarSiToca(this); cargar(); if (Api.esLocal || Api.hayRed()) { actualizarSolicitudes(); revisarTelefono(); actualizarYo() }; abrirSolicitudesNotificacion() } }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        abrirSolicitudesNotificacion()
    }

    private fun abrirSolicitudesNotificacion() {
        if (!Api.hayCuenta() || !::contadorSolicitudes.isInitialized || !intent.getBooleanExtra("abrirSolicitudes", false)) return
        intent.removeExtra("abrirSolicitudes")
        solicitudesMensajes()
    }

    // 📱 Las cuentas viejas (sin número) deben poner su teléfono, como en WhatsApp
    private var pidiendoTelefono = false
    private var marcoAvatar: FrameLayout? = null
    private var claveAvatar = ""
    private fun pintarAvatar(yo: JSONObject) {
        val marco = marcoAvatar ?: return
        val clave = yo.optString("nombre") + "/" + yo.optString("foto")
        if (clave == claveAvatar) return
        if (claveAvatar.isNotEmpty()) marco.removeViewAt(0)
        claveAvatar = clave
        marco.addView(Ui.avatar(this, 46, yo.optString("nombre"), yo.optString("foto").takeUnless { yo.isNull("foto") || it.isBlank() }).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, PerfilActivity::class.java)) }
        }, 0, FrameLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46), Gravity.TOP or Gravity.START))
    }
    private var insigniaYo: android.widget.ImageView? = null
    private var botonOwner: View? = null
    /** Trae mis datos del servidor (por si me verificaron) y muestra u oculta el chulito de arriba. */
    private fun actualizarYo() = Thread {
        val yo = try { Api.get("/api/yo").getJSONObject("yo") } catch (_: Exception) { return@Thread }
        runOnUiThread { if (isFinishing) return@runOnUiThread
            if (yo.optString("telefono").isEmpty()) Api.prefs.getString("miTelefono", null)?.let { yo.put("telefono", it) }
            Api.yo = yo; pintarAvatar(yo); insigniaYo?.visibility = if (yo.optBoolean("verificado")) View.VISIBLE else View.GONE
            botonOwner?.visibility = if (yo.optBoolean("creador")) View.VISIBLE else View.GONE }
    }.start()
    private fun revisarTelefono() {
        if (Api.esLocal || pidiendoTelefono || Api.yo.optString("telefono").isNotEmpty()) return
        pidiendoTelefono = true
        Thread {
            val yo = try { Api.get("/api/yo").getJSONObject("yo") } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (yo == null) { pidiendoTelefono = false; return@runOnUiThread }   // sin conexión: se pregunta la próxima vez
                Api.yo = yo
                val guardado = Api.prefs.getString("miTelefono", "").orEmpty()
                when {
                    yo.optString("telefono").isNotEmpty() -> pidiendoTelefono = false
                    // Ya lo escribió antes: no se vuelve a preguntar; se manda solo (cuando el servidor ya acepte números)
                    guardado.isNotEmpty() -> Thread { try { Api.yo = Api.post("/api/yo/telefono", "telefono" to guardado).getJSONObject("yo") } catch (_: Exception) { } }.start()
                    else -> pedirTelefono(null)
                }
            }
        }.start()
    }
    private fun pedirTelefono(error: String?) {
        val campo = Ui.campo(this, "Ej. +57 300 123 4567").apply { inputType = android.text.InputType.TYPE_CLASS_PHONE; setText("+57 ") ; setSelection(text.length) }
        Ui.dialogo(this, "📱 Tu número de teléfono", campo, "Guardar", null, subtitulo = error ?: "Ahora AsunaChat usa tu número, como WhatsApp: tus amigos te encuentran con él y puedes entrar con él.", alPrimario = {
            val t = campo.text.toString().trim()
            if (t.count { it.isDigit() } < 8) { pedirTelefono("⚠️ Escribe tu número completo con el código de país"); return@dialogo }
            Thread {
                val r = try { Result.success(Api.post("/api/yo/telefono", "telefono" to t).getJSONObject("yo")) } catch (e: Exception) { Result.failure(e) }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    r.onSuccess { Api.yo = it; Api.prefs.edit().putString("miTelefono", t).apply(); pidiendoTelefono = false; Ui.aviso(this, "✅ Número guardado") }
                     .onFailure { e -> if (e is Api.Error && (e.codigo == 404 || Api.esCaida(e))) {
                            // Servidor viejo o caído: se guarda en el celular y se envía solo después (no vuelve a preguntar)
                            Api.prefs.edit().putString("miTelefono", t).apply(); pidiendoTelefono = false; Ui.aviso(this, "✅ Número guardado")
                        } else pedirTelefono("⚠️ " + (e.message ?: "No se pudo guardar")) }
                }
            }.start()
        }).setCancelable(false)
    }
    override fun onDestroy() { listaActiva = false; pausaRecarga.removeCallbacksAndMessages(null); reintento.removeCallbacksAndMessages(null); Eventos.dejar(oyente); super.onDestroy() }

    private fun cargar() {
        if (!Api.esLocal && !Api.hayRed()) { reintento.removeCallbacks(reintentar); reintento.postDelayed(reintentar, 3000); return }
        cargarHistorias(); cargarChats(); cargarInstantaneas()
    }
    // 📦 Caché: si el servidor se apaga (al actualizarlo), se siguen viendo los chats y se reintenta solo
    private val cache get() = getSharedPreferences("asunachat_cache", MODE_PRIVATE)
    private var bandaCaida: TextView? = null
    private val reintento = android.os.Handler(android.os.Looper.getMainLooper())
    private val reintentar = Runnable { if (listaActiva && Api.hayCuenta()) cargar() }

    private fun servidorCaido() {
        if (!listaActiva || isFinishing || isDestroyed) return
        if (bandaCaida == null) bandaCaida = TextView(this).apply {
            text = if (Api.hayRed()) "⟳  Reconectando con el servidor…" else "Sin conexión · Chats guardados"; setTextColor(0xFFFFFFFF.toInt()); textSize = 13f; gravity = android.view.Gravity.CENTER
            setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7), Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 7))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = Ui.dp(this@MainActivity, 20).toFloat(); setColor(0xE6202024.toInt()); setStroke(Ui.dp(this@MainActivity, 1), 0x40FFFFFF) }
            elevation = 30f
            (window.decorView as android.widget.FrameLayout).addView(this, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL).apply { topMargin = Ui.dp(this@MainActivity, 86) })
        }
        bandaCaida?.text = if (Api.hayRed()) "⟳  Reconectando con el servidor…" else "Sin conexión · Chats guardados"
        bandaCaida?.visibility = android.view.View.VISIBLE
        reintento.removeCallbacks(reintentar); reintento.postDelayed(reintentar, 3000)
    }
    private fun servidorVolvio() { bandaCaida?.visibility = android.view.View.GONE; reintento.removeCallbacks(reintentar) }

    // ⚡ Muchos avisos seguidos (mensajes, "en línea"…) se juntan en UNA sola recarga: la app no se traba
    private val pausaRecarga = android.os.Handler(android.os.Looper.getMainLooper())
    private var listaActiva = false
    private var recargaProgramada = false
    private val recargaChats = Runnable { recargaProgramada = false; if (listaActiva) cargarChatsYa() }
    private var cargandoChats = false
    private var otraVezChats = false
    private fun cargarChats() {
        // Reunir eventos sin aplazar la actualización con cada nuevo mensaje.
        if (!listaActiva || recargaProgramada) return
        recargaProgramada = true
        // 🐢 Con WhatsApp vinculado llegan muchísimos avisos (grupos, en línea…): la lista se rehace como mucho
        // cada 1,5 s, así la pantalla no se queda ocupada y los botones responden al tocarlos
        val espera = (1500L - (System.currentTimeMillis() - ultimaCargaChats)).coerceIn(80L, 1500L)
        pausaRecarga.postDelayed(recargaChats, espera)
    }
    private var ultimaCargaChats = 0L
    private var cambioSinPintar = false
    /** ⚡ Mensaje nuevo (enviado o recibido): su chat sube arriba con ese último mensaje en este mismo instante,
     *  sin esperar a que el servidor mande toda la lista (eso llega después y corrige lo que haga falta). */
    private fun ponerUltimo(m: JSONObject?) {
        if (m == null || m.optBoolean("sistema")) return
        val id = m.optInt("chat")
        var chat: JSONObject? = null
        val resto = JSONArray()
        for (i in 0 until ultimosChats.length()) { val c = ultimosChats.getJSONObject(i); if (c.optInt("id") == id && chat == null) chat = c else resto.put(c) }
        val c = chat ?: return   // chat nuevo: lo trae la lista del servidor
        if ((c.optJSONObject("ultimo")?.optInt("id") ?: 0) >= m.optInt("id")) return
        c.put("ultimo", m)
        val mio = m.optJSONObject("de")?.optInt("id") == Api.miId
        if (mio) c.put("sinLeer", 0) else if (Eventos.chatAbierto != id) c.put("sinLeer", c.optInt("sinLeer") + 1)
        ultimosChats = JSONArray().put(c).also { n -> for (i in 0 until resto.length()) n.put(resto.get(i)) }
        if (!listaActiva || isFinishing) { cambioSinPintar = true; return }
        if (tocando) pintarAlSoltar = true else if (pestana == 0 || pestana == 3) pintarLista()
    }
    private fun cargarChatsYa() {
        if (cargandoChats) { otraVezChats = true; return }   // ya va una en camino: al terminar se hace otra
        cargandoChats = true; ultimaCargaChats = System.currentTimeMillis()
        enFondo({ try { Api.get("/api/chats").getJSONArray("chats") } finally { runOnUiThread { cargandoChats = false; if (otraVezChats) { otraVezChats = false; cargarChats() } } } }, ::servidorCaido) {
            if (!listaActiva || isFinishing || isDestroyed) return@enFondo
            servidorVolvio()
            val datos = it.toString()
            if (datos != ultimosChats.toString()) {
                cache.edit().putString("chats", datos).apply()
                ultimosChats = it
                // 👆 Si tienes el dedo en la pantalla, se espera a que lo sueltes (así el toque no se pierde)
                if (tocando) pintarAlSoltar = true
                else { if (pestana == 0 || pestana == 3) pintarLista(); if (pestana == 0) pintarHistorias() }
            }
        }
    }
    private fun cargarHistorias(): Unit = enFondo({ Api.get("/api/estados").getJSONArray("estados") }, ::servidorCaido) {
        if (!listaActiva || isFinishing || isDestroyed) return@enFondo
        servidorVolvio()
        EstadoActivity.aplicarVistos(it)   // 👁 lo que viste hace un momento no vuelve a «Recientes» si el servidor aún no lo registró
        val datos = it.toString()
        if (datos != ultimasHistorias.toString()) {
            cache.edit().putString("estados", datos).apply()
            ultimasHistorias = it; pintarHistorias(it); if (pestana == 1) pintarLista()
            CacheEstados.anticipar(applicationContext,it)
        }
    }

    /** Vidrio: blanco muy transparente con borde claro. */
    private fun vidrio(radio: Float, relleno: Int = 0x1AFFFFFF) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = radio; setColor(relleno); setStroke(Ui.dp(this@MainActivity, 1), 0x38FFFFFF)
    }

    private fun elegirPestana(i: Int, cargarAhora: Boolean = true) {
        pestana = i; verArchivados = false
        (secciones.layoutParams as FrameLayout.LayoutParams).let { lp -> lp.bottomMargin = Ui.dp(this, 0); secciones.layoutParams = lp }
        val lado = if (i == 1) Ui.dp(this, 12) else 0   // Estados conserva su margen; chats y llamadas van de lado a lado
        lista.setPadding(lado, Ui.dp(this, 4), lado, Ui.dp(this, 72))
        if (i != 0) filtroChats = 0
        musica.mostrarPestana(i == 4)
        if (i == 4) musica.abrir()
        secciones.visibility = if (i == 4) View.GONE else View.VISIBLE
        botonMas.visibility = View.VISIBLE
        botonIA.visibility = secciones.visibility
        botonSolicitudes.visibility = secciones.visibility

        pestanas.forEachIndexed { k, v ->
            val elegido = orden[k] == i
            v.animate().cancel()
            v.animate().scaleX(if (elegido) 1.15f else 1f).scaleY(if (elegido) 1.15f else 1f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            val color = if (elegido) Ui.ROSA else Ui.GRIS
            (v.getChildAt(0) as android.widget.ImageView).setColorFilter(color)
            (v.getChildAt(1) as TextView).apply { setTextColor(color); setTypeface(null, if (orden[k] == i) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL) }
        }
        filaHistorias.visibility = if (i == 0) View.VISIBLE else View.GONE
        buscador.visibility = filaHistorias.visibility
        (filtros.parent as View).visibility = filaHistorias.visibility
        botonesEstado.visibility = if (i == 1) View.VISIBLE else View.GONE; botonesEstado.alpha = 1f
        if (cargarAhora) pintarLista()
    }

    private fun pintarLista() {
        if (pestana == 4) return
        when (pestana) {
            1 -> pintarEstados()
            2 -> pintarLlamadas()
            3 -> pintarChats(JSONArray((0 until ultimosChats.length()).map { ultimosChats.getJSONObject(it) }.filter { it.optString("tipo") == "grupo" }),
                "Todavía no estás en ningún grupo.\nToca + para crear uno o unirte con un enlace.")
            // 💬 Mensajes: solo chats privados (los grupos salen solo en la pestaña Grupos)
            else -> {
                pintarFiltros()
                val todos = (0 until ultimosChats.length()).map { ultimosChats.getJSONObject(it) }
                val fijados = ids("fijados")
                when (filtroChats) {
                    1 -> pintarChats(JSONArray(todos.filter { it.optInt("sinLeer") > 0 }), "No tienes chats sin leer.")
                    2 -> pintarChats(JSONArray(todos.filter { it.optInt("id").toString() in fijados }), "Todavía no tienes favoritos.\nMantén presionado un chat y toca 📌 para fijarlo.")
                    3 -> pintarChats(JSONArray(todos.filter { it.optString("tipo") == "grupo" }), "Todavía no estás en ningún grupo.")
                    else -> pintarChats(JSONArray(todos.filter { it.optString("tipo") != "grupo" }))
                }
            }
        }
        // ✨ Las tarjetas entran una tras otra al cambiar de pestaña
        if (pestana != pestanaAnimada) {
            pestanaAnimada = pestana
            for (i in 0 until minOf(lista.childCount, 8)) lista.getChildAt(i).apply {
                alpha = 0f; translationY = Ui.dp(context, 14).toFloat()
                animate().alpha(1f).translationY(0f).setStartDelay(i * 18L).setDuration(190).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
    }
    private var pestanaAnimada = -1

    /** Filtros con borde: Todos · No leídos N · Favoritos · Grupos (el elegido con borde blanco). */
    private fun pintarFiltros() {
        filtros.removeAllViews()
        val noLeidos = (0 until ultimosChats.length()).count { ultimosChats.getJSONObject(it).let { c -> c.optInt("sinLeer") > 0 && !oculto(c) } }
        listOf("Todos", if (noLeidos > 0) "No leídos $noLeidos" else "No leídos", "Favoritos", "Grupos").forEachIndexed { k, t ->
            val on = k == filtroChats
            filtros.addView(Ui.texto(this, t, 14f, if (on) Color.WHITE else 0xFFD9D9D9.toInt(), on).apply {
                gravity = Gravity.CENTER; maxLines = 1
                setPadding(Ui.dp(context, 15), 0, Ui.dp(context, 15), 0)
                background = Ui.fondo(Color.TRANSPARENT, Ui.dp(context, 17).toFloat()).apply { setStroke(Ui.dp(context, 1), if (on) Color.WHITE else 0xFF333333.toInt()) }
                setOnClickListener { if (filtroChats != k) { filtroChats = k; verArchivados = false; pintarLista() } }
            }, LinearLayout.LayoutParams(-2, Ui.dp(this, 34)).apply { marginEnd = Ui.dp(this@MainActivity, 8) })
        }
    }

    // 👉 Deslizar de lado para cambiar entre Mensajes, Estados, Llamadas y Grupos
    private var lateralX = 0f
    private var lateralY = 0f
    private var lateralActivo = false
    private var lateralBloqueado = false
    private var tocando = false
    private var pintarAlSoltar = false
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> tocando = true
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                tocando = false
                if (pintarAlSoltar) { pintarAlSoltar = false
                    pausaRecarga.postDelayed({ if (!tocando && !isFinishing) { if (pestana == 0 || pestana == 3) pintarLista(); if (pestana == 0) pintarHistorias() } }, 350) }
            }
        }
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                lateralX = ev.rawX; lateralY = ev.rawY; lateralActivo = false
                val r = android.graphics.Rect()
                lateralBloqueado = pestana == 4 || abanico != null || seleccion.isNotEmpty() ||
                    (filaHistorias.getGlobalVisibleRect(r) && r.contains(ev.rawX.toInt(), ev.rawY.toInt()))
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> lateralBloqueado = true
            android.view.MotionEvent.ACTION_MOVE -> if (!lateralBloqueado && !lateralActivo) {
                val dx = kotlin.math.abs(ev.rawX - lateralX); val dy = kotlin.math.abs(ev.rawY - lateralY)
                val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
                if (dy > slop && dy > dx) lateralBloqueado = true
                else if (dx > slop * 2 && dx > dy * 1.5f) {
                    lateralActivo = true
                    val cancel = android.view.MotionEvent.obtain(ev)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                }
            }
            android.view.MotionEvent.ACTION_UP -> if (lateralActivo) {
                lateralActivo = false
                val dx = ev.rawX - lateralX
                if (!lateralBloqueado && kotlin.math.abs(dx) >= Ui.dp(this, 48)) {
                    val nueva = orden[(orden.indexOf(pestana) + if (dx < 0) 1 else -1).coerceIn(0, orden.lastIndex)]
                    if (nueva != pestana) {
                        lista.animate().cancel()
                        elegirPestana(nueva)
                        lista.alpha = 1f
                        lista.translationX = (if (dx < 0) 1 else -1) * Ui.dp(this, 32).toFloat()
                        lista.animate().translationX(0f).setDuration(160).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                    }
                }
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> { lateralActivo = false; lateralBloqueado = true }
        }
        if (lateralActivo) return true
        return super.dispatchTouchEvent(ev)
    }

    /** Pestaña Estados, como WhatsApp: anillo partido por cada estado, Recientes y Vistos. */
    private fun pintarEstados() {
        lista.removeAllViews()
        val todos = (0 until ultimasHistorias.length()).map { ultimasHistorias.getJSONObject(it) }
            .filter { it.optBoolean("mio") || it.optJSONObject("usuario")?.optInt("id") !in usuariosBoveda() }
        val mio = todos.firstOrNull { it.optBoolean("mio") }
        val yo = Api.yo
        lista.addView(filaEstado(yo.optString("nombre"), yo.optString("foto").ifEmpty { null }, "Mi estado",
            if (mio == null) "Toca para añadir una actualización" else Ui.haceCuanto(mio.getJSONArray("estados").let { it.getJSONObject(it.length() - 1).optLong("creado") }),
            mio?.getJSONArray("estados")?.length() ?: 0, 0, conMas = mio == null) {
            // 📋 Con 2 o más estados sale la lista para verlos, editarlos, ocultarlos o borrarlos
            when { mio == null -> startActivity(Intent(this, NuevoEstadoActivity::class.java))
                mio.getJSONArray("estados").length() >= 2 -> misEstados(mio)
                else -> abrirHistoria(mio) } }.apply { this as LinearLayout
            if (mio != null) addView(Ui.icono(context, R.drawable.ic_puntos, Color.WHITE, 22).apply {
                setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10)); setOnClickListener { misEstados(mio) } },
                LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 44), Ui.dp(this@MainActivity, 44))) })
        val otros = todos.filter { !it.optBoolean("mio") && !Silenciados.esta(this, it.getJSONObject("usuario").optInt("id")) }
        fun vistos(g: JSONObject) = g.getJSONArray("estados").let { e -> (0 until e.length()).count { e.getJSONObject(it).optBoolean("visto") } }
        val (recientes, ya) = otros.partition { vistos(it) < it.getJSONArray("estados").length() }
        val callados = todos.filter { !it.optBoolean("mio") && Silenciados.esta(this, it.getJSONObject("usuario").optInt("id")) }
        for ((titulo, grupo) in listOf("RECIENTES" to recientes, "VISTOS" to ya, "SILENCIADOS" to callados)) {
            if (grupo.isEmpty()) continue
            lista.addView(Ui.texto(this, titulo, 12f, 0xFF9A9A9A.toInt(), true).apply { letterSpacing = 0.08f; setPadding(Ui.dp(context, 8), Ui.dp(context, 16), 0, Ui.dp(context, 6)) })
            for (g in grupo) {
                val u = g.getJSONObject("usuario"); val est = g.getJSONArray("estados")
                lista.addView(filaEstado(u.optString("nombre"), u.optString("foto").ifEmpty { null }, u.optString("nombre"),
                    Ui.haceCuanto(est.getJSONObject(est.length() - 1).optLong("creado")), est.length(), vistos(g)) { abrirHistoria(g, grupo) }.apply {
                    if (titulo == "SILENCIADOS") alpha = 0.5f
                    setOnLongClickListener {
                        val callado = Silenciados.esta(this@MainActivity, u.optInt("id"))
                        Silenciados.poner(this@MainActivity, u.optInt("id"), !callado); pintarHistorias(ultimasHistorias); pintarLista(); true }
                })
            }
        }
        if (todos.none { !it.optBoolean("mio") }) lista.addView(vacio("Nadie ha publicado estados hoy."))
        val canales = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 8), Ui.dp(context, 20), Ui.dp(context, 8), Ui.dp(context, 12))
        }
        lista.addView(canales)
        fun abrirCanal(id: Int = 0) {
            startActivity(Intent(this, EspaciosActivity::class.java).putExtra("tipo", "Difusión").putExtra("id", id))
        }
        val cabecera = Ui.fila(this)
        cabecera.addView(Ui.texto(this, "Difusiones", 22f, Ui.TEXTO, true), LinearLayout.LayoutParams(0, -2, 1f))
        cabecera.addView(Ui.icono(this, R.drawable.ic_mas, Ui.ROSA, 24).apply {
            contentDescription = "Explorar o crear canales"
            setOnClickListener { abrirCanal() }
        }, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))
        canales.addView(cabecera)
        val contenidoCanales = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        canales.addView(contenidoCanales)
        canales.addView(Ui.boton(this, "Explorar canales", false) { abrirCanal() })
        if (!Api.esLocal) enFondo({
            val a = Api.get("/api/espacios").getJSONArray("lista")
            (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("tipo") == "Difusión" && !it.isNull("admin") }
        }, {
            if (canales.isAttachedToWindow) contenidoCanales.addView(Ui.texto(this, "No se pudieron cargar los canales", 13f, Ui.GRIS))
        }) { seguidos ->
            if (pestana != 1 || !canales.isAttachedToWindow) return@enFondo
            contenidoCanales.removeAllViews()
            if (seguidos.isEmpty()) contenidoCanales.addView(Ui.texto(this, "Sigue canales para ver sus publicaciones.", 14f, Ui.GRIS))
            for (canal in seguidos) {
                val nombre = canal.optString("nombre")
                val fila = Ui.fila(this).apply {
                    setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8))
                    setOnClickListener { abrirCanal(canal.optInt("id")) }
                }
                fila.addView(Ui.avatar(this, 48, nombre, null))
                fila.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(Ui.dp(context, 12), 0, 0, 0)
                    addView(Ui.texto(context, nombre, 16f, Ui.TEXTO, true))
                    addView(Ui.texto(context, "${canal.optInt("total")} seguidores", 13f, Ui.GRIS))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                contenidoCanales.addView(fila)
            }
        }

    }

    /** 📋 Mis estados en lista: ver, editar texto, ocultar (privado) o eliminar cada uno. */
    private fun misEstados(g: JSONObject) {
        val est = g.getJSONArray("estados")
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var d: android.app.Dialog? = null
        for (i in est.length() - 1 downTo 0) {
            val e = est.getJSONObject(i)
            val fila = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
            // Miniatura: la foto o el color con el texto
            val mini = FrameLayout(this).apply { background = Ui.fondo(try { Color.parseColor(e.optString("color", "#1A1A1A")) } catch (_: Exception) { Ui.PANEL }, Ui.dp(context, 10).toFloat())
                clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
            val f = e.optString("foto").takeIf { !e.isNull("foto") && it.isNotEmpty() }
            if (f != null) mini.addView(android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; Imagenes.poner(this, f, 200) }, FrameLayout.LayoutParams(-1, -1))
            else mini.addView(Ui.texto(this, if (e.optString("video").isNotBlank()) "▶" else if (e.optJSONObject("musica") != null) "🎵" else e.optString("texto").take(12), 9f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            fila.addView(mini, LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 62)))
            val vistas = e.optJSONArray("vistos")?.length() ?: 0
            fila.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 6), 0)
                addView(Ui.texto(context, e.optString("texto").ifEmpty { e.optJSONObject("musica")?.let { "🎵 " + it.optString("titulo") } ?: if(e.optString("video").isNotBlank()) "Vídeo" else if (f != null) "📷 Foto" else "Estado" }, 14.5f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(Ui.texto(context, Ui.haceCuanto(e.optLong("creado")) + " · 👁 $vistas" + if (e.optBoolean("oculto")) " · 🔒 Privado" else "", 12.5f, Ui.GRIS)) }, LinearLayout.LayoutParams(0, -2, 1f))
            fila.addView(Ui.icono(this, R.drawable.ic_puntos, Color.WHITE, 20), LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)))
            fila.setOnClickListener { d?.dismiss(); opcionesEstado(g, i) }
            col.addView(fila)
        }
        d = Ui.dialogo(this, "📋 Mis estados", android.widget.ScrollView(this).apply { addView(col) }, "＋ Nuevo", "Cerrar",
            alPrimario = { startActivity(Intent(this, NuevoEstadoActivity::class.java)) }, subtitulo = "${est.length()} estados · toca uno para ver opciones", alto = if (est.length() > 5) 460 else 0)
    }

    private fun opcionesEstado(g: JSONObject, i: Int) {
        val e = g.getJSONArray("estados").getJSONObject(i)
        val id = e.optInt("id"); val oculto = e.optBoolean("oculto")
        Ui.acciones(this, "Estado", listOf(
            Triple(R.drawable.ic_estados, "Ver", Color.WHITE),
            Triple(R.drawable.ic_editar, "Editar texto", Color.WHITE),
            Triple(R.drawable.ic_bloquear, if (oculto) "Mostrar a todos" else "Poner privado (solo yo)", Color.WHITE),
            Triple(R.drawable.ic_borrar, "Eliminar", Ui.ROJO))) { k ->
            when (k) {
                0 -> { EstadoActivity.inicio = i; abrirHistoria(g) }
                1 -> Ui.pedirTexto(this, "✏️ Editar estado", "Escribe el texto…", e.optString("texto"), boton = "Guardar") { t ->
                    enFondo({ Api.post("/api/estados/$id/editar", "texto" to t) }) { Ui.aviso(this, "✏️ Estado editado"); cargar() } }
                2 -> enFondo({ Api.post("/api/estados/$id/editar", "oculto" to !oculto) }) {
                    Ui.aviso(this, if (oculto) "👀 Ahora lo ven tus contactos" else "🔒 Privado: solo tú lo ves"); cargar() }
                3 -> Ui.confirmar(this, "🗑️ Eliminar estado", "Se borrará para todos.", "Eliminar") {
                    enFondo({ Api.post("/api/estados/$id/borrar") }) { Ui.aviso(this, "Estado eliminado"); cargar() } }
            }
        }
    }

    private fun filaEstado(nombre: String, foto: String?, titulo: String, sub: String, total: Int, vistos: Int, conMas: Boolean = false, accion: () -> Unit): View {
        val f = Ui.fila(this).apply { setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8)); setOnClickListener { accion() } }
        val marco = FrameLayout(this)
        marco.addView(AnilloEstados(this, total, vistos), FrameLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 58)))
        marco.addView(Ui.avatar(this, 48, nombre, foto), FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48), Gravity.CENTER))
        if (conMas) marco.addView(Ui.texto(this, "+", 15f, Ui.NEGRO, true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(context, 11).toFloat()).apply { setStroke(Ui.dp(context, 2), 0xFF0B0B0E.toInt()) }
        }, FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.BOTTOM or Gravity.END))
        f.addView(marco, LinearLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 58)))
        val medio = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 14), 0, 0, 0) }
        medio.addView(Ui.texto(this, titulo, 15.5f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        medio.addView(Ui.texto(this, sub, 13f, 0xFFAAAAAA.toInt()))
        f.addView(medio, LinearLayout.LayoutParams(0, -2, 1f))
        return f
    }

    /** 📞 Pestaña Llamadas: historial; tocar = volver a llamar (voz o video, como fue). */
    private fun pintarLlamadas() {
        lista.removeAllViews()
        if (Api.esLocal) { lista.addView(vacio("📞\nLas llamadas solo funcionan con el servidor de verdad.")); return }
        enFondo({ Api.get("/api/llamadas").getJSONArray("llamadas") }) { ls ->
            if (pestana != 2) return@enFondo
            lista.removeAllViews()
            if (ls.length() == 0) lista.addView(vacio("📞\nTodavía no has hecho llamadas.\nEntra a un chat y toca el teléfono o la cámara."))
            for (i in 0 until ls.length()) {
                val l = ls.getJSONObject(i); val o = l.optJSONObject("otro") ?: continue
                val perdida = l.optString("estado") in listOf("perdida", "rechazada")
                val flecha = if (l.optBoolean("saliente")) "↗" else "↙"
                val dur = l.optInt("duracion").let { if (it > 0) " · %d:%02d".format(it / 60, it % 60) else "" }
                val sub = "$flecha ${if (l.optBoolean("video")) "Videollamada" else "Llamada"}${if (perdida) (if (l.optBoolean("saliente")) " sin respuesta" else " perdida") else dur}"
                val t = tarjeta(o.optString("nombre"), o.optString("foto").ifEmpty { null }.takeIf { !o.isNull("foto") }, o.optString("nombre"), sub,
                    Ui.horaCorta(l.optLong("creado")), 0) { detalleLlamada(l, o) }
                if (perdida && !l.optBoolean("saliente")) (t.findViewWithTag<TextView>("sub"))?.setTextColor(0xFFFF6B6B.toInt())
                lista.addView(t)
            }
        }
    }

    private fun detalleLlamada(l: JSONObject, o: JSONObject) {
        val col = Ui.columna(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(Ui.avatar(this, 72, o.optString("nombre"), o.optString("foto").ifEmpty { null }))
        col.addView(Ui.texto(this, o.optString("nombre"), 21f, Color.WHITE, true))
        val segundos = l.optInt("duracion")
        val creado = l.optLong("creado")
        val fecha = if (creado > 0) java.text.SimpleDateFormat("dd/MM/yyyy · HH:mm", java.util.Locale.getDefault()).format(java.util.Date(if (creado < 100000000000L) creado * 1000 else creado)) else "No disponible"
        val datos = listOf("Tipo" to (if (l.optBoolean("video")) "Videollamada" else "Llamada de voz"),
            "Dirección" to (if (l.optBoolean("saliente")) "Saliente" else "Entrante"),
            "Estado" to l.optString("estado").replaceFirstChar { it.uppercase() },
            "Fecha" to fecha, "Duración" to "%d:%02d".format(segundos / 60, segundos % 60))
        for ((k,v) in datos) {
            val fila = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 9), 0, Ui.dp(context, 9)) }
            fila.addView(Ui.texto(this, k, 14f, Ui.GRIS), LinearLayout.LayoutParams(0, -2, 1f))
            fila.addView(Ui.texto(this, v, 14f, Color.WHITE))
            col.addView(fila)
        }
        var d: android.app.Dialog? = null
        col.addView(Ui.boton(this, "Llamar", true) { d?.dismiss(); Llamadas.llamar(this, o, l.optBoolean("video")) })
        col.addView(Ui.boton(this, "Enviar mensaje", false) {
            d?.dismiss()
            val usuario = o.optString("usuario")
            if (usuario.isBlank()) { Ui.aviso(this, "Usuario no disponible"); return@boton }
            enFondo({ Api.post("/api/privado", "usuario" to usuario) }) { r ->
                startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
            }
        })
        d = Ui.dialogo(this, "Información de llamada", col, null, "Cerrar")
    }

    /** Tarjeta de vidrio de una fila (chat o estado). */
    /** Fila de chat plana estilo negro puro: foto gris, línea fina, hora y contador blancos cuando hay sin leer. */
    private fun tarjeta(nombre: String, foto: String?, titulo: CharSequence, sub: CharSequence, hora: String, sinLeer: Int, enLinea: Boolean? = null, nota: String? = null,
                        fijado: Boolean = false, callado: Boolean = false, accion: () -> Unit): View {
        val f = Ui.fila(this).apply {
            setPadding(Ui.dp(context, 16), 0, 0, 0)
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, android.graphics.drawable.ColorDrawable(Color.WHITE))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            setOnClickListener { accion() }
        }
        // Foto con puntito verde cuando está en línea. 💭 La nota va encima de la foto.
        val colFoto = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
        if (nota != null) colFoto.addView(burbujaNota(nota, 9.5f, 66))
        f.addView(colFoto, LinearLayout.LayoutParams(if (nota != null) Ui.dp(this, 62) else Ui.dp(this, 52), -2))
        colFoto.addView(FrameLayout(this).apply {
            addView(Ui.avatar(context, 52, nombre, foto))   // sin foto: inicial con color, como WhatsApp
            if (enLinea == true) addView(View(context).apply {
                background = Ui.fondo(0xFF2ECC71.toInt(), Ui.dp(context, 7).toFloat()).apply { setStroke(Ui.dp(context, 2), Color.BLACK) }
            }, FrameLayout.LayoutParams(Ui.dp(context, 14), Ui.dp(context, 14), Gravity.BOTTOM or Gravity.END))
        })
        // Texto + línea fina abajo (empieza después de la foto, como WhatsApp)
        val derecha = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val medio = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(context, 11), Ui.dp(context, 16), Ui.dp(context, 11)) }
        val l1 = Ui.fila(this)
        l1.addView(Ui.texto(this, "", 16.5f, Color.WHITE, true).apply { text = titulo; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
        if (hora.isNotEmpty()) l1.addView(Ui.texto(this, hora, 12.5f, if (sinLeer > 0) Color.WHITE else GRIS_FILA, sinLeer > 0).apply { setSingleLine(true); setPadding(Ui.dp(context, 6), 0, 0, 0) })
        medio.addView(l1)
        val l2 = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 2), 0, 0) }
        l2.addView(Ui.texto(this, "", 14.5f, GRIS_FILA).apply { text = sub; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; tag = "sub" }, LinearLayout.LayoutParams(0, -2, 1f))
        fun marca(res: Int) = l2.addView(Ui.icono(this, res, GRIS_FILA, 17).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(Ui.dp(this, 17), Ui.dp(this, 17)).apply { marginStart = Ui.dp(this@MainActivity, 6) })
        if (callado) marca(R.drawable.ic_silenciar)
        if (fijado && sinLeer <= 0) marca(R.drawable.ic_pin)
        if (sinLeer > 0) l2.addView(Ui.texto(this, if (sinLeer > 999) "999+" else "$sinLeer", 12f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER; minWidth = Ui.dp(context, 21); includeFontPadding = false
            background = Ui.fondo(Color.WHITE, Ui.dp(context, 11).toFloat())
            setPadding(Ui.dp(context, 6), 0, Ui.dp(context, 6), 0)
        }, LinearLayout.LayoutParams(-2, Ui.dp(this, 21)).apply { marginStart = Ui.dp(this@MainActivity, 6) })
        medio.addView(l2)
        derecha.addView(medio)
        derecha.addView(View(this).apply { setBackgroundColor(LINEA_FILA) }, LinearLayout.LayoutParams(-1, maxOf(1, Ui.dp(this, 0.5f).toInt())))
        f.addView(derecha, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = Ui.dp(this@MainActivity, 14) })
        return f
    }

    // ---------- 🪭 Abanico del + (como el de adjuntar) ----------
    private fun abrirAbanico() {
        if (abanico != null) return
        val capa = FrameLayout(this).apply { elevation = Ui.dp(context, 18).toFloat(); setBackgroundColor(0x73000000.toInt()); alpha = 0f; isClickable = true; setOnClickListener { cerrarAbanico() } }
        val pos = IntArray(2); botonMas.getLocationInWindow(pos); val rp = IntArray(2); raiz.getLocationInWindow(rp)
        val cx = pos[0] - rp[0] + botonMas.width / 2f; val cy = pos[1] - rp[1] + botonMas.height / 2f
        val radio = Ui.dp(this, 128).toFloat(); val tam = Ui.dp(this, 62)
        val ops = listOf(Triple(R.drawable.ic_chat, "Mensaje") { contactosCelular() }, Triple(R.drawable.ic_grupo, "Grupo") { nuevoGrupo() },
            Triple(R.drawable.ic_cam, "Historia") { startActivity(Intent(this, NuevoEstadoActivity::class.java)) },
            Triple(R.drawable.ic_chatburbuja, "Nota") { editarNota() }, Triple(R.drawable.ic_link, "Unirme") { unirse() })
        ops.forEachIndexed { i, (ic, nombre, hacer) ->
            val ang = Math.toRadians(-160.0 + i * (140.0 / (ops.size - 1)))   // arco encima del +
            val x = cx + radio * Math.cos(ang).toFloat(); val y = minOf(cy + radio * Math.sin(ang).toFloat() - Ui.dp(this, 24), raiz.height - Ui.dp(this, 96) - tam / 2f)
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = Ui.fondo(0xFFF2F2F2.toInt(), tam / 2f); elevation = 10f
                addView(Ui.icono(context, ic, Ui.NEGRO, 20).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 20), Ui.dp(context, 20)) })
                addView(TextView(context).apply {
                    text = nombre; setTextColor(Ui.NEGRO); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
                    setAutoSizeTextTypeUniformWithConfiguration(7,10,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                    setAutoSizeTextTypeUniformWithConfiguration(6, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP); setPadding(Ui.dp(context, 3), Ui.dp(context, 2), Ui.dp(context, 3), 0)
                }, LinearLayout.LayoutParams(-1, Ui.dp(this@MainActivity, 14)))
                setOnClickListener { cerrarAbanico(); hacer() }
            }
            capa.addView(item, FrameLayout.LayoutParams(tam, tam).apply { leftMargin = (x - tam / 2f).toInt(); topMargin = (y - tam / 2f).toInt() })
            item.translationX = cx - x; item.translationY = cy - y; item.scaleX = 0.3f; item.scaleY = 0.3f
            item.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(i * 30L).setDuration(220).start()
        }
        // Todo lo de atrás (incluido Asuna IA) queda borroso; solo el + y el abanico se ven nítidos
        desenfocar(true)
        raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
        botonMas.bringToFront()
        capa.animate().alpha(1f).setDuration(150).start()
        iconoMas.animate().rotation(45f).setDuration(180).start()
        abanico = capa
    }

    private lateinit var botonIA: BotonRGB
    private lateinit var botonSolicitudes: FrameLayout
    private var pila: PilaInstantaneas? = null
    private var pilaVacia = true
    private fun cargarInstantaneas() { if (Api.esLocal) return
        enFondo({ Api.get("/api/instantaneas").optJSONArray("recibidas") ?: JSONArray() }, {}) { CacheEstados.anticipar(applicationContext,it); pilaVacia = it.length() == 0; pila?.pintar(it) } }
    private fun desenfocar(si: Boolean) {
        for (boton in listOf(botonIA, botonSolicitudes)) {
            boton.animate().cancel()
            if(!si) boton.visibility = secciones.visibility
            boton.animate().alpha(if(si) 0f else 1f).setDuration(150).withEndAction {
                if(si) boton.visibility = View.INVISIBLE
            }.start()
        }
        // ✎ y 📷 de Estados también se esconden con el + abierto (como el de la IA)
        if (si) botonesEstado.visibility = View.GONE else if (pestana == 1) { botonesEstado.alpha = 1f; botonesEstado.visibility = View.VISIBLE }
        for (i in 0 until raiz.childCount) {
            val v = raiz.getChildAt(i)
            if (v === botonMas || v === abanico || v === botonIA || v === botonSolicitudes) continue
            if (android.os.Build.VERSION.SDK_INT >= 31 && !(getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice)
                v.setRenderEffect(if (si) android.graphics.RenderEffect.createBlurEffect(22f, 22f, android.graphics.Shader.TileMode.CLAMP) else null)
            else v.animate().alpha(if (si) 0.15f else 1f).setDuration(150).start()
        }
    }

    private fun cerrarAbanico() {
        val capa = abanico ?: return
        abanico = null
        iconoMas.animate().rotation(0f).setDuration(180).start()
        desenfocar(false)
        capa.animate().alpha(0f).setDuration(140).withEndAction { raiz.removeView(capa) }.start()
    }



    // ---------- ✅ Seleccionar chats (mantener presionado) ----------
    private var toquesBoveda = 0
    private var inicioBoveda = 0L
    private fun claveBoveda() = "boveda:" + Api.miId
    private fun chatsBoveda(): Set<String> = prefs.getStringSet(claveBoveda(), emptySet()).orEmpty()
    private fun toqueBoveda() {
        if (!Api.yo.optBoolean("creador")) return
        val ahora = android.os.SystemClock.elapsedRealtime()
        if (ahora - inicioBoveda > 650) { inicioBoveda = ahora; toquesBoveda = 0 }
        if (++toquesBoveda != 2) return
        toquesBoveda = 0
        val km = getSystemService(android.app.KeyguardManager::class.java)
        val intento = km.createConfirmDeviceCredentialIntent("Bóveda privada", "Introduce la clave del dispositivo")
        if (intento == null) Ui.aviso(this, "Configura primero un PIN o contraseña del dispositivo")
        else startActivityForResult(intento, 7319)
    }
    private fun usuariosBoveda(): Set<Int> {
        if (!Api.yo.optBoolean("creador")) return emptySet()
        val ocultos = chatsBoveda()
        return (0 until ultimosChats.length()).mapNotNull {
            val c = ultimosChats.getJSONObject(it)
            if (c.optInt("id").toString() in ocultos && c.optString("tipo") != "grupo")
                c.optJSONObject("otro")?.optInt("id")?.takeIf { id -> id > 0 }
            else null
        }.toSet()
    }

    private fun mostrarBoveda() {
        if (!Api.yo.optBoolean("creador")) return
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 12), Ui.dp(context, 16))
        }
        val ocultos = chatsBoveda()
        val usuarios = usuariosBoveda()
        var d: android.app.Dialog? = null
        fun titulo(t: String) {
            col.addView(Ui.texto(this, t, 12f, Ui.GRIS, true).apply {
                letterSpacing = 0.08f
                setPadding(0, Ui.dp(context, 16), 0, Ui.dp(context, 8))
            })
        }
        titulo("CONVERSACIONES PRIVADAS")
        if (ocultos.isEmpty()) col.addView(vacio("No hay chats ocultos"))
        for (i in 0 until ultimosChats.length()) {
            val c = ultimosChats.getJSONObject(i)
            val id = c.optInt("id")
            if (id.toString() !in ocultos) continue
            val otro = c.optJSONObject("otro")
            val nombre = c.optString("nombre").ifEmpty { otro?.optString("nombre").orEmpty() }
            val foto = otro?.optString("foto")?.ifEmpty { null }
            col.addView(tarjeta(nombre, foto, nombre, "Conversación protegida", "", 0) {
                d?.dismiss()
                if (Api.yo.optBoolean("creador")) {
                    permisoBoveda = Api.miId to id
                    startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", id))
                }
            }.apply {
                setOnLongClickListener {
                    Ui.confirmar(this@MainActivity, "Restaurar conversación", "El chat y sus estados volverán a aparecer fuera de la bóveda.", "Restaurar") {
                        prefs.edit().putStringSet(claveBoveda(), chatsBoveda() - id.toString()).apply()
                        d?.dismiss(); pintarLista(); pintarHistorias()
                    }
                    true
                }
            })
        }
        titulo("ESTADOS PRIVADOS")
        var cantidad = 0
        for (i in 0 until ultimasHistorias.length()) {
            val g = ultimasHistorias.getJSONObject(i)
            val u = g.optJSONObject("usuario") ?: continue
            if (g.optBoolean("mio") || u.optInt("id") !in usuarios) continue
            val est = g.optJSONArray("estados") ?: continue
            if (est.length() == 0) continue
            cantidad++
            val vistos = (0 until est.length()).count { est.getJSONObject(it).optBoolean("visto") }
            col.addView(filaEstado(u.optString("nombre"), u.optString("foto").ifEmpty { null }, u.optString("nombre"),
                Ui.haceCuanto(est.getJSONObject(est.length() - 1).optLong("creado")), est.length(), vistos) {
                d?.dismiss(); abrirHistoria(g)
            }.apply { background = vidrio(Ui.dp(context, 22).toFloat()) })
        }
        if (cantidad == 0) col.addView(vacio("No hay estados privados recientes"))
        d = Ui.dialogo(this, "Bóveda privada", ScrollView(this).apply { addView(col) }, "Cerrar", "Volver",
            alPrimario = {}, subtitulo = "Acceso protegido · Mantén pulsado un chat para restaurarlo", alto = 460)
    }

    private fun ids(clave: String): MutableSet<String> = (prefs.getStringSet(clave, emptySet()) ?: emptySet()).toMutableSet()

    private fun alternarSeleccion(id: Int) {
        if (!seleccion.add(id)) seleccion.remove(id)
        if (seleccion.isEmpty()) { salirSeleccion(); return }
        barraNormal.visibility = View.GONE; barraSel.visibility = View.VISIBLE
        cuentaSel.text = "${seleccion.size}"
        pintarLista()
    }

    private fun salirSeleccion() { seleccion.clear(); barraSel.visibility = View.GONE; barraNormal.visibility = View.VISIBLE; pintarLista() }

    private fun alternar(clave: String) {
        val s = ids(clave); val todos = seleccion.all { it.toString() in s }
        seleccion.forEach { if (todos) s.remove(it.toString()) else s.add(it.toString()) }
        prefs.edit().putStringSet(clave, s).apply()
        Ui.aviso(this, when (clave) { "fijados" -> if (todos) "Desfijado" else "📌 Fijado arriba"; "archivados" -> if (todos) "📤 Desarchivado" else "🗄️ Archivado"; else -> if (todos) "🔔 Notificaciones activadas" else "🔕 Silenciado" })
        salirSeleccion()
    }

    private fun marcarLeidos() {
        val lista = seleccion.toList(); salirSeleccion()
        enFondo({ lista.forEach { Api.post("/api/chats/$it/leido") } }) { cargarChats() }
    }

    private fun borrarSeleccion() {
        val elegidos = (0 until ultimosChats.length()).map { ultimosChats.getJSONObject(it) }.filter { it.optInt("id") in seleccion }
        val grupos = elegidos.count { it.optString("tipo") == "grupo" }
        AlertDialog.Builder(this).setMessage(if (grupos > 0) "¿Borrar ${elegidos.size} chat(s)? De los grupos vas a salir." else "¿Borrar ${elegidos.size} chat(s) de tu lista?")
            .setPositiveButton("Borrar") { _, _ ->
                val ocultos = ids("ocultos")
                elegidos.filter { it.optString("tipo") != "grupo" }.forEach { ocultos.add(it.optInt("id").toString() + ":" + System.currentTimeMillis()) }
                prefs.edit().putStringSet("ocultos", ocultos).apply()
                val salir = elegidos.filter { it.optString("tipo") == "grupo" }.map { it.optInt("id") }
                salirSeleccion()
                enFondo({ salir.forEach { Api.post("/api/chats/$it/salir") } }) { cargarChats() }
            }.setNegativeButton("Cancelar", null).show()
    }

    /** Un chat borrado vuelve a salir si llega un mensaje nuevo. */
    private fun oculto(c: JSONObject): Boolean {
        if (c.optInt("id").toString() in chatsBoveda()) return true
        val desde = ids("ocultos").firstOrNull { it.substringBefore(':') == c.optInt("id").toString() }?.substringAfter(':')?.toLongOrNull() ?: return false
        return (c.optJSONObject("ultimo")?.optLong("creado") ?: 0) <= desde
    }

    override fun onBackPressed() { when { seleccion.isNotEmpty() -> salirSeleccion(); abanico != null -> cerrarAbanico(); pestana == 4 -> if (!musica.cerrarVideo()) elegirPestana(0); verArchivados -> { verArchivados = false; pintarLista() }; else -> super.onBackPressed() } }

    private fun pintarChats(chats0: JSONArray, siVacio: String = "Todavía no tienes chats.\nToca + para escribirle a alguien o crear un grupo.") {
        lista.removeAllViews()
        val fijados = ids("fijados"); val callados = ids("silenciadosChats")
        val archivados = ids("archivados")
        val todos = (0 until chats0.length()).map { chats0.getJSONObject(it) }.filter { !oculto(it) }
        val enArchivo = todos.filter { it.optInt("id").toString() in archivados }
        val chats = todos.filter { (it.optInt("id").toString() in archivados) == verArchivados }
            .sortedByDescending { it.optInt("id").toString() in fijados }
        // 🗄️ Fila de Archivados (o volver)
        if (verArchivados) lista.addView(Ui.fila(this).apply {
            setPadding(Ui.dp(context, 6), Ui.dp(context, 4), 0, Ui.dp(context, 12))
            addView(Ui.icono(context, R.drawable.ic_atras, Color.WHITE, 22))
            addView(Ui.texto(context, "Archivados", 18f, Color.WHITE, true).apply { setPadding(Ui.dp(context, 10), 0, 0, 0) })
            setOnClickListener { verArchivados = false; pintarLista() }
        }) else if (enArchivo.isNotEmpty()) lista.addView(Ui.fila(this).apply {
            setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 14))
            addView(Ui.icono(context, R.drawable.ic_archivo, 0xFFCCCCCC.toInt(), 22))
            addView(Ui.texto(context, "Archivados", 15f, 0xFFDDDDDD.toInt(), true).apply { setPadding(Ui.dp(context, 14), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            val sinLeer = enArchivo.sumOf { it.optInt("sinLeer") }
            addView(Ui.texto(context, if (sinLeer > 0) "$sinLeer" else "${enArchivo.size}", 13f, 0xFFCCCCCC.toInt()))
            setOnClickListener { verArchivados = true; pintarLista() }
        })
        if (chats.isEmpty()) lista.addView(vacio(if (verArchivados) "No tienes chats archivados." else siVacio))
        for (c in chats) {
            val u = c.optJSONObject("ultimo")?.takeIf { it.optInt("id") > AccionesChat.vaciadoHasta(this, c.optInt("id")) || AccionesChat.vaciadoHasta(this, c.optInt("id")) == 0 }
            val vista: CharSequence = if(Acceso.protegido(c.optInt("id"))) "🔒 Chat protegido" else if (u == null) "" else {
                val mio = u.optJSONObject("de")?.optInt("id") == Api.miId
                val leido = mio && u.optInt("id") > 0 && u.optInt("id") <= c.optInt("leidoPorTodos")
                val marca = if (mio) (if (u.optInt("id") <= maxOf(c.optInt("leidoPorTodos"), c.optInt("entregadoPorTodos"))) "✓✓ " else "✓ ") else ""
                val quien = if (c.optString("tipo") == "grupo" && !mio && u.optJSONObject("de") != null) u.getJSONObject("de").optString("nombre") + ": " else ""
                // ✓✓ pegaditos, como WhatsApp
                android.text.SpannableStringBuilder(marca + quien + resumen(u)).apply {
                    if (marca.startsWith("✓✓")) setSpan(Ui.Pegado(), 0, 2, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (marca.isNotEmpty()) setSpan(android.text.style.ForegroundColorSpan(if (leido) Estilo.chulito(this@MainActivity).color else GRIS_FILA), 0, marca.trimEnd().length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            val id = c.optInt("id")
            val t = tarjeta(c.optString("nombre"), c.optString("foto").ifEmpty { null },
                android.text.SpannableStringBuilder(Ui.conInsignia(this, c.optString("nombre"), c.optJSONObject("otro")?.takeIf { c.optString("tipo") != "grupo" }, 15.5f)).apply { c.optJSONObject("racha")?.takeIf { it.optBoolean("activa") }?.let { append(" 🔥 ${it.optInt("dias")}") } }, vista,
                (u?.let { Ui.horaCorta(it.optLong("creado")) } ?: ""), if (u == null && AccionesChat.vaciadoHasta(this, c.optInt("id")) > 0) 0 else c.optInt("sinLeer"),
                c.optJSONObject("otro")?.takeIf { c.optString("tipo") != "grupo" }?.optBoolean("enLinea"), fijado = id.toString() in fijados, callado = id.toString() in callados) {
                if (seleccion.isNotEmpty()) alternarSeleccion(id)
                else startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", id)) }
            t.setOnLongClickListener { alternarSeleccion(id); true }
            if (id in seleccion) t.setBackgroundColor(0xFF1F1F1F.toInt())
            lista.addView(t)
        }
    }

    /** 💭 Fila de notas como Instagram (aparte de los estados): mi nota primero y luego la gente de mis chats. */
    private fun pintarHistorias(@Suppress("UNUSED_PARAMETER") grupos: JSONArray = ultimasHistorias) {
        historias.removeAllViews()
        val yo = Api.yo
        val mia = yo.takeIf { !it.isNull("nota") }?.optString("nota")
        historias.addView(notaCirculo(yo.optString("nombre"), yo.optString("foto").ifEmpty { null }, mia, "Tu nota", true, musica = yo.optJSONObject("notaMusica")) { editarNota() })
        // 📸 Instantáneas al lado de "Tu nota" (misma altura que las notas)
        pila?.let { p ->
            (p.parent as? android.view.ViewGroup)?.removeView(p)
            historias.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false; clipToPadding = false
                addView(FrameLayout(context).apply { clipChildren = false; clipToPadding = false; setPadding(0, Ui.dp(context, 2), 0, 0)
                    addView(p, FrameLayout.LayoutParams(Ui.dp(context, 56), Ui.dp(context, 76), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)) },
                    LinearLayout.LayoutParams(-1, Ui.dp(context, 78)))
                addView(Ui.texto(context, "Instantáneas", 12f, 0xFFCCCCCC.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
                layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 84), -2).apply { rightMargin = Ui.dp(context, 4) }
            })
        }
        val vistos = mutableSetOf<Int>()
        for (i in 0 until ultimosChats.length()) {
            val c = ultimosChats.getJSONObject(i)
            if (c.optInt("id").toString() in chatsBoveda()) continue
            val o = c.optJSONObject("otro") ?: continue
            if (c.optString("tipo") == "grupo" || (o.isNull("nota") && inst(o) == null) || !vistos.add(o.optInt("id"))) continue
            historias.addView(notaCirculo(o.optString("nombre"), o.optString("foto").ifEmpty { null }, o.optString("nota").takeIf { !o.isNull("nota") }, o.optString("nombre").substringBefore(' '), false, musica = o.optJSONObject("notaMusica"), chatNota = c.optInt("id"), duenoNota = o.optInt("id"), notaCreado = o.optLong("notaCreado")) {
                // Tocar la foto de alguien con nota abre su nota (como Instagram); sin nota, abre el chat
                if (!o.isNull("nota")) reaccionNota(c.optInt("id"), o.optInt("id"), o.optString("nombre"), o.optString("nota"), o.optJSONObject("notaMusica"), o.optString("foto").ifEmpty { null }, o.optLong("notaCreado"))
                else startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", c.optInt("id"))) })
        }
    }

    /** Círculo con la burbuja de pensamiento encima (estilo Instagram). */
    private fun inst(u: JSONObject) = u.optString("instantanea").takeIf { !u.isNull("instantanea") && it.isNotEmpty() }

    private val instVistas get() = getSharedPreferences("asunachat_inst", MODE_PRIVATE)
    private fun notaCirculo(nombre: String, foto: String?, nota: String?, etiqueta: String, mio: Boolean, instantaneaOrig: String? = null, musica: JSONObject? = null, chatNota: Int = 0, duenoNota: Int = 0, notaCreado: Long = 0L, accion: () -> Unit): View {
        // 📸 Una instantánea ajena se borra después de verla una vez (como en Instagram)
        val instantanea = instantaneaOrig?.takeIf { mio || !instVistas.contains(it) }
        val ancho = Ui.dp(this, 84)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { accion() }
            layoutParams = LinearLayout.LayoutParams(ancho, -2).apply { rightMargin = Ui.dp(context, 4) }
        }
        val marco = FrameLayout(this).apply { clipChildren = false; clipToPadding = false; setPadding(0, Ui.dp(context, 16), 0, 0) }
        marco.addView(Ui.avatar(this, 62, nombre, foto), FrameLayout.LayoutParams(Ui.dp(this, 62), Ui.dp(this, 62), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        // Burbuja de pensamiento: globo + dos puntitos que bajan hacia la foto
        val globo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        // 🎵 Nota con canción: sale el nombre de la canción y, al tocar la burbuja, suena con su letra
        val textoNota = if (musica != null) "🎵 " + musica.optString("titulo") + (nota?.takeIf { it != "🎵" }?.let { "\n$it" } ?: "") else nota
        globo.addView(Ui.texto(this, textoNota ?: if (mio) "Comparte una nota" else "", 11f, if (textoNota == null) 0xFFBBBBBB.toInt() else Color.WHITE).apply {
            if (!mio && chatNota > 0) setOnClickListener { reaccionNota(chatNota, duenoNota, nombre, nota, musica, foto, notaCreado) }
            else if (mio) setOnClickListener { editarNota() }
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; maxWidth = ancho - Ui.dp(context, 4); gravity = Gravity.CENTER
            background = Ui.fondo(0xFF2C2C2E.toInt(), Ui.dp(context, 14).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x22FFFFFF) }
            setPadding(Ui.dp(context, 9), Ui.dp(context, 5), Ui.dp(context, 9), Ui.dp(context, 5)); elevation = 3f
        }, LinearLayout.LayoutParams(-2, -2))   // ancho según el texto (antes quedaba del ancho de los puntitos)
        globo.addView(View(this).apply { background = Ui.fondo(0xFF2C2C2E.toInt(), Ui.dp(context, 4).toFloat()) },
            LinearLayout.LayoutParams(Ui.dp(this, 8), Ui.dp(this, 8)).apply { leftMargin = Ui.dp(this@MainActivity, 16); topMargin = -Ui.dp(this@MainActivity, 2) })
        globo.addView(View(this).apply { background = Ui.fondo(0xFF2C2C2E.toInt(), Ui.dp(context, 2).toFloat()) },
            LinearLayout.LayoutParams(Ui.dp(this, 4), Ui.dp(this, 4)).apply { leftMargin = Ui.dp(this@MainActivity, 13) })
        if ((nota != null || mio) && instantanea == null) marco.addView(globo, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        // 📸 Instantánea: fotito inclinada encima de la nota (como Instagram)
        if (instantanea != null) marco.addView(FrameLayout(this).apply {
            // Marco blanco fijo 3:4 (no se deforma) y la foto recortada adentro
            rotation = if (mio) -6f else 6f; elevation = 6f
            background = Ui.fondo(Color.WHITE, Ui.dp(context, 8).toFloat()); setPadding(Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2))
            addView(android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF222224.toInt())
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 6).toFloat()) } }
                clipToOutline = true
                Imagenes.poner(this, instantanea, 300) }, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener {
                if (!mio) { instVistas.edit().putBoolean(instantanea, true).apply(); postDelayed({ pintarHistorias(ultimasHistorias) }, 600) }
                startActivity(Intent(this@MainActivity, FotoActivity::class.java).putExtra("foto", instantanea)) }
        }, FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 52), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = -Ui.dp(this@MainActivity, 8) })
        if (mio) marco.addView(Ui.texto(this, "+", 14f, Ui.NEGRO, true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(context, 10).toFloat()).apply { setStroke(Ui.dp(context, 2), 0xFF111114.toInt()) }
        }, FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20), Gravity.BOTTOM or Gravity.END).apply { rightMargin = Ui.dp(this@MainActivity, 10) })
        col.addView(marco, LinearLayout.LayoutParams(-1, -2))
        col.addView(Ui.texto(this, etiqueta, 12f, 0xFFCCCCCC.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, 0) },
            LinearLayout.LayoutParams(-1, -2))
        return col
    }

    /** cola = personas de la misma sección; al terminar una se pasa sola a la siguiente. */
    private fun abrirHistoria(g: JSONObject, cola: List<JSONObject> = listOf(g)) {
        EstadoActivity.grupo = g; EstadoActivity.cola = cola
        startActivity(Intent(this, EstadoActivity::class.java))
    }

    private fun circulo(nombre: String, foto: String?, etiqueta: String, anillo: Int, conMas: Boolean = false, alMas: (() -> Unit)? = null, accion: () -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(context, 6), 0, Ui.dp(context, 6), 0); setOnClickListener { accion() }
        }
        val marco = FrameLayout(this)
        val aro = FrameLayout(this).apply {
            background = Ui.fondo(Color.TRANSPARENT, Ui.dp(context, 36).toFloat()).apply { if (anillo != 0) setStroke(Ui.dp(context, 2), anillo) }
            setPadding(Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4))
            addView(Ui.avatar(context, 60, nombre, foto))
        }
        marco.addView(aro)
        if (conMas) marco.addView(Ui.texto(this, "+", 16f, Ui.NEGRO, true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(Ui.ROSA, Ui.dp(context, 11).toFloat()).apply { setStroke(Ui.dp(context, 2), Ui.PANEL) }
            setOnClickListener { alMas?.invoke() }
        }, FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.BOTTOM or Gravity.END))
        col.addView(marco)
        col.addView(Ui.texto(this, etiqueta, 12f, Ui.TEXTO).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = Ui.dp(context, 70); gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, 0)
        })
        return col
    }

    /** 💭 Burbuja blanca de la nota (sale encima de la foto). */
    private fun burbujaNota(t: String, tam: Float, ancho: Int) = Ui.texto(this, t, tam, Ui.NEGRO, true).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = Ui.dp(context, ancho); gravity = Gravity.CENTER; elevation = 4f
        background = Ui.fondo(Color.WHITE, Ui.dp(context, 10).toFloat()); setPadding(Ui.dp(context, 7), Ui.dp(context, 3), Ui.dp(context, 7), Ui.dp(context, 3))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = -Ui.dp(context, 5) }
    }

    /** 💭 Ver una nota (como Instagram): ventanita en el medio con la foto, la burbuja con la canción,
     *  barritas que se mueven mientras suena, la letra, reacciones y "Responder…" con botón de enviar.
     *  Si es MI nota se ve igual que la ven los demás, solo con "Editar texto" y "Editar música". */
    private fun reaccionNota(chatId: Int, dueno: Int, nombre: String, nota: String?, musica: JSONObject?, foto: String? = null, creado: Long = 0L, mio: Boolean = false) {
        val d = android.app.Dialog(this)
        val ruta = "/api/notas/$dueno/actividad"
        val referencia = musica?.optString("titulo") ?: nota.orEmpty()
        val dp = { v: Int -> Ui.dp(this, v) }
        val hoja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.fondo(0xFF1C1C1E.toInt(), dp(22).toFloat()).apply { setStroke(1, 0xFF2C2C2E.toInt()) }
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        // Nombre · hace cuánto
        val horas = if (creado > 0) ((System.currentTimeMillis() - creado) / 3_600_000L) else -1L
        val hace = when { horas < 0 -> ""; horas < 1 -> " · ahora"; else -> " · ${horas} h" }
        hoja.addView(Ui.texto(this, (if (mio) "Tu nota" else nombre.substringBefore(' ')) + hace, 13f, 0xFFCCCCCC.toInt(), true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        // Foto pequeña + burbuja (roja si tiene canción)
        val filaNota = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        filaNota.addView(Ui.avatar(this, 40, nombre, foto), LinearLayout.LayoutParams(dp(40), dp(40)))
        val marcoBurbuja = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        val burbuja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.fondo(if (musica != null) 0xFFE5262B.toInt() else 0xFF2C2C2E.toInt(), dp(18).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        // 🎚️ Barritas que se mueven mientras suena la canción
        val barras = mutableListOf<View>()
        val animaciones = mutableListOf<android.animation.ValueAnimator>()
        if (musica != null) {
            val filaCancion = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            // 💿 Disquito con la portada que gira mientras suena (en vez de barritas)
            val disco = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                background = Ui.fondo(0xFF111111.toInt(), dp(9).toFloat()).apply { setStroke(dp(2), 0xFF111111.toInt()) }
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true }
            Musica.portada(musica.optString("portada"), disco)
            barras.add(disco)
            filaCancion.addView(disco, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(6) })
            filaCancion.addView(Ui.texto(this, musica.optString("titulo") + musica.optString("artista").takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty(),
                12f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            burbuja.addView(filaCancion)
        }
        nota?.takeIf { it.isNotEmpty() && it != "🎵" }?.let { burbuja.addView(Ui.texto(this, it, 13f, Color.WHITE, musica == null).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }) }
        marcoBurbuja.addView(burbuja, FrameLayout.LayoutParams(-2, -2))
        val corazon = Ui.texto(this, "", 15f).apply { visibility = View.GONE }
        marcoBurbuja.addView(corazon, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = -dp(8) })
        filaNota.addView(marcoBurbuja, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        hoja.addView(filaNota, LinearLayout.LayoutParams(-1, -2))
        // 🎶 Letra al ritmo (sin la tarjeta grande) y la música suena sola
        val tarjeta = musica?.let { TarjetaMusica(this, it, conLetra = false).apply { visibility = View.GONE; getChildAt(0)?.visibility = View.GONE
            // La letra solo ocupa espacio cuando ya hay letra (antes dejaba un hueco grande vacío)
            for (i in 1 until childCount) (getChildAt(i) as? TextView)?.let { t -> t.textSize = if (i == 1) 15f else 12f
                t.setPadding(dp(8), if (i == 1) dp(8) else dp(2), dp(8), 0); t.visibility = View.GONE
                t.addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(e: android.text.Editable?) { t.visibility = if (e.isNullOrBlank()) View.GONE else View.VISIBLE }
                    override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {} }) } } }
        tarjeta?.let { hoja.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }) }
        fun moverBarras() { barras.forEach { v -> animaciones.add(android.animation.ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 2400L; interpolator = android.view.animation.LinearInterpolator(); repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { v.rotation = it.animatedValue as Float }; start() }) } }

        if (mio) {
            // ✏️ Mi nota: solo editar el texto o la música
            val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fila.addView(Ui.boton(this, "✏️ Editar texto", false) { d.dismiss(); editarTextoNota() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
            fila.addView(Ui.boton(this, "🎵 Editar música", false) { d.dismiss(); editarMusicaNota() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
            hoja.addView(fila, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        } else {
            var actual = ""
            var ocupado = true
            fun pintar(r: JSONObject) {
                actual = if (r.isNull("reaccion")) "" else r.optString("reaccion")
                corazon.text = actual; corazon.visibility = if (actual.isEmpty()) View.GONE else View.VISIBLE
            }
            fun enviar(e: String) {
                if (ocupado) return
                ocupado = true
                enFondo({ try { Api.post(ruta, "emoji" to if (actual == e) "" else e) } catch (ex: Exception) { JSONObject().put("errorLocal", true) } }) { r ->
                    ocupado = false
                    if (r.optBoolean("errorLocal")) Ui.aviso(this, "No se pudo guardar la reacción") else pintar(r)
                }
            }
            // Reacciones arriba de la barra de responder
            val filaRe = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (e in listOf("❤️", "💞", "😂", "😞", "🔥", "+")) filaRe.addView(Ui.texto(this, e, if (e == "+") 17f else 19f, 0xFFAAAAAA.toInt()).apply {
                gravity = Gravity.CENTER; setOnClickListener { if (e == "+") elegirEmojiNota { enviar(it) } else enviar(e) } }, LinearLayout.LayoutParams(0, dp(36), 1f))
            hoja.addView(filaRe, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            // Barra de responder con botón de enviar
            val caja = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.fondo(0xFF2C2C2E.toInt(), dp(18).toFloat()); setPadding(dp(12), 0, dp(3), 0) }
            val respuesta = android.widget.EditText(this).apply {
                hint = "Responder a ${nombre.substringBefore(' ')}…"; setHintTextColor(0xFF999999.toInt()); setTextColor(Color.WHITE); textSize = 13f
                background = null; maxLines = 1; setPadding(0, dp(6), 0, dp(6)); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            }
            fun responder() {
                val t = respuesta.text.toString().trim()
                if (t.isEmpty()) return
                respuesta.setText("")
                enFondo({ try { Api.post("/api/chats/$chatId/mensajes", "texto" to "↪ $referencia\n$t"); true } catch (ex: Exception) { false } }) { ok ->
                    Ui.aviso(this, if (ok) "Respuesta enviada" else "No se pudo enviar") }
            }
            respuesta.setOnEditorActionListener { _, _, _ -> responder(); true }
            caja.addView(respuesta, LinearLayout.LayoutParams(0, -2, 1f))
            caja.addView(Ui.texto(this, "➤", 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER
                background = Ui.fondo(0xFFE5262B.toInt(), dp(14).toFloat()); setOnClickListener { responder() } }, LinearLayout.LayoutParams(dp(28), dp(28)))
            hoja.addView(caja, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            // Se registra la vista y se lee mi reacción
            enFondo({ try { Api.post(ruta) } catch (ex: Exception) { JSONObject().put("errorLocal", true) } }) { r ->
                ocupado = false
                if (!r.optBoolean("errorLocal")) pintar(r)
            }
        }
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(hoja)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout((resources.displayMetrics.widthPixels * 0.80f).toInt(), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER); setDimAmount(0.45f)
            // 🌫️ Lo de atrás se pone borroso (Android 12 o más nuevo)
            if (android.os.Build.VERSION.SDK_INT >= 31) { addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND); attributes = attributes.apply { blurBehindRadius = dp(18) } }
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        d.setOnDismissListener { tarjeta?.parar(); animaciones.forEach { it.cancel() } }
        d.show()
        tarjeta?.iniciar { suena -> if (suena) runOnUiThread { if (d.isShowing) moverBarras() } }
    }

    /** Guardar mi nota con texto y canción. */
    private fun guardarNota(t: String, cancion: JSONObject?) = enFondo({ Api.post("/api/yo/nota", "nota" to t, "musica" to (if (t.isEmpty() && cancion == null) null else cancion)).getJSONObject("yo") }) {
        Api.yo = it; Ui.aviso(this, if (t.isEmpty() && cancion == null) "Nota quitada" else "💭 Nota publicada"); pintarHistorias(ultimasHistorias) }

    private fun editarTextoNota() {
        val col = Ui.columna(this)
        val actual = Api.yo.takeIf { !it.isNull("nota") }?.optString("nota")?.takeIf { it != "🎵" } ?: ""
        val campo = Ui.campo(this, "¿Qué estás pensando? (máx. 60)").apply { setText(actual); textSize = 18f; filters = arrayOf(android.text.InputFilter.LengthFilter(60)) }
        col.addView(campo)
        Ui.dialogo(this, "✏️ Editar texto", col, "Guardar", alPrimario = { guardarNota(campo.text.toString().trim(), Api.yo.optJSONObject("notaMusica")) })
    }

    private fun editarMusicaNota() {
        val texto = Api.yo.takeIf { !it.isNull("nota") }?.optString("nota")?.takeIf { it != "🎵" } ?: ""
        Musica.elegir(this, parte = true) { m -> guardarNota(texto, m) }
    }

    /** 🎧 Escuchar la canción de una nota, con la letra al ritmo. */
    private fun escuchar(m: JSONObject, nombre: String) {
        val t = TarjetaMusica(this, m).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 14)) }
        val d = Ui.dialogo(this, "🎵 Nota de ${nombre.substringBefore(' ')}", t, null, "Cerrar")
        d.setOnDismissListener { t.parar() }
        t.iniciar()
    }

    private fun elegirEmojiNota(elegido: (String) -> Unit) {
        val col = Ui.columna(this)
        val grupos = Emojis.grupos(this)
        val tabs = Ui.fila(this)
        val grid = android.widget.GridLayout(this).apply { columnCount = 7 }
        val scroll = android.widget.ScrollView(this).apply { addView(grid) }
        var d: android.app.Dialog? = null
        fun llenar(lista: List<String>) {
            grid.removeAllViews()
            for (e in lista) grid.addView(Ui.texto(this, e, 25f).apply {
                gravity = Gravity.CENTER
                setOnClickListener { Emojis.usar(this@MainActivity, e); d?.dismiss(); elegido(e) }
            }, android.widget.GridLayout.LayoutParams().apply { width = Ui.dp(this@MainActivity, 37); height = Ui.dp(this@MainActivity, 46) })
            scroll.scrollTo(0, 0)
        }
        val barra = android.widget.HorizontalScrollView(this).apply { addView(tabs) }
        for (g in grupos) tabs.addView(Ui.texto(this, g.icono, 23f).apply {
            gravity = Gravity.CENTER; setOnClickListener { llenar(g.emojis) }
        }, LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 44)))
        col.addView(barra)
        col.addView(scroll, LinearLayout.LayoutParams(-1, Ui.dp(this, 250)))
        grupos.firstOrNull()?.let { llenar(it.emojis) }
        d = Ui.dialogo(this, "Elegir emoji", col, null, "Cerrar")
    }

    private fun actividadNota() {
        enFondo({ Api.get("/api/yo/nota/actividad") }) { r ->
            val vistos = r.optJSONArray("vistos") ?: org.json.JSONArray()
            val col = Ui.columna(this)
            val total = (0 until vistos.length()).count { !vistos.getJSONObject(it).isNull("reaccion") }
            col.addView(Ui.texto(this, "${vistos.length()} vistas  ·  $total reacciones", 17f, Color.WHITE, true))
            val lista = Ui.columna(this)
            for (i in 0 until vistos.length()) {
                val u = vistos.getJSONObject(i)
                val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
                fila.addView(Ui.avatar(this, 40, u.optString("nombre"), u.optString("foto").takeIf { !u.isNull("foto") }))
                fila.addView(Ui.texto(this, u.optString("nombre"), 15f, Color.WHITE), LinearLayout.LayoutParams(0, -2, 1f))
                fila.addView(Ui.texto(this, if (u.isNull("reaccion")) "Visto" else u.optString("reaccion"), 18f, Ui.GRIS))
                lista.addView(fila)
            }
            if (vistos.length() == 0) lista.addView(Ui.texto(this, "Todavía no hay vistas", 14f, Ui.GRIS))
            col.addView(android.widget.ScrollView(this).apply { addView(lista) }, LinearLayout.LayoutParams(-1, Ui.dp(this, 240)))
            Ui.dialogo(this, "Actividad de tu nota", col, null, "Cerrar")
        }
    }

    /** 💭 Poner o quitar mi nota (dura 24 h, la ven mis chats encima de mi foto). */
    private fun editarNota() {
        val y = Api.yo
        if (!y.isNull("nota") || y.optJSONObject("notaMusica") != null) {
            reaccionNota(0, y.optInt("id"), y.optString("nombre"), y.optString("nota").takeIf { !y.isNull("nota") }, y.optJSONObject("notaMusica"),
                y.optString("foto").ifEmpty { null }, y.optLong("notaCreado"), mio = true)
            return
        }
        val col = Ui.columna(this)
        val actual = Api.yo.takeIf { !it.isNull("nota") }?.optString("nota")?.takeIf { it != "🎵" } ?: ""
        val campo = Ui.campo(this, "¿Qué estás pensando? (máx. 60)").apply {
            setText(actual); filters = arrayOf(android.text.InputFilter.LengthFilter(60)) }
        col.addView(Ui.texto(this, "Sale encima de tu foto en los chats de los demás durante 24 h.", 13f, Ui.GRIS).apply { setPadding(0, 0, 0, Ui.dp(context, 10)) })
        col.addView(campo)
        var cancion: JSONObject? = Api.yo.optJSONObject("notaMusica")
        val botonCancion = Ui.boton(this, "", false) { }
        fun pintarCancion() { botonCancion.text = cancion?.let { "🎵 ${it.optString("titulo")} · quitar" } ?: "🎵 Agregar una canción" }
        botonCancion.setOnClickListener {
            if (cancion != null) { cancion = null; pintarCancion() }
            else Musica.elegir(this, parte = true) { m -> cancion = m; pintarCancion() } }
        pintarCancion()
        col.addView(botonCancion, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 10) })
        fun guardar(t: String) = enFondo({ Api.post("/api/yo/nota", "nota" to t, "musica" to (if (t.isEmpty() && cancion == null) null else cancion)).getJSONObject("yo") }) {
            Api.yo = it; Ui.aviso(this, if (t.isEmpty() && cancion == null) "Nota quitada" else "💭 Nota publicada"); pintarHistorias(ultimasHistorias) }
        var dialogo: android.app.Dialog? = null
        campo.textSize = 18f
        if (!Api.yo.isNull("nota")) col.addView(Ui.boton(this, "Ver vistas y reacciones", false) { dialogo?.dismiss(); actividadNota() })
        if (actual.isNotEmpty() || cancion != null) col.addView(Ui.boton(this, "Quitar nota", false) { dialogo?.dismiss(); cancion = null; guardar("") }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 10) })
        dialogo = Ui.dialogo(this, "💭 Tu nota", col, "Compartir", alPrimario = { guardar(campo.text.toString().trim()) })
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7319) { if (res == RESULT_OK && Api.yo.optBoolean("creador")) mostrarBoveda(); return }
        if (req == 7104) { if (res == RESULT_OK && data != null) musica.importar(data); return }
        if (req != 31 || res != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        Ui.aviso(this, "Subiendo instantánea…")
        enFondo({ val b = Ui.fotoEnBase64(this, uri, 1440) ?: throw Api.Error(0, "No pude leer esa foto")
            Api.post("/api/yo/instantanea", "foto" to b).getJSONObject("yo") }) {
            Api.yo = it; Ui.aviso(this, "📸 Instantánea publicada"); pintarHistorias(ultimasHistorias) }
    }

    private fun vacio(t: String) = Ui.texto(this, t, 15f, 0xFFBBBBBB.toInt()).apply { gravity = Gravity.CENTER; setPadding(Ui.dp(context, 30), Ui.dp(context, 60), Ui.dp(context, 30), 0) }

    private fun actualizarSolicitudes() {
        if (!::contadorSolicitudes.isInitialized) return
        val consulta = ++consultaSolicitudes
        enFondo({ Api.get("/api/solicitudes-mensaje").getJSONArray("solicitudes").length() }) { pendientes ->
            if (consulta == consultaSolicitudes && !isFinishing && !isDestroyed) {
                contadorSolicitudes.text = if (pendientes > 99) "99+" else pendientes.toString()
                contadorSolicitudes.visibility = if (pendientes > 0) View.VISIBLE else View.GONE
            }
        }
    }

    private fun menuNuevo() {
        enFondo({ Api.get("/api/solicitudes-mensaje").getJSONArray("solicitudes").length() }) { pendientes ->
            Ui.hojaCirculos(this, listOf(
        Triple(R.drawable.ic_chat, "Descubrir personas") { nuevoChat() },
        Triple(R.drawable.ic_chat, (if (pendientes > 0) "Solicitudes ($pendientes)" else "Solicitudes de mensajes")) { solicitudesMensajes() },
        Triple(R.drawable.ic_grupo, "Nuevo grupo") { nuevoGrupo() },
        Triple(R.drawable.ic_link, "Unirme con enlace") { unirse() },
        Triple(R.drawable.ic_compartir, "Invitar amigos") { Extras.invitar(this) }))
        }
    }

    // 📇 Contactos del celular que tienen AsunaChat (como WhatsApp). Solo se manda al servidor una huella
    //    (SHA-256 de los últimos 10 dígitos) de cada número, nunca los números ni los nombres.
    private var agregandoContacto = false
    private fun contactosCelular() {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 84); return
        }
        val res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val agregar = Ui.texto(this, "➕ Agregar contacto", 16f, Color.WHITE, true).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 12)) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(agregar)
            addView(Ui.texto(context, "📇 Tus contactos", 14f, Ui.GRIS, true).apply { setPadding(0, 0, 0, Ui.dp(context, 4)) }); addView(res) }
        res.addView(Ui.texto(this, "Buscando tus contactos…", 14f, Ui.GRIS))
        val scroll = android.widget.ScrollView(this).apply { addView(col) }
        val d = Ui.dialogo(this, "✉️ Nuevo mensaje", scroll, "Invitar amigos", "Cerrar",
            alPrimario = { invitar() }, subtitulo = "Tus contactos y toda la gente de Asuna Chat", alto = 380)
        // 👥 Debajo de la agenda: todas las personas con cuenta, con buscador y "Ver más"
        val idsAgenda = HashSet<Int>()
        col.addView(Ui.texto(this, "👥 Todas las personas en AsunaChat", 14f, Ui.GRIS, true).apply { setPadding(0, Ui.dp(context, 18), 0, Ui.dp(context, 6)) })
        todasLasPersonas(col, idsAgenda) { d.dismiss() }
        // Al volver de guardar el contacto se abre de nuevo la lista (ya con la persona nueva)
        agregar.setOnClickListener { d.dismiss(); agregandoContacto = true
            try { startActivity(Intent(Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI)) } catch (_: Exception) { agregandoContacto = false; Ui.aviso(this, "No se pudo abrir Contactos") } }
        enFondo({
            val nombres = HashMap<String, String>()   // huella -> nombre como lo tienes guardado
            val sha = java.security.MessageDigest.getInstance("SHA-256")
            fun huella(d: String) = sha.digest(d.takeLast(10).toByteArray()).joinToString("") { "%02x".format(it) }
            // País del celular (SIM, red o idioma) para completar los números guardados sin código de país,
            // ej. "987 654 321" en Perú -> +51987654321. Así coinciden con el número de la cuenta.
            val pais = try { (getSystemService(TELEPHONY_SERVICE) as android.telephony.TelephonyManager).let { t -> t.simCountryIso.ifBlank { t.networkCountryIso } } } catch (_: Exception) { "" }
                .ifBlank { java.util.Locale.getDefault().country }.uppercase()
            contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER, android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    android.provider.ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER), null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val crudo = cur.getString(0) ?: ""
                    val digitos = crudo.filter { it.isDigit() }
                    if (digitos.length < 7) continue
                    val nombre = cur.getString(1) ?: ""
                    // Se prueban las formas del mismo número (tal cual, la que guarda Android y la completada con el país);
                    // solo viajan las huellas, nunca el número.
                    val e164 = cur.getString(2)?.ifBlank { null }
                        ?: (if (pais.length == 2) try { android.telephony.PhoneNumberUtils.formatNumberToE164(crudo, pais) } catch (_: Exception) { null } else null)
                    for (d in listOfNotNull(digitos, e164?.filter { it.isDigit() }).distinct())
                        if (d.length >= 7) nombres.putIfAbsent(huella(d), nombre)
                }
            }
            // Si el servidor todavía no tiene esta función (404) se muestra un aviso en vez de quedarse "Buscando…"
            // Se pide por partes (el servidor acepta hasta 3000 huellas por consulta) para que salgan todos
            var aviso: String? = null
            val us = org.json.JSONArray(); val vistos = HashSet<Int>()
            for (parte in nombres.keys.chunked(3000)) {
                val r = try { Api.post("/api/agenda", "huellas" to org.json.JSONArray(parte)).getJSONArray("usuarios") }
                    catch (e: Api.Error) { aviso = when (e.codigo) { 404 -> "El servidor todavía no tiene esta función. Pronto estará lista."; 429 -> "Abriste esta lista muchas veces. Intenta en un rato."; else -> throw e }; break }
                for (i in 0 until r.length()) r.getJSONObject(i).let { if (vistos.add(it.optInt("id"))) us.put(it) }
            }
            Triple(nombres, us, aviso)
        }) { (nombres, us, aviso) ->
            res.removeAllViews()
            if (aviso != null && us.length() == 0) { res.addView(Ui.texto(this, aviso, 14f, Ui.GRIS)); return@enFondo }
            if (us.length() == 0) res.addView(Ui.texto(this, "Ninguno de tus contactos tiene AsunaChat todavía. ¡Invítalos!", 14f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 12), 0, 0) })
            for (i in 0 until us.length()) {
                val u = us.getJSONObject(i)
                idsAgenda.add(u.optInt("id"))
                res.addView(filaPersona(u, nombres[u.optString("huella")]?.ifBlank { null } ?: u.optString("nombre")) { d.dismiss() })
            }
        }
    }

    /** 👥 Lista de toda la gente de AsunaChat (por páginas de 30) con buscador. Se agrega dentro de [col].
     *  Quien ya salió en tu agenda ([idsAgenda]) no se repite. */
    private fun todasLasPersonas(col: LinearLayout, idsAgenda: Set<Int>, cerrar: () -> Unit) {
        val buscar = Ui.campo(this, "Buscar nombre o usuario")
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val masBtn = Ui.boton(this, "Ver más", false) {}.apply { visibility = View.GONE }
        col.addView(buscar); col.addView(lista); col.addView(masBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 8) })
        var consulta = ""; var offset = 0; var cargando = false
        fun cargar(t: String, reiniciar: Boolean) {
            if (reiniciar) { consulta = t; offset = 0; lista.removeAllViews(); lista.addView(Ui.texto(this, "Cargando…", 14f, Ui.GRIS)); masBtn.visibility = View.GONE }
            else if (cargando) return
            cargando = true
            val desde = offset
            enFondo({ try { Api.get("/api/descubrir?limite=30&offset=$desde&q=" + java.net.URLEncoder.encode(t, "UTF-8")) } catch (e: Exception) { if (e is Api.Error && e.codigo == 401) throw e; null } }) { r ->
                cargando = false
                if (consulta != t || offset != desde) return@enFondo   // llegó tarde: ya se buscó otra cosa
                if (r == null) { if (desde == 0) { lista.removeAllViews(); lista.addView(Ui.texto(this, "No se pudo cargar la lista. Toca «Ver más» para reintentar.", 14f, Ui.GRIS)) }
                    masBtn.visibility = View.VISIBLE; return@enFondo }
                if (desde == 0) lista.removeAllViews()
                val us = r.getJSONArray("usuarios")
                offset = desde + us.length()
                for (i in 0 until us.length()) {
                    val u = us.getJSONObject(i)
                    if (u.optInt("id") in idsAgenda) continue
                    lista.addView(filaPersona(u, u.optString("nombre"), cerrar))
                }
                if (lista.childCount == 0 && !r.optBoolean("mas")) lista.addView(Ui.texto(this, if (t.isEmpty()) "Todavía no hay más personas en AsunaChat" else "Nadie con ese nombre o usuario", 14f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 12), 0, 0) })
                masBtn.visibility = if (r.optBoolean("mas")) View.VISIBLE else View.GONE
            }
        }
        masBtn.setOnClickListener { cargar(consulta, false) }
        val espera = android.os.Handler(android.os.Looper.getMainLooper())
        var pendiente: Runnable? = null
        buscar.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val t = s.toString().trim()
                if (t.length == 1) return   // 1 letra = espera a la segunda
                pendiente?.let { espera.removeCallbacks(it) }
                pendiente = Runnable { if (t != consulta) cargar(t, true) }.also { espera.postDelayed(it, 300) }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        cargar("", true)
    }

    /** Fila de una persona con su botón: «Escribir» si ya es contacto, «Enviar solicitud», «Solicitud enviada» o «Responder». */
    private fun filaPersona(u: org.json.JSONObject, nombre: String, cerrar: () -> Unit): View {
        val f = Ui.fila(this).apply { setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 4)) }
        f.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, Ui.fondo(Color.WHITE, Ui.dp(this, 14).toFloat()))
        f.addView((if (u.optBoolean("contacto")) Ui.avatar(this, 44, nombre, u.optString("foto").ifEmpty { null }) else Ui.avatarProtegido(this, 44, nombre, u.optString("avatar_protegido"))), LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)).apply { rightMargin = Ui.dp(this@MainActivity, 12) })
        f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
            addView(Ui.texto(this@MainActivity, nombre, 16f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(Ui.texto(this@MainActivity, "@" + u.optString("usuario"), 13f, Ui.GRIS).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) },
            LinearLayout.LayoutParams(0, -2, 1f))
        val boton = Ui.texto(this, "", 13f, Color.WHITE, true).apply {
            gravity = android.view.Gravity.CENTER; minimumHeight = Ui.dp(context, 34)
            setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0)
        }
        fun pintar(texto: String, color: Int) { boton.text = texto
            boton.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x44FFFFFF), Ui.fondo(color, Ui.dp(this, 17).toFloat()), null) }
        val accion: () -> Unit = when {
            u.optBoolean("contacto") -> { pintar("Escribir", 0xFF8654DF.toInt()); {
                cerrar()
                enFondo({ Api.post("/api/privado", "usuario" to u.optString("usuario")) }) { r ->
                    startActivity(Intent(this@MainActivity, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
                } } }
            u.optString("solicitud") == "enviada" -> { pintar("✓ Solicitud enviada", 0xFF3A3450.toInt()); { Ui.aviso(this, "Ya le enviaste una solicitud. Espera a que la acepte.") } }
            u.optString("solicitud") == "recibida" -> { pintar("Responder", 0xFF2E7D5B.toInt()); { cerrar(); solicitudesMensajes() } }
            else -> { pintar("Enviar solicitud", 0xFF8654DF.toInt()); {
                solicitarMensaje(u) { u.put("solicitud", "enviada"); pintar("✓ Solicitud enviada", 0xFF3A3450.toInt())
                    boton.setOnClickListener { Ui.aviso(this, "Ya le enviaste una solicitud. Espera a que la acepte.") }
                    f.setOnClickListener { Ui.aviso(this, "Ya le enviaste una solicitud. Espera a que la acepte.") } } } }
        }
        boton.setOnClickListener { accion() }
        f.setOnClickListener { accion() }
        f.addView(boton, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@MainActivity, 8) })
        return f
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 84) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) contactosCelular()
            else Ui.aviso(this, "Sin permiso de contactos no puedo mostrarlos")
        }
    }

    private fun nuevoChat() {
        val col = Ui.columna(this)
        var cerrar: () -> Unit = {}
        buscadorPersonas(col) { cerrar() }
        val d = Ui.dialogo(this, "💬 Nuevo chat", android.widget.ScrollView(this).apply { addView(col) }, "Invitar amigos", "Cerrar",
            alPrimario = { invitar() }, subtitulo = "Descubre personas en Asuna Chat", alto = 380)
        cerrar = { d.dismiss() }
    }

    /** 🔍 Buscador de la gente de AsunaChat (para escribirle o mandarle solicitud). Se agrega dentro de [col]. */
    private fun buscadorPersonas(col: LinearLayout, cerrar: () -> Unit) {
        val buscar = Ui.campo(this, "Buscar nombre o usuario")
        val res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(buscar); col.addView(res)
        val vigia = object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val t = s.toString().trim()
                // Vacío = la gente de AsunaChat para elegir; 1 letra = espera a la segunda
                if (t.length == 1) { res.removeAllViews(); return }
                enFondo({ Api.get("/api/descubrir?q=" + java.net.URLEncoder.encode(t, "UTF-8")).getJSONArray("usuarios") }) { us ->
                    if (buscar.text.toString().trim() != t) return@enFondo
                    res.removeAllViews()
                    if (us.length() == 0) res.addView(Ui.texto(this@MainActivity, "Nadie con ese usuario o número", 14f, Ui.GRIS).apply { setPadding(0, Ui.dp(context, 12), 0, 0) })
                    for (i in 0 until us.length()) {
                        val u = us.getJSONObject(i)
                        val f = Ui.fila(this@MainActivity).apply { setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 4)) }
                        f.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, Ui.fondo(Color.WHITE, Ui.dp(this@MainActivity, 14).toFloat()))
                        f.addView((if (u.optBoolean("contacto")) Ui.avatar(this@MainActivity, 44, u.optString("nombre"), u.optString("foto").ifEmpty { null }) else Ui.avatarProtegido(this@MainActivity, 44, u.optString("nombre"), u.optString("avatar_protegido"))), LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 44), Ui.dp(this@MainActivity, 44)).apply { rightMargin = Ui.dp(this@MainActivity, 12) })
                        f.addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL
                            addView(Ui.texto(this@MainActivity, u.optString("nombre"), 16f, Color.WHITE, true))
                            addView(Ui.texto(this@MainActivity, "@" + u.optString("usuario"), 13f, Ui.GRIS)) })
                        f.setOnClickListener {
                            cerrar()
                            if (!u.optBoolean("contacto")) { solicitarMensaje(u); return@setOnClickListener }
                            enFondo({ Api.post("/api/privado", "usuario" to u.optString("usuario")) }) { r ->
                                startActivity(Intent(this@MainActivity, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
                            }
                        }
                        res.addView(f)
                    }
                }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        }
        buscar.addTextChangedListener(vigia)
        vigia.afterTextChanged(buscar.text)
    }

    private fun solicitarMensaje(u: org.json.JSONObject, alEnviar: () -> Unit = {}) {
        val campo = Ui.campo(this, "Escribe tu mensaje")
        val col = Ui.columna(this, 0)
        col.addView(campo)
        val panel = Ui.columna(this, 10).apply {
            background = Ui.fondo(0x332D2348, Ui.dp(context, 20).toFloat())
        }
        col.addView(panel, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 12) })
        val estado = Ui.texto(this, "Nota de voz", 14f, Color.WHITE, true)
        panel.addView(estado)
        fun control(t: String, color: Int, alto: Int = 48) = Ui.texto(this, t, 15f, Color.WHITE, true).apply {
            gravity = android.view.Gravity.CENTER
            minimumHeight = Ui.dp(context, alto)
            setPadding(Ui.dp(context, 10), 0, Ui.dp(context, 10), 0)
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x44FFFFFF),
                Ui.fondo(color, Ui.dp(context, 26).toFloat()), null)
        }
        val voz = control("🎙  Grabar nota de voz", 0xFF8654DF.toInt(), 56)
        panel.addView(voz, android.widget.LinearLayout.LayoutParams(-1, -2))
        val previa = Ui.fila(this)
        val play = control("▶", 0xFF8654DF.toInt())
        val borrar = control("Eliminar", 0xFF79394C.toInt())
        val progreso = android.widget.SeekBar(this)
        previa.addView(play, android.widget.LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)))
        previa.addView(progreso, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        previa.addView(borrar, android.widget.LinearLayout.LayoutParams(-2, Ui.dp(this, 48)))
        panel.addView(previa)
        previa.visibility = View.GONE
        val enviar = control("Enviar solicitud", 0xFF8654DF.toInt(), 52)
        col.addView(enviar, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 12) })
        var grabador: android.media.MediaRecorder? = null
        var reproductor: android.media.MediaPlayer? = null
        var archivo: java.io.File? = null
        var inicio = 0L
        var duracion = 0L
        var dialogo: android.app.Dialog? = null
        val reloj = android.os.Handler(android.os.Looper.getMainLooper())
        fun tiempo(ms: Long): String {
            val s = ms / 1000
            return "${s / 60}:${"%02d".format(s % 60)}"
        }
        fun limpiar() {
            reproductor?.release(); reproductor = null
            archivo?.delete(); archivo = null
            duracion = 0
            previa.visibility = View.GONE
            voz.visibility = View.VISIBLE
            voz.text = "🎙  Grabar nota de voz"
            estado.text = "Nota de voz"
            play.text = "▶"
            progreso.progress = 0
        }
        val tic = object : Runnable {
            override fun run() {
                if (grabador != null) estado.text = "● Grabando  " + tiempo(android.os.SystemClock.elapsedRealtime() - inicio)
                reproductor?.let { p ->
                    if (p.isPlaying) {
                        progreso.progress = p.currentPosition
                        estado.text = tiempo(p.currentPosition.toLong()) + " / " + tiempo(duracion)
                    }
                }
                reloj.postDelayed(this, 150)
            }
        }
        fun detener() {
            val g = grabador ?: return
            grabador = null
            val ok = runCatching { g.stop() }.isSuccess
            g.release()
            val f = archivo
            if (!ok || f == null || f.length() !in 1L..2000000L) {
                limpiar(); Ui.aviso(this, "No se pudo guardar la nota de voz"); return
            }
            try {
                val p = android.media.MediaPlayer()
                reproductor = p
                p.setDataSource(f.absolutePath); p.prepare()
                duracion = p.duration.toLong()
                progreso.max = p.duration
                p.setOnCompletionListener {
                    play.text = "▶"; progreso.progress = 0; it.seekTo(0)
                    estado.text = "Nota de voz · " + tiempo(duracion)
                }
                estado.text = "Nota de voz · " + tiempo(duracion)
                voz.visibility = View.GONE
                previa.visibility = View.VISIBLE
            } catch (_: Exception) { limpiar(); Ui.aviso(this, "No se pudo preparar el audio") }
        }
        voz.setOnClickListener {
            if (grabador != null) { detener(); return@setOnClickListener }
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 83)
                return@setOnClickListener
            }
            limpiar()
            try {
                val f = java.io.File.createTempFile("solicitud_", ".m4a", cacheDir)
                archivo = f
                val g = if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(this) else android.media.MediaRecorder()
                grabador = g
                g.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
                g.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
                g.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
                g.setAudioEncodingBitRate(64000)
                g.setOutputFile(f.absolutePath)
                g.setMaxDuration(60000)
                g.setOnInfoListener { _, what, _ -> if (what == android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) detener() }
                g.prepare(); g.start()
                inicio = android.os.SystemClock.elapsedRealtime()
                voz.text = "■  Detener grabación"
            } catch (_: Exception) {
                grabador?.release(); grabador = null; limpiar(); Ui.aviso(this, "No se pudo grabar")
            }
        }
        play.setOnClickListener {
            reproductor?.let { p ->
                if (p.isPlaying) { p.pause(); play.text = "▶" }
                else { p.start(); play.text = "Ⅱ" }
            }
        }
        progreso.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: android.widget.SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) reproductor?.seekTo(value)
            }
            override fun onStartTrackingTouch(bar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(bar: android.widget.SeekBar?) {}
        })
        borrar.setOnClickListener { limpiar() }
        enviar.setOnClickListener {
            if (grabador != null) { detener(); return@setOnClickListener }
            val mensaje = campo.text.toString()
            val nota = try { archivo?.let { android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP) } }
                catch (_: Exception) { Ui.aviso(this, "No se pudo leer el audio"); return@setOnClickListener }
            if (mensaje.isBlank() && nota == null) { Ui.aviso(this, "Escribe un mensaje o graba una nota"); return@setOnClickListener }
            dialogo?.dismiss()
            enFondo({ Api.post("/api/solicitudes-mensaje", "para" to u.optInt("id"), "texto" to mensaje, "audio" to nota) }) {
                Ui.aviso(this, "Solicitud enviada"); alEnviar()
            }
        }
        dialogo = Ui.dialogo(this, "Solicitud para " + u.optString("nombre"), col, null, "Cancelar")
        dialogo.setOnDismissListener {
            reloj.removeCallbacks(tic)
            grabador?.let { runCatching { it.stop() }; it.release() }; grabador = null
            limpiar()
        }
        reloj.post(tic)
    }

    private fun solicitudesMensajes() {
        enFondo({ Api.get("/api/solicitudes-mensaje").getJSONArray("solicitudes") }) { us ->
            val col = Ui.columna(this)
            var player: android.media.MediaPlayer? = null
            var temporal: java.io.File? = null
            var control: android.widget.TextView? = null
            fun parar() {
                player?.release(); player = null
                temporal?.delete(); temporal = null
                control?.text = "▶ Escuchar nota de voz"; control = null
            }
            var ventana: android.app.Dialog? = null
            if (us.length() == 0) col.addView(Ui.texto(this, "No tienes solicitudes pendientes", 15f, Ui.GRIS))
            for (i in 0 until us.length()) {
                val u = us.getJSONObject(i)
                val tarjeta = Ui.columna(this).apply {
                    background = Ui.fondo(Ui.PANEL2, Ui.dp(context, 18).toFloat())
                    setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14), Ui.dp(context, 12))
                }
                col.addView(tarjeta, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@MainActivity, 10) })
                tarjeta.addView(Ui.texto(this, u.optString("nombre") + " · @" + u.optString("usuario"), 16f, Color.WHITE, true))
                tarjeta.addView(Ui.texto(this, u.optString("texto"), 14f, Ui.GRIS))
                val nota = runCatching { org.json.JSONObject(u.optString("audio")) }.getOrNull()
                if (nota != null) {
                    val play = Ui.texto(this, "▶ Escuchar nota de voz", 15f, Color.WHITE, true)
                    tarjeta.addView(play)
                    play.setOnClickListener {
                        if (control === play) { parar(); return@setOnClickListener }
                        parar()
                        try {
                            val f = java.io.File.createTempFile("voz_solicitud_", ".m4a", cacheDir)
                            temporal = f
                            f.writeBytes(android.util.Base64.decode(nota.getString("datos"), android.util.Base64.DEFAULT))
                            val m = android.media.MediaPlayer()
                            player = m; control = play; play.text = "■ Detener audio"
                            m.setDataSource(f.absolutePath)
                            m.setOnPreparedListener { if (player === it) it.start() }
                            m.setOnCompletionListener { if (player === it) parar() }
                            m.setOnErrorListener { _, _, _ -> parar(); true }
                            m.prepareAsync()
                        } catch (_: Exception) { parar(); Ui.aviso(this, "No se pudo reproducir") }
                    }
                }
                val f = Ui.fila(this)
                for (aceptar in listOf(false, true)) {
                    val b = Ui.texto(this, if (aceptar) "Aceptar" else "Rechazar", 15f, Color.WHITE, true)
                    b.gravity = Gravity.CENTER
                    b.setTextColor(if (aceptar) Color.BLACK else Color.WHITE)
                    b.background = Ui.fondo(if (aceptar) Color.WHITE else Ui.PANEL, Ui.dp(this, 14).toFloat())
                    b.setPadding(16, 24, 16, 24)
                    b.setOnClickListener {
                        enFondo({ Api.post("/api/solicitudes-mensaje/" + u.optInt("id") + "/resolver", "aceptar" to aceptar) }) { r ->
                            parar()
                            b.isEnabled = false
                            tarjeta.visibility = android.view.View.GONE
                            actualizarSolicitudes()
                            if (aceptar) startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
                            else Ui.aviso(this, "Solicitud rechazada")
                        }
                    }
                    f.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(4, 8, 4, 0) })
                }
                tarjeta.addView(f)
            }
            // 👥 Debajo de las solicitudes: toda la gente de la app, con buscador, para escribirles o mandarles solicitud
            col.addView(Ui.texto(this, "Personas en AsunaChat", 17f, Color.WHITE, true).apply { setPadding(0, Ui.dp(context, 18), 0, Ui.dp(context, 8)) })
            buscadorPersonas(col) { ventana?.dismiss() }
            ventana = Ui.dialogo(this, "Solicitudes de mensajes", android.widget.ScrollView(this).apply { addView(col) }, "Cerrar", alPrimario = {}, alto = 480).apply { setOnDismissListener { parar() } }
        }
    }

    /** 📨 Comparte el enlace de la app y mi usuario para que me escriban. */
    private fun invitar() {
        val t = "¡Háblame por AsunaChat! 💬 Mi usuario es @${Api.yo.optString("usuario")}\nDescarga la app: https://github.com/johandavidperez33-cmd/asunachat/releases/download/apk/asunachat.apk"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Invitar a AsunaChat"))
    }

    private fun nuevoGrupo() {
        val campo = Ui.campo(this, "Nombre del grupo")
        Ui.dialogo(this, "👥 Nuevo grupo", campo, "Crear", subtitulo = "Después puedes invitar con el enlace", alPrimario = {
            enFondo({ Api.post("/api/grupos", "nombre" to campo.text.toString()) }) { r ->
                startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
            } })
    }

    private fun unirse() {
        val campo = Ui.campo(this, "Pega el enlace o código")
        Ui.dialogo(this, "🔗 Unirme a un grupo", campo, "Unirme", subtitulo = "Pega el enlace o el código que te pasaron", alPrimario = {
            enFondo({ Api.post("/api/unirse", "codigo" to campo.text.toString()) }) { r ->
                // 🙋 El grupo pide aprobación: queda esperando a un admin
                if (r.optBoolean("pendiente")) { Ui.aviso(this, "🙋 Solicitud enviada a \"${r.optString("nombre")}\". Te avisamos cuando un admin te apruebe"); return@enFondo }
                startActivity(Intent(this, ChatActivity::class.java).putExtra("chat", r.getJSONObject("chat").optInt("id")))
            } })
    }

    companion object {
        private var permisoBoveda: Pair<Int, Int>? = null
        internal fun consumirPermisoBoveda(chat: Int): Boolean {
            val valido = permisoBoveda == (Api.miId to chat)
            permisoBoveda = null
            return valido && Api.yo.optBoolean("creador")
        }

        fun resumen(m: JSONObject): String = when {
            m.optBoolean("borrado") -> "🚫 Mensaje eliminado"
            m.optBoolean("sistema") -> m.optString("texto")
            m.optBoolean("unaVez") && m.optJSONObject("archivo")?.optString("tipo") in listOf("voz", "audio") -> "① Audio de una vez"
            m.optJSONObject("archivo")?.optString("tipo") == "voz" -> "🎤 Nota de voz"
            m.optJSONObject("archivo")?.optString("tipo") == "video" -> "🎬 " + m.optString("texto").ifEmpty { "Video" }
            m.optBoolean("sticker") -> "🌟 Sticker"
            m.optBoolean("unaVez") -> "① Foto de una vez"
            !m.isNull("foto") && m.optString("foto").isNotEmpty() -> "📷 " + m.optString("texto").ifEmpty { "Foto" }
            m.optJSONObject("archivo") != null -> m.getJSONObject("archivo").let { a ->
                (when { a.optString("tipo") == "video" -> "🎬 "; a.optString("tipo") == "audio" || a.optString("mime").startsWith("audio") -> "🎵 "; else -> "📄 " }) + m.optString("texto").ifEmpty { a.optString("nombre") } }
            else -> m.optString("texto")
        }
    }
}


/** 📶 Ayudas para que la conexión no se corte con la app cerrada (según la marca del celular). */
object Conexion {
    private val marca get() = Build.MANUFACTURER.lowercase()
    fun necesitaInicioAuto() = listOf("xiaomi", "redmi", "poco", "huawei", "honor", "oppo", "realme", "oneplus", "vivo", "iqoo", "tecno", "infinix", "itel", "meizu", "asus").any { marca.contains(it) }
    fun abrirInicioAuto(a: Activity) {
        val opciones = listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
            "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            "com.transsion.phonemaster" to "com.cyin.himgr.autostart.AutoStartActivity",
            "com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity")
        for ((pq, clase) in opciones) {
            try { a.startActivity(Intent().setClassName(pq, clase)); return } catch (_: Exception) { }
        }
        try { a.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${a.packageName}"))) } catch (_: Exception) { }
    }
}
