package com.asuna.chat

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Locale

/** 🌐 Traducción en el celular (Google ML Kit). La primera vez baja el idioma (~30 MB) y luego funciona sin internet. */
object Traductor {
    val hechas = HashMap<Int, String>()      // id del mensaje -> traducción
    val pedidas = HashSet<Int>()

    fun traducir(texto: String, listo: (String?) -> Unit) {
        val destino = TranslateLanguage.fromLanguageTag(Locale.getDefault().language) ?: TranslateLanguage.SPANISH
        LanguageIdentification.getClient().identifyLanguage(texto).addOnSuccessListener { lang ->
            val origen = TranslateLanguage.fromLanguageTag(lang)
            if (lang == "und" || origen == null || origen == destino) { listo(null); return@addOnSuccessListener }
            val t = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(origen).setTargetLanguage(destino).build())
            t.downloadModelIfNeeded()
                .addOnSuccessListener { t.translate(texto).addOnSuccessListener { listo(it) }.addOnFailureListener { listo(null) } }
                .addOnFailureListener { listo(null) }
        }.addOnFailureListener { listo(null) }
    }
}
