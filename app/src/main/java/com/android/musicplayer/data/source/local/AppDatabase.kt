package com.android.musicplayer.data.source.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.CloudDownloadConverters
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.ListeningStat
import com.android.musicplayer.data.model.ListeningSession
import com.android.musicplayer.data.model.Playlist
import com.android.musicplayer.data.model.PlaylistSong
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.CloudDownloadDao
import com.android.musicplayer.data.source.local.dao.FolderProfileDao
import com.android.musicplayer.data.source.local.dao.ListeningStatDao
import com.android.musicplayer.data.source.local.dao.MusicFolderDao
import com.android.musicplayer.data.source.local.dao.PlaylistDao
import com.android.musicplayer.data.source.local.dao.SongDao

/**
 * To manage data items that can be accessed, updated
 * & maintain relationships between them
 *
 * @Created by ZARA
 */
@Database(
    entities = [Song::class, MusicFolder::class, Playlist::class, PlaylistSong::class, ListeningStat::class, ListeningSession::class, CloudDownload::class, FolderProfile::class],
    version = 9,
    exportSchema = false
)
@TypeConverters(CloudDownloadConverters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract val songDao: SongDao
    abstract val musicFolderDao: MusicFolderDao
    abstract val playlistDao: PlaylistDao
    abstract val listeningStatDao: ListeningStatDao
    abstract val cloudDownloadDao: CloudDownloadDao
    abstract val folderProfileDao: FolderProfileDao

    companion object {
        const val DB_NAME = "MusicPlayerApp.db"
    }
}
