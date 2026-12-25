package com.android.musicplayer.data.source.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.android.musicplayer.data.model.ListeningSession
import com.android.musicplayer.data.model.ListeningStat

@Dao
interface ListeningStatDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(stat: ListeningStat)

    @Insert
    suspend fun insertSession(session: ListeningSession)

    @Query("SELECT * FROM listening_stats WHERE songId = :songId")
    suspend fun loadBySongId(songId: String): ListeningStat?

    @Query("SELECT * FROM listening_stats ORDER BY listenedMillis DESC")
    suspend fun loadAll(): List<ListeningStat>

    @Query("SELECT * FROM listening_stats ORDER BY listenedMillis DESC LIMIT :limit")
    suspend fun mostListened(limit: Int): List<ListeningStat>

    @Query("SELECT COALESCE(SUM(listenedMillis), 0) FROM listening_stats")
    suspend fun totalListeningMillis(): Long

    @Query(
        """
        SELECT folderPath, folderName, COALESCE(SUM(listenedMillis), 0) AS listenedMillis, COUNT(songId) AS songCount
        FROM listening_stats
        WHERE folderPath IS NOT NULL
        GROUP BY folderPath, folderName
        ORDER BY listenedMillis DESC
        """
    )
    suspend fun folderListeningStats(): List<FolderListeningStat>

    @Query(
        """
        SELECT sessionId, songId, title, artist, path, folderPath, folderName,
            COALESCE(SUM(listenedMillis), 0) AS listenedMillis,
            MIN(listenedAt) AS startedAt,
            MAX(listenedAt) AS endedAt
        FROM listening_sessions
        GROUP BY sessionId, songId, title, artist, path, folderPath, folderName
        ORDER BY endedAt DESC
        """
    )
    suspend fun listeningHistory(): List<ListeningHistoryItem>

    @Query(
        """
        SELECT sessionId, songId, title, artist, path, folderPath, folderName,
            COALESCE(SUM(listenedMillis), 0) AS listenedMillis,
            MIN(listenedAt) AS startedAt,
            MAX(listenedAt) AS endedAt
        FROM listening_sessions
        WHERE listenedAt >= :startMillis
        GROUP BY sessionId, songId, title, artist, path, folderPath, folderName
        ORDER BY endedAt DESC
        """
    )
    suspend fun listeningHistorySince(startMillis: Long): List<ListeningHistoryItem>

    @Query(
        """
        SELECT songId, title, artist, path, folderPath, folderName,
            COALESCE(SUM(listenedMillis), 0) AS listenedMillis,
            COUNT(DISTINCT sessionId) AS playCount,
            MAX(listenedAt) AS lastListenedAt
        FROM listening_sessions
        WHERE folderPath = :folderPath
        GROUP BY songId, title, artist, path, folderPath, folderName
        ORDER BY listenedMillis DESC
        """
    )
    suspend fun songStatsForFolder(folderPath: String): List<SongListeningStat>

    @Query(
        """
        SELECT songId, title, artist, path, folderPath, folderName,
            listenedMillis,
            CASE WHEN listenedMillis > 0 THEN 1 ELSE 0 END AS playCount,
            lastListenedAt
        FROM listening_stats
        WHERE folderPath = :folderPath
        ORDER BY listenedMillis DESC
        """
    )
    suspend fun legacySongStatsForFolder(folderPath: String): List<SongListeningStat>

    @Query(
        """
        SELECT strftime('%H', listenedAt / 1000, 'unixepoch', 'localtime') AS hour,
            COALESCE(SUM(listenedMillis), 0) AS listenedMillis
        FROM listening_sessions
        WHERE listenedAt >= :startMillis AND listenedAt < :endMillis
        GROUP BY hour
        ORDER BY hour ASC
        """
    )
    suspend fun hourlyStats(startMillis: Long, endMillis: Long): List<HourlyListeningStat>

    @Query(
        """
        SELECT strftime('%Y-%m-%d', listenedAt / 1000, 'unixepoch', 'localtime') AS day,
            COALESCE(SUM(listenedMillis), 0) AS listenedMillis
        FROM listening_sessions
        WHERE listenedAt >= :startMillis AND listenedAt < :endMillis
        GROUP BY day
        ORDER BY day ASC
        """
    )
    suspend fun dailyStats(startMillis: Long, endMillis: Long): List<DailyListeningStat>

    @Query("SELECT * FROM listening_stats ORDER BY lastListenedAt DESC LIMIT :limit")
    suspend fun loadRecentlyPlayed(limit: Int): List<ListeningStat>

    @Query(
        """
        SELECT COALESCE(category, 'UNSPECIFIED') AS category,
            COALESCE(SUM(listenedMillis), 0) AS listenedMillis,
            COUNT(DISTINCT sessionId) AS sessionCount
        FROM listening_sessions
        GROUP BY COALESCE(category, 'UNSPECIFIED')
        ORDER BY listenedMillis DESC
        """
    )
    suspend fun categoryListeningStats(): List<CategoryListeningStat>

    @Query(
        """
        SELECT tags, COALESCE(SUM(listenedMillis), 0) AS listenedMillis
        FROM listening_sessions
        WHERE tags IS NOT NULL AND tags != ''
        GROUP BY tags
        """
    )
    suspend fun tagListeningStats(): List<TagListeningStat>

    @Query(
        """
        SELECT sessionId, folderPath, category, tags, listenedMillis
        FROM listening_sessions
        """
    )
    suspend fun listeningAttributionRows(): List<ListeningAttributionRow>

    @Query("DELETE FROM listening_stats")
    suspend fun deleteAll()

    @Query("DELETE FROM listening_sessions")
    suspend fun deleteAllSessions()
}

data class FolderListeningStat(
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long,
    val songCount: Int
)

data class ListeningHistoryItem(
    val sessionId: String,
    val songId: String,
    val title: String?,
    val artist: String?,
    val path: String,
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long,
    val startedAt: Long,
    val endedAt: Long
)

data class SongListeningStat(
    val songId: String,
    val title: String?,
    val artist: String?,
    val path: String,
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long,
    val playCount: Int,
    val lastListenedAt: Long
)

data class HourlyListeningStat(
    val hour: String,
    val listenedMillis: Long
)

data class DailyListeningStat(
    val day: String,
    val listenedMillis: Long
)

data class CategoryListeningStat(
    val category: String,
    val listenedMillis: Long,
    val sessionCount: Int
)

data class TagListeningStat(
    val tags: String,
    val listenedMillis: Long
)

data class ListeningAttributionRow(
    val sessionId: String,
    val folderPath: String?,
    val category: String?,
    val tags: String?,
    val listenedMillis: Long
)
