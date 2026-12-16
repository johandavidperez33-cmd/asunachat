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

    private val reloj=Handler(Looper.getMainLooper())
    companion object {
        @Volatile var recuperando:String?=null
            private set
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
        val conexion=getSystemService(android.net.ConnectivityManager::class.java)
        val http=androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10000).setReadTimeoutMs(16000)
        val datos = androidx.media3.datasource.ResolvingDataSource.Factory(
            androidx.media3.datasource.DefaultDataSource.Factory(this,http),
            object : androidx.media3.datasource.ResolvingDataSource.Resolver {
                override fun resolveDataSpec(dataSpec: androidx.media3.datasource.DataSpec): androidx.media3.datasource.DataSpec {
                    if(dataSpec.uri.scheme!="asuna-music") return dataSpec
                    return dataSpec.withUri(MotorCanciones.audio(dataSpec.uri.toString(),runCatching { conexion?.isActiveNetworkMetered==true }.getOrDefault(false)))
                }
            }
        )
        val player =
            ExoPlayer.Builder(this,androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true))
                .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(30000,75000,1800,4500).build())
                .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(datos))
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()
        motor = player
        val red=getSystemService(android.net.ConnectivityManager::class.java)
        fun conectado():Boolean {
            if(red==null) return true
            return runCatching {
                red.getNetworkCapabilities(red.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
            }.getOrDefault(true)
        }
        var intentos=0
        var pendiente:Runnable?=null
        fun cancelar() {
            pendiente?.let { reloj.removeCallbacks(it) }
            pendiente=null
            recuperando=null
        }
        val estable=Runnable { if(player.isPlaying) intentos=0 }
        player.addListener(object: Player.Listener {
            override fun onMediaItemTransition(item:androidx.media3.common.MediaItem?,reason:Int){
                cancelar()
                intentos=0
                reloj.removeCallbacks(estable)
            }
            override fun onIsPlayingChanged(isPlaying:Boolean){
                reloj.removeCallbacks(estable)
                if(isPlaying) {
                    cancelar()
                    reloj.postDelayed(estable,30000L)
                }
            }
            override fun onPlaybackStateChanged(state:Int){
                if(state!=Player.STATE_IDLE) cancelar()
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(!playWhenReady) cancelar()
                if(playWhenReady && enLlamada) player.pause()
            }
            override fun onPlayerError(error:androidx.media3.common.PlaybackException){
                cancelar()
                val id=player.currentMediaItem?.mediaId?.takeIf { it.startsWith("asuna-music:") } ?: return
                MotorCanciones.olvidarAudio(id)
                val causas=generateSequence<Throwable>(error){it.cause}.take(10).toList()
                val http=causas.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                val temporal=if(http!=null) http==408 || http in 500..599 else
                    causas.any { it is java.net.SocketException || it is java.net.SocketTimeoutException || it is java.net.UnknownHostException || it is java.io.EOFException } ||
                    error.errorCode in listOf(2001,2002,1003) || !conectado()
                if(!temporal || !player.playWhenReady || enLlamada || intentos>=3) {
                    player.pause()
                    return
                }
                val indice=player.currentMediaItemIndex
                val posicion=player.currentPosition.coerceAtLeast(0L)
                val limite=android.os.SystemClock.elapsedRealtime()+90000L
                val espera=longArrayOf(1500,4000,9000)[intentos++]
                recuperando=id
                val tarea=object:Runnable {
                    override fun run(){
                        if(pendiente!==this) return
                        if(!player.playWhenReady || player.currentMediaItem?.mediaId!=id ||
                            player.currentMediaItemIndex!=indice || player.playerError!==error || enLlamada) {
                            cancelar()
                            return
                        }
                        if(!conectado()){
                            if(android.os.SystemClock.elapsedRealtime()<limite) { reloj.postDelayed(this,2500L); return }
                            cancelar()
                            player.pause()
                            Ui.aviso(this@ServicioMusica,"Sin conexión. Pulsa ▶ cuando vuelva la red.")
                            return
                        }
                        cancelar()
                        player.seekTo(indice,posicion)
                        player.prepare()
                    }
                }
                pendiente=tarea
                reloj.postDelayed(tarea,espera)
            }
        })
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
        reloj.removeCallbacksAndMessages(null)
        recuperando=null
        motor = null
        clearListener()
        removeSession(sesion)
        sesion.player.release()
        sesion.release()
        super.onDestroy()
    }
}
