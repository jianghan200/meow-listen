package com.android.musicplayer.learning.domain

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** A video found inside an imported folder, with its same-name subtitle if present. */
data class FolderVideoCandidate(
    val videoUri: Uri,
    val videoFileName: String,
    val relativePath: String,
    val subtitleUri: Uri? = null,
    val subtitleFileName: String? = null
)

data class ScannedVideoFolder(
    val folderKey: String,
    val folderName: String,
    val videos: List<FolderVideoCandidate>
)

data class MatchedSubtitle(
    val uri: Uri,
    val fileName: String
)

/**
 * Scans a user-selected local folder (file:// on TV / external drive, or a SAF tree URI
 * on phones/tablets) and pairs every video with its same-name sidecar subtitle in the
 * same directory.
 *
 * Videos without a subtitle are still returned so the folder import can create a
 * "待添加字幕" lesson; the subtitle can also be found later when playback starts.
 */
class VideoFolderScanner(private val context: Context) {

    suspend fun scan(folderUri: Uri): ScannedVideoFolder = withContext(Dispatchers.IO) {
        when (folderUri.scheme?.lowercase(Locale.ROOT)) {
            "file" -> scanFileFolder(folderUri)
            "content" -> scanTreeFolder(folderUri)
            else -> throw IllegalArgumentException("unsupported_folder_uri")
        }
    }

    /** Finds a same-name SRT/VTT next to a local file video (playback-time fallback). */
    suspend fun findSubtitleForVideo(videoUri: Uri): MatchedSubtitle? =
        withContext(Dispatchers.IO) {
            if (videoUri.scheme?.lowercase(Locale.ROOT) != "file") return@withContext null
            val path = videoUri.path ?: return@withContext null
            findFileSubtitle(File(path))
        }

    /** Finds a same-name subtitle in the same folder as [videoFile]. */
    fun findFileSubtitle(videoFile: File): MatchedSubtitle? {
        if (!videoFile.isFile) return null
        val dir = videoFile.parentFile ?: return null
        val subtitles = runCatching { dir.listFiles() }.getOrNull()
            ?.filter { it.isFile && !isIgnoredName(it.name) && extensionOf(it.name) in SUBTITLE_EXTENSIONS }
            .orEmpty()
        val best = bestSubtitle(videoFile.name, subtitles) { it.name } ?: return null
        return MatchedSubtitle(Uri.fromFile(best), best.name)
    }

    private fun scanFileFolder(folderUri: Uri): ScannedVideoFolder {
        val dir = File(folderUri.path ?: throw IllegalArgumentException("missing_folder_path"))
        if (!dir.isDirectory || !dir.canRead()) throw IllegalStateException("folder_unreadable")
        val out = ArrayList<FolderVideoCandidate>()
        scanFileDirectory(dir, "", out, depth = 0)
        val sorted = out.sortedWith { left, right -> compareRelativePath(left.relativePath, right.relativePath) }
        val keyPath = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        return ScannedVideoFolder(
            folderKey = "local:$keyPath",
            folderName = dir.name.ifBlank { "视频文件夹" },
            videos = sorted
        )
    }

