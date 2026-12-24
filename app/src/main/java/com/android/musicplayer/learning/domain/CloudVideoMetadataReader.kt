package com.android.musicplayer.learning.domain

import android.content.Context
import android.media.MediaMetadataRetriever
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.remote.baidu.BaiduCloudApiClient
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.learning.model.LessonSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Prepares a Netdisk file for the learning library without downloading it.
 *
 * The lesson stores a baidu://track URI that CloudPlaybackDataSourceFactory
 * resolves to a fresh dlink during playback. Duration/thumbnail extraction is
 * best-effort: some remote containers cannot be opened by
 * MediaMetadataRetriever, but ExoPlayer may still stream them. A failure to
 * resolve the dlink (auth/permission/network) is not swallowed, because the
 * lesson could not be played anyway.
 */
class CloudVideoMetadataReader(
    context: Context,
    private val cloudRepository: CloudMusicRepository
) {
    private val appContext = context.applicationContext

    suspend fun read(file: CloudFile): PickedVideo = withContext(Dispatchers.IO) {
        val url = cloudRepository.resolveStreamUrl(file.fsId, file.path)
        var durationMs = 0L
        var thumbnailPath: String? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(
                url,
                mapOf("User-Agent" to BaiduCloudApiClient.PAN_USER_AGENT)
            )
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
            thumbnailPath = runCatching {
                VideoMetadataReader.saveThumbnail(appContext, retriever, durationMs)
            }.getOrNull()
        } catch (_: Exception) {
            durationMs = 0L
            thumbnailPath = null
        } finally {
            runCatching { retriever.release() }
        }
        PickedVideo(
            uri = Song.cloudUri(file.fsId, file.path),
            displayName = file.fileName,
            mimeType = CloudLearningFiles.videoMimeType(file.fileName),
            durationMs = durationMs,
            thumbnailPath = thumbnailPath,
            sourceType = LessonSource.BAIDU,
            remoteFsId = file.fsId,
            remotePath = file.path
        )
    }

    companion object {
        /**
         * Builds the lesson video reference without resolving a dlink or touching the network.
         * Adding a Netdisk animation should only store its address; playback resolves a fresh
         * stream URL later through CloudPlaybackDataSourceFactory.
         */
        fun fromFile(file: CloudFile): PickedVideo = PickedVideo(
            uri = Song.cloudUri(file.fsId, file.path),
            displayName = file.fileName,
            mimeType = CloudLearningFiles.videoMimeType(file.fileName),
            durationMs = 0L,
            thumbnailPath = null,
            sourceType = LessonSource.BAIDU,
            remoteFsId = file.fsId,
            remotePath = file.path
        )
    }
}
