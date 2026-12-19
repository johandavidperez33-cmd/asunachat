package com.asuna.chat

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

object Catalogos {
    const val MUSICA = "Asuna Music"
    const val RADIO = "Radio"
    const val LIBRE = "Incompetech"
    val remotos = listOf(MUSICA, RADIO)

    private fun codificar(q: String) = URLEncoder.encode(q, "UTF-8").replace("+", "%20")

    fun libres(lineas: Sequence<String>) = lineas.mapNotNull { linea ->
        val campos = linea.split('\t')
        if (campos.size != 2 || !campos[0].endsWith(".mp3", true)) null else
            Pista("https://incompetech.com/music/royalty-free/mp3-royaltyfree/" + codificar(campos[0]),
                campos[1], "Kevin MacLeod", "Royalty Free")
    }.toList()

    fun fuente(filtro: String, q: String): String? = when {
        q.startsWith("https://", true) || q.startsWith("http://", true) -> null
        filtro.isEmpty() -> MUSICA
        filtro in remotos -> filtro
        else -> null
    }

    fun explorar(q: String, red: List<Pista>, biblioteca: List<Pista>, libres: List<Pista>): List<Pista> {
        val temas = (red + biblioteca.filter { it.coincide(q) })
            .distinctBy { it.url }
        if (q.isBlank()) return temas
        return temas.sortedBy {
            when {
                it.titulo.equals(q, ignoreCase = true) -> 0
                it.titulo.contains(q, ignoreCase = true) -> 1
                it.coincide(q) -> 2
                else -> 3
            }
        }
    }

    fun consultar(fuente: String, texto: String, pagina: Int): List<Pista> {
        val q = codificar(texto)
        val offset = pagina * 25
        val url = when (fuente) {
            MUSICA -> return MotorCanciones.buscar(texto, pagina)
            RADIO -> "https://de1.api.radio-browser.info/json/stations/search?" +
                "name=$q&limit=25&offset=$offset&order=clickcount&reverse=true&hidebroken=true"
            else -> error("Fuente desconocida")
        }
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "AsunaChat/Android (Asuna Music)")
            check(c.responseCode == 200)
            return interpretar(fuente, c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }

    fun interpretar(fuente: String, json: String): List<Pista> {
        val datos = when (fuente) {
            RADIO -> JSONArray(json)
            else -> JSONObject(json).getJSONArray("data")
        }
        return (0 until datos.length()).mapNotNull { i ->
            val t = datos.optJSONObject(i) ?: return@mapNotNull null
            when (fuente) {
                RADIO -> {
                    val url = t.optString("url_resolved")
                    val host = runCatching { URI(url).host }.getOrNull() ?: return@mapNotNull null
                    if (!url.startsWith("https://") || !host.matches(Regex("[A-Za-z0-9.-]+[.][A-Za-z]{2,}")) ||
                        host.endsWith(".local", true) || t.optInt("hls") != 0 ||
                        t.optString("codec") !in listOf("MP3", "AAC", "AAC+")) return@mapNotNull null
                    Pista(url, t.optString("name").trim(), t.optString("country"), "Radio en vivo")
                }
                else -> null
            }
        }.filter { it.titulo.isNotBlank() }.distinctBy { it.url }
    }
}

private object RedMusica : org.schabi.newpipe.extractor.downloader.Downloader() {
    override fun execute(request: org.schabi.newpipe.extractor.downloader.Request): org.schabi.newpipe.extractor.downloader.Response {
        if(Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
        val con = URI(request.url()).toURL().openConnection() as javax.net.ssl.HttpsURLConnection
        try {
            // ⏱️ Con datos móviles lentos 8 s no alcanzaba y YouTube "fallaba" en algunos celulares
            con.connectTimeout = 15000
            con.readTimeout = 20000
            con.requestMethod = request.httpMethod()
            for ((k, values) in request.headers()) for (v in values) con.addRequestProperty(k, v)
            // 🪪 Igual que la app NewPipe: navegador normal (sin esto Android manda "Dalvik/…" y YouTube a veces rechaza)
            if (request.headers().keys.none { it.equals("User-Agent", true) })
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0")
            if (request.url().contains("youtube.com") && request.headers().keys.none { it.equals("Cookie", true) })
                con.setRequestProperty("Cookie", "SOCS=CAE=")   // ya aceptó el aviso de cookies (evita la página de consentimiento)
            request.dataToSend()?.let { bytes ->
                con.doOutput = true
                con.outputStream.use { it.write(bytes) }
            }
            val status = con.responseCode
            val stream = if (status >= 400) con.errorStream else con.inputStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val headers = con.headerFields.entries.filter { it.key != null }.associate { it.key to it.value }
            return org.schabi.newpipe.extractor.downloader.Response(status, con.responseMessage.orEmpty(), headers, body, con.url.toString())
        } finally { con.disconnect() }
    }
}

object MotorCanciones {
    private val yt by lazy {
        org.schabi.newpipe.extractor.NewPipe.init(RedMusica,
            org.schabi.newpipe.extractor.localization.Localization("es", "CO"),
            org.schabi.newpipe.extractor.localization.ContentCountry("CO"))
        org.schabi.newpipe.extractor.ServiceList.YouTube
    }

