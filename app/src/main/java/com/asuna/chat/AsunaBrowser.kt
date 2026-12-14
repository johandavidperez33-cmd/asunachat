package com.asuna.chat

import java.net.URI
import java.net.URLEncoder

object AsunaBrowser {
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
