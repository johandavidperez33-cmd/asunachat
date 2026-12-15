package com.asuna.chat

import android.app.Activity
import android.widget.LinearLayout
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView

internal class PanelYouTube(
    private val a: Activity, private val id: String, cerrar: () -> Unit
) : LinearLayout(a) {
    private val player = YouTubePlayerView(a)
    init {
        orientation = VERTICAL
        addView(Ui.boton(a, "Cerrar vídeo", false) { cerrar() })
        addView(player, LayoutParams(-1, -2))
        player.addYouTubePlayerListener(object : AbstractYouTubePlayerListener() {
            override fun onReady(youTubePlayer: YouTubePlayer) {
                if (!ServicioMusica.enLlamada && id.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                    youTubePlayer.cueVideo(id, 0f)
                }
            }
        })
    }
    fun liberar() {
        player.release()
        removeView(player)
    }
}
