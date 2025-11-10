package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.domain.repository.FolderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FolderRepositoryImp(private val appDatabase: AppDatabase) : FolderRepository {

    override suspend fun getAllFolders(): List<MusicFolder> = withContext(Dispatchers.IO) {
        appDatabase.musicFolderDao.loadAll()
    }

    override suspend fun insertFolder(folder: MusicFolder): Long = withContext(Dispatchers.IO) {
        appDatabase.musicFolderDao.insert(folder)
    }

    override suspend fun deleteFolder(folder: MusicFolder) = withContext(Dispatchers.IO) {
        appDatabase.musicFolderDao.delete(folder)
    }

    override suspend fun getFolderById(id: Long): MusicFolder? = withContext(Dispatchers.IO) {
        appDatabase.musicFolderDao.loadById(id)
    }
}

