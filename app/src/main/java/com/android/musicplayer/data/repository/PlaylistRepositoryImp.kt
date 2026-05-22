package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.Playlist
import com.android.musicplayer.data.model.PlaylistSong
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.domain.repository.PlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlaylistRepositoryImp(private val appDatabase: AppDatabase) : PlaylistRepository {

    override suspend fun delete(song: Song) = withContext(Dispatchers.IO) {
        appDatabase.songDao.delete(song)
    }

    override suspend fun clearAllSongs() = withContext(Dispatchers.IO) {
        appDatabase.songDao.deleteAll()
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

    // Playlist operations
    override suspend fun createPlaylist(name: String): Long = withContext(Dispatchers.IO) {
        val playlist = Playlist(name = name, songCount = 0)
        appDatabase.playlistDao.insert(playlist)
    }

    override suspend fun getAllPlaylists(): List<Playlist> = withContext(Dispatchers.IO) {
        val playlists = appDatabase.playlistDao.loadAll()
        // Update song count for each playlist
        playlists.map { playlist ->
            val count = appDatabase.playlistDao.getSongCount(playlist.id)
            playlist.copy(songCount = count)
        }
    }

    override suspend fun getPlaylistById(playlistId: Long): Playlist? = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.loadById(playlistId)?.let { playlist ->
            val count = appDatabase.playlistDao.getSongCount(playlistId)
            playlist.copy(songCount = count)
        }
    }

    override suspend fun updatePlaylist(playlist: Playlist) = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.update(playlist)
    }

    override suspend fun deletePlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.deleteById(playlistId)
    }

    override suspend fun addSongToPlaylist(playlistId: Long, songId: String, position: Int) = withContext(Dispatchers.IO) {
        // Get current max position
        val existingSongs = appDatabase.playlistDao.loadPlaylistSongs(playlistId)
        val maxPosition = existingSongs.maxOfOrNull { it.position } ?: -1
        val newPosition = if (position > 0) position else maxPosition + 1
        
        val playlistSong = PlaylistSong(playlistId = playlistId, songId = songId, position = newPosition)
        appDatabase.playlistDao.insertPlaylistSong(playlistSong)
        
        // Update playlist song count
        val playlist = appDatabase.playlistDao.loadById(playlistId)
        if (playlist != null) {
            val count = appDatabase.playlistDao.getSongCount(playlistId)
            appDatabase.playlistDao.update(playlist.copy(songCount = count))
        }
    }

    override suspend fun removeSongFromPlaylist(playlistId: Long, songId: String) = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.removeSongFromPlaylist(playlistId, songId)
        
        // Update playlist song count
        val playlist = appDatabase.playlistDao.loadById(playlistId)
        if (playlist != null) {
            val count = appDatabase.playlistDao.getSongCount(playlistId)
            appDatabase.playlistDao.update(playlist.copy(songCount = count))
        }
    }

    override suspend fun getSongsForPlaylist(playlistId: Long): List<Song> = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.loadSongsForPlaylist(playlistId)
    }

    override suspend fun getPlaylistSongCount(playlistId: Long): Int = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.getSongCount(playlistId)
    }

    override suspend fun getPlaylistByName(name: String): Playlist? = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.loadByName(name)
    }

    override suspend fun getOrCreatePlaylist(name: String): Long = withContext(Dispatchers.IO) {
        val existing = appDatabase.playlistDao.loadByName(name)
        if (existing != null) {
            existing.id
        } else {
            val playlist = Playlist(name = name, songCount = 0)
            appDatabase.playlistDao.insert(playlist)
        }
    }

    override suspend fun isSongInPlaylist(playlistId: Long, songId: String): Boolean = withContext(Dispatchers.IO) {
        appDatabase.playlistDao.isSongInPlaylist(playlistId, songId)
    }
}