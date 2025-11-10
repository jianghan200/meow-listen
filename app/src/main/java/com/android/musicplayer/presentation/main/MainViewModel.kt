package com.android.musicplayer.presentation.main

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.android.musicplayer.data.model.Album
import com.android.musicplayer.data.model.Artist
import com.android.musicplayer.data.model.Genre
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.DeleteSongUseCase
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import java.io.File

class MainViewModel(
    private val getSongsUseCase: GetSongsUseCase,
    private val deleteSongUseCase: DeleteSongUseCase,
    private val playlistRepository: PlaylistRepository,
    private val folderRepository: FolderRepository
) : ViewModel() {

    val songs = MutableLiveData<List<Song>>()
    val albums = MutableLiveData<List<Album>>()
    val artists = MutableLiveData<List<Artist>>()
    val genres = MutableLiveData<List<Genre>>()
    val folders = MutableLiveData<List<MusicFolder>>()

    fun loadData() {
        loadSongs()
        loadFolders()
    }

    private fun loadSongs() {
        val songsList = getSongsUseCase.getSongs() ?: emptyList()
        songs.value = songsList
        // After songs are loaded, update albums, artists, and genres
        updateAlbumsArtistsGenres(songsList)
    }

    private fun updateAlbumsArtistsGenres(songsList: List<Song>) {
        loadAlbums(songsList)
        loadArtists(songsList)
        loadGenres(songsList)
    }

    private fun loadAlbums(songsList: List<Song>) {
        val albumMap = mutableMapOf<String, Album>()

        songsList.forEach { song ->
            val albumName = song.album ?: "Unknown Album"
            val album = albumMap.getOrPut(albumName) {
                Album(
                    name = albumName,
                    artist = song.artist,
                    songCount = 0,
                    albumArt = song.albumArt
                )
            }
            albumMap[albumName] = album.copy(songCount = album.songCount + 1)
        }

        albums.value = albumMap.values.toList()
    }

    private fun loadArtists(songsList: List<Song>) {
        val artistMap = mutableMapOf<String, Artist>()
        val artistAlbums = mutableMapOf<String, MutableSet<String>>()

        songsList.forEach { song ->
            val artistName = song.artist ?: "Unknown Artist"
            val artist = artistMap.getOrPut(artistName) {
                Artist(
                    name = artistName,
                    albumCount = 0,
                    songCount = 0,
                    albumArt = song.albumArt
                )
            }
            artistMap[artistName] = artist.copy(songCount = artist.songCount + 1)

            // Track albums per artist
            val albumName = song.album ?: "Unknown Album"
            artistAlbums.getOrPut(artistName) { mutableSetOf() }.add(albumName)
        }

        // Update album counts
        artistAlbums.forEach { (artistName, albumSet) ->
            artistMap[artistName]?.let { artist ->
                artistMap[artistName] = artist.copy(albumCount = albumSet.size)
            }
        }

        artists.value = artistMap.values.toList()
    }

    private fun loadGenres(songsList: List<Song>) {
        val genreMap = mutableMapOf<String, Genre>()

        songsList.forEach { song ->
            val genreName = song.genre ?: "Unknown Genre"
            val genre = genreMap.getOrPut(genreName) {
                Genre(name = genreName, songCount = 0)
            }
            genreMap[genreName] = genre.copy(songCount = genre.songCount + 1)
        }

        genres.value = genreMap.values.toList()
    }

    private fun loadFolders() {
        folders.value = folderRepository.getAllFolders()
    }

    fun loadFolderSongs(folder: MusicFolder) {
        // Scan folder for music files
        val folderFile = File(folder.path)
        if (folderFile.exists() && folderFile.isDirectory) {
            // TODO: Implement folder scanning
            // This will scan the folder and add songs to the database
        }
    }

    fun removeSong(song: Song) {
        deleteSongUseCase.deleteSongItem(song)
        loadData() // Reload all data
    }

    fun shuffleAllSongs() {
        val songsList = songs.value ?: emptyList()
        if (songsList.isNotEmpty()) {
            val shuffled = songsList.shuffled()
            // TODO: Start playing shuffled list
        }
    }

    fun searchSongs(query: String): List<Song> {
        val allSongs = songs.value ?: emptyList()
        val lowerQuery = query.lowercase()
        
        return allSongs.filter { song ->
            song.title?.lowercase()?.contains(lowerQuery) == true ||
            song.artist?.lowercase()?.contains(lowerQuery) == true ||
            song.album?.lowercase()?.contains(lowerQuery) == true
        }
    }
}

