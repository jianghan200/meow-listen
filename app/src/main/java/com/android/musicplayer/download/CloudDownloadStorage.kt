package com.android.musicplayer.download

import android.content.Context
import android.os.Environment
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.utils.AudioFormats
import java.io.File
import java.util.Locale

/**
 * App 专属外部目录中的离线歌曲。无需任何存储权限，卸载 App 时由系统清理；
 * 记录仅保存文件名，实际绝对路径在运行时解析，便于恢复备份或迁移目录。
 */
class CloudDownloadStorage(private val rootProvider: () -> File) {

    constructor(context: Context) : this({
        val appContext = context.applicationContext
        val base = appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: appContext.filesDir
        File(base, "cloud_music")
    })

    val rootDirectory: File
        get() {
            val dir = rootProvider()
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

    fun fileNameFor(trackFileName: String, fsId: Long): String {
        val extension = AudioFormats.extensionOf(trackFileName)
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
            ?: "audio"
        return "$fsId.$extension"
    }

    fun fileFor(download: CloudDownload): File = File(rootDirectory, download.fileName)

    fun fileForName(fileName: String): File = File(rootDirectory, fileName)

    fun partFileFor(download: CloudDownload): File = File(rootDirectory, "${download.fsId}.part")

    fun deleteAllFiles(download: CloudDownload) {
        runCatching { fileFor(download).delete() }
        runCatching { partFileFor(download).delete() }
    }

    fun deletePartFile(download: CloudDownload) {
        runCatching { partFileFor(download).delete() }
    }

    fun deleteFile(download: CloudDownload) {
        runCatching { fileFor(download).delete() }
    }

    fun usableBytes(): Long {
        val dir = rootDirectory
        return if (dir.exists()) dir.usableSpace else 0L
    }

    fun totalUsedBytes(): Long = runCatching {
        rootDirectory.listFiles()?.sumOf { it.length() } ?: 0L
    }.getOrDefault(0L)

    /** 清理不再被任何下载记录引用的 .part 文件（例如取消任务时进程被杀的残留）。 */
    fun cleanupOrphanParts(validPartFsIds: Set<Long>) {
        val files = rootDirectory.listFiles() ?: return
        files.forEach { file ->
            if (file.name.endsWith(".part")) {
                val fsId = file.name.removeSuffix(".part").toLongOrNull()
                if (fsId == null || fsId !in validPartFsIds) {
                    runCatching { file.delete() }
                }
            }
        }
    }
}
