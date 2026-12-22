package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudFile
import java.util.Locale

/**
 * Classifies files in an authorized Netdisk folder for video learning.
 *
 * Baidu returns category=1 for videos and category=2 for audio. Files whose
 * extension is a container Media3 cannot reliably play are deliberately not
 * offered, so the picker does not present broken choices.
 */
object CloudLearningFiles {

    private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "mov", "ts", "3gp", "flv")
    private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt")
    private val VIDEO_MIME_TYPES = mapOf(
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "ts" to "video/mp2t",
        "3gp" to "video/3gpp",
        "flv" to "video/x-flv"
    )

    fun extensionOf(fileName: String): String =
        fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun isVideo(file: CloudFile): Boolean {
        // Audio-only MP4/M4A files must stay music; category wins for Baidu's
        // own classification, and the extension fallback handles older items.
        if (file.category == 2) return false
        val extension = extensionOf(file.fileName)
        if (extension !in VIDEO_EXTENSIONS) return false
        return file.category == 1 || file.category !in setOf(3, 4, 5)
    }

    fun isSubtitle(file: CloudFile): Boolean =
        isSubtitleByName(file.fileName)

    fun isSubtitleByName(fileName: String): Boolean =
        extensionOf(fileName) in SUBTITLE_EXTENSIONS

    fun videoMimeType(fileName: String): String? =
        VIDEO_MIME_TYPES[extensionOf(fileName)]

    fun formatLabel(file: CloudFile): String =
        extensionOf(file.fileName).uppercase(Locale.ROOT).ifEmpty {
            if (file.category == 1) "视频" else "文件"
        }
}
