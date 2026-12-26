package com.android.musicplayer.presentation.tv

import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.toPlayableSong
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** TV displays one row. Keep the full library and per-track metadata out of startup. */
internal data class TvShelf(
    val folders: List<TvFolderItem>,
    val songs: List<Song>,
    val recent: Boolean,
    val hasLibrary: Boolean
) {
    val empty get() = folders.isEmpty() && songs.isEmpty()
}

internal fun tvFolders(local: List<MusicFolder>, profiles: List<FolderProfile>): List<TvFolderItem> {
    val roots = profiles.filter { it.isExposed }.map { it.path.trimEnd('/') }
    val favorites = profiles.filter { profile ->
        profile.isFavorite && (roots.isEmpty() || roots.any {
            profile.path == it || profile.path.startsWith("$it/")
        })
    }
    val sorted = local.sortedWith(compareBy<MusicFolder> { !it.isShortcut }
        .thenComparator { a, b -> NaturalNameComparator.compare(a.name, b.name) })
    return sorted.map(TvFolderItem::Local) + favorites.map(TvFolderItem::Cloud)
}

internal class TvHomeLibrary(private val db: AppDatabase) {
    suspend fun read(): TvShelf {
        val recent = db.listeningStatDao.loadRecentlyPlayed(10)
            .filterNot { it.path.substringAfterLast('/').startsWith("._") }
            .map { it.toPlayableSong() }
        val preview = if (recent.isEmpty()) db.songDao.preview(10) else emptyList()
        return TvShelf(
            folders = tvFolders(db.musicFolderDao.loadAll(), db.folderProfileDao.loadAll()),
            songs = recent.ifEmpty { preview },
            recent = recent.isNotEmpty(),
            hasLibrary = preview.isNotEmpty() || (recent.isNotEmpty() && db.songDao.hasSongs())
        )
    }

    suspend fun songsForFolder(folder: MusicFolder, artist: String): List<Song> {
        val prefix = folder.path.trimEnd('/') + "/"
        val context = currentCoroutineContext()
        return TvMusicQueueBuilder.songsForFolder(folder.path, db.songDao.underDirectory(prefix), artist) {
            context.ensureActive()
        }
    }

    suspend fun shuffle(): List<Song> = db.songDao.loadAll()
        .filterNot { it.path.substringAfterLast('/').startsWith("._") }
        .shuffled()
}
