package com.android.musicplayer.data.model

import com.android.musicplayer.utils.AudioFormats
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "listening_stats")
data class ListeningStat(
    @PrimaryKey val songId: String,
    val title: String?,
    val artist: String?,
    val path: String,
    val folderPath: String?,
    val folderName: String?,
    val listenedMillis: Long = 0L,
    val lastListenedAt: Long = 0L,
    val category: String? = null,
    val tags: String? = null
)

internal fun ListeningStat.toPlayableSong(): Song {
    val isCloud = songId.startsWith(Song.CLOUD_ID_PREFIX)
    return Song(
        id = songId,
        title = title,
        artist = artist,
        path = path,
        albumArt = null,
        album = null,
        genre = null,
        source = if (isCloud) Song.SOURCE_BAIDU else Song.SOURCE_LOCAL,
        remoteFsId = if (isCloud) songId.removePrefix(Song.CLOUD_ID_PREFIX).toLongOrNull() else null,
        remotePath = if (isCloud) path else null,
        mimeType = if (isCloud) AudioFormats.infoForFileName(path)?.mimeType else null
    )
}
