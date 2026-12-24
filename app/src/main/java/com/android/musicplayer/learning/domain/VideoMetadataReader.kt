package com.android.musicplayer.learning.domain

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.android.musicplayer.learning.model.LessonSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class VideoMetadataException(message: String) : Exception(message)

data class PickedVideo(
    val uri: Uri,
    val displayName: String,
    val mimeType: String?,
    val durationMs: Long,
    val thumbnailPath: String?,
    val sourceType: String = LessonSource.LOCAL,
    val remoteFsId: Long? = null,
    val remotePath: String? = null
) {
    val title: String
        get() = VideoMetadataReader.buildTitle(displayName)
}

/**
 * Reads the small amount of metadata we keep for a user-supplied video.  The file itself is
 * never copied or uploaded; the persisted SAF URI remains the source of truth.
 */
class VideoMetadataReader(private val context: Context) {

    suspend fun read(uri: Uri): PickedVideo = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "未命名动画"
        val mime = if (uri.scheme == "file") {
            android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(
                    displayName.substringAfterLast('.', "").lowercase()
                )
        } else {
            runCatching { resolver.getType(uri) }.getOrNull()
        }
        val retriever = MediaMetadataRetriever()
        val duration: Long
        try {
            if (uri.scheme == "file") {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
        } catch (e: Exception) {
            throw VideoMetadataException("这个视频暂时打不开，请换一个试试")
        }
        val thumbnailPath = try {
            saveThumbnail(context, retriever, duration)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        PickedVideo(
            uri = uri,
            displayName = displayName,
            mimeType = mime,
            durationMs = duration,
            thumbnailPath = thumbnailPath
        )
    }

    /**
     * Fast path for adding a local video: only reads the lightweight display name and MIME
     * type. Duration/thumbnail extraction is best-effort later and never blocks selection.
     */
    fun readQuick(uri: Uri): PickedVideo {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "未命名动画"
        val mime = if (uri.scheme == "file") {
            android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(
                    displayName.substringAfterLast('.', "").lowercase()
                )
        } else {
            runCatching { resolver.getType(uri) }.getOrNull()
        }
        return PickedVideo(
            uri = uri,
            displayName = displayName,
            mimeType = mime,
            durationMs = 0L,
            thumbnailPath = null
        )
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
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

    companion object {
        /**
         * Saves a small JPEG thumbnail for local and Netdisk videos. Shared with
         * CloudVideoMetadataReader so both sources get the same thumbnail shape.
         */
        fun saveThumbnail(
            context: Context,
            retriever: MediaMetadataRetriever,
            durationMs: Long
        ): String? {
            val timeUs = if (durationMs > 0) minOf(durationMs / 4, 3_000L) * 1000L else 0L
            val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val maxWidth = 720
            val bitmap = if (frame.width > maxWidth) {
                val height = (frame.height * (maxWidth.toFloat() / frame.width)).toInt().coerceAtLeast(1)
                android.graphics.Bitmap.createScaledBitmap(frame, maxWidth, height, true)
            } else {
                frame
            }
            val dir = File(context.filesDir, "learning_thumbs").apply { mkdirs() }
            val file = File(dir, "thumb_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
            }
            if (bitmap !== frame) bitmap.recycle()
            frame.recycle()
            return file.absolutePath
        }

        fun persistPermission(context: Context, uri: Uri): Boolean {
            // 电视端内置文件选择器返回的是本机/外接存储的 file:// 路径，
            // 访问能力来自运行时存储权限，不需要 SAF 持久化授权。
            if (uri.scheme == "file") return true
            return try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (_: SecurityException) {
                false
            }
        }

        fun buildTitle(displayName: String): String {
            val withoutExtension = displayName.substringBeforeLast('.', displayName)
            return withoutExtension
                .replace('_', ' ')
                .replace(Regex("""\s+"""), " ")
                .trim()
                .ifBlank { "未命名动画" }
        }
    }
}
