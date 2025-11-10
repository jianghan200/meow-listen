package com.android.musicplayer.data.source.local.dao

import androidx.room.*
import com.android.musicplayer.data.model.MusicFolder

@Dao
interface MusicFolderDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(folder: MusicFolder): Long

    @Query("SELECT * FROM music_folders")
    suspend fun loadAll(): List<MusicFolder>

    @Delete
    suspend fun delete(folder: MusicFolder)

    @Query("DELETE FROM music_folders WHERE id = :folderId")
    suspend fun deleteById(folderId: Long)

    @Query("SELECT * FROM music_folders WHERE id = :folderId")
    suspend fun loadById(folderId: Long): MusicFolder?

    @Update
    suspend fun update(folder: MusicFolder)
}

