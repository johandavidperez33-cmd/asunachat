package com.asuna.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import java.io.File

/** 📷 Cámara de AsunaChat: fotos y videos (círculo rojo y segundos al grabar), máxima calidad, flash, temporizador, cuadrícula, zoom, enfoque, brillo y formato. */
class CamaraActivity : ComponentActivity() {
    private lateinit var visor: PreviewView
    private var camara: Camera? = null
    private var captura: ImageCapture? = null
    private var trasera = true
    private var flash = ImageCapture.FLASH_MODE_OFF
    private var temporizador = 0
    private var formato = 0                 // 0 = 4:3 · 1 = 16:9
    private lateinit var rejilla: View
    private lateinit var cuenta: TextView
    private lateinit var btnFlash: TextView
    private lateinit var btnTimer: TextView
    private lateinit var btnFormato: TextView
    private lateinit var zoomTexto: TextView
    private var ocupada = false
    private lateinit var recientes: LinearLayout
    private var inicioX = 0f
    private var inicioY = 0f
    private var galeriaAbierta = false
    /** Las instantáneas siguen con la cámara de antes. */
    private val clasica by lazy { intent.getBooleanExtra("clasica", false) }
    // 🎥 Modo video
    private var modoVideo = false
    private var videoCaptura: VideoCapture<Recorder>? = null
    private var grabacion: Recording? = null
    private var inicioGrabacion = 0L
    private lateinit var pildora: TextView
    private lateinit var centroDisparo: View
    private lateinit var etiquetaFoto: TextView
    private lateinit var etiquetaVideo: TextView
    private lateinit var etiquetaRetrato: TextView
    private var retrato = false          // 🌸 Modo retrato (fondo borroso)
    private var bokehNativo = false      // true = lo hace la cámara del celular; false = lo hace AsunaChat al tomar la foto
    private val reloj = android.os.Handler(android.os.Looper.getMainLooper())
    // ✨ Filtros de efecto (Espiral, Desplazamiento, Vintage, Ojo de pez): se ven en vivo y quedan en la foto o el video
    private var filtroCam = Filtros.NORMAL
    private lateinit var vistaFiltro: android.widget.ImageView
    @Volatile private var procesando = false
    private val hiloFiltro by lazy { android.os.HandlerThread("filtro").apply { start() } }
    private val manoFiltro by lazy { android.os.Handler(hiloFiltro.looper) }
    private val inicioFiltro = System.currentTimeMillis()
    private val relojFiltro = android.os.Handler(android.os.Looper.getMainLooper())
    private var hiloUsado = false
    private val cuadroFiltro = object : Runnable {
        override fun run() {
            if (filtroCam == Filtros.NORMAL || isFinishing) return
            val tipo = filtroCam
            if (!procesando) visor.bitmap?.let { b ->
                procesando = true; hiloUsado = true
                manoFiltro.post {
                    try {
                        val esc = 360f / maxOf(1, b.width)
                        val chico = android.graphics.Bitmap.createScaledBitmap(b, 360, maxOf(1, (b.height * esc).toInt()), true)
                        val listo = Filtros.aplicar(chico, tipo, (System.currentTimeMillis() - inicioFiltro) / 1000.0)
                        runOnUiThread { if (filtroCam == tipo) { vistaFiltro.setImageBitmap(listo); vistaFiltro.visibility = View.VISIBLE } }
                    } catch (_: Exception) { } finally { procesando = false }
                }
            }
            relojFiltro.postDelayed(this, 50)
        }
    }

    private fun elegirFiltroCam(i: Int) {
        filtroCam = i
        relojFiltro.removeCallbacks(cuadroFiltro)
        if (i == Filtros.NORMAL) { vistaFiltro.visibility = View.GONE; vistaFiltro.setImageDrawable(null) }
        else relojFiltro.post(cuadroFiltro)
    }

