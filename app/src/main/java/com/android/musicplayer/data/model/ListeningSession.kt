package com.android.musicplayer.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "listening_sessions",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["folderPath"]),
        Index(value = ["listenedAt"])
    ]
)
data class ListeningSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val songId: String,
    val title: String?,
    val artist: String?,
    val path: String,
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long,
    val listenedAt: Long,
    val category: String? = null,
    val tags: String? = null
)
