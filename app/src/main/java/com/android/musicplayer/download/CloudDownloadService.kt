package com.android.musicplayer.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.android.musicplayer.R
import com.android.musicplayer.presentation.main.MainActivity
import com.android.musicplayer.utils.AudioFormats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 仅承担离线下载的前台通知与进程优先级。真正的队列、重试和文件写入由
 * [CloudDownloadManager] 负责；通知跟随 manager.foregroundState 自动出现/消失。
 */
class CloudDownloadService : Service(), KoinComponent {

    private val manager: CloudDownloadManager by inject()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var pendingStopJob: Job? = null
    private var notificationManager: NotificationManager? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_PAUSE) {
            // 通知栏“暂停”与离线页“全部暂停”走同一套状态机，保留 .part 以便续传。
            serviceScope.launch {
                manager.pauseAll()
                stopForegroundCompat()
                stopSelf()
            }
            return START_NOT_STICKY
        }
        pendingStopJob?.cancel()
        val current = manager.foregroundState.value
        if (!startForegroundCompat(buildNotification(current))) {
            // Android 15 对 dataSync 前台服务有 6 小时/24 小时限制；无法进入前台时绝不偷偷后台下载。
            manager.onForegroundStartFailed()
            stopSelf()
            return START_NOT_STICKY
        }
        manager.onServiceStarted()
        if (collectorJob?.isActive != true) {
            collectorJob = serviceScope.launch {
                manager.foregroundState.collectLatest { state ->
                    when (state) {
                        DownloadForegroundState.Idle -> {
                            pendingStopJob?.cancel()
                            pendingStopJob = serviceScope.launch {
                                // 给立刻到来的新任务一个极短窗口，避免服务在“完成→再下载”之间抖动。
                                delay(350L)
                                if (manager.foregroundState.value is DownloadForegroundState.Idle) {
                                    stopForegroundCompat()
                                    stopSelf()
                                }
                            }
                        }
                        DownloadForegroundState.Preparing -> {
                            pendingStopJob?.cancel()
                            startForegroundCompat(buildNotification(state))
                        }
                        is DownloadForegroundState.Active -> {
                            pendingStopJob?.cancel()
                            startForegroundCompat(buildNotification(state))
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        pendingStopJob?.cancel()
        serviceScope.cancel()
        if (manager.foregroundState.value !is DownloadForegroundState.Idle) {
            manager.onServiceDestroyed()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(state: DownloadForegroundState): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cloud_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openOfflineIntent())

        when (state) {
            DownloadForegroundState.Idle -> {
                builder.setContentTitle(getString(R.string.cloud_download_notification_title))
                    .setContentText(getString(R.string.cloud_download_notification_preparing))
                    .setProgress(0, 0, true)
            }
            DownloadForegroundState.Preparing -> {
                builder.setContentTitle(getString(R.string.cloud_download_notification_title))
                    .setContentText(getString(R.string.cloud_download_notification_preparing))
                    .setProgress(0, 0, true)
            }
            is DownloadForegroundState.Active -> {
                builder.setContentTitle(state.title)
                when (state.waitingReason) {
                    DownloadWaitReason.WIFI -> {
                        builder.setContentText(getString(R.string.cloud_download_notification_waiting_wifi))
                            .setProgress(0, 0, false)
                    }
                    DownloadWaitReason.NETWORK -> {
                        builder.setContentText(getString(R.string.cloud_download_notification_waiting_network))
                            .setProgress(0, 0, false)
                    }
                    null -> {
                        val total = state.totalBytes
                        if (total > 0L) {
                            val percent = ((state.downloadedBytes * 100L) / total).toInt().coerceIn(0, 100)
                            builder.setContentText(
                                getString(
                                    R.string.cloud_download_notification_progress,
                                    percent,
                                    "${AudioFormats.formatBytes(state.downloadedBytes)} / ${AudioFormats.formatBytes(total)}"
                                )
                            ).setProgress(100, percent, false)
                        } else {
                            builder.setContentText(AudioFormats.formatBytes(state.downloadedBytes))
                                .setProgress(0, 0, true)
                        }
                    }
                }
            }
        }
        if (state !is DownloadForegroundState.Idle) {
            builder.addAction(
                R.drawable.ic_cloud_pause,
                getString(R.string.cloud_download_notification_pause),
                pauseDownloadsIntent()
            )
        }
        return builder.build()
    }

    private fun pauseDownloadsIntent(): PendingIntent {
        val intent = Intent(this, CloudDownloadService::class.java).setAction(ACTION_PAUSE)
        return PendingIntent.getService(
            this,
            REQUEST_PAUSE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openOfflineIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_OPEN_CLOUD, true)
            putExtra(MainActivity.EXTRA_OPEN_CLOUD_OFFLINE, true)
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN_OFFLINE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to enter foreground for cloud downloads")
            false
        }
    }

    /**
     * Android 15 的 dataSync 前台服务有累计 6 小时/24 小时上限。到点后主动暂停并移除通知，
     * 避免系统直接杀进程；用户之后可手动继续（系统是否放行新的 dataSync 前台服务由系统决定）。
     */
    override fun onTimeout(startId: Int) {
        handleForegroundTimeout()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout()
    }

    private fun handleForegroundTimeout() {
        serviceScope.launch {
            manager.onForegroundTimeout()
            stopForegroundCompat()
            stopSelf()
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = notificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.cloud_download_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.cloud_download_channel_description)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "com.android.musicplayer.action.CLOUD_DOWNLOAD_START"
        const val ACTION_STOP = "com.android.musicplayer.action.CLOUD_DOWNLOAD_STOP"
        const val ACTION_PAUSE = "com.android.musicplayer.action.CLOUD_DOWNLOAD_PAUSE"
        private const val TAG = "CloudDownloadService"
        private const val CHANNEL_ID = "meow_cloud_download_v1"
        private const val NOTIFICATION_ID = 413
        private const val REQUEST_OPEN_OFFLINE = 414
        private const val REQUEST_PAUSE = 415
    }
}
