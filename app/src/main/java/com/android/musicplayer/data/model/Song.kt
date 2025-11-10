package com.android.musicplayer.data.model

import android.os.Parcelable
import androidx.core.net.toUri
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.MediaMetadata
import com.google.android.exoplayer2.util.MimeTypes
import kotlinx.parcelize.Parcelize
import java.io.File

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
    var isPinned: Boolean = false
) : Parcelable {

    constructor(mediaItem: MediaItem) : this(
        mediaItem.mediaId,
        mediaItem.mediaMetadata.title?.toString(),
        mediaItem.mediaMetadata.artist?.toString(),
        mediaItem.mediaMetadata.mediaUri?.toString() ?: "",
        mediaItem.mediaMetadata.artworkUri?.path?.toString(),
        mediaItem.mediaMetadata.albumTitle?.toString(),
        mediaItem.mediaMetadata.genre?.toString()
    )

    companion object {
        fun Song.createMediaItem() = MediaItem.Builder().setMediaId(this.id)
            .setUri(File(path).toUri())
            .setMimeType(MimeTypes.AUDIO_MPEG)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setGenre(genre)
                    .setArtworkUri(albumArt?.takeIf { it.isNotEmpty() }?.let { File(it).toUri() })
                    .build()
            ).build()
    }
}