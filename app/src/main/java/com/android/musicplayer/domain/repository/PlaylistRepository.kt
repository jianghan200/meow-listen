package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.Playlist
import com.android.musicplayer.data.model.Song

interface PlaylistRepository {
    suspend fun saveSongData(song: Song): Long
    suspend fun getSongs(): List<Song>
    suspend fun getSongsByArtist(artistName: String): List<Song>
    suspend fun getSongsByAlbum(albumName: String): List<Song>
    suspend fun getSongsByGenre(genreName: String): List<Song>
    suspend fun togglePinSong(song: Song)
    suspend fun delete(song: Song)
    suspend fun clearAllSongs()
    
    // Playlist operations
    suspend fun createPlaylist(name: String): Long
    suspend fun getAllPlaylists(): List<Playlist>
    suspend fun getPlaylistById(playlistId: Long): Playlist?
    suspend fun updatePlaylist(playlist: Playlist)
    suspend fun deletePlaylist(playlistId: Long)
    suspend fun addSongToPlaylist(playlistId: Long, songId: String, position: Int = 0)
    suspend fun removeSongFromPlaylist(playlistId: Long, songId: String)
    suspend fun getSongsForPlaylist(playlistId: Long): List<Song>
    suspend fun getPlaylistSongCount(playlistId: Long): Int
    suspend fun getPlaylistByName(name: String): Playlist?
    suspend fun getOrCreatePlaylist(name: String): Long
    suspend fun isSongInPlaylist(playlistId: Long, songId: String): Boolean
}
