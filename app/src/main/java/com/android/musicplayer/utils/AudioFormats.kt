package com.android.musicplayer.utils

import java.util.Locale

/**
 * 百度网盘不提供音乐标签，也不保证返回可靠的 MIME。客户端只按扩展名识别能够由 ExoPlayer
 * 解码的音频，并把同一份信息用于列表展示、媒体项和离线下载。
 */
object AudioFormats {

    data class Info(val mimeType: String, val label: String)

    private val supported = mapOf(
        "mp3" to Info("audio/mpeg", "MP3"),
        "flac" to Info("audio/flac", "FLAC"),
        "m4a" to Info("audio/mp4", "M4A"),
        "mp4" to Info("audio/mp4", "M4A"),
        "aac" to Info("audio/aac", "AAC"),
        "wav" to Info("audio/wav", "WAV"),
        "ogg" to Info("audio/ogg", "OGG"),
        "oga" to Info("audio/ogg", "OGG"),
        "opus" to Info("audio/opus", "OPUS")
    )

    fun infoForFileName(fileName: String): Info? {
        val extension = extensionOf(fileName) ?: return null
        return supported[extension]
    }

    fun extensionOf(fileName: String): String? =
        fileName.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }

    fun isSupported(fileName: String): Boolean = infoForFileName(fileName) != null

    /** 去掉扩展名作为歌曲标题；保留文件名中的序号、艺术家等原始信息。 */
    fun titleForFileName(fileName: String): String {
        val extension = extensionOf(fileName) ?: return fileName
        val title = fileName.removeSuffix(".${fileName.substringAfterLast('.')}")
        return title.ifBlank { fileName }.trim()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "—"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.getDefault(), "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.getDefault(), "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.getDefault(), "%.2f GB", gb)
    }
}
