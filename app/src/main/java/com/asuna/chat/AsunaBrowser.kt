package com.asuna.chat

import java.net.URI
import java.net.URLEncoder

object AsunaBrowser {
    private val publicidad = setOf("doubleclick.net", "googlesyndication.com", "googleadservices.com", "adnxs.com", "adsrvr.org", "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "scorecardresearch.com", "google-analytics.com", "adform.net", "rubiconproject.com", "pubmatic.com", "openx.net", "ads.tiktok.com", "analytics.tiktok.com", "analytics.google.com", "adservice.google.com", "ads.youtube.com", "googletagservices.com", "googletagmanager.com", "amazon-adsystem.com", "advertising.com", "casalemedia.com", "bidswitch.net", "smartadserver.com", "moatads.com", "serving-sys.com", "adnxs-simple.com")
    fun bloqueada(host: String): Boolean {
        val h = host.lowercase(java.util.Locale.ROOT).trimEnd('.')
        return publicidad.any { h == it || h.endsWith(".$it") }
    }

    fun bloqueadaUrl(url: String): Boolean = runCatching {
        val u = URI(url)
        val h = u.host.orEmpty().lowercase(java.util.Locale.ROOT)
        val p = u.path.orEmpty()
        bloqueada(h) ||
            ((h == "youtube.com" || h.endsWith(".youtube.com")) &&
                (p == "/api/stats/ads" || p.startsWith("/pagead/") || p.startsWith("/ptracking"))) ||
            ((h == "tiktok.com" || h.endsWith(".tiktok.com")) &&
                (p.startsWith("/api/ad/") || p.startsWith("/api/ads/")))
    }.getOrDefault(false)

    fun segura(url: String): Boolean = runCatching {
        val u = URI(url)
        u.scheme.equals("https", true) && !u.host.isNullOrBlank() && u.rawUserInfo == null
    }.getOrDefault(false)

    fun destino(texto: String): String? {
        val t = texto.trim()
        if (t.isEmpty()) return null
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(t)) return t.takeIf(::segura)
        if ('.' in t.substringBefore('/') && t.none { it.isWhitespace() })
            return "https://$t".takeIf(::segura)
        return "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8").replace("+", "%20")
    }
}