    private fun scanFileDirectory(
        dir: File,
        relativeDir: String,
        out: MutableList<FolderVideoCandidate>,
        depth: Int
    ) {
        if (depth > MAX_DEPTH) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        val visible = children.filter { !isIgnoredName(it.name) }
        val subtitles = visible.filter { it.isFile && extensionOf(it.name) in SUBTITLE_EXTENSIONS }
        val videos = visible
            .filter { it.isFile && extensionOf(it.name) in VIDEO_EXTENSIONS }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.name, b.name) }
        val directories = visible
            .filter { it.isDirectory }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.name, b.name) }

        for (video in videos) {
            val subtitle = bestSubtitle(video.name, subtitles) { it.name }
            val relative = if (relativeDir.isEmpty()) video.name else "$relativeDir/${video.name}"
            out += FolderVideoCandidate(
                videoUri = Uri.fromFile(video),
                videoFileName = video.name,
                relativePath = relative,
                subtitleUri = subtitle?.let { Uri.fromFile(it) },
                subtitleFileName = subtitle?.name
            )
        }
        for (child in directories) {
            val childRelative = if (relativeDir.isEmpty()) child.name else "$relativeDir/${child.name}"
            scanFileDirectory(child, childRelative, out, depth + 1)
        }
    }

    private fun scanTreeFolder(folderUri: Uri): ScannedVideoFolder {
        val resolver = context.contentResolver
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(folderUri) }.getOrNull()
            ?: throw IllegalArgumentException("invalid_tree_uri")
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, rootDocId)
        val folderName = queryDisplayName(rootDocUri)
            ?: folderUri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
            ?: "视频文件夹"
        val out = ArrayList<FolderVideoCandidate>()

        fun queryChildren(parentDocId: String): List<TreeChild>? {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(folderUri, parentDocId)
            return try {
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val result = ArrayList<TreeChild>()
                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2)
                        result += TreeChild(docId, name, mime)
                    }
                    result
                }
            } catch (_: Exception) {
                null
            }
        }

        fun visit(parentDocId: String, relativeDir: String, depth: Int, isRoot: Boolean) {
            if (depth > MAX_DEPTH) return
            val children = queryChildren(parentDocId)
            if (children == null) {
                if (isRoot) throw IllegalStateException("folder_unreadable")
                return
            }
            val visible = children.filter { !isIgnoredName(it.name) }
            val subtitles = visible.filter {
                it.mime != DocumentsContract.Document.MIME_TYPE_DIR &&
                    extensionOf(it.name) in SUBTITLE_EXTENSIONS
            }
            val videos = visible
                .filter {
                    it.mime != DocumentsContract.Document.MIME_TYPE_DIR &&
                        extensionOf(it.name) in VIDEO_EXTENSIONS
                }
                .sortedWith { a, b -> NaturalNameComparator.compare(a.name, b.name) }
            val directories = visible
                .filter { it.mime == DocumentsContract.Document.MIME_TYPE_DIR }
                .sortedWith { a, b -> NaturalNameComparator.compare(a.name, b.name) }

            for (video in videos) {
                val subtitle = bestSubtitle(video.name, subtitles) { it.name }
                val relative = if (relativeDir.isEmpty()) video.name else "$relativeDir/${video.name}"
                out += FolderVideoCandidate(
                    videoUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, video.docId),
                    videoFileName = video.name,
                    relativePath = relative,
                    subtitleUri = subtitle?.let {
                        DocumentsContract.buildDocumentUriUsingTree(folderUri, it.docId)
                    },
                    subtitleFileName = subtitle?.name
                )
            }
            for (directory in directories) {
                val childRelative = if (relativeDir.isEmpty()) {
                    directory.name
                } else {
                    "$relativeDir/${directory.name}"
                }
                visit(directory.docId, childRelative, depth + 1, isRoot = false)
            }
        }

        visit(rootDocId, "", depth = 0, isRoot = true)
        val sorted = out.sortedWith { left, right -> compareRelativePath(left.relativePath, right.relativePath) }
        return ScannedVideoFolder(
            folderKey = "saf:$folderUri",
            folderName = folderName.ifBlank { "视频文件夹" },
            videos = sorted
        )
    }

    private fun queryDisplayName(documentUri: Uri): String? = runCatching {
        context.contentResolver.query(
            documentUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun <T> bestSubtitle(
        videoFileName: String,
        candidates: List<T>,
        nameOf: (T) -> String
    ): T? {
        var best: T? = null
        var bestScore = 0
        for (candidate in candidates) {
            val candidateName = nameOf(candidate)
            val score = CloudSubtitleMatcher.score(videoFileName, candidateName)
            if (score <= 0) continue
            val currentBest = best
            if (score > bestScore || (
                    score == bestScore && currentBest != null &&
                        NaturalNameComparator.compare(candidateName, nameOf(currentBest)) < 0
                    )
            ) {
                best = candidate
                bestScore = score
            }
        }
        return best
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

    private fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    private fun isIgnoredName(name: String): Boolean {
        if (name.startsWith(".")) return true
        if (name.startsWith("$")) return true
        return name.lowercase(Locale.ROOT) in IGNORED_NAMES
    }

    private data class TreeChild(val docId: String, val name: String, val mime: String?)

    companion object {
        private const val MAX_DEPTH = 6
        val VIDEO_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "ts", "3gp", "flv", "avi", "wmv", "mpg", "mpeg"
        )
        val SUBTITLE_EXTENSIONS = setOf("srt", "vtt")
        private val IGNORED_NAMES = setOf(
            "android", "lost.dir", "system volume information", "\$recycle.bin"
        )
    }
}
