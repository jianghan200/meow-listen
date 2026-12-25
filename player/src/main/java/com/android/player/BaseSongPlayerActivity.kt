package com.android.player

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import androidx.appcompat.app.AppCompatActivity
import com.android.player.SongPlayerViewModel.Companion.getPlayerViewModelInstance
import com.android.player.service.OnPlayerServiceCallback
import com.android.player.service.SongPlayerService
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import android.widget.Toast
import com.android.player.exo.PlaybackEnvironment
import com.android.player.exo.findPlaybackUserMessage

open class BaseSongPlayerActivity : AppCompatActivity(), OnPlayerServiceCallback {
    
    override fun onCreate(savedInstanceState: Bundle?) {
        // Note: Theme is applied in MainApplication or individual Activities
        // This ensures theme is set before setContentView
        super.onCreate(savedInstanceState)
    }

    private var mService: SongPlayerService? = null
    private var mBound = false
    private var mMediaItem: MediaItem? = null
    private var mMediaItems: ArrayList<MediaItem>? = null
    private var msg = 0
    val songPlayerViewModel: SongPlayerViewModel = getPlayerViewModelInstance()

    private var pendingShuffle: Boolean? = null
    private var pendingRepeatMode: Int = -1
    private var pendingSeekPosition: Long? = null

