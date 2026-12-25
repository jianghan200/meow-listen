package com.android.musicplayer

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.di.module.AppModule
import com.android.musicplayer.di.module.DatabaseModule
import com.android.musicplayer.di.module.LearningModule
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.MusicScanner
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.data.source.remote.baidu.CloudPlaybackDataSourceFactory
import com.android.musicplayer.data.source.remote.baidu.VideoPlaybackDataSourceFactory
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.domain.repository.FolderProfileRepository
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.usage.listeningFolderPathFor
import com.android.player.exo.PlaybackDataSourceProvider
import com.android.player.exo.PlaybackEnvironment
import com.android.player.exo.PlaybackUsageGate
import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext.startKoin

class MainApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Apply saved theme before setting content view
        ThemeManager.applySavedTheme(this)

        // Initialize MusicScanner and AlbumArtLoader with Application Context
        // This allows them to save album art to internal cache directory
        MusicScanner.init(this)
        AlbumArtLoader.init(this)

        val koinApplication = startKoin {
            androidContext(this@MainApplication)
            modules(listOf(DatabaseModule, AppModule, LearningModule))
        }
        // 播放内核只接收一个 DataSource.Factory；本地/云端 URL 的选择留在 app 内。
        val cloudMusicRepository = lazy { koinApplication.koin.get<CloudMusicRepository>() }
        PlaybackEnvironment.dataSourceProvider = PlaybackDataSourceProvider { context ->
            CloudPlaybackDataSourceFactory(context, cloudMusicRepository)
        }
        PlaybackEnvironment.videoDataSourceProvider = PlaybackDataSourceProvider { context ->
            VideoPlaybackDataSourceFactory(context, cloudMusicRepository)
        }

        UsageLimitController.initialize(this)
        // Keep the gate installed synchronously. Room, Keystore and network callbacks
        // are independent of first draw, including when launched by a service.
        val observerErrors = CoroutineExceptionHandler { _, failure ->
            android.util.Log.w("MainApplication", "Background observer unavailable", failure)
        }
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO + observerErrors)
        background.launch {
            installNetworkSyncObserver(koinApplication.koin.get<LearningSyncManager>())
        }
        background.launch {
            val folderProfileRepository = koinApplication.koin.get<FolderProfileRepository>()
            folderProfileRepository.observeAll().collect { profiles ->
                UsageLimitController.updateFolderProfiles(profiles)
            }
        }
        PlaybackEnvironment.usageGate = object : PlaybackUsageGate {
            override fun onListeningProgress(deltaMillis: Long, mediaItem: MediaItem?): String? {
                val folderPath = usageFolderPath(mediaItem)
                val block = UsageLimitController.onListeningProgress(
                    this@MainApplication,
                    deltaMillis,
                    folderPath
                ) ?: return null
                return UsageLimitController.messageFor(this@MainApplication, block)
            }

            override fun checkListeningStart(mediaItem: MediaItem?): String? {
                val block = UsageLimitController.checkListeningStart(
                    this@MainApplication,
                    usageFolderPath(mediaItem)
                ) ?: return null
                return UsageLimitController.messageFor(this@MainApplication, block)
            }
        }
    }

    /**
     * 离线时把同步标记为等待；网络恢复后自动补一次同步。只做能力检测，不采集任何网络信息。
     */
    private fun installNetworkSyncObserver(syncManager: LearningSyncManager) {
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            fun isOnline(): Boolean {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
            syncManager.setOnline(isOnline())
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    syncManager.setOnline(isOnline())
                }

                override fun onLost(network: Network) {
                    syncManager.setOnline(isOnline())
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    syncManager.setOnline(isOnline())
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                cm.registerNetworkCallback(
                    NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build(),
                    callback
                )
            }
        }
    }

    private fun usageFolderPath(mediaItem: MediaItem?): String? {
        val metadata = mediaItem?.mediaMetadata
        val extras = metadata?.extras
        val remotePath = extras?.getString(EXTRA_META_REMOTE_PATH)
        val localPath = extras?.getString(EXTRA_META_LOCAL_PATH)
            ?: mediaItem?.localConfiguration?.uri?.path
        return listeningFolderPathFor(
            remotePath = remotePath,
            localPath = localPath,
            fallback = mediaItem?.localConfiguration?.uri?.path
        )
    }

    private companion object {
        const val EXTRA_META_REMOTE_PATH = "meow.remotePath"
        const val EXTRA_META_LOCAL_PATH = "meow.localFilePath"
    }
}
