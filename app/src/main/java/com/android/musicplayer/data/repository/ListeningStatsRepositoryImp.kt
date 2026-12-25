package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.ListeningStat
import com.android.musicplayer.data.model.ListeningSession
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.FolderProfileMatcher
import com.android.musicplayer.data.source.local.dao.CategoryListeningStat
import com.android.musicplayer.data.source.local.dao.DailyListeningStat
import com.android.musicplayer.data.source.local.dao.FolderListeningStat
import com.android.musicplayer.data.source.local.dao.HourlyListeningStat
import com.android.musicplayer.data.source.local.dao.ListeningAttributionRow
import com.android.musicplayer.data.source.local.dao.ListeningHistoryItem
import com.android.musicplayer.data.source.local.dao.SongListeningStat
import com.android.musicplayer.data.source.local.dao.TagListeningStat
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

        val now = System.currentTimeMillis()
        appDatabase.withTransaction {
            val folderInfo = resolveFolderInfo(song)
            val profile = FolderProfileMatcher.nearest(
                appDatabase.folderProfileDao.loadAll(),
                folderInfo.path
            )
            val category = (profile?.categoryValue ?: FolderCategory.UNSPECIFIED).name
            val tags = profile?.tags?.takeIf { it.isNotBlank() }
            val current = appDatabase.listeningStatDao.loadBySongId(song.id)
            val stat = ListeningStat(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                path = folderInfo.remotePath ?: song.path,
                folderPath = folderInfo.path,
                folderName = folderInfo.name,
                listenedMillis = (current?.listenedMillis ?: 0L) + listenedMillis,
                lastListenedAt = now,
                category = category,
                tags = tags
            )
            appDatabase.listeningStatDao.insert(stat)
            appDatabase.listeningStatDao.insertSession(
                ListeningSession(
                    sessionId = sessionId ?: "${song.id}-$now",
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    path = folderInfo.remotePath ?: song.path,
                    folderPath = folderInfo.path,
                    folderName = folderInfo.name,
                    listenedMillis = listenedMillis,
                    listenedAt = now,
                    category = category,
                    tags = tags
                )
            )
        }
    }

    private data class FolderInfo(val path: String?, val name: String?, val remotePath: String?)

    /**
     * 云盘歌曲用远端目录归属分类；已下载并自动加入曲库的歌曲虽然 path 是本地文件，
     * 仍通过下载记录找回远端路径，保证熏听分类统计不丢。
     */
    private suspend fun resolveFolderInfo(song: Song): FolderInfo {
        val remotePath = song.remotePath?.takeIf { it.isNotBlank() }
            ?: if (song.id.startsWith(Song.CLOUD_ID_PREFIX)) {
                appDatabase.cloudDownloadDao.find(song.id)?.remotePath
            } else {
                null
            }
        if (remotePath != null) {
            val trimmed = remotePath.trimEnd('/')
            val index = trimmed.lastIndexOf('/')
            val parent = when {
                index <= 0 -> "/"
                else -> trimmed.substring(0, index)
            }
            val name = parent.substringAfterLast('/').ifBlank {
                if (parent == "/") "百度网盘" else parent
            }
            return FolderInfo(parent, name, remotePath)
        }
        val folder = File(song.path).parentFile
        return FolderInfo(folder?.absolutePath, folder?.name, null)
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

    override suspend fun getCategoryStats(): List<CategoryListeningStat> = withContext(Dispatchers.IO) {
        val profiles = appDatabase.folderProfileDao.loadAll()
        aggregateCategoryListeningStats(
            appDatabase.listeningStatDao.listeningAttributionRows(),
            profiles
        )
    }

    override suspend fun getTagStats(): List<TagListeningStat> = withContext(Dispatchers.IO) {
        val profiles = appDatabase.folderProfileDao.loadAll()
        val totals = LinkedHashMap<String, Long>()
        appDatabase.listeningStatDao.listeningAttributionRows().forEach { row ->
            val profile = FolderProfileMatcher.nearest(profiles, row.folderPath)
            val tags = profile?.tagList?.takeIf { it.isNotEmpty() }
                ?: row.tags.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            tags.distinct().forEach { tag ->
                totals[tag] = (totals[tag] ?: 0L) + row.listenedMillis
            }
        }
        totals.map { TagListeningStat(it.key, it.value) }.sortedByDescending { it.listenedMillis }
    }

    override suspend fun getMostListenedSongs(limit: Int): List<ListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.mostListened(limit.coerceAtLeast(0))
    }

    override suspend fun getRecentlyPlayedSongs(limit: Int): List<ListeningStat> = withContext(Dispatchers.IO) {
        appDatabase.listeningStatDao.loadRecentlyPlayed(limit)
    }
}


/**
 * 进度广播会持续写入同一 sessionId 的多条片段；统计“次数”必须按 sessionId 去重，
 * 否则一次播放会被算成几百上千次。
 */
internal fun aggregateCategoryListeningStats(
    rows: List<ListeningAttributionRow>,
    profiles: List<FolderProfile>
): List<CategoryListeningStat> {
    val totals = LinkedHashMap<String, Long>()
    val sessionIds = LinkedHashMap<String, MutableSet<String>>()
    rows.forEach { row ->
        val profile = FolderProfileMatcher.nearest(profiles, row.folderPath)
        val category = (profile?.categoryValue ?: FolderCategory.fromStored(row.category)).name
        totals[category] = (totals[category] ?: 0L) + row.listenedMillis
        sessionIds.getOrPut(category) { mutableSetOf() }.add(row.sessionId)
    }
    return totals.map { (category, millis) ->
        CategoryListeningStat(category, millis, sessionIds[category]?.size ?: 0)
    }.sortedByDescending { it.listenedMillis }
}
