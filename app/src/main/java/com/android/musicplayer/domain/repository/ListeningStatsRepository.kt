package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.ListeningStat
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.DailyListeningStat
import com.android.musicplayer.data.source.local.dao.FolderListeningStat
import com.android.musicplayer.data.source.local.dao.HourlyListeningStat
import com.android.musicplayer.data.source.local.dao.ListeningHistoryItem
import com.android.musicplayer.data.source.local.dao.SongListeningStat
import com.android.musicplayer.data.source.local.dao.CategoryListeningStat
import com.android.musicplayer.data.source.local.dao.TagListeningStat

interface ListeningStatsRepository {
    suspend fun addListeningTime(song: Song, listenedMillis: Long, sessionId: String? = null)
    suspend fun getSongStats(): List<ListeningStat>
    suspend fun getFolderStats(): List<FolderListeningStat>
    suspend fun getTotalListeningMillis(): Long
    suspend fun getListeningHistory(): List<ListeningHistoryItem>
    suspend fun getListeningHistorySince(startMillis: Long): List<ListeningHistoryItem>
    suspend fun getSongStatsForFolder(folderPath: String): List<SongListeningStat>
    suspend fun getHourlyStats(startMillis: Long, endMillis: Long): List<HourlyListeningStat>
    suspend fun getDailyStats(startMillis: Long, endMillis: Long): List<DailyListeningStat>
    suspend fun getCategoryStats(): List<CategoryListeningStat>
    suspend fun getTagStats(): List<TagListeningStat>
    suspend fun getMostListenedSongs(limit: Int): List<ListeningStat>
    suspend fun getRecentlyPlayedSongs(limit: Int): List<ListeningStat>
}
