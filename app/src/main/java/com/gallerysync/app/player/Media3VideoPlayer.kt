package com.gallerysync.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * AndroidX Media3 (ExoPlayer) implementation of [GalleryVideoPlayer].
 *
 * Configured for playing local media content (MediaStore content:// or local file:// URIs)
 * or in-app streaming content (gallerysync-stream:// URIs with custom [DataSource.Factory]).
 * Any unsupported remote URLs (such as plain http/https or raw Telegram file IDs) are strictly
 * rejected during instantiation.
 */
class Media3VideoPlayer(
    context: Context,
    override val mediaUri: Uri,
    customPlayer: Player? = null,
    autoPrepare: Boolean = true,
    dataSourceFactory: DataSource.Factory? = null
) : GalleryVideoPlayer {

    init {
        LocalMediaUriValidator.requirePlaybackUri(mediaUri)
    }

    private val internalPlayer: Player = customPlayer ?: run {
        val builder = ExoPlayer.Builder(context.applicationContext)
        if (dataSourceFactory != null) {
            builder.setMediaSourceFactory(ProgressiveMediaSource.Factory(dataSourceFactory))
        }
        builder.build()
    }

    @Volatile
    override var isReleased: Boolean = false
        private set

    private val _isPlaying = MutableStateFlow(internalPlayer.isPlaying)
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    override val playWhenReady: Boolean
        get() = if (isReleased) false else internalPlayer.playWhenReady

    private val _playbackState = MutableStateFlow(mapMedia3State(internalPlayer.playbackState))
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> = _error.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            android.util.Log.d(TAG, "onIsPlayingChanged: $isPlaying")
            _isPlaying.value = isPlaying
        }

        override fun onPlaybackStateChanged(state: Int) {
            android.util.Log.i(TAG, "onPlaybackStateChanged: state=$state")
            _playbackState.value = mapMedia3State(state)
        }

        override fun onPlayerError(playbackException: PlaybackException) {
            android.util.Log.e(TAG, "onPlayerError: ${playbackException.message}", playbackException)
            _error.value = playbackException.message ?: "Playback error: ${playbackException.errorCodeName}"
        }
    }

    init {
        internalPlayer.addListener(playerListener)
        val mediaItem = MediaItem.Builder()
            .setUri(mediaUri)
            .setMimeType("video/mp4")
            .build()

        if (dataSourceFactory != null && internalPlayer is ExoPlayer) {
            val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
            internalPlayer.setMediaSource(mediaSource)
        } else {
            internalPlayer.setMediaItem(mediaItem)
        }
        if (autoPrepare) {
            internalPlayer.prepare()
        }
    }

    override val player: Player?
        get() = if (isReleased) null else internalPlayer

    override val currentPosition: Long
        get() = if (isReleased) 0L else maxOf(0L, internalPlayer.currentPosition)

    override val duration: Long
        get() {
            if (isReleased) return 0L
            val d = internalPlayer.duration
            return if (d < 0L || d == C.TIME_UNSET) 0L else d
        }

    override fun prepare() {
        if (isReleased) return
        internalPlayer.prepare()
    }

    override fun play() {
        if (isReleased) return
        internalPlayer.play()
    }

    override fun pause() {
        if (isReleased) return
        internalPlayer.pause()
    }

    override fun seekTo(positionMs: Long) {
        if (isReleased) return
        val target = maxOf(0L, positionMs)
        internalPlayer.seekTo(target)
    }

    override fun release() {
        if (isReleased) return
        isReleased = true
        try {
            internalPlayer.removeListener(playerListener)
            internalPlayer.release()
        } catch (_: Exception) {
            // Ignored on cleanup
        }
        _isPlaying.value = false
        _playbackState.value = PlaybackState.IDLE
    }

    companion object {
        private const val TAG = "Media3VideoPlayer"

        fun create(
            context: Context,
            uri: Uri,
            autoPrepare: Boolean = true,
            dataSourceFactory: DataSource.Factory? = null
        ): Media3VideoPlayer {
            return Media3VideoPlayer(
                context = context,
                mediaUri = uri,
                autoPrepare = autoPrepare,
                dataSourceFactory = dataSourceFactory
            )
        }

        private fun mapMedia3State(state: Int): PlaybackState {
            return when (state) {
                Player.STATE_IDLE -> PlaybackState.IDLE
                Player.STATE_BUFFERING -> PlaybackState.BUFFERING
                Player.STATE_READY -> PlaybackState.READY
                Player.STATE_ENDED -> PlaybackState.ENDED
                else -> PlaybackState.IDLE
            }
        }
    }
}
