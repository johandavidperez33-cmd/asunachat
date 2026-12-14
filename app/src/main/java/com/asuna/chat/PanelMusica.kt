package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import org.json.JSONArray
import java.io.File

class PanelMusica(private val a: Activity, private val mini: MiniMusica) : LinearLayout(a) {
    private val prefs = a.getSharedPreferences("musica-${Api.miId}", 0)
    private val biblioteca = Pista.catalogo.toMutableList()
    private val buscar = Ui.campo(a, "Canción, artista o álbum")
    private val filtros = Ui.fila(a)
    private val resultados = Ui.columna(a, 0)
    private val scroll = ListView(a)
    private var lista = ""
    private val libres = mutableListOf<Pista>()
    private val red = mutableListOf<Pista>()
    private val ejecutor = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var solicitud: java.util.concurrent.Future<*>? = null
    private var activa = false
    private var generacion = 0
    private var pagina = 0
    private var estado = ""
    private var hayMas = false
    private val consultar = Runnable { cargar(0) }

    fun abrir() {
        if (activa) return
        activa = true
        ejecutor.execute {
            val pistas = a.assets.open("incompetech.tsv").bufferedReader().useLines { Catalogos.libres(it) }
            a.runOnUiThread {
                if (!a.isDestroyed) {
                    libres.addAll(pistas)
                    pintar()
                }
            }
        }
        actualizar()
    }

    override fun onDetachedFromWindow() {
        generacion++
        removeCallbacks(consultar)
        cerrarVideo()
        ejecutor.shutdownNow()
        super.onDetachedFromWindow()
    }

    private fun actualizar() {
        cerrarVideo()
        removeCallbacks(consultar)
        solicitud?.cancel(true)
        generacion++
        red.clear()
        hayMas = false
        pagina = 0
        estado = ""
        val destino = BusquedaYouTube.proveedor(lista, buscar.text.toString())
        if (destino == null && activa && (lista.isEmpty() || lista in Catalogos.remotos)) {
            val texto = buscar.text.toString().trim()
            if (texto.isEmpty() && lista == Catalogos.APPLE) estado = "Escribe un artista, canción o álbum"
            else if (texto.length == 1) estado = "Escribe al menos dos caracteres"
            else {
                estado = "Buscando en ${lista.ifEmpty { Catalogos.AUDIUS }}…"
                postDelayed(consultar, if (texto.isEmpty()) 0L else 550L)
            }
        }
        pintar()
        scroll.setSelection(0)
    }

    private fun cargar(n: Int) {
        val turno = ++generacion
        val fuente = lista.ifEmpty { Catalogos.AUDIUS }
        val consulta = buscar.text.toString().trim()
        estado = "Buscando en $fuente…"
        hayMas = false
        pintar()
        solicitud = ejecutor.submit {
            val r = runCatching { Catalogos.consultar(fuente, consulta, n) }
            a.runOnUiThread {
                if (turno != generacion || a.isDestroyed) return@runOnUiThread
                val nuevas = r.getOrNull().orEmpty().filter { p -> red.none { it.url == p.url } }
                red.addAll(nuevas)
                pagina = n
                hayMas = nuevas.isNotEmpty() && fuente != Catalogos.APPLE
                estado = when {
                    r.isFailure -> "No se pudo consultar $fuente"
                    nuevas.isEmpty() -> "Sin más resultados en $fuente"
                    fuente == Catalogos.APPLE -> "Abrir en Apple Music ↗"
                    consulta.isEmpty() && fuente == Catalogos.AUDIUS -> "Tendencias de Audius"
                    else -> "$fuente · ${red.size} resultados"
                }
                pintar()
            }
        }
    }

    private var video: PanelYouTube? = null

    fun cerrarVideo(): Boolean {
        val panel = video ?: return false
        video = null
        panel.liberar()
        removeView(panel)
        scroll.visibility = VISIBLE
        return true
    }

    fun volverVideo(): Boolean = video?.atras() == true || cerrarVideo()

