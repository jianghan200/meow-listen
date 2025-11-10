package com.android.musicplayer.domain.usecase

import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.PlaylistRepository

class SaveSongDataUseCase(private val playlistRepository: PlaylistRepository) {
    suspend fun saveSongItem(song: Song): Long {
        return playlistRepository.saveSongData(song)
    }
}