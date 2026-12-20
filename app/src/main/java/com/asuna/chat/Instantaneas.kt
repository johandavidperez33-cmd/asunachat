package com.asuna.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * 📸 Instantáneas (como en Instagram):
 *  - Pila de fotitos en la esquina de abajo de la lista de chats.
 *  - Se toman con la cámara y se envían al instante (sin editar), con un texto corto opcional.
 *  - Quien la recibe la ve una vez y desaparece; puede reaccionar o responder. Duran 24 h.
 *  - Quien la envía puede deshacerla y ver quién la vio.
 */
class PilaInstantaneas(c: Context) : FrameLayout(c) {
    private val tarjetas = FrameLayout(c).apply { clipChildren = false }
    private val contador = Ui.texto(c, "", 11f, Ui.NEGRO, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(c, 10).toFloat()); visibility = View.GONE; elevation = 12f
        setPadding(Ui.dp(c, 6), 0, Ui.dp(c, 6), 0) }
    init {
        clipChildren = false; clipToPadding = false
        addView(tarjetas, LayoutParams(-1, -1))
        addView(contador, LayoutParams(-2, Ui.dp(c, 20), Gravity.TOP or Gravity.END))
        pintar(JSONArray())
    }

    /** Dibuja hasta 3 fotitos apiladas e inclinadas; sin ninguna, una cámara para tomar una. */
    fun pintar(recibidas: JSONArray) {
        tarjetas.removeAllViews()
        val n = recibidas.length()
        if (n == 0) {
            tarjetas.addView(FrameLayout(context).apply {
                background = Ui.fondo(0x33FFFFFF, Ui.dp(context, 14).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x55FFFFFF) }
                rotation = -6f; elevation = 6f
                addView(Ui.icono(context, R.drawable.ic_cam, Color.WHITE, 22), LayoutParams(Ui.dp(context, 22), Ui.dp(context, 22), Gravity.CENTER))
            }, LayoutParams(Ui.dp(context, 42), Ui.dp(context, 54), Gravity.CENTER))
            contador.visibility = View.GONE; return
        }
        val giros = listOf(-10f, 7f, -2f)
        val ultimas = (maxOf(0, n - 3) until n).toList()
        ultimas.forEachIndexed { k, i ->
            val o = recibidas.getJSONObject(i)
            tarjetas.addView(FrameLayout(context).apply {
                background = Ui.fondo(0xFF1C1C1E.toInt(), Ui.dp(context, 10).toFloat()).apply { setStroke(Ui.dp(context, 1), 0x66FFFFFF) }
                setPadding(Ui.dp(context, 1), Ui.dp(context, 1), Ui.dp(context, 1), Ui.dp(context, 1))
                rotation = giros[(k + 3 - ultimas.size) % 3]; elevation = 4f + k * 2
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF2A2A2C.toInt())
                    outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 6).toFloat()) } }
                    clipToOutline = true; Imagenes.poner(this, o.optString("foto"), 240) }, LayoutParams(-1, -1))
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 10).toFloat()) } }
            }, LayoutParams(Ui.dp(context, 42), Ui.dp(context, 54), Gravity.CENTER))
        }
        contador.text = n.toString(); contador.visibility = View.VISIBLE

    }
}

