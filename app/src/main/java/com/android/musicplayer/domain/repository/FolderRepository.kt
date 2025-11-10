package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.MusicFolder

interface FolderRepository {
    suspend fun getAllFolders(): List<MusicFolder>
    suspend fun insertFolder(folder: MusicFolder): Long
    suspend fun deleteFolder(folder: MusicFolder)
    suspend fun getFolderById(id: Long): MusicFolder?
}

