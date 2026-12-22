package com.android.musicplayer.presentation.main

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.data.model.Album
import com.android.musicplayer.data.model.Artist
import com.android.musicplayer.data.model.Genre
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.DeleteSongUseCase
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(
    private val getSongsUseCase: GetSongsUseCase,
    private val deleteSongUseCase: DeleteSongUseCase,
    private val playlistRepository: PlaylistRepository,
    private val folderRepository: FolderRepository,
    private val listeningStatsRepository: ListeningStatsRepository
) : ViewModel() {

    val songs = MutableLiveData<List<Song>>()
    val albums = MutableLiveData<List<Album>>()
    val artists = MutableLiveData<List<Artist>>()
    val genres = MutableLiveData<List<Genre>>()
    val folders = MutableLiveData<List<MusicFolder>>()
    val totalListeningMillis = MutableLiveData<Long>()
    val topFolderName = MutableLiveData<String?>()
    val mostListenedSongs = MutableLiveData<List<Song>>()
    val recentlyPlayedSongs = MutableLiveData<List<Song>>()

    fun loadData() {
        loadSongs()
        loadFolders()
        loadListeningSummary()
    }

    private fun loadSongs() {
        viewModelScope.launch {
            try {
                // Load songs on background thread
                val songsList = withContext(Dispatchers.IO) {
                    getSongsUseCase.getSongs()
                }
                
                android.util.Log.d("MainViewModel", "Loaded ${songsList.size} songs from repository")
                
                // Process data on background thread to avoid blocking main thread
                val sortedSongs = withContext(Dispatchers.Default) {
                    // Sort songs: pinned first, then by title
                    songsList.sortedWith(compareBy({ !it.isPinned }, { it.title ?: "" }))
                }
                
                android.util.Log.d("MainViewModel", "Setting songs.value with ${sortedSongs.size} songs")
                songs.value = sortedSongs
                
                // Update albums, artists, and genres on background thread
                withContext(Dispatchers.Default) {
                    updateAlbumsArtistsGenres(songsList)
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading songs", e)
            }
        }
    }

    fun togglePinSong(song: Song) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    playlistRepository.togglePinSong(song)
                }
                loadSongs() // Reload to update order
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error toggling pin song", e)
            }
        }
    }

    private suspend fun updateAlbumsArtistsGenres(songsList: List<Song>) {
        // Process on background thread, then post to LiveData on main thread
        val albumsList = withContext(Dispatchers.Default) {
            loadAlbums(songsList)
        }
        albums.postValue(albumsList)
        
        val artistsList = withContext(Dispatchers.Default) {
            loadArtists(songsList)
        }
        artists.postValue(artistsList)
        
        val genresList = withContext(Dispatchers.Default) {
            loadGenres(songsList)
        }
        genres.postValue(genresList)
    }

    private fun loadAlbums(songsList: List<Song>): List<Album> {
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

        return albumMap.values.toList()
    }

    private fun loadArtists(songsList: List<Song>): List<Artist> {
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

        return artistMap.values.toList()
    }

    private fun loadGenres(songsList: List<Song>): List<Genre> {
        val genreMap = mutableMapOf<String, Genre>()

        songsList.forEach { song ->
            val genreName = song.genre ?: "Unknown Genre"
            val genre = genreMap.getOrPut(genreName) {
                Genre(name = genreName, songCount = 0)
            }
            genreMap[genreName] = genre.copy(songCount = genre.songCount + 1)
        }

        return genreMap.values.toList()
    }

    fun loadFolders() {
        viewModelScope.launch {
            try {
                // Load folders on background thread
                val allFolders = withContext(Dispatchers.IO) {
                    folderRepository.getAllFolders()
                }
                
                android.util.Log.d("MainViewModel", "Loaded ${allFolders.size} folders from repository")
                
                // Sort on background thread
                val sortedFolders = withContext(Dispatchers.Default) {
                    // Sort: shortcuts first, then regular folders
                    allFolders.sortedWith(
                        compareBy<MusicFolder> { !it.isShortcut }
                            .thenComparator { left, right ->
                                NaturalNameComparator.compare(left.name, right.name)
                            }
                    )
                }
                
                android.util.Log.d("MainViewModel", "Setting folders.value with ${sortedFolders.size} folders")
                folders.value = sortedFolders
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading folders", e)
            }
        }
    }

    fun loadListeningSummary() {
        viewModelScope.launch {
            try {
                val totalMillis = withContext(Dispatchers.IO) {
                    listeningStatsRepository.getTotalListeningMillis()
                }
                totalListeningMillis.value = totalMillis

                val topFolder = withContext(Dispatchers.IO) {
                    listeningStatsRepository.getFolderStats().firstOrNull()
                }
                topFolderName.value = topFolder?.folderName
                loadHomeSections()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading listening summary", e)
            }
        }
    }

    fun loadHomeSections() {
        viewModelScope.launch {
            try {
                val stats = withContext(Dispatchers.IO) {
                    listeningStatsRepository.getMostListenedSongs(10)
                }
                val songs = stats.map { stat -> stat.toPlayableSong() }
                mostListenedSongs.postValue(songs)
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading most listened", e)
            }
        }

        viewModelScope.launch {
            try {
                val stats = withContext(Dispatchers.IO) {
                    listeningStatsRepository.getRecentlyPlayedSongs(10)
                }
                val songs = stats.map { stat -> stat.toPlayableSong() }
                recentlyPlayedSongs.postValue(songs)
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading recently played", e)
            }
        }
    }

    private fun com.android.musicplayer.data.model.ListeningStat.toPlayableSong(): Song {
        val isCloud = songId.startsWith(Song.CLOUD_ID_PREFIX)
        return Song(
            id = songId,
            title = title,
            artist = artist,
            path = path,
            albumArt = null,
            album = null,
            genre = null,
            source = if (isCloud) Song.SOURCE_BAIDU else Song.SOURCE_LOCAL,
            remoteFsId = if (isCloud) songId.removePrefix(Song.CLOUD_ID_PREFIX).toLongOrNull() else null,
            remotePath = if (isCloud) path else null,
            mimeType = if (isCloud) AudioFormats.infoForFileName(path)?.mimeType else null
        )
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
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    deleteSongUseCase.deleteSongItem(song)
                }
                loadData() // Reload all data
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error removing song", e)
            }
        }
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
