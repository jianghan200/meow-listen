package com.android.musicplayer.di.module

import android.app.Application
import androidx.room.Room
import com.android.musicplayer.data.repository.ListeningStatsRepositoryImp
import com.android.musicplayer.data.repository.PlaylistRepositoryImp
import com.android.musicplayer.data.source.local.dao.CloudDownloadDao
import com.android.musicplayer.data.source.local.dao.FolderProfileDao
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.data.source.local.dao.MusicFolderDao
import com.android.musicplayer.data.source.local.dao.SongDao
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.dsl.module

val DatabaseModule = module {

    single { createAppDatabase(get()) }
    single { createSongDao(get()) }
    single { createMusicFolderDao(get()) }
    single { createCloudDownloadDao(get()) }
    single { createFolderProfileDao(get()) }
    single { createListeningStatsRepository(get()) }
}

internal fun createAppDatabase(application: Application): AppDatabase {
    return Room.databaseBuilder(
        application,
        AppDatabase::class.java,
        AppDatabase.DB_NAME
    )
        .addMigrations(
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9
        )
        .fallbackToDestructiveMigration(true) // allows database to be cleared after upgrading version
        .build()
}

val MIGRATION_2_3 = androidx.room.migration.Migration(2, 3) {
    it.execSQL("ALTER TABLE Song ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
}

val MIGRATION_3_4 = androidx.room.migration.Migration(3, 4) {
    it.execSQL("ALTER TABLE music_folders ADD COLUMN isShortcut INTEGER NOT NULL DEFAULT 0")
    it.execSQL("ALTER TABLE music_folders ADD COLUMN parentPath TEXT")
}

val MIGRATION_4_5 = androidx.room.migration.Migration(4, 5) {
    // Create playlists table
    it.execSQL("""
        CREATE TABLE IF NOT EXISTS playlists (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            name TEXT NOT NULL,
            songCount INTEGER NOT NULL DEFAULT 0,
            createdAt INTEGER NOT NULL
        )
    """.trimIndent())
    
    // Create playlist_songs junction table
    it.execSQL("""
        CREATE TABLE IF NOT EXISTS playlist_songs (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            playlistId INTEGER NOT NULL,
            songId TEXT NOT NULL,
            position INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY(playlistId) REFERENCES playlists(id) ON DELETE CASCADE,
            FOREIGN KEY(songId) REFERENCES Song(id) ON DELETE CASCADE
        )
    """.trimIndent())
    
    // Create indices
    it.execSQL("CREATE INDEX IF NOT EXISTS index_playlist_songs_playlistId ON playlist_songs(playlistId)")
    it.execSQL("CREATE INDEX IF NOT EXISTS index_playlist_songs_songId ON playlist_songs(songId)")
}

val MIGRATION_5_6 = androidx.room.migration.Migration(5, 6) {
    it.execSQL(
        """
        CREATE TABLE IF NOT EXISTS listening_stats (
            songId TEXT PRIMARY KEY NOT NULL,
            title TEXT,
            artist TEXT,
            path TEXT NOT NULL,
            folderPath TEXT,
            folderName TEXT,
            listenedMillis INTEGER NOT NULL DEFAULT 0,
            lastListenedAt INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent()
    )
}

val MIGRATION_6_7 = androidx.room.migration.Migration(6, 7) {
    it.execSQL(
        """
        CREATE TABLE IF NOT EXISTS listening_sessions (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            sessionId TEXT NOT NULL,
            songId TEXT NOT NULL,
            title TEXT,
            artist TEXT,
            path TEXT NOT NULL,
            folderPath TEXT,
            folderName TEXT,
            listenedMillis INTEGER NOT NULL,
            listenedAt INTEGER NOT NULL
        )
        """.trimIndent()
    )
    it.execSQL("CREATE INDEX IF NOT EXISTS index_listening_sessions_sessionId ON listening_sessions(sessionId)")
    it.execSQL("CREATE INDEX IF NOT EXISTS index_listening_sessions_folderPath ON listening_sessions(folderPath)")
    it.execSQL("CREATE INDEX IF NOT EXISTS index_listening_sessions_listenedAt ON listening_sessions(listenedAt)")
}

val MIGRATION_7_8 = androidx.room.migration.Migration(7, 8) {
    it.execSQL(
        """
        CREATE TABLE IF NOT EXISTS cloud_downloads (
            songId TEXT NOT NULL,
            fsId INTEGER NOT NULL,
            remotePath TEXT NOT NULL,
            title TEXT NOT NULL,
            mimeType TEXT,
            sizeBytes INTEGER NOT NULL,
            fileName TEXT NOT NULL,
            state TEXT NOT NULL,
            errorReason TEXT,
            downloadedBytes INTEGER NOT NULL,
            createdAt INTEGER NOT NULL,
            updatedAt INTEGER NOT NULL,
            completedAt INTEGER,
            PRIMARY KEY(songId)
        )
        """.trimIndent()
    )
    it.execSQL("CREATE INDEX IF NOT EXISTS index_cloud_downloads_state ON cloud_downloads(state)")
    it.execSQL("CREATE INDEX IF NOT EXISTS index_cloud_downloads_fsId ON cloud_downloads(fsId)")
}

val MIGRATION_8_9 = androidx.room.migration.Migration(8, 9) {
    it.execSQL(
        """
        CREATE TABLE IF NOT EXISTS folder_profiles (
            path TEXT NOT NULL,
            name TEXT,
            category TEXT NOT NULL,
            tags TEXT NOT NULL,
            isFavorite INTEGER NOT NULL,
            isExposed INTEGER NOT NULL,
            updatedAt INTEGER NOT NULL,
            PRIMARY KEY(path)
        )
        """.trimIndent()
    )
    it.execSQL("ALTER TABLE listening_stats ADD COLUMN category TEXT")
    it.execSQL("ALTER TABLE listening_stats ADD COLUMN tags TEXT")
    it.execSQL("ALTER TABLE listening_sessions ADD COLUMN category TEXT")
    it.execSQL("ALTER TABLE listening_sessions ADD COLUMN tags TEXT")
}

fun createFolderProfileDao(appDatabase: AppDatabase): FolderProfileDao {
    return appDatabase.folderProfileDao
}

fun createCloudDownloadDao(appDatabase: AppDatabase): CloudDownloadDao {
    return appDatabase.cloudDownloadDao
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

fun createListeningStatsRepository(appDatabase: AppDatabase): ListeningStatsRepository {
    return ListeningStatsRepositoryImp(appDatabase)
}
