package com.android.musicplayer.presentation.playlist

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.usecase.DeleteSongUseCase
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlaylistViewModel(
    private val saveSongDataUseCase: SaveSongDataUseCase,
    private val getSongsUseCase: GetSongsUseCase,
    private val deleteSongUseCase: DeleteSongUseCase
) : ViewModel() {

    val playlistData = MutableLiveData<List<Song>>()

    fun saveSongData(song: Song) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    saveSongDataUseCase.saveSongItem(song)
                }
            } catch (e: Exception) {
                android.util.Log.e("PlaylistViewModel", "Error saving song", e)
            }
        }
    }

    fun getSongsFromDb() {
        viewModelScope.launch {
            try {
                val songs = withContext(Dispatchers.IO) {
                    getSongsUseCase.getSongs()
                }
                playlistData.value = songs
            } catch (e: Exception) {
                android.util.Log.e("PlaylistViewModel", "Error loading songs", e)
            }
        }
    }

    fun removeItemFromList(song: Song) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    deleteSongUseCase.deleteSongItem(song)
                }
                val list = (playlistData.value as? ArrayList<Song>) ?: ArrayList()
                list.remove(song)
                playlistData.value = list
            } catch (e: Exception) {
                android.util.Log.e("PlaylistViewModel", "Error removing song", e)
            }
        }
    }
}