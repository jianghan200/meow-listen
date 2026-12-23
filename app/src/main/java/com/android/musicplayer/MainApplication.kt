package com.android.musicplayer

import android.app.Application
import android.content.Context
import androidx.multidex.MultiDex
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext.startKoin

class MainApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        MultiDex.install(this)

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
        val cloudMusicRepository = koinApplication.koin.get<CloudMusicRepository>()
        PlaybackEnvironment.dataSourceProvider = PlaybackDataSourceProvider { context ->
            CloudPlaybackDataSourceFactory(context, cloudMusicRepository)
        }
        PlaybackEnvironment.videoDataSourceProvider = PlaybackDataSourceProvider { context ->
            VideoPlaybackDataSourceFactory(context, cloudMusicRepository)
        }

        UsageLimitController.initialize(this)
        val folderProfileRepository = koinApplication.koin.get<FolderProfileRepository>()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                folderProfileRepository.observeAll().collect { profiles ->
                    UsageLimitController.updateFolderProfiles(profiles)
                }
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

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        MultiDex.install(this)
    }
}