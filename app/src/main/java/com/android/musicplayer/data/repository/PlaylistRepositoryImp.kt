package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.domain.repository.PlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlaylistRepositoryImp(private val appDatabase: AppDatabase) : PlaylistRepository {

    override suspend fun delete(song: Song) = withContext(Dispatchers.IO) {
        appDatabase.songDao.delete(song)
    }

    override suspend fun getSongs(): List<Song> = withContext(Dispatchers.IO) {
        appDatabase.songDao.loadAll()
    }

    override suspend fun getSongsByArtist(artistName: String): List<Song> = withContext(Dispatchers.IO) {
        appDatabase.songDao.loadSongsByArtist(artistName)
    }

    override suspend fun getSongsByAlbum(albumName: String): List<Song> = withContext(Dispatchers.IO) {
        appDatabase.songDao.loadSongsByAlbum(albumName)
    }

    override suspend fun getSongsByGenre(genreName: String): List<Song> = withContext(Dispatchers.IO) {
        appDatabase.songDao.loadSongsByGenre(genreName)
    }

    override suspend fun togglePinSong(song: Song) = withContext(Dispatchers.IO) {
        val updatedSong = song.copy(isPinned = !song.isPinned)
        appDatabase.songDao.update(updatedSong)
    }

    override suspend fun saveSongData(song: Song): Long = withContext(Dispatchers.IO) {
        appDatabase.songDao.insert(song)
    }
}