package com.android.player.exo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.Nullable
import com.android.player.service.SongPlayerService
import androidx.media3.common.*
import androidx.media3.common.C.CONTENT_TYPE_MUSIC
import androidx.media3.common.C.USAGE_MEDIA
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Player.MediaItemTransitionReason
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * This class is responsible for managing the player(actions, state, ...) using [ExoPlayer]
 *
 *
 * @author ZARA
 * */
class ExoPlayerManager(
    val context: Context,
    private val callback: OnExoPlayerManagerCallback
) : Player.Listener {

    private val mAudioNoisyIntentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    private var mWifiLock: WifiManager.WifiLock? = null
    private var mAudioManager: AudioManager? = null
    private var mPlayOnFocusGain: Boolean = false
    private var mAudioNoisyReceiverRegistered: Boolean = false
    private var mCurrentAudioFocusState = AUDIO_NO_FOCUS_NO_DUCK
    private var playWhenReady = true
    private var currentItem = 0
    private var playbackPosition = 0L
    private var player: ExoPlayer? = null

    /**
     * When enabled (the default) unplugging headphones or losing the Bluetooth connection pauses
     * playback. Callers may switch this off to keep playing over the speaker.
     */
    var handleAudioBecomingNoisy: Boolean = true

    private val mStatePrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var resumeEnabled: Boolean = true
    private var pendingResumeMediaId: String? = null
    private var lastPlayedMediaId: String? = mStatePrefs.getString(KEY_LAST_MEDIA_ID, null)
    private var lastPlayedPositionMs: Long = mStatePrefs.getLong(KEY_LAST_POSITION_MS, 0L)

    private val mAudioNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY != intent.action) return
            if (!handleAudioBecomingNoisy) return
            // Headphones unplugged / Bluetooth dropped: pause locally, the player lives in this
            // process so no round trip through the service is needed.
            pause()
        }
    }

    private val mMainHandler = Handler(Looper.getMainLooper())
    private var progressUpdatesRunning = false

    /**
     * A single progress poller. It is started once and never runs a second parallel chain: every
     * start goes through [startProgressUpdates] which is a no-op while it is already running.
     */
    private val mUpdateProgressRunnable = object : Runnable {
        override fun run() {
            if (!progressUpdatesRunning) return
            val duration = player?.duration ?: 0L
            val position = player?.currentPosition ?: 0L
            // Only update if duration and position are valid
            // ExoPlayer returns C.TIME_UNSET (-1 or large negative) when duration/position is unknown
            // Valid durations are > 0, valid positions are >= 0
            if (duration > 0 && position >= 0) {
                callback.onUpdateProgress(duration, position)
            }
            if (progressUpdatesRunning) {
                mMainHandler.postDelayed(this, UPDATE_PROGRESS_DELAY)
            }
        }
    }

    // Whether to return STATE_NONE or STATE_STOPPED when mExoPlayer is null
    private var mExoPlayerIsStopped = false
    private val mOnAudioFocusChangeListener =
        AudioManager.OnAudioFocusChangeListener { focusChange ->
            when (focusChange) {
                AudioManager.AUDIOFOCUS_GAIN -> mCurrentAudioFocusState = AUDIO_FOCUSED
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                    // Audio focus was lost, but it's possible to duck (i.e.: play quietly)
                    mCurrentAudioFocusState = AUDIO_NO_FOCUS_CAN_DUCK
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    // Lost audio focus, but will gain it back (shortly), so note whether
                    // playback should resume
                    mCurrentAudioFocusState = AUDIO_NO_FOCUS_NO_DUCK
                    mPlayOnFocusGain = player != null && player?.playWhenReady ?: false
                }
                AudioManager.AUDIOFOCUS_LOSS ->
                    // Lost audio focus, probably "permanently"
                    mCurrentAudioFocusState = AUDIO_NO_FOCUS_NO_DUCK
            }
            // Update the player state based on the change
            configurePlayerState()
        }

    init {
        this.mAudioManager =
            context.applicationContext?.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        // Create the Wifi lock (this does not acquire the lock, this just creates it)
        this.mWifiLock =
            (context.applicationContext?.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL, "app_lock")
        initializePlayer()
    }

    private fun initializePlayer() {
        if (player == null) {
            val builder = ExoPlayer.Builder(context.applicationContext)
            PlaybackEnvironment.dataSourceProvider?.let { provider ->
                try {
                    val dataSourceFactory = provider.createDataSourceFactory(context.applicationContext)
                    builder.setMediaSourceFactory(
                        DefaultMediaSourceFactory(context.applicationContext)
                            .setDataSourceFactory(dataSourceFactory)
                    )
                } catch (e: Exception) {
                    // 自定义数据源不可用时保持本地播放可用，由具体加载失败再给出用户提示。
                    android.util.Log.w("ExoPlayerManager", "Custom playback data source unavailable", e)
                }
            }
            player = builder.build()
            player?.addListener(this)
        }
    }

    private fun audioAttributes(): AudioAttributes {
        // Android "O" makes much greater use of AudioAttributes, especially
        // with regards to AudioFocus. All of tracks are music, but
        // if your content includes spoken word such as audio books or pod casts
        // then the content type should be set to CONTENT_TYPE_SPEECH for those
        // tracks.
        return AudioAttributes.Builder()
            .setContentType(CONTENT_TYPE_MUSIC)
            .setUsage(USAGE_MEDIA)
            .build()
    }

    /**
     * Common preparation shared by [play] and [playQueue]: audio focus, noisy receiver, a clean
     * player instance and the Wifi lock.
     */
    private fun prepareForPlayback() {
        mPlayOnFocusGain = true
        tryToGetAudioFocus()
        registerAudioNoisyReceiver()
        releaseResources(false) // release everything except the player
        initializePlayer()
        // If we are streaming from the internet, we want to hold a
        // Wifi lock, which prevents the Wifi radio from going to
        // sleep while the song is playing.
        mWifiLock?.acquire()
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        player?.repeatMode = repeatMode
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        player?.shuffleModeEnabled = shuffleModeEnabled
    }

    override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
        when (playbackState) {
            Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY -> {
                if (playbackState == Player.STATE_READY) {
                    clampResumePosition()
                }
                startProgressUpdates()
            }
            Player.STATE_ENDED -> {
                // The media player finished playing the current song.
                stopProgressUpdates()
                savePlaybackState()
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        callback.onIsPlayingChanged(isPlaying)
        if (isPlaying) {
            startProgressUpdates()
        } else {
            stopProgressUpdates()
            savePlaybackState()
        }
    }

    private fun startProgressUpdates() {
        if (progressUpdatesRunning) return
        progressUpdatesRunning = true
        mMainHandler.postDelayed(mUpdateProgressRunnable, UPDATE_PROGRESS_DELAY)
    }

    private fun stopProgressUpdates() {
        progressUpdatesRunning = false
        mMainHandler.removeCallbacks(mUpdateProgressRunnable)
    }

    private fun tryToGetAudioFocus() {
        val result = mAudioManager?.requestAudioFocus(
            mOnAudioFocusChangeListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN
        )
        mCurrentAudioFocusState = if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            AUDIO_FOCUSED
        } else {
            AUDIO_NO_FOCUS_NO_DUCK
        }
    }

    private fun giveUpAudioFocus() {
        if (mAudioManager?.abandonAudioFocus(mOnAudioFocusChangeListener) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            mCurrentAudioFocusState = AUDIO_NO_FOCUS_NO_DUCK
        }
    }

    /**
     * Reconfigures the player according to audio focus settings and starts/restarts it. This method
     * starts/restarts the ExoPlayer instance respecting the current audio focus state. So if we
     * have focus, it will play normally; if we don't have focus, it will either leave the player
     * paused or set it to a low volume, depending on what is permitted by the current focus
     * settings.
     */
    private fun configurePlayerState() {
        if (mCurrentAudioFocusState == AUDIO_NO_FOCUS_NO_DUCK) {
            // We don't have audio focus and can't duck, so we have to pause
            pause()
        } else {
            registerAudioNoisyReceiver()

            if (mCurrentAudioFocusState == AUDIO_NO_FOCUS_CAN_DUCK)
            // We're permitted to play, but only if we 'duck', ie: play softly
                player?.volume = VOLUME_DUCK
            else
                player?.volume = VOLUME_NORMAL

            // If we were playing when we lost focus, we need to resume playing.
            if (mPlayOnFocusGain) {
                player?.playWhenReady = true
                mPlayOnFocusGain = false
            }
        }
    }

    /**
     * Persists the playback position of the current media item so the next playback of the same
     * item can continue where the listener left off.
     */
    private fun savePlaybackState() {
        val exoPlayer = player ?: return
        playbackPosition = exoPlayer.currentPosition
        currentItem = exoPlayer.currentMediaItemIndex
        playWhenReady = exoPlayer.playWhenReady
        lastPlayedMediaId = exoPlayer.currentMediaItem?.mediaId ?: lastPlayedMediaId
        lastPlayedPositionMs = if (playbackPosition >= 0L) playbackPosition else 0L
        mStatePrefs.edit()
            .putString(KEY_LAST_MEDIA_ID, lastPlayedMediaId)
            .putLong(KEY_LAST_POSITION_MS, lastPlayedPositionMs)
            .apply()
    }

    /**
     * Start offset for [mediaId]: the stored position when it is the same item the user stopped
     * on, otherwise 0.
     */
    private fun resolveStartPositionMs(mediaId: String?): Long {
        if (!resumeEnabled || mediaId == null) return 0L
        if (mediaId != lastPlayedMediaId) return 0L
        val position = lastPlayedPositionMs
        if (position <= 0L) return 0L
        pendingResumeMediaId = mediaId
        return position
    }

    /**
     * Guarantees a restored position never sits at/after the end of the track: a resumed item that
     * is essentially finished restarts from 0 instead of ending immediately.
     */
    private fun clampResumePosition() {
        val mediaId = pendingResumeMediaId ?: return
        val exoPlayer = player ?: return
        if (exoPlayer.currentMediaItem?.mediaId != mediaId) {
            pendingResumeMediaId = null
            return
        }
        val duration = exoPlayer.duration
        if (duration <= 0L) return // duration not known yet, retried on the next READY
        pendingResumeMediaId = null
        if (duration > RESUME_END_GUARD_MS &&
            exoPlayer.currentPosition >= duration - RESUME_END_GUARD_MS
        ) {
            exoPlayer.seekTo(0L)
        }
    }

    /**
     * Releases resources used by the service for playback, which is mostly just the WiFi lock for
     * local playback. If requested, the ExoPlayer instance is also released.
     *
     * @param releasePlayer Indicates whether the player should also be released
     */
    private fun releaseResources(releasePlayer: Boolean) {
        // Stops and releases player (if requested and available).
        if (releasePlayer) {
            stopProgressUpdates()
            savePlaybackState()
            player?.let { exoPlayer ->
                exoPlayer.removeListener(this)
                exoPlayer.release()
            }
            unregisterAudioNoisyReceiver()
            mExoPlayerIsStopped = true
            mPlayOnFocusGain = false
            pendingResumeMediaId = null
            player = null
        }
        if (mWifiLock?.isHeld == true) {
            mWifiLock?.release()
        }
    }

    private fun registerAudioNoisyReceiver() {
        if (!mAudioNoisyReceiverRegistered) {
            val appContext = context.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(
                    mAudioNoisyReceiver,
                    mAudioNoisyIntentFilter,
                    Context.RECEIVER_NOT_EXPORTED
                )
            } else {
                appContext.registerReceiver(mAudioNoisyReceiver, mAudioNoisyIntentFilter)
            }
            mAudioNoisyReceiverRegistered = true
        }
    }

    private fun unregisterAudioNoisyReceiver() {
        if (mAudioNoisyReceiverRegistered) {
            try {
                context.applicationContext.unregisterReceiver(mAudioNoisyReceiver)
            } catch (ignored: IllegalArgumentException) {
                // Already unregistered, nothing to do.
            }
            mAudioNoisyReceiverRegistered = false
        }
    }

    fun play(mediaItem: MediaItem) {
        prepareForPlayback()
        val startPositionMs = resolveStartPositionMs(mediaItem.mediaId)
        player?.let {
            it.setAudioAttributes(audioAttributes(), false)
            it.setMediaItem(mediaItem, startPositionMs)
            it.prepare()
            it.play()
        }
        startProgressUpdates()
        configurePlayerState()
    }

    /**
     * Replaces the whole queue in one call so the current item appears exactly once: media3's
     * [ExoPlayer.setMediaItems] both clears the previous items and seeks to [startIndex].
     */
    fun playQueue(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long = -1L) {
        if (mediaItems.isEmpty()) return
        val index = startIndex.coerceIn(0, mediaItems.size - 1)
        prepareForPlayback()
        val resumePositionMs = if (startPositionMs >= 0L) {
            startPositionMs
        } else {
            resolveStartPositionMs(mediaItems[index].mediaId)
        }
        player?.let {
            it.setAudioAttributes(audioAttributes(), false)
            it.setMediaItems(mediaItems, index, resumePositionMs)
            it.prepare()
            it.play()
        }
        startProgressUpdates()
        configurePlayerState()
    }

    fun play() {
        player?.let { exoPlayer ->
            // 出错后 ExoPlayer 会回到 IDLE，直接 play() 无法恢复；先重新 prepare 再重试。
            if (exoPlayer.playbackState == Player.STATE_IDLE) {
                exoPlayer.prepare()
            }
            // 自然播完会进入 ENDED；此时 playWhenReady 仍为 true，直接 play() 不会重播，
            // 必须回到起点再播放。
            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.seekTo(0L)
            }
            if (!exoPlayer.playWhenReady || !exoPlayer.isPlaying) {
                exoPlayer.play()
            }
        }
    }

    fun pause() {
        savePlaybackState()
        stopProgressUpdates()
        player?.playWhenReady = false
        // While paused, retain the player instance, but give up audio focus.
        releaseResources(false)
        unregisterAudioNoisyReceiver()
    }

    fun stop() {
        giveUpAudioFocus()
        releaseResources(true)
        unregisterAudioNoisyReceiver()
    }

    /**
     * Full teardown used by the owning service: pauses progress reporting, drops the audio focus
     * and noisy receivers and releases the ExoPlayer instance.
     */
    fun release() {
        stopProgressUpdates()
        giveUpAudioFocus()
        unregisterAudioNoisyReceiver()
        releaseResources(true)
    }

    /** Enables/disables restoring the stored position when the same item is played again. */
    fun setResumeEnabled(enabled: Boolean) {
        resumeEnabled = enabled
        if (!enabled) pendingResumeMediaId = null
    }

    /** Media id of the item playback last stopped on, or null when nothing was played yet. */
    fun getLastPlayedMediaId(): String? = lastPlayedMediaId

    /** Stored playback position (ms) of [getLastPlayedMediaId]. */
    fun getLastPlayedPositionMs(): Long = lastPlayedPositionMs

    fun seekTo(position: Long) {
        registerAudioNoisyReceiver()
        player?.seekTo(position)
    }

    fun skipPosition(position: Long) {
        player?.let {
            if (position == 1L && it.hasNextMediaItem()) {
                it.seekToNextMediaItem()
            } else if (position == -1L && it.hasPreviousMediaItem()) {
                it.seekToPreviousMediaItem()
            }
        }
    }

    fun toggle() {
        val exoPlayer = player ?: return
        if (exoPlayer.playWhenReady) {
            exoPlayer.pause()
        } else {
            play()
        }
    }

    fun getCurrentMediaItem(): MediaItem? {
        return player?.currentMediaItem
    }

    fun setPlaylist(mediaItems: MutableList<MediaItem>) {
        mediaItems.forEach {
            player?.addMediaItem(it)
        }
    }

    fun hasNext(): Boolean {
        return player?.hasNextMediaItem() ?: false
    }

    override fun onMediaItemTransition(
        @Nullable mediaItem: MediaItem?,
        reason: @MediaItemTransitionReason Int
    ) {
        callback.updateUiForPlayingMediaItem(mediaItem)
    }

    override fun onPlayerError(error: PlaybackException) {
        callback.onPlaybackError(player?.currentMediaItem, error)
    }

    companion object {
        const val UPDATE_PROGRESS_DELAY = 200L  // Reduced from 500ms to 200ms for smoother progress updates

        private const val PREFS_NAME = "exo_player_state"
        private const val KEY_LAST_MEDIA_ID = "last_played_media_id"
        private const val KEY_LAST_POSITION_MS = "last_played_position_ms"

        // Do not resume that close to the end of a track; restart it instead.
        private const val RESUME_END_GUARD_MS = 1_000L

        // The volume we set the media player to when we lose audio focus, but are
        // allowed to reduce the volume instead of stopping playback.
        private const val VOLUME_DUCK = 0.2f

        // The volume we set the media player when we have audio focus.
        private const val VOLUME_NORMAL = 1.0f

        // we don't have audio focus, and can't duck (play at a low volume)
        private const val AUDIO_NO_FOCUS_NO_DUCK = 0

        // we don't have focus, but can duck (play at a low volume)
        private const val AUDIO_NO_FOCUS_CAN_DUCK = 1

        // we have full audio focus
        private const val AUDIO_FOCUSED = 2
    }
}
