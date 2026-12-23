package com.android.player.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.android.player.exo.ExoPlayerManager
import com.android.player.exo.OnExoPlayerManagerCallback
import com.android.player.notification.PlayerNotificationManager
import com.android.player.util.PlayerPreferences
import com.android.player.exo.PlaybackEnvironment
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.android.player.exo.findPlaybackUserMessage
import java.util.*

class SongPlayerService : Service(), OnExoPlayerManagerCallback {

    private var mNotificationManager: PlayerNotificationManager? = null
    private var exoPlayerManager: ExoPlayerManager? = null
    private val binder = LocalBinder()
    var mCallback: OnPlayerServiceCallback? = null
    var command: String? = null
    var mMediaItems : ArrayList<MediaItem> ?= null
    private var currentMediaItem: MediaItem? = null
    private var currentSessionId: String? = null
    private var lastProgressPosition: Long = 0L

    override fun onCreate() {
        super.onCreate()
        exoPlayerManager = ExoPlayerManager(this, this@SongPlayerService)
        mNotificationManager = PlayerNotificationManager(this)
        mNotificationManager?.createMediaNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    /** 把 app 层的播放开关同步给播放器；绑定服务与创建服务时都会调用。 */
    fun syncPlaybackPreferences() {
        val manager = exoPlayerManager ?: return
        manager.handleAudioBecomingNoisy = PlayerPreferences.isNoisyPauseEnabled(this)
        manager.setResumeEnabled(PlayerPreferences.isResumePositionEnabled(this))
    }

    fun subscribeToSongPlayerUpdates() {
        /* Binding to this service doesn't actually trigger onStartCommand(). That is needed to
        * ensure this Service can be promoted to a foreground service.
        * */
        ContextCompat.startForegroundService(
            applicationContext,
            Intent(this, SongPlayerService::class.java)
        )
    }

    fun addListener(callback: OnPlayerServiceCallback) {
        mCallback = callback
    }

    fun removeListener() {
        mCallback = null
    }

    fun play() {
        val gateMessage = PlaybackEnvironment.usageGate?.checkListeningStart(currentMediaItem)
        if (gateMessage != null) {
            mCallback?.onUsageLimitReached(gateMessage)
            return
        }
        exoPlayerManager?.play()
    }

    fun play(mediaItems: ArrayList<MediaItem>?, mediaItem: MediaItem?) {
        val gateMessage = PlaybackEnvironment.usageGate?.checkListeningStart(
            mediaItem ?: mediaItems?.firstOrNull()
        )
        if (gateMessage != null) {
            mCallback?.onUsageLimitReached(gateMessage)
            return
        }
        mMediaItems = mediaItems
        currentMediaItem = mediaItem
        currentSessionId = newSessionId(mediaItem)
        lastProgressPosition = 0L
        val manager = exoPlayerManager ?: return
        val queue = mediaItems?.filterNotNull().orEmpty()
        if (queue.isEmpty()) {
            mediaItem?.let { manager.play(it) }
            return
        }
        // Hand the whole queue over in one call: setMediaItems keeps the current song exactly
        // once instead of "play(current)" followed by "add every item".
        val startIndex = mediaItem
            ?.let { target -> queue.indexOfFirst { it.mediaId == target.mediaId } }
            ?.takeIf { it >= 0 } ?: 0
        manager.playQueue(queue, startIndex)
    }

    fun onShuffle(isShuffle: Boolean) {
        exoPlayerManager?.onShuffleModeEnabledChanged(isShuffle)
    }

    fun onRepeatMode(repeatMode: Int) {
        exoPlayerManager?.onRepeatModeChanged(repeatMode)
    }

    fun seekTo(position: Long) {
        exoPlayerManager?.seekTo(position)
    }

    fun pause() {
        exoPlayerManager?.pause()
    }

    fun stop() {
        exoPlayerManager?.stop()
        stopForeground(true)
        stopSelf()
    }

    fun skipToNext() {
        exoPlayerManager?.skipPosition(NEXT)
    }

    fun skipToPrevious() {
        exoPlayerManager?.skipPosition(PREVIOUS)
    }

    fun toggle() {
        val gateMessage = PlaybackEnvironment.usageGate?.checkListeningStart(currentMediaItem)
        if (gateMessage != null) {
            exoPlayerManager?.pause()
            mCallback?.onUsageLimitReached(gateMessage)
            return
        }
        exoPlayerManager?.toggle()
    }

    fun getCurrentMediaItem(): MediaItem? {
        return exoPlayerManager?.getCurrentMediaItem()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        mNotificationManager?.generateNotification(isPlaying)
        mCallback?.onIsPlayingChanged(isPlaying)
    }

    override fun onPlaybackError(mediaItem: MediaItem?, error: PlaybackException) {
        // 只上报错误码和可选的用户提示，不把媒体 URI 或 HTTP 细节发给界面。
        android.util.Log.w("SongPlayerService", "Playback failed: ${error.errorCodeName}")
        mCallback?.onPlaybackError(mediaItem, error.errorCode, error.findPlaybackUserMessage())
    }

    override fun onUpdateProgress(duration: Long, position: Long) {
        recordListeningProgress(position)
        mCallback?.updateSongProgress(duration, position)
    }

    override fun updateUiForPlayingMediaItem(mediaItem: MediaItem?) {
        currentMediaItem = mediaItem
        currentSessionId = newSessionId(mediaItem)
        lastProgressPosition = 0L
        mCallback?.updateUiForPlayingMediaItem(mediaItem)
    }

    private fun recordListeningProgress(position: Long) {
        val mediaItem = currentMediaItem ?: return
        if (position < 0L) return

        val delta = position - lastProgressPosition
        lastProgressPosition = position
        if (delta <= 0L || delta > MAX_PROGRESS_DELTA_MILLIS) return

        val usageBlock = PlaybackEnvironment.usageGate?.onListeningProgress(delta, mediaItem)
        if (usageBlock != null) {
            exoPlayerManager?.pause()
            mCallback?.onUsageLimitReached(usageBlock)
            return
        }

        val metadata = mediaItem.mediaMetadata
        val extras = metadata.extras
        val intent = Intent(ACTION_LISTENING_PROGRESS).apply {
            setPackage(packageName)
            putExtra(EXTRA_LISTENED_MILLIS, delta)
            putExtra(EXTRA_SONG_ID, mediaItem.mediaId)
            putExtra(EXTRA_SONG_TITLE, metadata.title?.toString())
            putExtra(EXTRA_SONG_ARTIST, metadata.artist?.toString())
            putExtra(EXTRA_SONG_PATH, mediaItem.localConfiguration?.uri?.path)
            putExtra(EXTRA_SONG_ARTWORK, metadata.artworkUri?.path)
            putExtra(EXTRA_SONG_ALBUM, metadata.albumTitle?.toString())
            putExtra(EXTRA_SONG_GENRE, metadata.genre?.toString())
            putExtra(EXTRA_SONG_SOURCE, extras?.getString(EXTRA_META_SOURCE))
            putExtra(EXTRA_SONG_REMOTE_PATH, extras?.getString(EXTRA_META_REMOTE_PATH))
            putExtra(EXTRA_SONG_LOCAL_PATH, extras?.getString(EXTRA_META_LOCAL_PATH))
            putExtra(EXTRA_SESSION_ID, currentSessionId)
        }
        sendBroadcast(intent)
    }

    private fun newSessionId(mediaItem: MediaItem?): String? {
        return mediaItem?.let { "${it.mediaId}-${System.currentTimeMillis()}" }
    }

    private fun unsubscribeToSongPlayerUpdates() {
        removeListener()
    }

    override fun onDestroy() {
        unsubscribeToSongPlayerUpdates()
        // mNotificationManager owns a BroadcastReceiver registered on this service, and
        // exoPlayerManager owns the ExoPlayer instance plus the WifiLock: both must be released
        // here or every service teardown leaks them.
        mNotificationManager?.release()
        mNotificationManager = null
        exoPlayerManager?.release()
        exoPlayerManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder {
        val action = intent.action
        command = intent.getStringExtra(CMD_NAME)
        if (ACTION_CMD == action && CMD_PAUSE == command) {
            exoPlayerManager?.pause()
        }
        return binder
    }

    inner class LocalBinder : Binder() {
        // Return this instance of PlayerService so clients can call public methods
        val service: SongPlayerService
            get() = this@SongPlayerService
    }

    companion object {
        const val ACTION_CMD = "app.ACTION_CMD"
        const val CMD_NAME = "CMD_NAME"
        const val CMD_PAUSE = "CMD_PAUSE"
        const val NEXT = 1L
        const val PREVIOUS = -1L
        private const val MAX_PROGRESS_DELTA_MILLIS = 5_000L

        private const val ACTION_LISTENING_PROGRESS = "com.android.musicplayer.LISTENING_PROGRESS"
        private const val EXTRA_LISTENED_MILLIS = "extra_listened_millis"
        private const val EXTRA_SONG_ID = "extra_song_id"
        private const val EXTRA_SONG_TITLE = "extra_song_title"
        private const val EXTRA_SONG_ARTIST = "extra_song_artist"
        private const val EXTRA_SONG_PATH = "extra_song_path"
        private const val EXTRA_SONG_ARTWORK = "extra_song_artwork"
        private const val EXTRA_SONG_ALBUM = "extra_song_album"
        private const val EXTRA_SONG_GENRE = "extra_song_genre"
        private const val EXTRA_SONG_SOURCE = "extra_song_source"
        private const val EXTRA_SONG_REMOTE_PATH = "extra_song_remote_path"
        private const val EXTRA_SONG_LOCAL_PATH = "extra_song_local_path"
        private const val EXTRA_SESSION_ID = "extra_session_id"
        private const val EXTRA_META_SOURCE = "meow.source"
        private const val EXTRA_META_REMOTE_PATH = "meow.remotePath"
        private const val EXTRA_META_LOCAL_PATH = "meow.localFilePath"
    }
}
