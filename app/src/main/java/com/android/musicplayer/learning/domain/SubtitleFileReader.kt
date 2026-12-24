package com.android.musicplayer.learning.domain

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.learning.model.SubtitleParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

class SubtitleTooLargeException : Exception("字幕文件不能超过 2 MB")

/** Reads SRT/VTT supplied by the system document picker. */
object SubtitleFileReader {

    const val MAX_BYTES = 2 * 1024 * 1024

    data class LoadedSubtitle(
        val cues: List<SubtitleCue>,
        val source: String,
        val fileName: String?
    )

    suspend fun load(context: Context, uri: Uri): LoadedSubtitle = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val fileName = displayName(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val stream = if (uri.scheme == "file") {
            uri.path?.let { java.io.FileInputStream(it) }
        } else {
            resolver.openInputStream(uri)
        }
        val bytes = stream?.use { readLimited(it) }
            ?: throw SubtitleParseException("打不开这个字幕文件")
        parseBytes(bytes, fileName)
    }

    /** Parses already-downloaded bytes; shared by local and Netdisk subtitle imports. */
    fun parseBytes(bytes: ByteArray, fileName: String?): LoadedSubtitle {
        val cues = SubtitleParser.parse(bytes, fileName)
        val header = runCatching { SubtitleParser.decode(bytes) }.getOrDefault("")
        val source = if (
            header.trimStart().startsWith("WEBVTT", ignoreCase = true) ||
            fileName?.endsWith(".vtt", ignoreCase = true) == true
        ) SubtitleSource.VTT else SubtitleSource.SRT
        return LoadedSubtitle(cues = cues, source = source, fileName = fileName)
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_BYTES) throw SubtitleTooLargeException()
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun displayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }
}
