package com.android.musicplayer.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 文件夹的熏听资源分类；未标记时归入 UNSPECIFIED。 */
enum class FolderCategory {
    UNSPECIFIED,
    CHINESE,
    ENGLISH;

    companion object {
        fun fromStored(value: String?): FolderCategory =
            runCatching { valueOf(value.orEmpty()) }.getOrDefault(UNSPECIFIED)
    }
}

/**
 * 文件夹的家长配置：收藏、资源分类/标签，以及是否暴露给孩子。
 * 网盘路径（如 /音乐/儿歌）与本地绝对路径（如 /storage/...）共用同一张表，
 * 统计时按最长前缀匹配最近的已标记文件夹。
 */
@Entity(tableName = "folder_profiles")
data class FolderProfile(
    @PrimaryKey val path: String,
    val name: String? = null,
    val category: String = FolderCategory.UNSPECIFIED.name,
    val tags: String = "",
    val isFavorite: Boolean = false,
    val isExposed: Boolean = false,
    val updatedAt: Long = 0L
) {
    val categoryValue: FolderCategory
        get() = FolderCategory.fromStored(category)

    val tagList: List<String>
        get() = parseTags(tags)
}

fun parseFolderTags(raw: String): List<String> =
    raw.split(',', '，', '、', ';', '；')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

fun parseTags(raw: String): List<String> = parseFolderTags(raw)

/** 按路径前缀查找最近的文件夹配置（最长前缀优先）。 */
object FolderProfileMatcher {

    fun nearest(profiles: List<FolderProfile>, folderPath: String?): FolderProfile? {
        if (folderPath.isNullOrBlank()) return null
        val normalized = folderPath.trimEnd('/').ifEmpty { "/" }
        return profiles.asSequence()
            .map { it to it.path.trimEnd('/').ifEmpty { "/" } }
            .filter { (_, candidate) ->
                candidate != "/" &&
                    (normalized == candidate || normalized.startsWith("$candidate/"))
            }
            .maxByOrNull { (_, candidate) -> candidate.length }
            ?.first
    }
}
