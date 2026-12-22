package com.android.musicplayer.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "listening_stats")
data class ListeningStat(
    @PrimaryKey val songId: String,
    val title: String?,
    val artist: String?,
    val path: String,
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long = 0L,
    val lastListenedAt: Long = 0L,
    val category: String? = null,
    val tags: String? = null
)
