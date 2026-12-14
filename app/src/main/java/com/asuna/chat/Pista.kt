package com.asuna.chat

import java.text.Normalizer

data class Pista(val url: String, val titulo: String, val artista: String, val album: String) {
    private val indice = normalizar("$titulo $artista $album")
    fun coincide(consulta: String) = normalizar(consulta).split(' ').all { it in indice }

    companion object {
        private val acentos = Regex("\\p{M}+")
        private fun normalizar(s: String) =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(acentos, "")

        val catalogo by lazy {
            listOf("Life of Riley", "Local Forecast", "Monkeys Spinning Monkeys", "Sneaky Snitch", "Wallpaper").map {
                Pista("https://incompetech.com/music/royalty-free/mp3-royaltyfree/${it.replace(" ", "%20")}.mp3",
                    it, "Kevin MacLeod", "Royalty Free")
            }
        }
    }
}

fun cambiarSeleccion(ids: Set<String>, url: String) =
    if (url in ids) ids - url else ids + url
