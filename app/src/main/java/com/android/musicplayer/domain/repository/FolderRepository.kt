package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.MusicFolder

interface FolderRepository {
    fun getAllFolders(): List<MusicFolder>
    fun insertFolder(folder: MusicFolder): Long
    fun deleteFolder(folder: MusicFolder)
    fun getFolderById(id: Long): MusicFolder?
}

