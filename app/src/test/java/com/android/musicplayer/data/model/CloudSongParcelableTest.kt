package com.android.musicplayer.data.model

import android.os.Parcel
import com.android.musicplayer.data.model.Song.Companion.createMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CloudSongParcelableTest {

    @Test
    fun cloudFieldsSurviveParcelRoundTrip() {
        val restored = parcelRoundTrip(cloudSong())
        assertCloudFields(restored)
    }

    @Test
    fun cloudFieldsSurviveMediaItemRoundTrip() {
        val restored = Song(cloudSong().createMediaItem())
        assertCloudFields(restored)
    }

    @Test
    fun downloadedCloudSongUsesLocalFileUriButKeepsCloudMetadata() {
        val item = cloudSong().createMediaItem()
        assertEquals("file", item.localConfiguration?.uri?.scheme)
        assertEquals(localFilePath, item.localConfiguration?.uri?.path)
        assertEquals(Song.SOURCE_BAIDU, item.mediaMetadata.extras?.getString(Song.EXTRA_SOURCE))
        assertEquals(remotePath, item.mediaMetadata.extras?.getString(Song.EXTRA_REMOTE_PATH))
        assertEquals("audio/flac", item.mediaMetadata.extras?.getString(Song.EXTRA_MIME_TYPE))
    }

    @Test
    fun streamingCloudSongUsesBaiduUri() {
        val item = cloudSong().copy(localFilePath = null).createMediaItem()
        assertEquals("baidu", item.localConfiguration?.uri?.scheme)
        assertEquals("track", item.localConfiguration?.uri?.host)
        assertEquals(remoteFsId.toString(), item.localConfiguration?.uri?.pathSegments?.lastOrNull())
        assertEquals("audio/flac", item.localConfiguration?.mimeType)
    }

    private fun assertCloudFields(restored: Song) {
        assertEquals(Song.SOURCE_BAIDU, restored.source)
        assertEquals(remoteFsId, restored.remoteFsId)
        assertEquals(remotePath, restored.remotePath)
        assertEquals("audio/flac", restored.mimeType)
        assertEquals(localFilePath, restored.localFilePath)
        assertTrue(restored.isCloud)
    }

    private fun cloudSong() = Song(
        id = Song.cloudSongId(remoteFsId),
        title = "七里香",
        artist = "未知艺术家",
        path = remotePath,
        albumArt = null,
        album = null,
        genre = null,
        source = Song.SOURCE_BAIDU,
        remoteFsId = remoteFsId,
        remotePath = remotePath,
        mimeType = "audio/flac",
        localFilePath = localFilePath
    )

    private fun parcelRoundTrip(song: Song): Song {
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(song, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            return parcel.readParcelable(Song::class.java.classLoader)!!
        } finally {
            parcel.recycle()
        }
    }

    private companion object {
        const val remoteFsId = 202L
        const val remotePath = "/音乐/周杰伦/七里香.flac"
        const val localFilePath = "/storage/emulated/0/Android/data/com.android.musicplayer/files/Music/cloud_music/202.flac"
    }
}
