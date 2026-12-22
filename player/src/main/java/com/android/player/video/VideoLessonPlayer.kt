package com.android.player.video

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.android.player.exo.PlaybackEnvironment
import com.android.player.exo.findPlaybackUserMessage

/**
 * Dedicated ExoPlayer wrapper for the video-learning surface.
 *
 * The audio player's [com.android.player.exo.ExoPlayerManager] is tightly coupled to the
 * song queue and foreground media service.  Video learning has a different lifecycle
 * (foreground screen, short segment loops, no queue), so it lives next to that manager in
 * the player module instead of in an Activity.  Both still use Media3 ExoPlayer.
 */
@OptIn(UnstableApi::class)
class VideoLessonPlayer(
    context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onIsPlayingChanged(isPlaying: Boolean)
        fun onPositionChanged(positionMs: Long)
        fun onSegmentEnded()
        fun onPlaybackError(userMessage: String?)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val appContext = context.applicationContext
    private var exoPlayer: ExoPlayer? = null
    private var segmentStartMs: Long = 0L
    private var segmentEndMs: Long = Long.MAX_VALUE
    private var loopSegment: Boolean = false
    private var segmentEndNotified: Boolean = false
    private var prepared: Boolean = false
    private var released: Boolean = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            listener.onIsPlayingChanged(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                listener.onPositionChanged(currentPositionMs)
            }
            if (playbackState == Player.STATE_ENDED) {
                if (!segmentEndNotified) {
                    segmentEndNotified = true
                    listener.onSegmentEnded()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            listener.onPlaybackError(error.findPlaybackUserMessage())
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val player = exoPlayer
            if (released || player == null) return
            if (prepared) {
                val position = player.currentPosition
                val start = segmentStartMs
                val end = segmentEndMs
                if (end > start && end != Long.MAX_VALUE) {
                    val tolerance = minOf(PLAYBACK_END_TOLERANCE_MS, (end - start) / 4)
                    if (position >= end - tolerance) {
                        if (player.isPlaying) {
                            if (loopSegment) {
                                player.seekTo(start)
                                segmentEndNotified = false
                            } else {
                                player.pause()
                                if (!segmentEndNotified) {
                                    segmentEndNotified = true
                                    listener.onSegmentEnded()
                                }
                            }
                        }
                    } else if (position < end - tolerance) {
                        segmentEndNotified = false
                    }
                }
                listener.onPositionChanged(player.currentPosition)
            }
            mainHandler.postDelayed(this, POSITION_POLL_MS)
        }
    }

    fun attach(): ExoPlayer {
        if (exoPlayer == null) {
            val builder = ExoPlayer.Builder(appContext)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true
                )
            PlaybackEnvironment.dataSourceProvider?.let { provider ->
                runCatching {
                    val factory = provider.createDataSourceFactory(appContext)
                    builder.setMediaSourceFactory(
                        DefaultMediaSourceFactory(appContext).setDataSourceFactory(factory)
                    )
                }
            }
            exoPlayer = builder.build().also {
                it.addListener(playerListener)
            }
            mainHandler.postDelayed(ticker, POSITION_POLL_MS)
        }
        return exoPlayer!!
    }

    fun prepare(uri: Uri, startMs: Long = 0L, endMs: Long = Long.MAX_VALUE) {
        if (released) return
        val player = attach()
        segmentStartMs = startMs
        segmentEndMs = endMs
        segmentEndNotified = false
        prepared = true
        player.setMediaItem(MediaItem.fromUri(uri), startMs)
        player.prepare()
    }

    fun play() {
        val player = exoPlayer ?: return
        if (segmentEndMs > segmentStartMs && player.currentPosition >= segmentEndMs - PLAYBACK_END_TOLERANCE_MS) {
            player.seekTo(segmentStartMs)
            segmentEndNotified = false
        }
        player.play()
    }

    fun pause() {
        exoPlayer?.pause()
    }

    fun seekTo(positionMs: Long) {
        exoPlayer?.seekTo(positionMs.coerceAtLeast(0L))
        segmentEndNotified = false
    }

    fun seekToSegmentStart() {
        seekTo(segmentStartMs)
    }

    fun setSegment(startMs: Long, endMs: Long, loop: Boolean = loopSegment) {
        segmentStartMs = startMs
        segmentEndMs = endMs
        loopSegment = loop
        segmentEndNotified = false
    }

    fun setLoopSegment(loop: Boolean) {
        loopSegment = loop
    }

    fun setPlaybackSpeed(speed: Float) {
        val safe = speed.coerceIn(0.5f, 1.5f)
        exoPlayer?.playbackParameters = PlaybackParameters(safe)
    }

    val isPlaying: Boolean get() = exoPlayer?.isPlaying == true
    val isEnded: Boolean get() = exoPlayer?.playbackState == Player.STATE_ENDED
    val currentPositionMs: Long get() = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
    val durationMs: Long get() = exoPlayer?.duration?.takeIf { it > 0L } ?: 0L
    val player: ExoPlayer? get() = exoPlayer

    fun release() {
        if (released) return
        released = true
        prepared = false
        mainHandler.removeCallbacks(ticker)
        exoPlayer?.let {
            it.removeListener(playerListener)
            it.release()
        }
        exoPlayer = null
    }

    companion object {
        private const val POSITION_POLL_MS = 60L
        private const val PLAYBACK_END_TOLERANCE_MS = 45L
    }
}
