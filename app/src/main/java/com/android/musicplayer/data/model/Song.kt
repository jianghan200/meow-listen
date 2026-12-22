package com.android.musicplayer.data.model

import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import androidx.core.net.toUri
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.android.musicplayer.utils.AudioFormats
import kotlinx.parcelize.Parcelize
import java.io.File

/**
 * 本地曲库实体。云端字段不写入 Room：网盘歌曲只存在于播放队列 / 界面的运行时对象里，
 * 不会污染本地歌曲、专辑和听歌统计。它们通过 MediaMetadata.extras 在播放服务和 UI 之间传递。
 */
@Entity
@Parcelize
data class Song(
    @PrimaryKey var id: String,
    var title: String?,
    var artist: String?,
    var path: String,
    var albumArt: String?,
    var album: String? = null,
    var genre: String? = null,
    var isPinned: Boolean = false,
    @Ignore var source: String = SOURCE_LOCAL,
    @Ignore var remoteFsId: Long? = null,
    @Ignore var remotePath: String? = null,
    @Ignore var mimeType: String? = null,
    @Ignore var localFilePath: String? = null
) : Parcelable {

    /** Room 建表/读表专用：忽略的云端字段不在数据库列中，恢复后使用本地默认值。 */
    constructor(
        id: String,
        title: String?,
        artist: String?,
        path: String,
        albumArt: String?,
        album: String?,
        genre: String?,
        isPinned: Boolean
    ) : this(
        id = id,
        title = title,
        artist = artist,
        path = path,
        albumArt = albumArt,
        album = album,
        genre = genre,
        isPinned = isPinned,
        source = SOURCE_LOCAL,
        remoteFsId = null,
        remotePath = null,
        mimeType = null,
        localFilePath = null
    )

    val isCloud: Boolean
        get() = source == SOURCE_BAIDU

    constructor(mediaItem: MediaItem) : this(
        id = mediaItem.mediaId,
        title = mediaItem.mediaMetadata.title?.toString(),
        artist = mediaItem.mediaMetadata.artist?.toString(),
        path = mediaItem.mediaMetadata.extras?.getString(EXTRA_REMOTE_PATH)
            ?: mediaItem.localConfiguration?.uri?.path
            ?: "",
        albumArt = mediaItem.mediaMetadata.artworkUri?.path,
        album = mediaItem.mediaMetadata.albumTitle?.toString(),
        genre = mediaItem.mediaMetadata.genre?.toString(),
        source = mediaItem.mediaMetadata.extras?.getString(EXTRA_SOURCE) ?: SOURCE_LOCAL,
        remoteFsId = mediaItem.mediaMetadata.extras
            ?.getLong(EXTRA_REMOTE_FS_ID, -1L)
            ?.takeIf { it >= 0L },
        remotePath = mediaItem.mediaMetadata.extras?.getString(EXTRA_REMOTE_PATH),
        mimeType = mediaItem.mediaMetadata.extras?.getString(EXTRA_MIME_TYPE),
        localFilePath = mediaItem.mediaMetadata.extras?.getString(EXTRA_LOCAL_FILE_PATH)
    )

    companion object {
        const val SOURCE_LOCAL = "local"
        const val SOURCE_BAIDU = "baidu"
        const val CLOUD_ID_PREFIX = "baidu:"
        const val CLOUD_URI_SCHEME = "baidu"
        const val CLOUD_URI_HOST = "track"

        const val EXTRA_SOURCE = "meow.source"
        const val EXTRA_REMOTE_FS_ID = "meow.remoteFsId"
        const val EXTRA_REMOTE_PATH = "meow.remotePath"
        const val EXTRA_MIME_TYPE = "meow.mimeType"
        const val EXTRA_LOCAL_FILE_PATH = "meow.localFilePath"

        fun cloudSongId(fsId: Long): String = "$CLOUD_ID_PREFIX$fsId"

        /**
         * URI consumed by CloudPlaybackDataSourceFactory. The same scheme is
         * reused by video-learning lessons so ExoPlayer resolves a fresh
         * Baidu dlink and refreshes it on 401/403 for both audio and video.
         */
        fun cloudUri(fsId: Long, remotePath: String): Uri = Uri.Builder()
            .scheme(CLOUD_URI_SCHEME)
            .authority(CLOUD_URI_HOST)
            .appendPath(fsId.toString())
            .appendQueryParameter("path", remotePath)
            .build()

        fun Song.createMediaItem(): MediaItem {
            val resolvedMime = mimeType
                ?: AudioFormats.infoForFileName(title.orEmpty())?.mimeType
                ?: AudioFormats.infoForFileName(path)?.mimeType
            val uri: Uri = if (isCloud) {
                val local = localFilePath?.takeIf { it.isNotBlank() }
                if (local != null) {
                    Uri.fromFile(File(local))
                } else {
                    val id = remoteFsId ?: id.removePrefix(CLOUD_ID_PREFIX).toLongOrNull()
                    Uri.Builder()
                        .scheme(CLOUD_URI_SCHEME)
                        .authority(CLOUD_URI_HOST)
                        .appendPath(id?.toString().orEmpty())
                        .appendQueryParameter("path", remotePath.orEmpty())
                        .build()
                }
            } else {
                File(path).toUri()
            }

            val extras = Bundle().apply {
                putString(EXTRA_SOURCE, source)
                remoteFsId?.let { putLong(EXTRA_REMOTE_FS_ID, it) }
                remotePath?.let { putString(EXTRA_REMOTE_PATH, it) }
                resolvedMime?.let { putString(EXTRA_MIME_TYPE, it) }
                localFilePath?.let { putString(EXTRA_LOCAL_FILE_PATH, it) }
            }

            return MediaItem.Builder()
                .setMediaId(this.id)
                .setUri(uri)
                .setMimeType(resolvedMime)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist(artist)
                        .setAlbumTitle(album)
                        .setGenre(genre)
                        .setArtworkUri(albumArt?.takeIf { it.isNotEmpty() }?.let { File(it).toUri() })
                        .setExtras(extras)
                        .build()
                ).build()
        }
    }
}
