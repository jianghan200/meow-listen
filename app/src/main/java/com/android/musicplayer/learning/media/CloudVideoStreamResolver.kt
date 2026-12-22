package com.android.musicplayer.learning.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.learning.domain.CloudHlsPlaylistNormalizer
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.VideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ResolvedVideoStream(
    val uri: Uri,
    val mimeType: String?,
    val isHls: Boolean
)

/**
 * Resolves a cloud lesson to a locally-written HLS playlist for one quality, with a
 * seamless fallback to the original progressive dlink when transcoding is unavailable.
 */
class CloudVideoStreamResolver(
    context: Context,
    private val cloudRepository: CloudMusicRepository
) {
    private val appContext = context.applicationContext

    suspend fun resolve(summary: LessonSummary, quality: VideoQuality): ResolvedVideoStream =
        withContext(Dispatchers.IO) {
            if (!summary.isCloud) {
                return@withContext ResolvedVideoStream(
                    uri = Uri.parse(summary.videoUri),
                    mimeType = null,
                    isHls = false
                )
            }
            val uri = Uri.parse(summary.videoUri)
            val fsId = uri.pathSegments.lastOrNull()?.toLongOrNull()
                ?: return@withContext fallback(summary)
            val remotePath = uri.getQueryParameter("path").orEmpty()
            if (remotePath.isBlank()) return@withContext fallback(summary)
            val dir = File(appContext.cacheDir, HLS_DIR).apply { mkdirs() }
            val file = File(dir, "lesson_${fsId}_${quality.name}.m3u8")
            if (file.isFile && file.length() > 0L &&
                System.currentTimeMillis() - file.lastModified() < HLS_PLAYLIST_REUSE_MS
            ) {
                return@withContext ResolvedVideoStream(
                    uri = Uri.fromFile(file),
                    mimeType = MimeTypes.APPLICATION_M3U8,
                    isHls = true
                )
            }
            val playlistResult = runCatching {
                cloudRepository.resolveHlsPlaylist(fsId, remotePath, quality.transcodeType)
            }
            val playlist = playlistResult.getOrNull() ?: return@withContext fallback(summary)
            val normalized = CloudHlsPlaylistNormalizer.normalize(
                playlist.content,
                playlist.requestUrl
            )
            // Require a complete VOD playlist; an unfinished transcode is retried next time.
            if (!normalized.contains("#EXTM3U") || !normalized.contains("#EXT-X-ENDLIST")) {
                return@withContext fallback(summary)
            }
            cleanup(dir)
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(normalized, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            ResolvedVideoStream(
                uri = Uri.fromFile(file),
                mimeType = MimeTypes.APPLICATION_M3U8,
                isHls = true
            )
        }

    fun fallback(summary: LessonSummary): ResolvedVideoStream = ResolvedVideoStream(
        uri = Uri.parse(summary.videoUri),
        mimeType = null,
        isHls = false
    )

    private fun cleanup(dir: File) {
        val cutoff = System.currentTimeMillis() - HLS_FILE_MAX_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        private const val HLS_DIR = "learning_hls"
        private const val HLS_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
        private const val HLS_PLAYLIST_REUSE_MS = 2L * 60L * 60L * 1000L
    }
}
