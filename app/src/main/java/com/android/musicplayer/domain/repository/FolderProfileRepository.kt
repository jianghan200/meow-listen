package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import kotlinx.coroutines.flow.Flow

interface FolderProfileRepository {
    fun observeAll(): Flow<List<FolderProfile>>
    suspend fun getAll(): List<FolderProfile>
    suspend fun get(path: String): FolderProfile?
    suspend fun save(profile: FolderProfile)
    suspend fun toggleFavorite(path: String, name: String?, now: Long = System.currentTimeMillis()): FolderProfile
    suspend fun setExposed(
        path: String,
        name: String?,
        exposed: Boolean,
        now: Long = System.currentTimeMillis()
    ): FolderProfile
    suspend fun setCategoryAndTags(
        path: String,
        name: String?,
        category: FolderCategory,
        tags: List<String>,
        now: Long = System.currentTimeMillis()
    ): FolderProfile
    suspend fun getExposedPaths(): List<String>
    suspend fun findNearest(folderPath: String?): FolderProfile?
}
