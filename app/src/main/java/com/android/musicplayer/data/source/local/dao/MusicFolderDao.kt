package com.android.musicplayer.data.source.local.dao

import androidx.room.*
import com.android.musicplayer.data.model.MusicFolder

@Dao
interface MusicFolderDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(folder: MusicFolder): Long

    @Query("SELECT * FROM music_folders")
    fun loadAll(): List<MusicFolder>

    @Delete
    fun delete(folder: MusicFolder)

    @Query("DELETE FROM music_folders WHERE id = :folderId")
    fun deleteById(folderId: Long)

    @Query("SELECT * FROM music_folders WHERE id = :folderId")
    fun loadById(folderId: Long): MusicFolder?

    @Update
    fun update(folder: MusicFolder)
}

