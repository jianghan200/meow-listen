package com.android.musicplayer.di.module

import android.app.Application
import androidx.room.Room
import com.android.musicplayer.data.repository.PlaylistRepositoryImp
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.data.source.local.dao.MusicFolderDao
import com.android.musicplayer.data.source.local.dao.SongDao
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.dsl.module

val DatabaseModule = module {

    single { createAppDatabase(get()) }
    single { createSongDao(get()) }
    single { createMusicFolderDao(get()) }
    single { createPlaylistRepository(get()) }
}

internal fun createAppDatabase(application: Application): AppDatabase {
    return Room.databaseBuilder(
        application,
        AppDatabase::class.java,
        AppDatabase.DB_NAME
    )
        .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
        .fallbackToDestructiveMigration() // allows database to be cleared after upgrading version
        .build()
}

val MIGRATION_2_3 = androidx.room.migration.Migration(2, 3) {
    it.execSQL("ALTER TABLE Song ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
}

val MIGRATION_3_4 = androidx.room.migration.Migration(3, 4) {
    it.execSQL("ALTER TABLE music_folders ADD COLUMN isShortcut INTEGER NOT NULL DEFAULT 0")
    it.execSQL("ALTER TABLE music_folders ADD COLUMN parentPath TEXT")
}

fun createSongDao(appDatabase: AppDatabase): SongDao {
    return appDatabase.songDao
}

fun createMusicFolderDao(appDatabase: AppDatabase): MusicFolderDao {
    return appDatabase.musicFolderDao
}

fun createPlaylistRepository(appDatabase: AppDatabase): PlaylistRepository {
    return PlaylistRepositoryImp(appDatabase)
}

