package com.android.musicplayer.data.source.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.android.musicplayer.data.model.FolderProfile
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderProfileDao {

    @Query("SELECT * FROM folder_profiles ORDER BY updatedAt DESC, path ASC")
    fun observeAll(): Flow<List<FolderProfile>>

    @Query("SELECT * FROM folder_profiles ORDER BY updatedAt DESC, path ASC")
    suspend fun loadAll(): List<FolderProfile>

    @Query("SELECT * FROM folder_profiles WHERE path = :path LIMIT 1")
    suspend fun find(path: String): FolderProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: FolderProfile)

    @Query("DELETE FROM folder_profiles WHERE path = :path")
    suspend fun delete(path: String)
}
