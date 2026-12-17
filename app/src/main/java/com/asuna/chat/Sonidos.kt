package com.asuna.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** 🔊 Sonidito al enviar un mensaje o un audio, como en WhatsApp. */
object Sonidos {
    private var pool: SoundPool? = null
    private var enviado = 0

    private fun preparar(c: Context) {
        if (pool != null) return
        pool = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
        enviado = pool!!.load(c.applicationContext, R.raw.enviado, 1)
    }

    /** Se llama al abrir el chat, para que el primer sonido no llegue tarde. */
    fun cargar(c: Context) = try { preparar(c) } catch (_: Exception) { }

    fun enviado(c: Context) {
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            if (am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) return   // en silencio o vibración no suena
            preparar(c); pool?.play(enviado, 0.6f, 0.6f, 1, 0, 1f)
        } catch (_: Exception) { }
    }
}
