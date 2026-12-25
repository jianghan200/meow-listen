package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A Netdisk video found inside a selected cloud folder, with its same-name subtitle if present. */
data class CloudFolderVideoCandidate(
    val video: CloudFile,
    val subtitle: CloudFile? = null,
    val relativePath: String
)

data class ScannedCloudVideoFolder(
    val folderKey: String,
    val folderName: String,
    val path: String,
    val videos: List<CloudFolderVideoCandidate>
)

/**
 * Recursively scans a user-selected Baidu Netdisk folder and pairs every video
 * with its same-name SRT/VTT sidecar in the same cloud directory, mirroring the
 * local [VideoFolderScanner] behavior so folder imports feel identical for
 * local drives and the Netdisk.
 *
 * Only addresses are collected (fsId + path); duration/thumbnails are resolved
 * lazily by the library's background thumbnail backfill, the same way a single
 * cloud video import works.
 */
class CloudVideoFolderScanner(
    private val cloudRepository: CloudMusicRepository
) {

    suspend fun scan(path: String, folderName: String? = null): ScannedCloudVideoFolder =
        withContext(Dispatchers.IO) {
            val normalized = path.trimEnd('/').ifEmpty { "/" }
            val out = ArrayList<CloudFolderVideoCandidate>()
            visit(normalized, "", out, depth = 0)
            val sorted = out.sortedWith { left, right ->
                compareRelativePath(left.relativePath, right.relativePath)
            }
            val name = folderName?.takeIf { it.isNotBlank() }
                ?: normalized.substringAfterLast('/').ifBlank { "网盘文件夹" }
            ScannedCloudVideoFolder(
                folderKey = "baidu:$normalized",
                folderName = name,
                path = normalized,
                videos = sorted
            )
        }

    private suspend fun visit(
        dir: String,
        relativeDir: String,
        out: MutableList<CloudFolderVideoCandidate>,
        depth: Int
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_VIDEOS) return
        var start = 0
        val videos = ArrayList<CloudFile>()
        val subtitles = ArrayList<CloudFile>()
        val childFolders = ArrayList<String>()
        while (true) {
            val page = cloudRepository.listFiles(dir, start, PAGE_SIZE)
            page.folders.forEach { folder ->
                if (!isIgnoredName(folder.name)) childFolders += folder.path
            }
            page.files.forEach { file ->
                if (isIgnoredName(file.fileName)) return@forEach
                when {
                    CloudLearningFiles.isVideo(file) -> videos += file
                    CloudLearningFiles.isSubtitle(file) -> subtitles += file
                }
            }
            if (!page.hasMore || page.nextStart <= start) break
            start = page.nextStart
        }

        videos.sortedWith { a, b -> NaturalNameComparator.compare(a.fileName, b.fileName) }
            .forEach { video ->
                if (out.size >= MAX_VIDEOS) return
                val subtitle = CloudSubtitleMatcher.bestMatch(video.fileName, subtitles)
                val relative = if (relativeDir.isEmpty()) {
                    video.fileName
                } else {
                    "$relativeDir/${video.fileName}"
                }
                out += CloudFolderVideoCandidate(
                    video = video,
                    subtitle = subtitle,
                    relativePath = relative
                )
            }

        childFolders.sortedWith { a, b ->
            NaturalNameComparator.compare(a.substringAfterLast('/'), b.substringAfterLast('/'))
        }.forEach { childPath ->
            if (out.size >= MAX_VIDEOS) return
            val childName = childPath.trimEnd('/').substringAfterLast('/')
            val childRelative = if (relativeDir.isEmpty()) childName else "$relativeDir/$childName"
            runCatching { visit(childPath, childRelative, out, depth + 1) }
        }
    }

    private fun compareRelativePath(left: String, right: String): Int {
        val leftParts = left.split('/')
        val rightParts = right.split('/')
        val common = minOf(leftParts.size, rightParts.size)
        for (index in 0 until common) {
            val result = NaturalNameComparator.compare(leftParts[index], rightParts[index])
            if (result != 0) return result
        }
        return leftParts.size.compareTo(rightParts.size)
    }

    private fun isIgnoredName(name: String): Boolean {
        if (name.startsWith(".")) return true
        if (name.startsWith("$")) return true
        return false
    }

    companion object {
        private const val PAGE_SIZE = 200
        private const val MAX_DEPTH = 4
        const val MAX_VIDEOS = 200
    }
}
