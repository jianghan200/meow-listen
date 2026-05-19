package com.android.musicplayer.data.source.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.android.musicplayer.data.model.ListeningStat

@Dao
interface ListeningStatDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(stat: ListeningStat)

    @Query("SELECT * FROM listening_stats WHERE songId = :songId")
    suspend fun loadBySongId(songId: String): ListeningStat?

    @Query("SELECT * FROM listening_stats ORDER BY listenedMillis DESC")
    suspend fun loadAll(): List<ListeningStat>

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

    @Query("DELETE FROM listening_stats")
    suspend fun deleteAll()
}

data class FolderListeningStat(
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long,
    val songCount: Int
)
