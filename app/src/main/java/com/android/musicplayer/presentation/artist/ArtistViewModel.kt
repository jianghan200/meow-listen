package com.android.musicplayer.presentation.artist

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.PlaylistRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ArtistViewModel(
    private val playlistRepository: PlaylistRepository
) : ViewModel() {

    val songs = MutableLiveData<List<Song>>()

    fun loadSongsByArtist(artistName: String) {
        viewModelScope.launch {
            try {
                val songsList = withContext(Dispatchers.IO) {
                    playlistRepository.getSongsByArtist(artistName)
                } ?: emptyList()
                songs.value = songsList
            } catch (e: Exception) {
                android.util.Log.e("ArtistViewModel", "Error loading songs by artist", e)
                songs.value = emptyList()
            }
        }
    }
}

