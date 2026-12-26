package com.android.musicplayer.data.source.local.dao

import androidx.room.*
import com.android.musicplayer.data.model.Song

/**
 * it provides access to [Song] underlying database
 * */
@Dao
interface SongDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(song: Song): Long

    @Query("SELECT * FROM Song")
    suspend fun loadAll(): List<Song>

    @Delete
    suspend fun delete(song: Song)

    @Query("DELETE FROM Song")
    suspend fun deleteAll()

    @Query("DELETE FROM Song WHERE id = :songId")
    suspend fun deleteById(songId: String): Int

    @Query("SELECT * FROM Song where id = :songId")
    suspend fun loadOneBySongId(songId: Long): Song?

    @Query("SELECT * FROM Song where title = :songTitle")
    suspend fun loadOneBySongTitle(songTitle: String): Song?

    @Query("SELECT * FROM Song WHERE artist = :artistName ORDER BY title ASC")
    suspend fun loadSongsByArtist(artistName: String): List<Song>

    @Query("SELECT * FROM Song WHERE album = :albumName ORDER BY title ASC")
    suspend fun loadSongsByAlbum(albumName: String): List<Song>

    @Query("SELECT * FROM Song WHERE (genre = :genreName OR (genre IS NULL AND :genreName = 'Unknown Genre')) ORDER BY title ASC")
    suspend fun loadSongsByGenre(genreName: String): List<Song>

    @Query("SELECT * FROM Song ORDER BY isPinned DESC, title ASC")
    suspend fun loadAllOrderedByPinned(): List<Song>

    // TV may encounter AppleDouble metadata alongside USB audio. Exclude it before LIMIT.
    @Query("SELECT EXISTS(SELECT 1 FROM Song WHERE path NOT GLOB '*/._*')")
    suspend fun hasSongs(): Boolean

    @Query("SELECT * FROM Song WHERE path NOT GLOB '*/._*' ORDER BY isPinned DESC, title ASC, id ASC LIMIT :limit")
    suspend fun preview(limit: Int): List<Song>

    // Literal prefix, including the trailing slash. Names containing % and _ are common.
    @Query("SELECT * FROM Song WHERE instr(path, :prefix) = 1")
    suspend fun underDirectory(prefix: String): List<Song>

    @Update
    suspend fun update(song: Song)
}