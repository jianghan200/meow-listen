package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.domain.repository.FolderRepository

class FolderRepositoryImp(private val appDatabase: AppDatabase) : FolderRepository {

    override fun getAllFolders(): List<MusicFolder> {
        return appDatabase.musicFolderDao.loadAll()
    }

    override fun insertFolder(folder: MusicFolder): Long {
        return appDatabase.musicFolderDao.insert(folder)
    }

    override fun deleteFolder(folder: MusicFolder) {
        appDatabase.musicFolderDao.delete(folder)
    }

    override fun getFolderById(id: Long): MusicFolder? {
        return appDatabase.musicFolderDao.loadById(id)
    }
}