class InstantaneasActivity : androidx.activity.ComponentActivity() {
    /** 🔇 Las instantáneas se ven sin sonido y no cortan la música que esté sonando. */
    private fun mudo(v: android.widget.VideoView) {
        if (android.os.Build.VERSION.SDK_INT >= 26) v.setAudioFocusRequest(android.media.AudioManager.AUDIOFOCUS_NONE)
    }
    private lateinit var raiz: FrameLayout
    private var recibidas = JSONArray()
    private var indice = 0
    private var pasando = false
    private var tarjetaActual: View? = null
    private var tarjetaSiguiente: View? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.iniciar(this)
        raiz = FrameLayout(this).apply { background = resources.getDrawable(R.drawable.fondo_inicio, theme) }
        setContentView(raiz)
        cargar()
    }

    private fun cargar() = enFondo({ Api.get("/api/instantaneas") }) { r ->
        recibidas = r.optJSONArray("recibidas") ?: JSONArray(); indice = 0
        mias = r.optJSONArray("mias") ?: JSONArray()
        if (recibidas.length() > 0 && !intent.getBooleanExtra("camara", false)) mostrar() else fin()
        intent.removeExtra("camara")
    }
    private var mias = JSONArray()

    private fun barraArriba(titulo: String, sub: String?, foto: String? = null, nombre: String? = null): View = Ui.fila(this).apply {
        setPadding(Ui.dp(context, 14), Ui.dp(context, 36), Ui.dp(context, 14), Ui.dp(context, 10))
        addView(Ui.texto(context, "✕", 20f, Color.WHITE, true).apply { gravity = Gravity.CENTER
            background = Ui.fondo(0x40000000, Ui.dp(context, 20).toFloat()); setOnClickListener { finish() } }, LinearLayout.LayoutParams(Ui.dp(context, 40), Ui.dp(context, 40)))
        if (nombre != null) addView(Ui.avatar(this@InstantaneasActivity, 36, nombre, foto), LinearLayout.LayoutParams(Ui.dp(context, 36), Ui.dp(context, 36)).apply { leftMargin = Ui.dp(context, 12) })
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 10), 0, 0, 0)
            addView(Ui.texto(context, titulo, 16f, Color.WHITE, true)); if (sub != null) addView(Ui.texto(context, sub, 12f, 0xFFBBBBBB.toInt())) }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    /** Una instantánea recibida: foto grande tipo polaroid, reacciones y respuesta. Tocar = siguiente. */
    private fun mostrar() {
        raiz.tag = "recibida"
        raiz.removeAllViews()
        raiz.setBackgroundColor(Color.BLACK)
        val o = recibidas.getJSONObject(indice)
        val de = o.optJSONObject("de") ?: JSONObject()
        val nombre = de.optString("nombre")
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isFocusableInTouchMode = true; setPadding(d(16), d(12), d(16), d(12)) }
        raiz.addView(col, FrameLayout.LayoutParams(-1, -1))
        val arriba = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL }
        arriba.addView(Ui.icono(this, R.drawable.ic_cerrar, Color.WHITE, 24).apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(d(44), d(44)))
        arriba.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        arriba.addView(Ui.icono(this, R.drawable.ic_cuadricula, Color.WHITE, 24).apply { setOnClickListener { mias() } }, LinearLayout.LayoutParams(d(44), d(44)))
        arriba.addView(Ui.icono(this, R.drawable.ic_cam, Color.WHITE, 24).apply { setOnClickListener { fin() } }, LinearLayout.LayoutParams(d(44), d(44)))
        col.addView(arriba, LinearLayout.LayoutParams(-1, -2))
        val pila = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        tarjetaSiguiente = null
        col.addView(pila, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(8); bottomMargin = d(8) })
        val tarjeta = FrameLayout(this).apply {
            redondo(this, 52)
            if (o.optString("video").isNotEmpty() && !o.isNull("video")) {
                val reproductor = android.widget.VideoView(context)
                addView(reproductor, FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                reproductor.setOnTouchListener { _, evento -> if (evento.actionMasked == android.view.MotionEvent.ACTION_UP) siguiente(null); true }
                enFondo({
                    CacheEstados.obtener(context,o.getString("video"))
                }) { archivo ->
                    if (!reproductor.isAttachedToWindow) return@enFondo
                    else {
                        reproductor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(v: View) {}
                            override fun onViewDetachedFromWindow(v: View) { reproductor.stopPlayback() }
                        })
                        mudo(reproductor)
                        reproductor.setVideoURI(android.net.Uri.fromFile(archivo))
                        reproductor.setOnPreparedListener { it.setVolume(0f, 0f); reproductor.start() }
                    }
                }
            } else {
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF222225.toInt()); Imagenes.poner(this, o.optString("foto"), 1600) }, FrameLayout.LayoutParams(-1, -1))
            }
            if (o.optString("texto").isNotEmpty()) addView(Ui.texto(context, o.optString("texto"), 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setShadowLayer(8f, 0f, 2f, Color.BLACK); setPadding(d(16),0,d(16),0) }, FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
            setOnClickListener { siguiente(null) }
        }
        tarjetaActual = tarjeta
        if (indice + 1 < recibidas.length()) pila.addView(ImageView(this).apply { tarjetaSiguiente = this; scaleType = ImageView.ScaleType.CENTER_CROP; redondo(this, 52); rotation = 5f; Imagenes.poner(this, recibidas.getJSONObject(indice + 1).optString("foto"), 600) }, FrameLayout.LayoutParams(-1,-1).apply { setMargins(d(16),d(4),d(16),d(20)) })
        pila.addView(tarjeta, FrameLayout.LayoutParams(-1,-1).apply { setMargins(d(6),d(20),d(6),d(4)) })
        pila.addView(Ui.texto(this, "${indice + 1} de ${recibidas.length()}", 12f, Color.WHITE, true).apply { background = Ui.fondo(0x88000000.toInt(), d(12).toFloat()); setPadding(d(8),d(4),d(8),d(4)) }, FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.START).apply { leftMargin=d(14); bottomMargin=d(12) })
        val quien = Ui.fila(this).apply { gravity = Gravity.CENTER; setPadding(0,d(8),0,d(8)) }
        quien.addView(Ui.avatar(this, 30, nombre, de.optString("foto").ifEmpty { null }))
        quien.addView(Ui.texto(this, nombre + " · " + Ui.haceCuanto(o.optLong("creado")), 14f, Color.WHITE, true).apply { setPadding(d(8),0,d(8),0); maxLines=1 })
        col.addView(quien, LinearLayout.LayoutParams(-1,-2))
        for (grupo in listOf(listOf("😂","❤️","+"),listOf("😍","🦌"))) {
            val fila = Ui.fila(this).apply { gravity = Gravity.CENTER }
            for (em in grupo) fila.addView(Ui.texto(this, em, 25f, Color.WHITE).apply {
                gravity = Gravity.CENTER; background = Ui.fondo(0xFF29292F.toInt(), d(27).toFloat())
                setOnClickListener {
                    if (em == "+") {
                        val opciones = arrayOf("😂","❤️","😍","🦌","😮","😢","👏","🔥","🎉","💯","👍","🙏","🥰")
                        android.app.AlertDialog.Builder(this@InstantaneasActivity).setItems(opciones) { _, i -> siguiente(opciones[i]) }.show()
                    } else siguiente(em)
                }
            }, LinearLayout.LayoutParams(d(54),d(54)).apply { setMargins(d(7),d(4),d(7),d(4)) })
            col.addView(fila, LinearLayout.LayoutParams(-1,-2))
        }
        val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.fondo(0xFF29292F.toInt(), d(24).toFloat()); setPadding(d(12),0,d(4),0) }
        val campo = Ui.campo(this, "Responde a " + nombre + "…").apply { background = null; setSingleLine(); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND }
        campo.setOnEditorActionListener { _, _, _ -> enviarResp(o, campo); true }
        fila.addView(campo, LinearLayout.LayoutParams(0,d(44),1f))
        fila.addView(Ui.icono(this,R.drawable.ic_enviar,Color.WHITE,22).apply { setOnClickListener { enviarResp(o,campo) } }, LinearLayout.LayoutParams(d(44),d(44)))
        col.addView(fila, LinearLayout.LayoutParams(-1,-2).apply { topMargin=d(14) })
        col.requestFocus()
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun enviarResp(o: JSONObject, campo: android.widget.EditText) {
        val t = campo.text.toString().trim(); if (t.isEmpty() || pasando) return
        val idActual = indice
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0)
        enFondo({ Api.post("/api/instantaneas/${o.optInt("id")}/responder", "texto" to t) }) { Ui.aviso(this, "Enviado"); if (indice == idActual && !pasando && tarjetaActual?.isAttachedToWindow == true) avanzar() }
    }

    /** Marca como vista (se borra de mi pila) y pasa a la siguiente. */
    private fun siguiente(reaccion: String?) {
        if (pasando || indice >= recibidas.length()) return
        val o = recibidas.getJSONObject(indice)
        enFondo({ Api.post("/api/instantaneas/${o.optInt("id")}/visto", "reaccion" to reaccion) }) { if (reaccion != null) Ui.aviso(this, "$reaccion enviado") }
        avanzar()
    }
    private fun avanzar() {
        if (pasando) return
        val actual = tarjetaActual ?: return
        if (!actual.isAttachedToWindow) return
        pasando = true
        val curva = android.view.animation.PathInterpolator(0.22f, 0.75f, 0.25f, 1f)
        tarjetaSiguiente?.animate()?.rotation(0f)?.scaleX(1.05f)?.scaleY(1.02f)
            ?.translationY(d(8).toFloat())?.setDuration(280)?.setInterpolator(curva)?.start()
        actual.animate().translationX(-actual.width * 0.85f).rotation(-9f)
            .scaleX(0.94f).scaleY(0.94f).alpha(0f).setDuration(280)
            .setInterpolator(curva).withEndAction {
                pasando = false
                if (!isFinishing && actual.isAttachedToWindow) {
                    indice++
                    if (indice < recibidas.length()) mostrar() else fin()
                }
            }.start()
    }

    // ───────── 📸 Cámara estilo Instagram ─────────
    private var videoCapture: androidx.camera.video.VideoCapture<androidx.camera.video.Recorder>? = null
    private var grabacion: androidx.camera.video.Recording? = null
    private var trasera = true
    private var flash = androidx.camera.core.ImageCapture.FLASH_MODE_OFF
    private var captura: androidx.camera.core.ImageCapture? = null
    private var visor: androidx.camera.view.PreviewView? = null
    private var audiencia = "amigos"
    private var ocupada = false
    private val d = { n: Int -> Ui.dp(this, n) }

    private fun redondo(v: View, r: Int) { v.outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(x: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, x.width, x.height, d(r).toFloat()) } }; v.clipToOutline = true }

    private fun circulo(icono: Int, hacer: (ImageView) -> Unit) = ImageView(this).apply {
        setImageResource(icono); setColorFilter(Color.WHITE); setPadding(d(13), d(13), d(13), d(13))
        background = Ui.fondo(0x33FFFFFF, d(26).toFloat()); setOnClickListener { hacer(this) } }

    /** Pantalla principal: la cámara. Arriba ✕ · "Nueva instantánea" · cuadrito (mis instantáneas). */
    private fun fin() {
        raiz.tag = "camara"
        raiz.removeAllViews(); raiz.setBackgroundColor(Color.BLACK); ocupada = false
        val v = androidx.camera.view.PreviewView(this).apply {
            implementationMode = androidx.camera.view.PreviewView.ImplementationMode.COMPATIBLE
            scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER; setBackgroundColor(0xFF1A1A1A.toInt()) }
        redondo(v, 28); visor = v
        raiz.addView(v, FrameLayout.LayoutParams(-1, -1).apply { setMargins(d(8), d(92), d(8), d(178)) })
        if (recibidas.length() > 0) raiz.addView(Ui.texto(this, "Ya las viste todas ✨", 13f, Color.WHITE, true).apply {
            background = Ui.fondo(0x66000000, d(14).toFloat()); setPadding(d(12), d(6), d(12), d(6)) },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = d(108) })
        // Barra de arriba
        val arriba = FrameLayout(this).apply { setPadding(d(12), d(36), d(12), d(8)) }
        arriba.addView(Ui.icono(this, R.drawable.ic_cerrar, Color.WHITE, 26).apply { setPadding(d(7), d(7), d(7), d(7)); setOnClickListener { finish() } },
            FrameLayout.LayoutParams(d(42), d(42), Gravity.START or Gravity.CENTER_VERTICAL))
        arriba.addView(Ui.texto(this, "Nueva instantánea", 17f, Color.WHITE, true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val cuadro = FrameLayout(this).apply { setOnClickListener { mias() } }
        cuadro.addView(Ui.icono(this, R.drawable.ic_cuadricula, Color.WHITE, 24).apply { setPadding(d(8), d(8), d(8), d(8)) }, FrameLayout.LayoutParams(d(42), d(42), Gravity.CENTER))
        if (mias.length() > 0) cuadro.addView(Ui.texto(this, "${mias.length()}", 10f, Ui.NEGRO, true).apply { gravity = Gravity.CENTER
            background = Ui.fondo(Color.WHITE, d(9).toFloat()) }, FrameLayout.LayoutParams(d(18), d(18), Gravity.TOP or Gravity.END))
        arriba.addView(cuadro, FrameLayout.LayoutParams(d(46), d(46), Gravity.END or Gravity.CENTER_VERTICAL))
        raiz.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        // Abajo: flash · obturador · girar, y la audiencia
        val abajo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, 0, 0, d(26)) }
        val fila = Ui.fila(this).apply { gravity = Gravity.CENTER }
        fila.addView(circulo(if (flash == androidx.camera.core.ImageCapture.FLASH_MODE_ON) R.drawable.ic_flash else R.drawable.ic_flash_no) { b ->
            flash = if (flash == androidx.camera.core.ImageCapture.FLASH_MODE_ON) androidx.camera.core.ImageCapture.FLASH_MODE_OFF else androidx.camera.core.ImageCapture.FLASH_MODE_ON
            b.setImageResource(if (flash == androidx.camera.core.ImageCapture.FLASH_MODE_ON) R.drawable.ic_flash else R.drawable.ic_flash_no); captura?.flashMode = if (trasera) flash else androidx.camera.core.ImageCapture.FLASH_MODE_OFF },
            LinearLayout.LayoutParams(d(52), d(52)))
        val obturador = FrameLayout(this).apply {
            background = Ui.fondo(0, d(42).toFloat()).apply { setStroke(d(4), Color.WHITE) }
            addView(View(context).apply { background = Ui.fondo(Color.WHITE, d(33).toFloat()) }, FrameLayout.LayoutParams(d(66), d(66), Gravity.CENTER))
            setOnClickListener { disparar(this) }
            setOnLongClickListener { grabarVideo(this); true }
            setOnTouchListener { _, evento -> if (evento.actionMasked == android.view.MotionEvent.ACTION_UP || evento.actionMasked == android.view.MotionEvent.ACTION_CANCEL) grabacion?.stop(); false } }
        fila.addView(obturador, LinearLayout.LayoutParams(d(84), d(84)).apply { leftMargin = d(42); rightMargin = d(42) })
        fila.addView(circulo(R.drawable.ic_girar) { b -> trasera = !trasera; b.animate().rotationBy(180f).setDuration(250).start(); iniciarCamara() }, LinearLayout.LayoutParams(d(52), d(52)))
        abajo.addView(fila)
        val pill = Ui.fila(this).apply { gravity = Gravity.CENTER; setPadding(d(16), d(8), d(14), d(8)); background = Ui.fondo(0x33FFFFFF, d(18).toFloat()) }
        val etiqueta = Ui.texto(this, nombreAudiencia(), 14f, Color.WHITE, true)
        pill.addView(etiqueta); pill.addView(Ui.texto(this, "  ▾", 13f, Color.WHITE, true))
        pill.setOnClickListener { elegirAudiencia { etiqueta.text = nombreAudiencia() } }
        abajo.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(18) })
        raiz.addView(abajo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) iniciarCamara()
        else requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 41)
    }

    override fun onRequestPermissionsResult(req: Int, permisos: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(req, permisos, r)
        if (req == 41) { if (r.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) iniciarCamara() else Ui.aviso(this, "Sin permiso de cámara 📷") }
    }

    private fun nombreAudiencia() = if (audiencia == "contactos") "Contactos" else "Amigos"

    private fun elegirAudiencia(listo: () -> Unit) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dlg: android.app.Dialog? = null
        for ((clave, titulo, sub) in listOf(Triple("amigos", "Amigos", "Tus chats, según tu privacidad de estados"), Triple("contactos", "Contactos", "Solo la gente que guardaste en Contactos"))) {
            val f = Ui.fila(this).apply { setPadding(d(14), d(12), d(14), d(12)); background = Ui.fondo(if (audiencia == clave) 0x26FFFFFF else 0, d(14).toFloat())
                setOnClickListener { audiencia = clave; listo(); dlg?.dismiss() } }
            f.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
                addView(Ui.texto(context, titulo, 16f, Color.WHITE, true)); addView(Ui.texto(context, sub, 12f, 0xFFBBBBBB.toInt())) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (audiencia == clave) f.addView(Ui.texto(this, "✓", 18f, Color.WHITE, true))
            col.addView(f, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(6) })
        }
        dlg = Ui.dialogo(this, "¿Quién la ve?", col, null, "Cerrar")
    }

    @Suppress("DEPRECATION")
    private var camaraVideo: androidx.camera.core.Camera? = null
    private fun iniciarCamara() {
        val v = visor ?: return
        val futuro = androidx.camera.lifecycle.ProcessCameraProvider.getInstance(this)
        futuro.addListener({
            val prov = futuro.get()
            val vista = androidx.camera.core.Preview.Builder().setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9).build().also { it.setSurfaceProvider(v.surfaceProvider) }
            captura = androidx.camera.core.ImageCapture.Builder().setCaptureMode(androidx.camera.core.ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9).setFlashMode(if (trasera) flash else androidx.camera.core.ImageCapture.FLASH_MODE_OFF).setJpegQuality(95).build()
            val sel = if (trasera) androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA else androidx.camera.core.CameraSelector.DEFAULT_FRONT_CAMERA
            try {
                prov.unbindAll()
                val video = androidx.camera.video.VideoCapture.Builder(androidx.camera.video.Recorder.Builder().setQualitySelector(androidx.camera.video.QualitySelector.from(androidx.camera.video.Quality.SD)).build()).setMirrorMode(androidx.camera.core.MirrorMode.MIRROR_MODE_OFF).build()
                try { camaraVideo = prov.bindToLifecycle(this, sel, vista, captura, video); videoCapture = video }
                catch (_: Exception) { prov.unbindAll(); videoCapture = null; prov.bindToLifecycle(this, sel, vista, captura) }
            } catch (e: Exception) { Ui.aviso(this, "No pude abrir la cámara") }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }

    private fun apagarCamara() { try { androidx.camera.lifecycle.ProcessCameraProvider.getInstance(this).get().unbindAll() } catch (_: Exception) {} ; captura = null; videoCapture = null; visor = null }

    private fun grabarVideo(boton: View) {
        val video = videoCapture ?: run { Ui.aviso(this, "Vídeo no disponible en esta cámara"); return }
        if (ocupada) return
        ocupada = true
        val f = java.io.File(cacheDir, "inst_${System.currentTimeMillis()}.mp4")
        val opciones = androidx.camera.video.FileOutputOptions.Builder(f).build()
        val fondoAnterior = boton.background
        val brilloAnterior = window.attributes.screenBrightness
        val luz = flash == androidx.camera.core.ImageCapture.FLASH_MODE_ON
        val luzFrontal = View(this).apply { setBackgroundColor(Color.WHITE); alpha = 0.85f }
        fun restaurar() {
            boton.background = fondoAnterior
            raiz.removeView(luzFrontal)
            camaraVideo?.cameraControl?.enableTorch(false)
            window.attributes = window.attributes.apply { screenBrightness = brilloAnterior }
        }
        if (luz) {
            if (camaraVideo?.cameraInfo?.hasFlashUnit() == true) camaraVideo?.cameraControl?.enableTorch(true)
            else if (!trasera) {
                window.attributes = window.attributes.apply { screenBrightness = 1f }
                raiz.addView(luzFrontal, FrameLayout.LayoutParams(-1,d(85),Gravity.TOP))
            }
        }
        boton.background = Ui.fondo(Color.RED,d(100).toFloat())
        try {
            val pendiente = video.output.prepareRecording(this, opciones)
            // 🔇 Las instantáneas no llevan sonido: el vídeo se graba sin micrófono
            grabacion = pendiente.start(androidx.core.content.ContextCompat.getMainExecutor(this)) { evento ->
                when (evento) {
                    is androidx.camera.video.VideoRecordEvent.Start -> {
                        boton.alpha = 1f
                        if (luz && camaraVideo?.cameraInfo?.hasFlashUnit() == true) camaraVideo?.cameraControl?.enableTorch(true)
                    }
                    is androidx.camera.video.VideoRecordEvent.Status -> { if (evento.recordingStats.recordedDurationNanos >= 5_800_000_000L) grabacion?.stop() }
                    is androidx.camera.video.VideoRecordEvent.Finalize -> {
                        grabacion = null; ocupada = false; boton.alpha = 1f; restaurar()
                        if (evento.hasError() || !f.exists() || f.length() == 0L) { f.delete(); Ui.aviso(this, "No pude grabar el vídeo") }
                        else { apagarCamara(); previsualizarVideo(f) }
                    }
                }
            }
            val actual = grabacion
            boton.postDelayed({ if (grabacion === actual) actual?.stop() }, 5800)
        } catch (_: Exception) { restaurar(); ocupada = false; f.delete(); Ui.aviso(this, "No pude grabar el vídeo") }
    }

    // ✨ Filtros de efecto (Espiral, Desplazamiento, Vintage, Ojo de pez), igual que en los estados
    private var filtro = Filtros.NORMAL
    private var reproductorFiltro: androidx.media3.exoplayer.ExoPlayer? = null
    private fun soltarReproductor() { reproductorFiltro?.release(); reproductorFiltro = null }
    override fun onDestroy() { soltarReproductor(); super.onDestroy() }
    override fun onPause() { super.onPause(); reproductorFiltro?.pause() }
    override fun onResume() { super.onResume(); reproductorFiltro?.play() }

    /** Tira de chips con los filtros; [elegir] se llama al tocar uno distinto. */
    private fun tiraFiltros(elegir: (Int) -> Unit): View {
        val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(d(12), 0, d(12), 0) }
        val chips = mutableListOf<TextView>()
        fun pintar() = chips.forEachIndexed { j, c -> c.background = Ui.fondo(if (j == filtro) 0xE6FFFFFF.toInt() else 0x66000000, d(16).toFloat()); c.setTextColor(if (j == filtro) Ui.NEGRO else Color.WHITE) }
        Filtros.NOMBRES.forEachIndexed { i, n ->
            val chip = Ui.texto(this, "${Filtros.EMOJIS[i]} $n", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; setPadding(d(14), d(8), d(14), d(8))
                setOnClickListener { if (filtro != i) { filtro = i; pintar(); elegir(i) } }
            }
            chips += chip
            fila.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = d(6) })
        }
        pintar()
        return android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(fila) }
    }

    /** Video de la vista previa en bucle y sin sonido; con filtro se ve ya aplicado (Media3). */
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    private fun videoConFiltro(f: java.io.File, simple: android.widget.VideoView) {
        soltarReproductor()
        raiz.findViewWithTag<View>("video_filtro")?.let { raiz.removeView(it) }
        if (filtro == Filtros.NORMAL) { simple.visibility = View.VISIBLE; simple.start(); return }
        simple.pause(); simple.visibility = View.INVISIBLE
        val ex = androidx.media3.exoplayer.ExoPlayer.Builder(this).build()
        ex.setVideoEffects(listOf<androidx.media3.common.Effect>(Filtros.Efecto(filtro)))
        ex.volume = 0f
        val pv = androidx.media3.ui.PlayerView(this).apply {
            tag = "video_filtro"; useController = false; setShutterBackgroundColor(Color.BLACK)
            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT; player = ex
        }
        raiz.addView(pv, 1, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        ex.setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(f)))
        ex.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
        ex.prepare(); ex.play()
        reproductorFiltro = ex
    }

    private var videoPendiente: java.io.File? = null
    private fun previsualizarVideo(f: java.io.File) {
        filtro = Filtros.NORMAL
        videoPendiente = f; raiz.tag = "video_previo"
        raiz.removeAllViews()
        raiz.setBackgroundColor(Color.BLACK)
        val video = android.widget.VideoView(this)
        raiz.addView(video, FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        mudo(video)
        video.setVideoURI(android.net.Uri.fromFile(f))
        video.setOnPreparedListener { p -> p.isLooping = true; p.setVolume(0f, 0f); video.start() }
        raiz.addView(barraArriba("Vista previa del vídeo", "Máximo 6 segundos").apply {
            ((this as? android.view.ViewGroup)?.getChildAt(0))?.setOnClickListener { soltarReproductor(); video.stopPlayback(); f.delete(); fin() }
        }, FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        raiz.addView(tiraFiltros { videoConFiltro(f, video) }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = d(140) })
        raiz.addView(Ui.texto(this,"Enviar vídeo",16f,Color.WHITE,true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(0xFF6254D9.toInt(),d(24).toFloat())
            setPadding(d(20),d(12),d(20),d(12))
            setOnClickListener {
                isEnabled = false
                val boton = this
                fun subir(u: android.net.Uri) = enFondo({
                    try {
                        val meta = android.media.MediaMetadataRetriever()
                        val duracion = try { meta.setDataSource(f.absolutePath); meta.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L } finally { meta.release() }
                        if (duracion !in 1L..6000L) throw Api.Error(0,"El vídeo debe durar máximo 6 segundos")
                        val tam = contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } ?: f.length()
                        val id = Api.subir("video",{ contentResolver.openInputStream(u)!! },tam,"inst.mp4","video/mp4") {}
                        Api.post("/api/instantaneas","video_subida" to id,"duracion" to duracion,"audiencia" to audiencia)
                    } finally { runOnUiThread { boton.isEnabled = true } }
                }) { soltarReproductor(); video.stopPlayback(); f.delete(); Ui.aviso(this@InstantaneasActivity,"Instantánea enviada"); cargar() }
                // ✨ Con filtro: primero se le aplica al video y luego se envía
                if (filtro != Filtros.NORMAL) Convertidor.convertir(this@InstantaneasActivity, android.net.Uri.fromFile(f), 0, { u -> subir(u) }, filtro = filtro)
                else subir(android.net.Uri.fromFile(f))
            }
        },FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = d(76) })
        raiz.addView(Ui.texto(this,"Volver a grabar",16f,Color.WHITE,true).apply {
            gravity = Gravity.CENTER; setPadding(d(16),d(16),d(16),d(24))
            setOnClickListener { soltarReproductor(); video.stopPlayback(); f.delete(); fin() }
        },FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
    }

    private fun disparar(boton: View) {
        val c = captura ?: return
        if (ocupada) return; ocupada = true
        boton.animate().scaleX(0.85f).scaleY(0.85f).setDuration(90).withEndAction { boton.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start()
        visor?.animate()?.alpha(0.2f)?.setDuration(60)?.withEndAction { visor?.animate()?.alpha(1f)?.setDuration(160)?.start() }?.start()
        val f = java.io.File(java.io.File(cacheDir, "adjuntos").apply { mkdirs() }, "inst_${System.currentTimeMillis()}.jpg")
        val frontal = !trasera
        val iluminar = frontal && flash == androidx.camera.core.ImageCapture.FLASH_MODE_ON
        val brillo = window.attributes.screenBrightness
        val luz = View(this).apply { setBackgroundColor(Color.WHITE) }
        fun apagarLuz() { raiz.removeView(luz); window.attributes = window.attributes.apply { screenBrightness = brillo } }
        val metadata = androidx.camera.core.ImageCapture.Metadata().apply { isReversedHorizontal = frontal }
        val tomarFoto = Runnable {
        c.takePicture(androidx.camera.core.ImageCapture.OutputFileOptions.Builder(f).setMetadata(metadata).build(), androidx.core.content.ContextCompat.getMainExecutor(this),
            object : androidx.camera.core.ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(o: androidx.camera.core.ImageCapture.OutputFileResults) {
                    apagarLuz()
                    apagarCamara()
                    enviarVista(androidx.core.content.FileProvider.getUriForFile(this@InstantaneasActivity, "$packageName.archivos", f))
                }
                override fun onError(e: androidx.camera.core.ImageCaptureException) { apagarLuz(); ocupada = false; Ui.aviso(this@InstantaneasActivity, "No pude tomar la foto") }
            })
        }
        if (iluminar) {
            window.attributes = window.attributes.apply { screenBrightness = 1f }
            raiz.addView(luz, FrameLayout.LayoutParams(-1,-1))
            luz.postDelayed(tomarFoto, 350)
        } else tomarFoto.run()
    }

    /** El cuadrito: mis instantáneas de hoy, quién las vio y con qué reaccionó. */
    private fun mias() {
        raiz.tag = "galeria"
        apagarCamara()
        raiz.removeAllViews(); raiz.background = resources.getDrawable(R.drawable.fondo_inicio, theme)
        val encabezado = Ui.fila(this).apply {
            setPadding(d(12), d(36), d(12), d(10))
            addView(Ui.icono(context, R.drawable.ic_atras, Color.WHITE, 24).apply { setPadding(d(12), d(12), d(12), d(12)); contentDescription = "Atrás"; setOnClickListener { onBackPressed() } }, LinearLayout.LayoutParams(d(48), d(48)))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(d(8), 0, 0, 0)
                addView(Ui.texto(context, "Tus instantáneas", 17f, Color.WHITE, true)); addView(Ui.texto(context, "Se borran al verlas · duran 24 h", 12f, 0xFFBBBBBB.toInt())) }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 18), Ui.dp(context, 12), Ui.dp(context, 18), Ui.dp(context, 40)) }
        if (mias.length() == 0) col.addView(Ui.texto(this, "Todavía no has enviado instantáneas hoy.\nTómate una y aquí verás quién la vio. 📸", 15f, 0xFFCCCCCC.toInt()).apply {
            gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 120), 0, 0) })
        else {
            col.addView(Ui.texto(this, "Tus instantáneas de hoy", 15f, Color.WHITE, true).apply { setPadding(0, 0, 0, Ui.dp(context, 10)) })
            val ancho = (resources.displayMetrics.widthPixels - d(52)) / 3
            var fila = Ui.fila(this)
            for (i in 0 until mias.length()) {
                if (i % 3 == 0) { fila = Ui.fila(this); col.addView(fila) }
                val m = mias.getJSONObject(i)
                val vistos = m.optJSONArray("vistos") ?: JSONArray()
                val tile = FrameLayout(this).apply {
                    background = Ui.fondo(0xFF252529.toInt(), d(24).toFloat()); redondo(this, 24)
                    addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; Imagenes.poner(this, m.optString("foto"), 600) }, FrameLayout.LayoutParams(-1,-1))
                    val reacciones = (0 until vistos.length()).count { k -> !vistos.getJSONObject(k).isNull("reaccion") && vistos.getJSONObject(k).optString("reaccion").isNotEmpty() }
                    addView(Ui.texto(context, "♥ $reacciones", 12f, Color.WHITE, true).apply { setShadowLayer(4f,0f,1f,Color.BLACK); setPadding(d(6),d(6),d(6),0) }, FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END))
                    setOnClickListener {
                        verMia(i)
                    }
                }
                fila.addView(tile, LinearLayout.LayoutParams(ancho,ancho).apply { setMargins(0,0,d(8),d(8)) })
            }
        }
        raiz.addView(android.widget.ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1).apply { topMargin = d(96) })
        raiz.addView(encabezado, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        encabezado.bringToFront()
    }

    private fun verMia(indice: Int) {
        raiz.tag = "detalle_mia"
        val m = mias.optJSONObject(indice) ?: return
        val vistos = m.optJSONArray("vistos") ?: JSONArray()
        raiz.removeAllViews(); raiz.setBackgroundColor(Color.BLACK)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(16),d(36),d(16),d(20)) }
        raiz.addView(col, FrameLayout.LayoutParams(-1,-1))
        val fecha = m.optLong("creado")
        val cab = FrameLayout(this)
        col.addView(cab,LinearLayout.LayoutParams(-1,d(54)))
        cab.addView(Ui.icono(this,R.drawable.ic_cerrar,Color.WHITE,24).apply { setPadding(d(12),d(12),d(12),d(12)); contentDescription="Atrás"; setOnClickListener { onBackPressed() } },FrameLayout.LayoutParams(d(48),-1,Gravity.START))
        cab.addView(Ui.texto(this,java.text.SimpleDateFormat("dd MMM",java.util.Locale.getDefault()).format(java.util.Date(fecha)) + "\n" + java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(fecha)),14f,Color.WHITE,true).apply { gravity=Gravity.CENTER },FrameLayout.LayoutParams(-2,-1,Gravity.CENTER))
        cab.addView(object : View(this) {
            private val pincel = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; strokeWidth = d(2).toFloat(); style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
            }
            override fun onDraw(c: android.graphics.Canvas) {
                super.onDraw(c)
                val x = width / 2f; val y = height / 2f; val u = d(1).toFloat()
                c.drawLine(x,y-10*u,x,y+3*u,pincel)
                c.drawLine(x-5*u,y-2*u,x,y+3*u,pincel)
                c.drawLine(x+5*u,y-2*u,x,y+3*u,pincel)
                val p = android.graphics.Path().apply { moveTo(x-10*u,y+4*u); lineTo(x-10*u,y+10*u); lineTo(x+10*u,y+10*u); lineTo(x+10*u,y+4*u) }
                c.drawPath(p,pincel)
            }
        }.apply { contentDescription="Descargar instantánea"; setOnClickListener { descargarMia(m) } },FrameLayout.LayoutParams(d(48),d(48),Gravity.END or Gravity.CENTER_VERTICAL))
        val marco = FrameLayout(this).apply { background = Ui.fondo(0xFF222225.toInt(),d(48).toFloat()); redondo(this,48) }
        val lado = minOf(resources.displayMetrics.widthPixels-d(40), (resources.displayMetrics.heightPixels*0.43f).toInt())
        col.addView(marco,LinearLayout.LayoutParams(lado,lado).apply { gravity=Gravity.CENTER_HORIZONTAL; setMargins(0,d(12),0,d(12)) })
        marco.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; Imagenes.poner(this,m.optString("foto"),1600) },FrameLayout.LayoutParams(-1,-1))
        if (!m.isNull("video") && m.optString("video").isNotEmpty()) {
            enFondo({
                CacheEstados.obtener(this,m.getString("video"))
            }) { f ->
                if (!marco.isAttachedToWindow) return@enFondo
                else {
                    val v = android.widget.VideoView(this)
                    marco.addView(v,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                    v.addOnAttachStateChangeListener(object: View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(view:View) {}
                        override fun onViewDetachedFromWindow(view:View) { v.stopPlayback() }
                    })
                    mudo(v)
                    v.setVideoURI(android.net.Uri.fromFile(f)); v.setOnPreparedListener { it.isLooping = true; it.setVolume(0f, 0f); v.start() }
                }
            }
        }
        val personas = Ui.fila(this)
        for(k in 0 until vistos.length()) {
            val visto = vistos.optJSONObject(k) ?: continue
            val u = visto.optJSONObject("usuario")
            val item = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER }
            val avatar = FrameLayout(this)
            avatar.addView(ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP; background=Ui.fondo(0xFF333333.toInt(),d(22).toFloat()); redondo(this,22); u?.optString("foto")?.takeIf { it.isNotBlank() && it != "null" }?.let { Imagenes.poner(this,it,120) } },FrameLayout.LayoutParams(d(42),d(42)))
            avatar.addView(Ui.texto(this,visto.optString("reaccion").takeUnless { it=="null" }.orEmpty(),14f,Color.WHITE),FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END))
            item.addView(avatar,LinearLayout.LayoutParams(d(48),d(48)))
            item.addView(Ui.texto(this,u?.optString("nombre").orEmpty(),10f,Color.WHITE).apply { maxLines=1; gravity=Gravity.CENTER },LinearLayout.LayoutParams(d(74),-2))
            personas.addView(item)
        }
        col.addView(Ui.texto(this,"${vistos.length()} vistas",12f,0xFFBBBBBB.toInt()))
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(personas) })
        col.addView(View(this),LinearLayout.LayoutParams(1,0,1f))
        val tira = Ui.fila(this)
        for(k in 0 until mias.length()) {
            val item = mias.getJSONObject(k)
            tira.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; background = Ui.fondo(if(k==indice) Color.WHITE else 0xFF222225.toInt(),d(12).toFloat()); redondo(this,12)
                setPadding(if(k==indice)d(3) else 0,if(k==indice)d(3) else 0,if(k==indice)d(3) else 0,if(k==indice)d(3) else 0)
                Imagenes.poner(this,item.optString("foto"),240); setOnClickListener { verMia(k) }
            },LinearLayout.LayoutParams(d(34),d(34)).apply { marginEnd=d(3) })
        }
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(tira) })
        col.addView(Ui.texto(this,"Eliminar instantánea",14f,0xFFFF7777.toInt()).apply {
            gravity=Gravity.CENTER; setPadding(0,d(12),0,0)
            setOnClickListener { android.app.AlertDialog.Builder(this@InstantaneasActivity).setMessage("¿Eliminar esta instantánea?").setNegativeButton("Cancelar",null).setPositiveButton("Eliminar") { _,_ ->
                enFondo({ Api.post("/api/instantaneas/${m.optInt("id")}/borrar") }) { enFondo({ Api.get("/api/instantaneas") }) { res -> mias=res.optJSONArray("mias") ?: JSONArray(); mias() } }
            }.show() }
        })
    }

    private fun descargarMia(m: org.json.JSONObject) {
        enFondo({
            val video = !m.isNull("video") && m.optString("video").isNotEmpty()
            val ruta = if(video) m.getString("video") else "/fotos/" + m.getString("foto").substringAfterLast("/")
            val archivo = java.io.File.createTempFile("inst_guardar_",if(video) ".mp4" else ".jpg",cacheDir)
            try {
                Api.descargar(ruta,archivo) {}
                val valores = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"Asuna_${System.currentTimeMillis()}" + if(video) ".mp4" else ".jpg")
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE,if(video) "video/mp4" else "image/jpeg")
                    if(android.os.Build.VERSION.SDK_INT>=29) put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,if(video) "Movies/Asuna" else "Pictures/Asuna")
                }
                val coleccion = if(video) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = contentResolver.insert(coleccion,valores) ?: throw java.io.IOException("No se pudo guardar")
                try { archivo.inputStream().use { entrada -> (contentResolver.openOutputStream(uri) ?: throw java.io.IOException("No se pudo abrir")).use { entrada.copyTo(it) } } }
                catch(e:Exception) { contentResolver.delete(uri,null,null); throw e }
            } finally { archivo.delete() }
        }) { Ui.aviso(this,"Guardada en tu galería") }
    }

    private fun tomar() { startActivityForResult(Intent(this, CamaraActivity::class.java).putExtra("clasica", true), 40) }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 40 || res != RESULT_OK) { if (req == 40 && recibidas.length() == 0 && mias.length() == 0 && intent.getBooleanExtra("camara", false)) finish(); return }
        val uri = data?.data ?: return
        enviarVista(uri)
    }

    /** Como Instagram: la foto tal cual, un texto corto opcional y Enviar. */
    private fun enviarVista(uri: android.net.Uri) {
        raiz.removeAllViews(); raiz.tag = "foto_previa"
        raiz.setBackgroundColor(Color.BLACK)
        filtro = Filtros.NORMAL
        var base: android.graphics.Bitmap? = null        // la foto sin filtro
        var conFiltro: android.graphics.Bitmap? = null   // la foto con el filtro elegido (lo que se envía)
        val vista = ImageView(this)
        enFondo({ Ui.fotoEnBase64(this, uri, 1440)?.let { val b = android.util.Base64.decode(it, android.util.Base64.DEFAULT); android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) } }) { b ->
            if (b != null) { base = b; if (filtro == Filtros.NORMAL) vista.setImageBitmap(b) }
        }
        raiz.addView(vista.apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(uri)
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, ol: android.graphics.Outline) { ol.setRoundRect(0, 0, v.width, v.height, Ui.dp(context, 22).toFloat()) } }
            clipToOutline = true },
            FrameLayout.LayoutParams(-1, -1).apply { setMargins(Ui.dp(this@InstantaneasActivity, 8), Ui.dp(this@InstantaneasActivity, 30), Ui.dp(this@InstantaneasActivity, 8), Ui.dp(this@InstantaneasActivity, 86)) })
        // ✍️ Texto escrito directo sobre la foto
        val escrito = android.widget.EditText(this).apply {
            background = null; gravity = Gravity.CENTER; textSize = 28f; setTextColor(Color.WHITE); setHintTextColor(0xCCFFFFFF.toInt())
            hint = "Toca para escribir"; typeface = android.graphics.Typeface.DEFAULT_BOLD; setShadowLayer(10f, 0f, 2f, 0xCC000000.toInt())
            filters = arrayOf(android.text.InputFilter.LengthFilter(80)); setPadding(Ui.dp(context, 24), 0, Ui.dp(context, 24), 0) }
        raiz.addView(escrito, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        escrito.postDelayed({ escrito.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(escrito, 0) }, 350)
        raiz.addView(barraArriba("Nueva instantánea", "Para: ${nombreAudiencia()} · se borra al verla").apply { tag = "vista_envio"
            ((this as? android.view.ViewGroup)?.getChildAt(0))?.setOnClickListener { fin() } }, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val fila = Ui.fila(this).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 30), Ui.dp(context, 14), Ui.dp(context, 28))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xAA000000.toInt(), 0)) }
        val campo = escrito
        raiz.addView(tiraFiltros { i ->
            val b = base ?: run { Ui.aviso(this, "Un momento, cargando la foto…"); return@tiraFiltros }
            if (i == Filtros.NORMAL) { conFiltro = null; vista.setImageBitmap(b); return@tiraFiltros }
            Ui.aviso(this, "✨ ${Filtros.NOMBRES[i]}…")
            enFondo({ Filtros.aplicar(b, i) }) { if (filtro == i) { conFiltro = it; vista.setImageBitmap(it) } }
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = d(100) })
        fila.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val enviar = Ui.fila(this).apply { gravity = Gravity.CENTER; background = Ui.fondo(Color.WHITE, Ui.dp(context, 24).toFloat()); setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 14), 0)
            addView(Ui.texto(context, "Enviar", 15f, Ui.NEGRO, true))
            addView(Ui.icono(context, R.drawable.ic_enviar, Ui.NEGRO, 18), LinearLayout.LayoutParams(Ui.dp(context, 18), Ui.dp(context, 18)).apply { leftMargin = Ui.dp(context, 6) }) }
        enviar.setOnClickListener {
            if (filtro != Filtros.NORMAL && conFiltro == null) { Ui.aviso(this, "Espera a que se aplique el filtro ✨"); return@setOnClickListener }
            enviar.isEnabled = false; enviar.alpha = 0.6f
            val listo = if (filtro != Filtros.NORMAL) conFiltro else null
            enFondo({
                val f = java.io.File(cacheDir, "inst_${System.currentTimeMillis()}.jpg")
                if (listo != null) f.outputStream().use { listo.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                else {
                    val b64 = Ui.fotoEnBase64(this, uri, 1440) ?: throw Api.Error(0, "No pude leer la foto")
                    f.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                }
                val id = Api.subir("foto", { f.inputStream() }, f.length(), "inst.jpg", "image/jpeg") { }
                f.delete()
                Api.post("/api/instantaneas", "foto_subida" to id, "texto" to campo.text.toString().trim(), "audiencia" to audiencia)
            }) { Ui.aviso(this, "📸 Instantánea enviada"); cargar(); raiz.background = resources.getDrawable(R.drawable.fondo_inicio, theme) }
        }
        fila.addView(enviar, LinearLayout.LayoutParams(-2, Ui.dp(this, 48)).apply { leftMargin = Ui.dp(this@InstantaneasActivity, 8) })
        raiz.addView(fila, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Desde "Tus instantáneas" o desde la foto por enviar se vuelve a la cámara; desde la cámara se sale
        when (raiz.tag) {
            "detalle_mia" -> mias()
            "galeria", "foto_previa" -> fin()
            "video_previo" -> { soltarReproductor(); videoPendiente?.delete(); videoPendiente = null; fin() }
            "camara" -> { grabacion?.stop(); apagarCamara(); finish() }
            else -> super.onBackPressed()
        }
    }

    override fun finish() { super.finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
}
