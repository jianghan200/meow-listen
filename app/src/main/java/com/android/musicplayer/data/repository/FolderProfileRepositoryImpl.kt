package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.FolderProfileMatcher
import com.android.musicplayer.data.model.parseFolderTags
import com.android.musicplayer.data.source.local.dao.FolderProfileDao
import com.android.musicplayer.domain.repository.FolderProfileRepository
import kotlinx.coroutines.flow.Flow

class FolderProfileRepositoryImpl(
    private val dao: FolderProfileDao
) : FolderProfileRepository {

    override fun observeAll(): Flow<List<FolderProfile>> = dao.observeAll()

    override suspend fun getAll(): List<FolderProfile> = dao.loadAll()

    override suspend fun get(path: String): FolderProfile? = dao.find(path)

    override suspend fun save(profile: FolderProfile) = dao.upsert(profile)

    override suspend fun toggleFavorite(path: String, name: String?, now: Long): FolderProfile {
        val current = dao.find(path) ?: FolderProfile(path = path, name = name, updatedAt = now)
        val updated = current.copy(
            name = name?.takeIf { it.isNotBlank() } ?: current.name,
            isFavorite = !current.isFavorite,
            updatedAt = now
        )
        dao.upsert(updated)
        return updated
    }

    override suspend fun setExposed(path: String, name: String?, exposed: Boolean, now: Long): FolderProfile {
        val current = dao.find(path) ?: FolderProfile(path = path, name = name, updatedAt = now)
        val updated = current.copy(
            name = name?.takeIf { it.isNotBlank() } ?: current.name,
            isExposed = exposed,
            updatedAt = now
        )
        dao.upsert(updated)
        return updated
    }

    override suspend fun setCategoryAndTags(
        path: String,
        name: String?,
        category: FolderCategory,
        tags: List<String>,
        now: Long
    ): FolderProfile {
        val current = dao.find(path) ?: FolderProfile(path = path, name = name, updatedAt = now)
        val normalizedTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val updated = current.copy(
            name = name?.takeIf { it.isNotBlank() } ?: current.name,
            category = category.name,
            tags = normalizedTags.joinToString(","),
            updatedAt = now
        )
        dao.upsert(updated)
        return updated
    }

    override suspend fun getExposedPaths(): List<String> =
        dao.loadAll().filter { it.isExposed }.map { it.path }

    override suspend fun findNearest(folderPath: String?): FolderProfile? =
        FolderProfileMatcher.nearest(dao.loadAll(), folderPath)

    companion object {
        fun parseTags(raw: String): List<String> = parseFolderTags(raw)
    }
}
