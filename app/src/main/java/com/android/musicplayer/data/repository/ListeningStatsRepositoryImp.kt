package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.ListeningStat
import com.android.musicplayer.data.model.ListeningSession
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.data.source.local.dao.DailyListeningStat
import com.android.musicplayer.data.source.local.dao.FolderListeningStat
import com.android.musicplayer.data.source.local.dao.HourlyListeningStat
import com.android.musicplayer.data.source.local.dao.ListeningHistoryItem
import com.android.musicplayer.data.source.local.dao.SongListeningStat
import androidx.room.withTransaction
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class ListeningStatsRepositoryImp(
    private val appDatabase: AppDatabase
) : ListeningStatsRepository {

    /**
     * 进度广播每 200ms 一次、且来自多线程，读-改-写必须在同一个事务里，
     * 否则并发会互相覆盖导致累计时长偏少。
     */
    override suspend fun addListeningTime(song: Song, listenedMillis: Long, sessionId: String?) = withContext(Dispatchers.IO) {
        if (listenedMillis <= 0L) return@withContext

        val folder = File(song.path).parentFile
        val now = System.currentTimeMillis()
        appDatabase.withTransaction {
            val current = appDatabase.listeningStatDao.loadBySongId(song.id)
            val stat = ListeningStat(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                path = song.path,
                folderPath = folder?.absolutePath,
                folderName = folder?.name,
                listenedMillis = (current?.listenedMillis ?: 0L) + listenedMillis,
                lastListenedAt = now
            )
            appDatabase.listeningStatDao.insert(stat)
            appDatabase.listeningStatDao.insertSession(
                ListeningSession(
                    sessionId = sessionId ?: "${song.id}-$now",
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    path = song.path,
                    folderPath = folder?.absolutePath,
                    folderName = folder?.name,
                    listenedMillis = listenedMillis,
                    listenedAt = now
                )
            )
        }
    }

    override suspend fun getSongStats(): List<ListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.loadAll()
    }

    override suspend fun getFolderStats(): List<FolderListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.folderListeningStats()
    }

    override suspend fun getTotalListeningMillis(): Long = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.totalListeningMillis()
    }

    override suspend fun getListeningHistory(): List<ListeningHistoryItem> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.listeningHistory()
    }

    override suspend fun getListeningHistorySince(startMillis: Long): List<ListeningHistoryItem> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.listeningHistorySince(startMillis)
    }

    override suspend fun getSongStatsForFolder(folderPath: String): List<SongListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.songStatsForFolder(folderPath)
            .ifEmpty { appDatabase.listeningStatDao.legacySongStatsForFolder(folderPath) }
    }

    override suspend fun getHourlyStats(startMillis: Long, endMillis: Long): List<HourlyListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.hourlyStats(startMillis, endMillis)
    }

    override suspend fun getDailyStats(startMillis: Long, endMillis: Long): List<DailyListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.dailyStats(startMillis, endMillis)
    }

    override suspend fun getMostListenedSongs(limit: Int): List<ListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.loadAll().take(limit)
    }

    override suspend fun getRecentlyPlayedSongs(limit: Int): List<ListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.loadRecentlyPlayed(limit)
    }
}
