package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.ListeningStat
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.data.source.local.dao.FolderListeningStat
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class ListeningStatsRepositoryImp(
    private val appDatabase: AppDatabase
) : ListeningStatsRepository {

    override suspend fun addListeningTime(song: Song, listenedMillis: Long) = withContext(Dispatchers.IO) {
        if (listenedMillis <= 0L) return@withContext

        val folder = File(song.path).parentFile
        val current = appDatabase.listeningStatDao.loadBySongId(song.id)
        val stat = ListeningStat(
            songId = song.id,
            title = song.title,
            artist = song.artist,
            path = song.path,
            folderPath = folder?.absolutePath,
            folderName = folder?.name,
            listenedMillis = (current?.listenedMillis ?: 0L) + listenedMillis,
            lastListenedAt = System.currentTimeMillis()
        )
        appDatabase.listeningStatDao.insert(stat)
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
}
