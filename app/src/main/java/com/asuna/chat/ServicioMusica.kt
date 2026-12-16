package com.asuna.chat

import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ServicioMusica : MediaSessionService() {
    private lateinit var sesion: MediaSession

    companion object {
        private var motor: ExoPlayer? = null
        @Volatile var enLlamada = false

        fun vaciar() {
            Handler(Looper.getMainLooper()).post {
                motor?.run {
                    stop()
                    clearMediaItems()
                }
            }
        }

        fun interrumpir() {
            if (Looper.myLooper() == Looper.getMainLooper()) motor?.pause()
            else Handler(Looper.getMainLooper()).post { motor?.pause() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val datos = androidx.media3.datasource.ResolvingDataSource.Factory(
            androidx.media3.datasource.DefaultDataSource.Factory(this),
            object : androidx.media3.datasource.ResolvingDataSource.Resolver {
                override fun resolveDataSpec(dataSpec: androidx.media3.datasource.DataSpec): androidx.media3.datasource.DataSpec {
                    if(dataSpec.uri.scheme!="asuna-music") return dataSpec
                    return dataSpec.withUri(MotorCanciones.audio(dataSpec.uri.toString()))
                }
            }
        )
        val player =
            ExoPlayer.Builder(this)
                .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(datos))
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()
        motor = player
        player.addListener(
            object : Player.Listener {
                override fun onPlayerError(error:androidx.media3.common.PlaybackException) {
                    player.currentMediaItem?.mediaId?.takeIf { it.startsWith("asuna-music:") }?.let { MotorCanciones.olvidarAudio(it) }
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (playWhenReady && enLlamada) player.pause()
                }
            }
        )
        sesion = MediaSession.Builder(this, player).build()
        addSession(sesion)
        setListener(
            object : MediaSessionService.Listener {
                override fun onForegroundServiceStartNotAllowedException() {
                    player.pause()
                    Ui.aviso(this@ServicioMusica, "Abre AsunaChat para reanudar la música")
                }
            }
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = sesion

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        // Mantener la sesión mientras exista reproducción activa, incluso al cerrar la tarea.
        if (
            !sesion.player.playWhenReady ||
                sesion.player.mediaItemCount == 0 ||
                sesion.player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        motor = null
        clearListener()
        removeSession(sesion)
        sesion.player.release()
        sesion.release()
        super.onDestroy()
    }
}
