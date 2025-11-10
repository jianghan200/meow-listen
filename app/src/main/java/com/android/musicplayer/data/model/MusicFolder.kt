package com.android.musicplayer.data.model

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

@Entity(tableName = "music_folders")
@Parcelize
data class MusicFolder(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val path: String,
    val name: String,
    val songCount: Int = 0,
    val isShortcut: Boolean = false,
    val parentPath: String? = null
) : Parcelable

