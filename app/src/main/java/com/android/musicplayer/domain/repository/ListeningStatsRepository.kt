package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.ListeningStat
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.FolderListeningStat

interface ListeningStatsRepository {
    suspend fun addListeningTime(song: Song, listenedMillis: Long)
    suspend fun getSongStats(): List<ListeningStat>
    suspend fun getFolderStats(): List<FolderListeningStat>
    suspend fun getTotalListeningMillis(): Long
}