    /** Tira de filtros de la cámara (chips con emoji). */
    private fun tiraFiltrosCam(): View {
        val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), Ui.dp(context, 6)) }
        val chips = mutableListOf<TextView>()
        fun pintar() = chips.forEachIndexed { j, c -> c.background = Ui.fondo(if (j == filtroCam) 0xE6FFFFFF.toInt() else 0x59000000, Ui.dp(this, 16).toFloat()); c.setTextColor(if (j == filtroCam) Ui.NEGRO else Color.WHITE) }
        Filtros.NOMBRES.forEachIndexed { i, n ->
            val chip = Ui.texto(this, "${Filtros.EMOJIS[i]} $n", 12f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), Ui.dp(context, 6))
                setOnClickListener { if (grabacion == null && filtroCam != i) { elegirFiltroCam(i); pintar() } }
            }
            chips += chip
            fila.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(this@CamaraActivity, 6) })
        }
        pintar()
        return android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(fila) }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { inicioX = e.rawX; inicioY = e.rawY }
        if (e.actionMasked == MotionEvent.ACTION_UP && ::recientes.isInitialized) {
            val pos = IntArray(2); recientes.getLocationOnScreen(pos)
            if (inicioY >= pos[1] - Ui.dp(this, 24) && inicioY <= pos[1] + recientes.height &&
                inicioY - e.rawY > Ui.dp(this, 45) && kotlin.math.abs(e.rawX - inicioX) < inicioY - e.rawY) {
                val cancelar = MotionEvent.obtain(e); cancelar.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancelar); cancelar.recycle()
                abrirGaleria(); return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    private fun abrirGaleria() {
        if (ocupada || galeriaAbierta) return
        galeriaAbierta = true
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 72) }
        catch (_: Exception) { galeriaAbierta = false; Ui.aviso(this, "No pude abrir la galería") }
    }

    override fun onActivityResult(r: Int, c: Int, data: Intent?) {
        super.onActivityResult(r, c, data)
        if (r == 72) {
            galeriaAbierta = false
            if (c == RESULT_OK) data?.data?.let { elegirFoto(it) }
        }
    }

    private fun elegirFoto(uri: android.net.Uri) {
        if (ocupada) return
        setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish()
    }

    private fun permisoFotos() = if (android.os.Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_IMAGES" else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun cargarRecientes() {
        recientes.removeAllViews()
        if (clasica) recientes.addView(boton("▧") {
            if (ContextCompat.checkSelfPermission(this, permisoFotos()) != PackageManager.PERMISSION_GRANTED) {
                val permisos = if (android.os.Build.VERSION.SDK_INT >= 34) arrayOf(permisoFotos(), "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") else arrayOf(permisoFotos())
                requestPermissions(permisos, 73)
            } else abrirGaleria()
        })
        Thread {
            val fotos = mutableListOf<Pair<android.net.Uri, android.graphics.Bitmap>>()
            try {
                val base = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                contentResolver.query(base, arrayOf("_id"), null, null, "date_added DESC")?.use { c ->
                    while (fotos.size < 24 && c.moveToNext()) {
                        val uri = android.content.ContentUris.withAppendedId(base, c.getLong(0))
                        val bm = try {
                            if (android.os.Build.VERSION.SDK_INT >= 29) contentResolver.loadThumbnail(uri, android.util.Size(144, 144), null)
                            else android.provider.MediaStore.Images.Thumbnails.getThumbnail(contentResolver, c.getLong(0), android.provider.MediaStore.Images.Thumbnails.MINI_KIND, null)
                        } catch (_: Exception) { null }
                        if (bm != null) fotos.add(uri to bm)
                    }
                }
            } catch (_: Exception) {}
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                for ((uri, bm) in fotos) recientes.addView(android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setImageBitmap(bm)
                    if (!clasica) { outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, Ui.dp(v.context, 10).toFloat()) } }; clipToOutline = true }
                    setOnClickListener { elegirFoto(uri) }
                }, LinearLayout.LayoutParams(Ui.dp(this, if (clasica) 64 else 52), Ui.dp(this, if (clasica) 64 else 52)).apply { rightMargin = Ui.dp(this@CamaraActivity, if (clasica) 4 else 6) })
            }
        }.start()
    }

    /** Cuadrícula de 3x3 para encuadrar. */
    inner class Rejilla(c: android.content.Context) : View(c) {
        private val p = android.graphics.Paint().apply { color = 0x66FFFFFF; strokeWidth = 1.5f }
        override fun onDraw(cv: android.graphics.Canvas) {
            for (i in 1..2) { cv.drawLine(width * i / 3f, 0f, width * i / 3f, height.toFloat(), p); cv.drawLine(0f, height * i / 3f, width.toFloat(), height * i / 3f, p) }
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = Color.BLACK
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        visor = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        raiz.addView(visor, FrameLayout.LayoutParams(-1, -1))
        vistaFiltro = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.FIT_XY; visibility = View.GONE }
        raiz.addView(vistaFiltro, FrameLayout.LayoutParams(-1, -1))
        rejilla = Rejilla(this).apply { visibility = View.GONE }
        raiz.addView(rejilla, FrameLayout.LayoutParams(-1, -1))
        cuenta = Ui.texto(this, "", 96f, Color.WHITE, true).apply { gravity = Gravity.CENTER; visibility = View.GONE; setShadowLayer(12f, 0f, 0f, Color.BLACK) }
        raiz.addView(cuenta, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        if (clasica) {
            // Arriba: cerrar · flash · temporizador · cuadrícula · formato
            val arriba = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 12), Ui.dp(context, 34), Ui.dp(context, 12), Ui.dp(context, 10)) }
            arriba.addView(boton("✕") { finish() })
            arriba.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            btnFlash = boton("⚡ No") { cambiarFlash() }; arriba.addView(btnFlash)
            btnTimer = boton("⏱ No") { temporizador = when (temporizador) { 0 -> 3; 3 -> 10; else -> 0 }; btnTimer.text = if (temporizador == 0) "⏱ No" else "⏱ ${temporizador}s" }; arriba.addView(btnTimer)
            arriba.addView(boton("#") { rejilla.visibility = if (rejilla.visibility == View.VISIBLE) View.GONE else View.VISIBLE })
            btnFormato = boton("4:3") { formato = 1 - formato; btnFormato.text = if (formato == 0) "4:3" else "16:9"; iniciar() }; arriba.addView(btnFormato)
            raiz.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

            // Abajo: brillo · zoom · disparador · cambiar cámara
            val abajo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, 0, 0, Ui.dp(context, 28)) }
            val brillo = SeekBar(this).apply { max = 100; progress = 50 }
            abajo.addView(Ui.fila(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 24), 0, Ui.dp(context, 24), Ui.dp(context, 6))
                addView(Ui.texto(context, "☀", 18f, Color.WHITE)); addView(brillo, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            brillo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, v: Int, u: Boolean) {
                    val c = camara ?: return; val r = c.cameraInfo.exposureState.exposureCompensationRange
                    if (r.lower == 0 && r.upper == 0) return
                    c.cameraControl.setExposureCompensationIndex(r.lower + (r.upper - r.lower) * v / 100)
                }
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
            val zooms = Ui.fila(this).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, Ui.dp(context, 14)) }
            for (z in listOf(1f, 2f, 5f)) zooms.addView(Ui.texto(this, if (z == 1f) "1x" else "${z.toInt()}x", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = Ui.fondo(0x66000000, Ui.dp(context, 17).toFloat())
                setOnClickListener { camara?.cameraControl?.setZoomRatio(z) }
            }, LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)).apply { setMargins(Ui.dp(this@CamaraActivity, 6), 0, Ui.dp(this@CamaraActivity, 6), 0) })
            zoomTexto = Ui.texto(this, "", 12f, Color.WHITE)
            abajo.addView(zoomTexto)
            abajo.addView(zooms)
            abajo.addView(Ui.texto(this, "━", 20f, Color.WHITE).apply { gravity = Gravity.CENTER; setOnClickListener { abrirGaleria() } })
            recientes = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL }
            abajo.addView(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(recientes)
            }, LinearLayout.LayoutParams(-1, Ui.dp(this, 68)))
            cargarRecientes()
            // VIDEO · FOTO (como la cámara del celular)
            val modos = Ui.fila(this).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 12)) }
            etiquetaVideo = Ui.texto(this, "VIDEO", 13f, 0xB3FFFFFF.toInt(), true).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 5), Ui.dp(context, 14), Ui.dp(context, 5)); setOnClickListener { cambiarModo(true) } }
            etiquetaFoto = Ui.texto(this, "FOTO", 13f, Color.WHITE, true).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 5), Ui.dp(context, 14), Ui.dp(context, 5)); setOnClickListener { cambiarModo(false) } }
            etiquetaRetrato = Ui.texto(this, "RETRATO", 13f, 0xB3FFFFFF.toInt(), true).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 5), Ui.dp(context, 14), Ui.dp(context, 5)); setOnClickListener { cambiarModo(false, true) } }
            modos.addView(etiquetaVideo); modos.addView(etiquetaFoto); modos.addView(etiquetaRetrato)
            abajo.addView(modos)
            pildora = Ui.texto(this, "● 00:00", 15f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; visibility = View.GONE; background = Ui.fondo(0xFFE53935.toInt(), Ui.dp(context, 16).toFloat())
                setPadding(Ui.dp(context, 14), Ui.dp(context, 6), Ui.dp(context, 14), Ui.dp(context, 6)) }
            raiz.addView(pildora, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = Ui.dp(this@CamaraActivity, 92) })
            val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL }
            fila.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            fila.addView(View(this), LinearLayout.LayoutParams(Ui.dp(this, 52), 1))
            val disparador = FrameLayout(this).apply {
                background = Ui.fondo(0, Ui.dp(context, 40).toFloat(), Color.WHITE).apply { setStroke(Ui.dp(context, 5), Color.WHITE) }
                centroDisparo = View(context).apply { background = Ui.fondo(Color.WHITE, Ui.dp(context, 31).toFloat()) }
                addView(centroDisparo, FrameLayout.LayoutParams(Ui.dp(context, 62), Ui.dp(context, 62), Gravity.CENTER))
                setOnClickListener { if (modoVideo) { if (grabacion == null) grabar(true) else pararGrabacion() } else disparar(this) }
                // Mantener presionado en modo foto = grabar video, soltar = parar
                setOnLongClickListener { if (!modoVideo && grabacion == null) { cambiarModo(true); grabar(false) }; true }
                setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP && grabacion != null && !modoVideoFijo) pararGrabacion(); false }
            }
            fila.addView(disparador, LinearLayout.LayoutParams(Ui.dp(this, 80), Ui.dp(this, 80)).apply { setMargins(Ui.dp(this@CamaraActivity, 28), 0, Ui.dp(this@CamaraActivity, 28), 0) })
            fila.addView(boton("⟲") { trasera = !trasera; visor.animate().rotationY(if (trasera) 0f else 180f).setDuration(250).withEndAction { visor.rotationY = 0f }.start(); iniciar() }.apply {
                textSize = 24f; layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 52), Ui.dp(context, 52)) })
            fila.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            abajo.addView(fila, LinearLayout.LayoutParams(-1, -2))
            raiz.addView(abajo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        } else {
        // ✨ Cámara nueva (chat, estados y perfil): pantalla completa y controles flotantes
        visor.scaleType = PreviewView.ScaleType.FILL_CENTER
        fun pastilla(t: String, hacer: () -> Unit) = Ui.texto(this, t, 13f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; background = Ui.fondo(0x59000000, Ui.dp(context, 18).toFloat())
            setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0); minWidth = Ui.dp(context, 36)
            layoutParams = LinearLayout.LayoutParams(-2, Ui.dp(context, 36)).apply { leftMargin = Ui.dp(context, 8) }
            setOnClickListener { hacer() } }
        fun circulo(icono: Int, tam: Int, hacer: () -> Unit) = FrameLayout(this).apply {
            background = Ui.fondo(0x59000000, Ui.dp(context, tam / 2).toFloat())
            addView(Ui.icono(context, icono, Color.WHITE, 22), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { hacer() } }
        val arriba = Ui.fila(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 14), Ui.dp(context, 38), Ui.dp(context, 14), Ui.dp(context, 24))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x99000000.toInt(), 0)) }
        arriba.addView(circulo(R.drawable.ic_cerrar, 40) { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))
        arriba.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        btnFlash = pastilla("⚡ No") { cambiarFlash() }; arriba.addView(btnFlash)
        btnTimer = pastilla("⏱ No") { temporizador = when (temporizador) { 0 -> 3; 3 -> 10; else -> 0 }; btnTimer.text = if (temporizador == 0) "⏱ No" else "⏱ ${temporizador}s" }; arriba.addView(btnTimer)
        arriba.addView(pastilla("#") { rejilla.visibility = if (rejilla.visibility == View.VISIBLE) View.GONE else View.VISIBLE })
        btnFormato = pastilla("4:3") { formato = 1 - formato; btnFormato.text = if (formato == 0) "4:3" else "16:9"; iniciar() }; arriba.addView(btnFormato)
        raiz.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val abajo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(context, 40), 0, Ui.dp(context, 26))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xB3000000.toInt(), 0)) }
        // Zoom en una cápsula
        val zooms = Ui.fila(this).apply { gravity = Gravity.CENTER; background = Ui.fondo(0x59000000, Ui.dp(context, 20).toFloat()); setPadding(Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4), Ui.dp(context, 4)) }
        for (z in listOf(1f, 2f, 5f)) zooms.addView(Ui.texto(this, if (z == 1f) "1x" else "${z.toInt()}", 12f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; setOnClickListener { camara?.cameraControl?.setZoomRatio(z) }
        }, LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)))
        zoomTexto = Ui.texto(this, "", 12f, Color.WHITE, true)
        abajo.addView(zoomTexto)
        abajo.addView(zooms, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = Ui.dp(this@CamaraActivity, 12) })
        // Fotos recientes, pequeñas y redondeadas
        recientes = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 10), 0, Ui.dp(context, 10), 0) }
        abajo.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(recientes) }, LinearLayout.LayoutParams(-1, Ui.dp(this, 56)))
        cargarRecientes()
        val modos = Ui.fila(this).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10)) }
        etiquetaVideo = Ui.texto(this, "VIDEO", 13f, 0xB3FFFFFF.toInt(), true).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 5), Ui.dp(context, 14), Ui.dp(context, 5)); setOnClickListener { cambiarModo(true) } }
        etiquetaFoto = Ui.texto(this, "FOTO", 13f, Color.WHITE, true).apply { background = Ui.fondo(0x59000000, Ui.dp(context, 14).toFloat()); setPadding(Ui.dp(context, 14), Ui.dp(context, 5), Ui.dp(context, 14), Ui.dp(context, 5)); setOnClickListener { cambiarModo(false) } }
        etiquetaRetrato = Ui.texto(this, "RETRATO", 13f, 0xB3FFFFFF.toInt(), true).apply { setPadding(Ui.dp(context, 14), Ui.dp(context, 5), Ui.dp(context, 14), Ui.dp(context, 5)); setOnClickListener { cambiarModo(false, true) } }
        modos.addView(etiquetaVideo); modos.addView(etiquetaFoto); modos.addView(etiquetaRetrato)
        abajo.addView(tiraFiltrosCam(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@CamaraActivity, 8) })
        abajo.addView(modos)
        pildora = Ui.texto(this, "● 00:00", 15f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; background = Ui.fondo(0xFFE53935.toInt(), Ui.dp(context, 16).toFloat())
            setPadding(Ui.dp(context, 14), Ui.dp(context, 6), Ui.dp(context, 14), Ui.dp(context, 6)) }
        raiz.addView(pildora, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = Ui.dp(this@CamaraActivity, 92) })
        // Galería · disparador · girar cámara
        val fila = Ui.fila(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(context, 34), 0, Ui.dp(context, 34), 0) }
        fila.addView(circulo(R.drawable.ic_img, 50) {
            if (ContextCompat.checkSelfPermission(this, permisoFotos()) != PackageManager.PERMISSION_GRANTED) {
                val permisos = if (android.os.Build.VERSION.SDK_INT >= 34) arrayOf(permisoFotos(), "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") else arrayOf(permisoFotos())
                requestPermissions(permisos, 73)
            } else abrirGaleria()
        }, LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50)))
        fila.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val disparador = FrameLayout(this).apply {
            background = Ui.fondo(0, Ui.dp(context, 39).toFloat(), Color.WHITE).apply { setStroke(Ui.dp(context, 4), Color.WHITE) }
            centroDisparo = View(context).apply { background = Ui.fondo(Color.WHITE, Ui.dp(context, 31).toFloat()) }
            addView(centroDisparo, FrameLayout.LayoutParams(Ui.dp(context, 62), Ui.dp(context, 62), Gravity.CENTER))
            setOnClickListener { if (modoVideo) { if (grabacion == null) grabar(true) else pararGrabacion() } else disparar(this) }
            setOnLongClickListener { if (!modoVideo && grabacion == null) { cambiarModo(true); grabar(false) }; true }
            setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP && grabacion != null && !modoVideoFijo) pararGrabacion(); false }
        }
        fila.addView(disparador, LinearLayout.LayoutParams(Ui.dp(this, 78), Ui.dp(this, 78)))
        fila.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val girar = circulo(R.drawable.ic_girar, 50) { }
        girar.setOnClickListener { trasera = !trasera; girar.animate().rotationBy(180f).setDuration(250).start()
            visor.animate().rotationY(if (trasera) 0f else 180f).setDuration(250).withEndAction { visor.rotationY = 0f }.start(); iniciar() }
        fila.addView(girar, LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50)))
        abajo.addView(fila, LinearLayout.LayoutParams(-1, -2))
        raiz.addView(abajo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        setContentView(raiz)

        // Pellizcar para zoom · tocar para enfocar
        val pellizco = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val c = camara ?: return false; val z = c.cameraInfo.zoomState.value ?: return false
                c.cameraControl.setZoomRatio((z.zoomRatio * d.scaleFactor).coerceIn(z.minZoomRatio, z.maxZoomRatio)); return true
            }
        })
        visor.setOnTouchListener { v, e ->
            pellizco.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_UP && !pellizco.isInProgress) {
                val punto = visor.meteringPointFactory.createPoint(e.x, e.y)
                camara?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(punto).build())
                anilloEnfoque(raiz, e.x, e.y); v.performClick()
            }
            true
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) iniciar()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(r: Int, p: Array<String>, g: IntArray) {
        super.onRequestPermissionsResult(r, p, g)
        if (r == 73) { cargarRecientes(); if (g.none { it == PackageManager.PERMISSION_GRANTED }) abrirGaleria(); return }
        if (r == 2) return
        if (r != 1) return
        if (g.firstOrNull() == PackageManager.PERMISSION_GRANTED) iniciar() else { Ui.aviso(this, "Permite la cámara para tomar fotos"); finish() }
    }

    private fun boton(t: String, hacer: () -> Unit) = Ui.texto(this, t, 14f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = Ui.fondo(0x66000000, Ui.dp(context, 18).toFloat())
        setPadding(Ui.dp(context, 12), Ui.dp(context, 7), Ui.dp(context, 12), Ui.dp(context, 7))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(context, 6) }
        setOnClickListener { hacer() }
    }

    private fun cambiarFlash() {
        flash = when (flash) { ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON; ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_AUTO; else -> ImageCapture.FLASH_MODE_OFF }
        btnFlash.text = when (flash) { ImageCapture.FLASH_MODE_ON -> "⚡ Sí"; ImageCapture.FLASH_MODE_AUTO -> "⚡ Auto"; else -> "⚡ No" }
        captura?.flashMode = flash
    }

    @Suppress("DEPRECATION")
    private fun iniciar() {
        val futuro = ProcessCameraProvider.getInstance(this)
        futuro.addListener({
            val prov = futuro.get()
            val prop = if (formato == 0) androidx.camera.core.AspectRatio.RATIO_4_3 else androidx.camera.core.AspectRatio.RATIO_16_9
            val vista = Preview.Builder().setTargetAspectRatio(prop).build().also { it.setSurfaceProvider(visor.surfaceProvider) }
            videoCaptura = VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD,
                androidx.camera.video.FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))).build())
            captura = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setTargetAspectRatio(prop).setFlashMode(flash)
                .setJpegQuality(100).build()
            var sel = if (trasera) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            bokehNativo = false
            if (retrato && !modoVideo) try {
                // 🌸 Retrato: usa el desenfoque de fondo del propio celular (no todos lo traen)
                val ext = androidx.camera.extensions.ExtensionsManager.getInstanceAsync(this, prov).get()
                if (ext.isExtensionAvailable(sel, androidx.camera.extensions.ExtensionMode.BOKEH)) { sel = ext.getExtensionEnabledCameraSelector(sel, androidx.camera.extensions.ExtensionMode.BOKEH); bokehNativo = true }
            } catch (_: Exception) { }
            try {
                prov.unbindAll()
                camara = if (modoVideo) prov.bindToLifecycle(this, sel, vista, videoCaptura) else prov.bindToLifecycle(this, sel, vista, captura)
                camara?.cameraInfo?.zoomState?.observe(this) { z -> zoomTexto.text = if (z.zoomRatio > 1.05f) String.format("%.1fx", z.zoomRatio) else "" }
            } catch (e: Exception) { Ui.aviso(this, "No pude abrir la cámara") }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun anilloEnfoque(raiz: FrameLayout, x: Float, y: Float) {
        val t = Ui.dp(this, 70)
        val a = View(this).apply { background = Ui.fondo(0, t / 2f, Color.WHITE).apply { setStroke(Ui.dp(context, 2), Color.WHITE) } }
        raiz.addView(a, FrameLayout.LayoutParams(t, t).apply { leftMargin = (x - t / 2).toInt(); topMargin = (y - t / 2).toInt() })
        a.scaleX = 1.4f; a.scaleY = 1.4f
        a.animate().scaleX(1f).scaleY(1f).setDuration(200).withEndAction { a.animate().alpha(0f).setStartDelay(500).setDuration(250).withEndAction { raiz.removeView(a) }.start() }.start()
    }

    private fun disparar(boton: View) {
        if (ocupada) return
        ocupada = true
        if (temporizador == 0) { tomar(boton); return }
        var n = temporizador
        cuenta.visibility = View.VISIBLE
        val h = android.os.Handler(mainLooper)
        h.post(object : Runnable { override fun run() {
            if (n == 0) { cuenta.visibility = View.GONE; tomar(boton); return }
            cuenta.text = "$n"; cuenta.scaleX = 1.6f; cuenta.scaleY = 1.6f; cuenta.alpha = 0f
            cuenta.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).start()
            n--; h.postDelayed(this, 1000)
        } })
    }

    private fun tomar(boton: View) {
        val c = captura ?: run { ocupada = false; return }
        boton.animate().scaleX(0.85f).scaleY(0.85f).setDuration(90).withEndAction { boton.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start()
        visor.animate().alpha(0.2f).setDuration(60).withEndAction { visor.animate().alpha(1f).setDuration(160).start() }.start()
        val f = File(File(cacheDir, "adjuntos").apply { mkdirs() }, "foto_${System.currentTimeMillis()}.jpg")
        // Cámara frontal: la foto sale igual a como se ve en la pantalla (como espejo, a pedido del dueño)
        c.takePicture(ImageCapture.OutputFileOptions.Builder(f).setMetadata(ImageCapture.Metadata().apply { isReversedHorizontal = !trasera }).build(), ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(o: ImageCapture.OutputFileResults) {
                val tipo = filtroCam
                if (retrato && !bokehNativo) {
                    Ui.aviso(this@CamaraActivity, "🌸 Aplicando retrato…")
                    Thread { try { Retrato.aplicar(f) } catch (_: Exception) { }
                        try { Filtros.aplicarArchivo(f, tipo) } catch (_: Throwable) { }
                        runOnUiThread { val uri = FileProvider.getUriForFile(this@CamaraActivity, "$packageName.archivos", f)
                            setResult(RESULT_OK, Intent().setData(uri).putExtra("4k", true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() } }.start()
                    return
                }
                if (tipo != Filtros.NORMAL) {
                    Ui.aviso(this@CamaraActivity, "✨ Aplicando ${Filtros.NOMBRES[tipo]}…")
                    Thread { try { Filtros.aplicarArchivo(f, tipo) } catch (_: Throwable) { }
                        runOnUiThread { val uri = FileProvider.getUriForFile(this@CamaraActivity, "$packageName.archivos", f)
                            setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() } }.start()
                    return
                }
                val uri = FileProvider.getUriForFile(this@CamaraActivity, "$packageName.archivos", f)
                setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish()
            }
            override fun onError(e: ImageCaptureException) { ocupada = false; Ui.aviso(this@CamaraActivity, "No pude tomar la foto") }
        })
    }

    // ---------- 🎥 Video ----------
    private var modoVideoFijo = true   // false = se grabó manteniendo presionado (soltar para parar)

    private fun cambiarModo(video: Boolean, conRetrato: Boolean = false) {
        if (grabacion != null || (modoVideo == video && retrato == conRetrato)) return
        retrato = conRetrato && !video
        etiquetaRetrato.setTextColor(if (retrato) Color.WHITE else 0xB3FFFFFF.toInt())
        etiquetaRetrato.background = if (retrato) Ui.fondo(0x55000000, Ui.dp(this, 14).toFloat()) else null
        if (video && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        modoVideo = video
        etiquetaVideo.setTextColor(if (video) Color.WHITE else 0xB3FFFFFF.toInt()); etiquetaFoto.setTextColor(if (video) 0xB3FFFFFF.toInt() else Color.WHITE)
        etiquetaVideo.background = if (video) Ui.fondo(0x55000000, Ui.dp(this, 14).toFloat()) else null
        etiquetaFoto.setTextColor(if (video || retrato) 0xB3FFFFFF.toInt() else Color.WHITE)
        etiquetaFoto.background = if (video || retrato) null else Ui.fondo(0x55000000, Ui.dp(this, 14).toFloat())
        centroDisparo.background = Ui.fondo(if (video) 0xFFE53935.toInt() else Color.WHITE, Ui.dp(this, 31).toFloat())
        iniciar()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun grabar(fijo: Boolean) {
        val vc = videoCaptura ?: return
        modoVideoFijo = fijo
        val f = File(File(cacheDir, "adjuntos").apply { mkdirs() }, "video_${System.currentTimeMillis()}.mp4")
        // Espera a que la cámara esté en modo video antes de grabar
        reloj.postDelayed({
            try {
                var p = vc.output.prepareRecording(this, FileOutputOptions.Builder(f).setDurationLimitMillis(180_000).build())
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) p = p.withAudioEnabled()
                grabacion = p.start(ContextCompat.getMainExecutor(this)) { ev ->
                    if (ev is VideoRecordEvent.Start) { inicioGrabacion = System.currentTimeMillis(); mostrarGrabando(true) }
                    if (ev is VideoRecordEvent.Finalize) {
                        grabacion = null; mostrarGrabando(false)
                        if (ev.hasError() && ev.error != VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED || f.length() == 0L) { Ui.aviso(this, "No pude grabar el video"); return@start }
                        val uri = FileProvider.getUriForFile(this, "$packageName.archivos", f)
                        val fin = { u: android.net.Uri -> setResult(RESULT_OK, Intent().setData(u).putExtra("video", true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() }
                        if (filtroCam != Filtros.NORMAL) Convertidor.convertir(this, uri, 0, fin, filtro = filtroCam) else fin(uri)
                    }
                }
            } catch (_: Exception) { Ui.aviso(this, "No pude grabar el video") }
        }, if (modoVideoFijo) 0L else 450L)
    }

    private fun pararGrabacion() { try { grabacion?.stop() } catch (_: Exception) { } }

    private fun mostrarGrabando(si: Boolean) {
        pildora.visibility = if (si) View.VISIBLE else View.GONE
        val r = Ui.dp(this, if (si) 8 else 31).toFloat()
        centroDisparo.background = Ui.fondo(if (modoVideo || si) 0xFFE53935.toInt() else Color.WHITE, r)
        centroDisparo.animate().scaleX(if (si) 0.55f else 1f).scaleY(if (si) 0.55f else 1f).setDuration(180).start()
        reloj.removeCallbacksAndMessages(null)
        if (si) reloj.post(object : Runnable { override fun run() {
            val seg = ((System.currentTimeMillis() - inicioGrabacion) / 1000).toInt()
            pildora.text = String.format("%s %02d:%02d", if (seg % 2 == 0) "●" else "○", seg / 60, seg % 60)
            reloj.postDelayed(this, 500)
        } })
    }

    override fun onPause() { super.onPause(); pararGrabacion() }
    override fun onDestroy() { relojFiltro.removeCallbacksAndMessages(null); if (hiloUsado) hiloFiltro.quitSafely(); super.onDestroy() }
}
