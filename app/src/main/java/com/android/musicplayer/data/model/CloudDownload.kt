package com.android.musicplayer.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 离线下载任务和已下载歌曲共用一张表。文件只保存在 App 专属外部目录中，
 * 删除记录时由下载管理器同步删除文件。
 */
@Entity(
    tableName = "cloud_downloads",
    indices = [
        Index(value = ["state"]),
        Index(value = ["fsId"])
    ]
)
data class CloudDownload(
    @PrimaryKey val songId: String,
    val fsId: Long,
    val remotePath: String,
    val title: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val fileName: String,
    val state: CloudDownloadState,
    val errorReason: CloudFailureReason? = null,
    val downloadedBytes: Long = 0L,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long? = null
) {
    val folderName: String
        get() = remotePath.substringBeforeLast('/', "").substringAfterLast('/').ifBlank { "百度网盘" }
}
