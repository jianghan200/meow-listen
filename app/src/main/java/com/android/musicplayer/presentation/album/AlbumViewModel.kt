package com.android.musicplayer.presentation.album

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.PlaylistRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AlbumViewModel(
    private val playlistRepository: PlaylistRepository
) : ViewModel() {

    val songs = MutableLiveData<List<Song>>()

    fun loadSongsByAlbum(albumName: String) {
        viewModelScope.launch {
            try {
                val songsList = withContext(Dispatchers.IO) {
                    playlistRepository.getSongsByAlbum(albumName)
                } ?: emptyList()
                songs.value = songsList
            } catch (e: Exception) {
                android.util.Log.e("AlbumViewModel", "Error loading songs by album", e)
                songs.value = emptyList()
            }
        }
    }
}

