package com.android.musicplayer.data.source.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.android.musicplayer.data.model.CloudDownload
import kotlinx.coroutines.flow.Flow

@Dao
interface CloudDownloadDao {

    @Query("SELECT * FROM cloud_downloads")
    fun observeAll(): Flow<List<CloudDownload>>

    @Query("SELECT * FROM cloud_downloads WHERE songId = :songId LIMIT 1")
    suspend fun find(songId: String): CloudDownload?

    @Query("SELECT * FROM cloud_downloads WHERE state = 'QUEUED' ORDER BY createdAt ASC, songId ASC LIMIT 1")
    suspend fun nextQueued(): CloudDownload?

    @Query("SELECT * FROM cloud_downloads")
    suspend fun loadAll(): List<CloudDownload>

    @Query("SELECT COUNT(*) FROM cloud_downloads WHERE state IN ('QUEUED','DOWNLOADING','WAITING')")
    suspend fun activeCount(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(download: CloudDownload): Long

    @Update
    suspend fun update(download: CloudDownload): Int

    @Query("DELETE FROM cloud_downloads WHERE songId = :songId")
    suspend fun delete(songId: String): Int

    @Query(
        "UPDATE cloud_downloads SET state = 'FAILED', errorReason = :reason, updatedAt = :now " +
            "WHERE state = 'PAUSED'"
    )
    suspend fun failPaused(reason: String, now: Long): Int

    @Query("DELETE FROM cloud_downloads WHERE songId = :songId AND state = 'COMPLETED'")
    suspend fun deleteCompleted(songId: String): Int

    @Query(
        "UPDATE cloud_downloads SET state = 'PAUSED', errorReason = NULL, updatedAt = :now " +
            "WHERE state IN ('QUEUED','DOWNLOADING','WAITING')"
    )
    suspend fun pauseUnfinished(now: Long): Int

    @Query(
        "UPDATE cloud_downloads SET state = 'QUEUED', errorReason = NULL, updatedAt = :now " +
            "WHERE state = 'PAUSED'"
    )
    suspend fun requeuePaused(now: Long): Int

    @Query(
        "UPDATE cloud_downloads SET state = 'QUEUED', updatedAt = :now " +
            "WHERE state IN ('DOWNLOADING','WAITING')"
    )
    suspend fun resetInterrupted(now: Long): Int

    @Query(
        "UPDATE cloud_downloads SET state = 'QUEUED', errorReason = NULL, updatedAt = :now " +
            "WHERE state = 'FAILED' AND errorReason IN ('AUTH_REQUIRED','NOT_CONNECTED','NOT_CONFIGURED')"
    )
    suspend fun requeueAuthFailures(now: Long): Int

    @Query("DELETE FROM cloud_downloads where state = 'COMPLETED'")
    suspend fun clearCompleted(): Unit

    @Query(
        "UPDATE cloud_downloads SET state = 'FAILED', errorReason = :reason, updatedAt = :now " +
            "WHERE state = 'QUEUED'"
    )
    suspend fun failQueued(reason: String, now: Long): Int
}
