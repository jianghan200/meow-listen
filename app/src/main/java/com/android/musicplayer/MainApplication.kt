package com.android.musicplayer

import android.app.Application
import android.content.Context
import androidx.multidex.MultiDex
import com.android.musicplayer.di.module.AppModule
import com.android.musicplayer.di.module.DatabaseModule
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.MusicScanner
import com.android.musicplayer.utils.AlbumArtLoader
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

        startKoin {
            androidContext(this@MainApplication)
            modules(listOf(DatabaseModule, AppModule))
        }
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        MultiDex.install(this)
    }
}