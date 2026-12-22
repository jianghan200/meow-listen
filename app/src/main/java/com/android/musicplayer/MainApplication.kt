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
import com.android.player.exo.PlaybackDataSourceProvider
import com.android.player.exo.PlaybackEnvironment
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
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        MultiDex.install(this)
    }
}