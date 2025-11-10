package com.android.musicplayer.presentation.genre

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.PlaylistRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GenreViewModel(
    private val playlistRepository: PlaylistRepository
) : ViewModel() {

    val songs = MutableLiveData<List<Song>>()

    fun loadSongsByGenre(genreName: String) {
        viewModelScope.launch {
            try {
                val songsList = withContext(Dispatchers.IO) {
                    playlistRepository.getSongsByGenre(genreName)
                } ?: emptyList()
                songs.value = songsList
            } catch (e: Exception) {
                android.util.Log.e("GenreViewModel", "Error loading songs by genre", e)
                songs.value = emptyList()
            }
        }
    }
}

