package com.audiobookdownloader

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File

internal typealias ServicePlaybackEngine = QaExoPlayer
internal fun newPlaybackEngine(context: Context) = QaExoPlayer(context)

/** QA build only. PlaybackService retains playlist, focus, sleep timer, progress and MediaSession. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class QaExoPlayer(private val context: Context) {
    private val player = ExoPlayer.Builder(context).build()
    private val handler = Handler(Looper.getMainLooper())
    private var prepared = false
    private var buffering = false
    private var released = false
    private var seekPending = false
    private var onPrepared: ((QaExoPlayer) -> Unit)? = null
    private var onSeek: ((QaExoPlayer) -> Unit)? = null
    private var onCompletion: ((QaExoPlayer) -> Unit)? = null
    private var onInfo: ((QaExoPlayer, Int, Int) -> Boolean)? = null
    private var onError: ((QaExoPlayer, Int, Int) -> Boolean)? = null

    init {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val session = audio.generateAudioSessionId()
        if (session > 0) player.audioSessionId = session
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (released) return
                when (state) {
                    Player.STATE_READY -> {
                        if (buffering) {
                            buffering = false
                            onInfo?.invoke(this@QaExoPlayer, MediaPlayer.MEDIA_INFO_BUFFERING_END, 0)
                        }
                        if (!prepared) {
                            prepared = true
                            onPrepared?.invoke(this@QaExoPlayer)
                        }
                        notifySeekWhenReady()
                    }
                    Player.STATE_BUFFERING -> if (prepared && !buffering) {
                        buffering = true
                        onInfo?.invoke(this@QaExoPlayer, MediaPlayer.MEDIA_INFO_BUFFERING_START, 0)
                    }
                    Player.STATE_ENDED -> onCompletion?.invoke(this@QaExoPlayer)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!released) onError?.invoke(this@QaExoPlayer, error.errorCode, 0)
            }
        })
    }

    fun setWakeMode(context: Context, mode: Int) {
        require(mode == PowerManager.PARTIAL_WAKE_LOCK)
        player.setWakeMode(C.WAKE_MODE_LOCAL)
    }

    fun setAudioAttributes(attributes: AudioAttributes) {
        val mediaAttributes = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(attributes.usage).setContentType(attributes.contentType).build()
        player.setAudioAttributes(mediaAttributes, false)
    }

    fun setDataSource(path: String) = setDataSource(context, Uri.fromFile(File(path)))
    fun setDataSource(context: Context, uri: Uri, headers: Map<String, String> = emptyMap()) {
        val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)
        val data = DefaultDataSource.Factory(context, http)
        player.setMediaSource(DefaultMediaSourceFactory(data).createMediaSource(MediaItem.fromUri(uri)))
    }

    fun setOnPreparedListener(callback: (QaExoPlayer) -> Unit) { onPrepared = callback }
    fun setOnCompletionListener(callback: (QaExoPlayer) -> Unit) { onCompletion = callback }
    fun setOnSeekCompleteListener(callback: (QaExoPlayer) -> Unit) { onSeek = callback }
    fun setOnInfoListener(callback: (QaExoPlayer, Int, Int) -> Boolean) { onInfo = callback }
    fun setOnErrorListener(callback: (QaExoPlayer, Int, Int) -> Boolean) { onError = callback }
    fun prepareAsync() = player.prepare()

    private fun notifySeekWhenReady() {
        if (seekPending && !released && player.playbackState == Player.STATE_READY) {
            seekPending = false
            onSeek?.invoke(this)
        }
    }

    fun seekTo(ms: Int) {
        check(!released) { "Player released" }
        seekPending = true
        player.seekTo(ms.toLong())
        handler.post { notifySeekWhenReady() }
    }

    fun start() = player.play()
    fun pause() = player.pause()
    // PlaybackService must be able to cancel a pending start during rebuffering.
    val isPlaying get() = player.playWhenReady
    val currentPosition get() = player.currentPosition.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val duration get() = player.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val audioSessionId get() = player.audioSessionId
    var playbackParams: PlaybackParams
        get() = PlaybackParams().allowDefaults().setSpeed(player.playbackParameters.speed)
        set(value) { if (player.playbackParameters.speed != value.speed) player.setPlaybackSpeed(value.speed) }

    fun setVolume(left: Float, right: Float) {
        require(left == right) { "Service volume must be identical for both channels" }
        player.volume = left
    }

    fun release() {
        if (released) return
        released = true
        handler.removeCallbacksAndMessages(null)
        player.release()
    }
}
