package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.Song

interface PlaylistRepository {
    suspend fun saveSongData(song: Song): Long
    suspend fun getSongs(): List<Song>
    suspend fun getSongsByArtist(artistName: String): List<Song>
    suspend fun getSongsByAlbum(albumName: String): List<Song>
    suspend fun getSongsByGenre(genreName: String): List<Song>
    suspend fun togglePinSong(song: Song)
    suspend fun delete(song: Song)
}