    private fun canciones(q: String): List<Pista> {
        val buscador = yt.getSearchExtractor(q, listOf("music_songs"), "")
        buscador.fetchPage()
        return buscador.initialPage.items.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>().mapNotNull {
            val id = android.net.Uri.parse(it.url).getQueryParameter("v") ?: return@mapNotNull null
            if (!id.matches(Regex("[a-zA-Z0-9_-]{11}"))) return@mapNotNull null
            Pista("asuna-music://video/$id", it.name, it.uploaderName.orEmpty(), "YouTube Music")
        }.distinctBy { it.url }
    }

    private fun top(pais: String): List<Pista> {
        val con = java.net.URL("https://rss.marketingtools.apple.com/api/v2/$pais/music/most-played/50/songs.json").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 5000
            con.readTimeout = 7000
            val rows = JSONObject(con.inputStream.bufferedReader().use { it.readText() }).getJSONObject("feed").getJSONArray("results")
            return (0 until rows.length()).map { i ->
                val t = rows.getJSONObject(i)
                val nombre = t.getString("name")
                val artista = t.getString("artistName")
                Pista("asuna-music://buscar/" + android.net.Uri.encode("$artista $nombre"), nombre, artista, "Top " + pais.uppercase())
            }
        } finally { con.disconnect() }
    }

    fun videos(texto: String): List<Pista> {
        val consulta = texto.ifBlank { "videos musicales Colombia éxitos latinos" }
        val buscador = yt.getSearchExtractor(consulta, listOf("videos"), "")
        buscador.fetchPage()
        return buscador.initialPage.items.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
            .mapNotNull { item ->
                val id = BusquedaYouTube.videoId(item.url) ?: return@mapNotNull null
                Pista("https://www.youtube.com/watch?v=$id", item.name, item.uploaderName.orEmpty(), "YouTube")
            }.distinctBy { it.url }.take(25)
    }

    fun buscar(q: String, pagina: Int): List<Pista> {
        if (q.isNotBlank()) return buscarMusica(q)
        val pais = listOf("co","mx","ar","cl","pe").getOrNull(pagina) ?: return emptyList()
        return runCatching { top(pais) }.getOrElse { buscarMusica("éxitos latinos $pais") }
    }

    private fun buscarMusica(q:String):List<Pista> {
        val lista = runCatching { canciones(q) }.getOrNull()
        if (!lista.isNullOrEmpty()) return lista
        if(Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
        return videos(q).mapNotNull { t ->
            val id = BusquedaYouTube.videoId(t.url) ?: return@mapNotNull null
            Pista("asuna-music://video/$id", t.titulo,t.artista,"YouTube")
        }
    }

    fun identificar(ruta:String):String? {
        val uri=android.net.Uri.parse(ruta)
        val id=when(uri.host) {
            "video" -> uri.lastPathSegment
            "buscar" -> buscarMusica(requireNotNull(uri.lastPathSegment)).firstOrNull()?.let { android.net.Uri.parse(it.url).lastPathSegment }
            else -> null
        }
        return id?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{11}")) }
    }

    // Se llama desde el hilo de carga de Media3, también al avanzar con la pantalla apagada.
    private val pistasResueltas=android.util.LruCache<String,Pair<Long,android.net.Uri>>(12)
    fun olvidarAudio(ruta:String) { pistasResueltas.remove(ruta) }

    @Throws(java.io.IOException::class)
    fun audio(ruta:String,medida:Boolean):android.net.Uri {
        pistasResueltas.get(ruta)?.let {
            if(android.os.SystemClock.elapsedRealtime()<it.first) return it.second
        }
        try {
            val id=identificar(ruta) ?: throw java.io.IOException("Sin coincidencia")
            val info=org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(yt,"https://www.youtube.com/watch?v=$id")
            val fuentes=info.audioStreams.asSequence()
                .filter { it.isUrl && it.content.startsWith("https://") }
                .toList()
            val fuente=(if(medida) fuentes.filter { it.averageBitrate in 1..128 }.maxByOrNull { it.averageBitrate } else null)
                ?: fuentes.maxByOrNull { it.averageBitrate } ?: throw java.io.IOException("Audio no disponible")
            val uri=android.net.Uri.parse(fuente.content)
            pistasResueltas.put(ruta,(android.os.SystemClock.elapsedRealtime()+180000L) to uri)
            return uri
        } catch(e:Throwable) {
            // Throwable (no solo Exception): un NoSuchMethodError en el hilo de Media3 cerraba la app
            throw java.io.IOException("No se pudo obtener la pista",e)
        }
    }
}