    private val mHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                ACTION_PLAY_SONG_IN_LIST -> mService?.play(mMediaItems, mMediaItem)
                ACTION_PAUSE -> mService?.pause()
                ACTION_STOP -> {
                    mService?.stop()
                    songPlayerViewModel.stop()
                }
                ACTION_NEXT -> mService?.skipToNext()
                ACTION_PREVIOUS -> mService?.skipToPrevious()
                ACTION_TOGGLE -> mService?.toggle()
                ACTION_SEEK -> {
                    pendingSeekPosition?.let {
                        mService?.seekTo(it)
                        pendingSeekPosition = null
                    }
                }
                ACTION_SHUFFLE -> {
                    pendingShuffle?.let {
                        mService?.onShuffle(it)
                        pendingShuffle = null
                    }
                }
                ACTION_REPEAT -> {
                    if (pendingRepeatMode >= 0) {
                        mService?.onRepeatMode(pendingRepeatMode)
                        pendingRepeatMode = -1
                    }
                }
            }
        }
    }

    /**
     * Defines callbacks for service binding, passed to bindService()
     */
    private val mConnection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName?, service: IBinder?) {
            // 绑定回调可能拿到空 binder（例如服务刚被系统回收）：安全忽略，等待下次绑定。
            val binder = service as? SongPlayerService.LocalBinder ?: return
            mService = binder.service
            mBound = true
            mService?.subscribeToSongPlayerUpdates()
            mService?.syncPlaybackPreferences()
            mService?.addListener(this@BaseSongPlayerActivity)
            // Only send message if msg is set (non-zero), otherwise just bind to receive updates
            if (msg != 0) {
                // Consume the pending action so a later plain bind does not replay it.
                val pendingMsg = msg
                msg = 0
                mHandler.sendEmptyMessage(pendingMsg)
            }
        }

        override fun onServiceDisconnected(classname: ComponentName?) {
            mBound = false
            mService?.removeListener()
            mService = null
        }
    }

    /** 定时关闭到点时由 app 层广播过来，播放页负责真正暂停。 */
    private val sleepTimerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_SLEEP_TIMER_FIRED) pause()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(ACTION_SLEEP_TIMER_FIRED)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(sleepTimerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(sleepTimerReceiver, filter)
        }
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(sleepTimerReceiver) }
    }

    protected fun bindPlayerService() {
        if (!mBound) bindService(
            Intent(this, SongPlayerService::class.java),
            mConnection, Context.BIND_AUTO_CREATE
        )
    }

    fun play(mediaItems: ArrayList<MediaItem>, song: MediaItem?) {
        requestPlayback(mediaItems, song)
    }

    /** Only publish a new queue to the TV controls if parental controls accepted it. */
    protected fun requestPlayback(mediaItems: ArrayList<MediaItem>, song: MediaItem?): Boolean {
        val gateMessage = PlaybackEnvironment.usageGate?.checkListeningStart(song)
        if (gateMessage != null) {
            Toast.makeText(applicationContext, gateMessage, Toast.LENGTH_LONG).show()
            return false
        }
        msg = ACTION_PLAY_SONG_IN_LIST
        mMediaItem = song
        mMediaItems = mediaItems
        if (mService == null) bindPlayerService()
        else mHandler.sendEmptyMessage(msg)
        return true
    }

    fun pause() {
        msg = ACTION_PAUSE
        if (mService == null) bindPlayerService()
        else mHandler.sendEmptyMessage(msg)
    }

    fun stop() {
        msg = ACTION_STOP
        if (mService == null) bindPlayerService()
        else mHandler.sendEmptyMessage(msg)
    }

    /**
     * Transport controls must survive a missing binding: the mini player on the home screen calls
     * them directly, so each one binds first and lets [mConnection] replay the pending action.
     */
    private fun sendCommandOrBind(action: Int) {
        msg = action
        if (mService == null) bindPlayerService() else mHandler.sendEmptyMessage(action)
    }

    fun next() {
        sendCommandOrBind(ACTION_NEXT)
    }

    fun previous() {
        sendCommandOrBind(ACTION_PREVIOUS)
    }

    fun toggle() {
        sendCommandOrBind(ACTION_TOGGLE)
    }

    fun seekTo(position: Long?) {
        position?.let { nonNullPosition ->
            pendingSeekPosition = nonNullPosition
            sendCommandOrBind(ACTION_SEEK)
        }
    }

    fun shuffle() {
        val newShuffle = songPlayerViewModel.isShuffleData.value != true
        songPlayerViewModel.shuffle()
        if (mService == null) {
            pendingShuffle = newShuffle
            bindPlayerService()
            msg = ACTION_SHUFFLE
        } else {
            mService?.onShuffle(newShuffle)
        }
    }

    fun repeat() {
        val newMode = songPlayerViewModel.nextRepeatMode()
        val repeatMode = when (newMode) {
            1 -> Player.REPEAT_MODE_ALL
            2 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        if (mService == null) {
            pendingRepeatMode = repeatMode
            bindPlayerService()
            msg = ACTION_REPEAT
        } else {
            mService?.onRepeatMode(repeatMode)
        }
    }

    fun togglePlayMode() {
        val newMode = songPlayerViewModel.nextPlayMode()
        val isShuffle = newMode == 3
        val repeatMode = when (newMode) {
            1 -> Player.REPEAT_MODE_ALL
            2 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        if (mService == null) {
            pendingShuffle = isShuffle
            pendingRepeatMode = repeatMode
            bindPlayerService()
            msg = if (isShuffle) ACTION_SHUFFLE else ACTION_REPEAT
        } else {
            mService?.onShuffle(isShuffle)
            mService?.onRepeatMode(repeatMode)
        }
    }

    override fun updateSongData(mediaItem: MediaItem) {
        songPlayerViewModel.updateMediaItem(mediaItem)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        songPlayerViewModel.setPlayingStatus(isPlaying)
    }

    override fun updateSongProgress(duration: Long, position: Long) {
        songPlayerViewModel.setChangePosition(position, duration)
    }

    override fun updateUiForPlayingMediaItem(mediaItem: MediaItem?) {
        songPlayerViewModel.updateMediaItem(mediaItem)
    }

    override fun onUsageLimitReached(message: String) {
        if (isFinishing || isDestroyed) return
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }

    override fun onPlaybackError(mediaItem: MediaItem?, errorCode: Int, userMessage: String?) {
        if (isFinishing || isDestroyed) return
        val message = userMessage?.takeIf { it.isNotBlank() } ?: when (errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> getString(R.string.playback_error_network)
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> getString(R.string.playback_error_source)
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> getString(R.string.playback_error_format)
            else -> getString(R.string.playback_error_generic)
        }
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }

    private fun unbindService() {
        mService?.removeListener()
        if (mBound) {
            unbindService(mConnection)
            mBound = false
        }
    }

    override fun onDestroy() {
        // 先解除回调再解绑，避免单例 Service 继续持有已销毁的 Activity。
        mHandler.removeCallbacksAndMessages(null)
        unbindService()
        mService = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SLEEP_TIMER_FIRED = "com.android.musicplayer.action.SLEEP_TIMER_FIRED"
        const val PLAY_LIST_KEY = "PLAY_LIST_KEY"
        const val MEDIA_ITEM_KEY = "MEDIA_ITEM_KEY"
        private const val ACTION_PLAY_SONG_IN_LIST = 1
        private const val ACTION_PAUSE = 2
        private const val ACTION_STOP = 3
        private const val ACTION_SHUFFLE = 4
        private const val ACTION_REPEAT = 5
        private const val ACTION_NEXT = 6
        private const val ACTION_PREVIOUS = 7
        private const val ACTION_TOGGLE = 8
        private const val ACTION_SEEK = 9
    }
}