    private fun youtube(nombre: String) {
        val q = buscar.text.toString().trim()
        if (q.isEmpty()) return
        if (ServicioMusica.enLlamada) return Ui.aviso(a, "Termina la llamada para escuchar música")
        cerrarVideo()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(buscar.windowToken, 0)
        buscar.clearFocus()
        val panel = runCatching {
            PanelYouTube(a, q, nombre == BusquedaYouTube.MUSICA) { cerrarVideo() }
        }.getOrElse {
            Ui.aviso(a, "Actualiza Android System WebView para reproducir YouTube aquí")
            return
        }
        ServicioMusica.interrumpir()
        video = panel
        scroll.visibility = GONE
        addView(panel, LayoutParams(-1, 0, 1f))
    }

    private fun externo(url: String) {
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            Ui.aviso(a, "No hay navegador disponible")
        }
    }

    private fun recordar(p: Pista) {
        if (p !in red && p !in libres) return
        if (biblioteca.none { it.url == p.url }) biblioteca.add(p)
        prefs.edit().putString("audio:${p.url}",
            JSONArray(listOf(p.titulo, p.artista, p.album)).toString()).apply()
    }

    private fun dp(n: Int) = Ui.dp(a, n)
    private fun accion(t: String, activa: Boolean = false, click: () -> Unit) =
        Ui.texto(a, t, 14f, if (activa) Ui.NEGRO else Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER
            background = Ui.fondo(if (activa) Ui.TEXTO else Ui.PANEL2, dp(20).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LayoutParams(-2, -2).apply { setMargins(0, dp(5), dp(5), dp(5)) }
            setOnClickListener { click() }
        }

    init {
        orientation = VERTICAL
        setPadding(dp(14), 0, dp(10), dp(80))
        prefs.all.filterKeys { it.startsWith("audio:") }.forEach { (key, value) ->
            val datos = JSONArray(value.toString())
            biblioteca.add(Pista(key.removePrefix("audio:"), datos.getString(0), datos.getString(1), datos.getString(2)))
        }
        addView(Ui.fila(a).apply {
            addView(Ui.texto(a, "Asuna Music", 23f, Ui.TEXTO, true), LayoutParams(0, -2, 1f))
            addView(accion("＋ Audio") {
                a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "audio/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }, 7104)
            })
        })
        buscar.setSingleLine()
        buscar.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        buscar.setOnEditorActionListener { v, action, event ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH &&
                (event?.keyCode != android.view.KeyEvent.KEYCODE_ENTER ||
                    event.action != android.view.KeyEvent.ACTION_UP)) return@setOnEditorActionListener false
            BusquedaYouTube.proveedor(lista, v.text.toString())?.let { youtube(it) }
            a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(v.windowToken, 0)
            true
        }
        buscar.doAfterTextChanged { actualizar() }
        addView(buscar)
        addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(filtros) })
        scroll.addHeaderView(resultados, null, false)
        scroll.divider = null
        addView(scroll, LayoutParams(-1, 0, 1f))
        seleccionar("")
    }

    private fun listas() = prefs.all.keys.filter { it.startsWith("lista:") }.sorted()
    private fun leer(key: String) = prefs.getStringSet(key, emptySet()).orEmpty()
    private fun seleccionar(key: String) {
        lista = key
        buscar.hint = when (key) {
            "", BusquedaYouTube.VIDEO -> "Buscar en YouTube"
            BusquedaYouTube.MUSICA -> "Buscar en YouTube Music"
            else -> "Canción, artista o álbum"
        }
        filtros.removeAllViews()
        for (k in listOf("", BusquedaYouTube.VIDEO, BusquedaYouTube.MUSICA, "fav", Catalogos.RADIO, Catalogos.APPLE, Catalogos.AUDIUS, Catalogos.LIBRE, "local") + listas()) {
            val nombre = when (k) {
                "" -> "Explorar"
                "local" -> "Mi música"
                "fav" -> "♥ Favoritos"
                else -> k.removePrefix("lista:")
            }
            filtros.addView(accion(nombre, k == lista) { seleccionar(k) })
        }
        filtros.addView(accion("＋ Lista") { crear(null) })
        actualizar()
    }

    private fun crear(p: Pista?) {
        val campo = Ui.campo(a, "Nombre de la lista")
        Ui.dialogo(a, "Nueva lista", campo, "Guardar", alPrimario = {
            val nombre = campo.text.toString().trim()
            val key = "lista:$nombre"
            if (nombre.isBlank() || prefs.contains(key)) Ui.aviso(a, "Elige un nombre nuevo")
            else {
                p?.let { recordar(it) }
                prefs.edit().putStringSet(key, setOfNotNull(p?.url)).apply()
                seleccionar(key)
            }
        })
    }

    private fun alternar(key: String, p: Pista) {
        recordar(p)
        prefs.edit().putStringSet(key, cambiarSeleccion(leer(key), p.url)).apply()
        pintar()
    }

    private fun opciones(p: Pista) {
        val col = Ui.columna(a, 0)
        val d = Ui.dialogo(a, p.titulo, ScrollView(a).apply { addView(col) }, secundario = "Cerrar")
        for (key in listas()) {
            val marca = if (p.url in leer(key)) "Quitar de " else "Añadir a "
            col.addView(accion(marca + key.removePrefix("lista:")) { alternar(key, p); d.dismiss() })
        }
        col.addView(accion("＋ Nueva lista") { d.dismiss(); crear(p) })
        if (p.url.startsWith("content:")) col.addView(accion("Quitar de la biblioteca") {
            biblioteca.remove(p)
            val edit = prefs.edit().remove("audio:${p.url}")
            (listas() + "fav").forEach { edit.putStringSet(it, leer(it) - p.url) }
            edit.apply()
            d.dismiss()
            pintar()
        })
    }

    private fun pintar() {
        resultados.removeAllViews()
        val ids = leer(lista)
        val fav = leer("fav")
        val q = buscar.text.toString().trim()
        val destino = BusquedaYouTube.proveedor(lista, q)
        val cola = when (lista) {
            BusquedaYouTube.VIDEO, BusquedaYouTube.MUSICA -> emptyList()
            "" -> (red + biblioteca.filter { it.coincide(q) } + libres.filter { it.coincide(q) }).distinctBy { it.url }
            "local" -> biblioteca.filter { it.url.startsWith("content:") && it.coincide(q) }
            Catalogos.LIBRE -> libres.filter { it.coincide(q) }
            in Catalogos.remotos -> red.toList()
            else -> biblioteca.filter { it.url in ids && it.coincide(q) }
        }
        if (destino != null) {
            val otro = if (destino == BusquedaYouTube.VIDEO) BusquedaYouTube.MUSICA else BusquedaYouTube.VIDEO
            resultados.addView(accion("Buscar en $destino", true) { youtube(destino) }, LayoutParams(-1, -2))
            resultados.addView(accion("Buscar en $otro") { youtube(otro) }, LayoutParams(-1, -2))
        } else if (lista == BusquedaYouTube.VIDEO || lista == BusquedaYouTube.MUSICA) {
            resultados.addView(Ui.texto(a, "Escribe una canción o artista y pulsa Buscar.", 15f))
        }
        if (q.isNotBlank() && (lista.isEmpty() || lista in Catalogos.remotos)) {
            val links = Ui.fila(a)
            Catalogos.enlaces(q).forEach { (nombre, url) ->
                if (nombre == BusquedaYouTube.VIDEO || nombre == BusquedaYouTube.MUSICA)
                    { if (destino == null) links.addView(accion(nombre) { youtube(nombre) }) }
                else links.addView(accion("$nombre ↗") { externo(url) })
            }
            resultados.addView(HorizontalScrollView(a).apply { addView(links) })
        }
        if (destino != null && cola.isNotEmpty()) resultados.addView(Ui.texto(a, "En tu biblioteca e Incompetech", 13f, Ui.GRIS))
        if (estado.isNotEmpty()) {
            resultados.addView(Ui.fila(a).apply {
                addView(Ui.texto(a, estado, 13f, Ui.GRIS), LayoutParams(0, -2, 1f))
                if (estado.startsWith("No se pudo")) addView(accion("Reintentar") { cargar(pagina) })
                else if (hayMas) addView(accion("Más") { cargar(pagina + 1) })
            })
        }
        if (lista.startsWith("lista:")) resultados.addView(accion("Eliminar lista") {
            val key = lista
            Ui.dialogo(a, "¿Eliminar la lista?", Ui.texto(a, key.removePrefix("lista:")), "Eliminar", alPrimario = {
                prefs.edit().remove(key).apply()
                seleccionar("")
            })
        })
        if (cola.isEmpty() && estado.isEmpty() && resultados.childCount == 0) resultados.addView(Ui.texto(a, "No hay canciones aquí", 16f, Ui.GRIS))
        val pos = scroll.firstVisiblePosition
        val top = scroll.getChildAt(0)?.top ?: 0
        scroll.adapter = object : BaseAdapter() {
            override fun getCount() = if (cola.isEmpty()) 0 else cola.size + 1
            override fun getItem(position: Int) = cola.getOrNull(position)
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(i: Int, reciclada: View?, parent: android.view.ViewGroup): View {
                val p = cola.getOrNull(i) ?: return creditos()
                return filaPista(p, fav, cola, i)
            }
        }
        if (pos <= cola.size) scroll.setSelectionFromTop(pos, top)
    }

    private fun filaPista(p: Pista, fav: Set<String>, cola: List<Pista>, i: Int) =
            Ui.fila(a).apply {
                setPadding(0, dp(7), 0, dp(7))
                addView(ImageView(a).apply { setImageBitmap(p.portada(a)) },
                    LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(10) })
                addView(Ui.columna(a, 0).apply {
                    addView(Ui.texto(a, p.titulo, 16f, Ui.TEXTO, true).apply { maxLines = 2 })
                    addView(Ui.texto(a, "${p.artista} · ${p.album}", 12f, Ui.GRIS).apply { maxLines = 2 })
                }, LayoutParams(0, -2, 1f))
                if (lista == Catalogos.APPLE) {
                    addView(accion("Abrir ↗") { externo(p.url) })
                    setOnClickListener { externo(p.url) }
                    return@apply
                }
                addView(accion(if (p.url in fav) "♥" else "♡", p.url in fav) { alternar("fav", p) }
                    .apply { contentDescription = "Favorito: ${p.titulo}" })
                addView(accion("⋯") { opciones(p) }.apply { contentDescription = "Listas y opciones" })
                setOnClickListener {
                    val inicio = (i - 10).coerceAtLeast(0)
                    mini.reproducir(cola.drop(inicio).take(50), i - inicio)
                }
            }

    private fun creditos() = Ui.texto(a, "Audius · Radio Browser · Apple Music ↗\nIncompetech · Kevin MacLeod · CC BY 4.0", 12f, Ui.GRIS).apply {
            setPadding(0, dp(15), 0, dp(20))
            setOnClickListener { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://creativecommons.org/licenses/by/4.0/"))) }
        }

    fun importar(data: Intent) {
        val clip = data.clipData
        val uris = if (clip == null) listOfNotNull(data.data)
            else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        Thread {
            val nuevas = uris.distinct().mapNotNull { uri ->
                runCatching {
                    a.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val m = MediaMetadataRetriever()
                    try {
                        m.setDataSource(a, uri)
                        val p = Pista(uri.toString(),
                            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Audio",
                            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Artista desconocido",
                            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "Mi música")
                        m.embeddedPicture?.let { bytes ->
                            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
                            opt.inJustDecodeBounds = false
                            opt.inSampleSize = (maxOf(opt.outWidth, opt.outHeight) / 144).coerceAtLeast(1)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)?.let { b ->
                                File(a.filesDir, "art-${p.url.hashCode()}.jpg").outputStream().use {
                                    b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)
                                }
                            }
                        }
                        p
                    } finally { m.release() }
                }.getOrNull()
            }
            a.runOnUiThread {
                val edit = prefs.edit()
                nuevas.forEach { p ->
                    edit.putString("audio:${p.url}", JSONArray(listOf(p.titulo, p.artista, p.album)).toString())
                    biblioteca.removeAll { it.url == p.url }
                    biblioteca.add(p)
                }
                edit.apply()
                if (!a.isDestroyed) {
                    buscar.setText("")
                    seleccionar("local")
                    Ui.aviso(a, "Importadas: ${nuevas.size} de ${uris.size}")
                }
            }
        }.start()
    }
}
