package com.android.musicplayer.learning.domain

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDirectoryPage
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.data.model.CloudFilePage
import com.android.musicplayer.data.model.CloudHlsPlaylist
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.FakeBackendGateway
import com.android.musicplayer.data.source.remote.baidu.InMemorySecretStore
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.presentation.learning.CloudPickMode
import com.android.musicplayer.presentation.learning.CloudPickerRow
import com.android.musicplayer.presentation.learning.CloudVideoPickerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CloudVideoPickerViewModelTest {

    @Test
    fun fullDiskAccount_opensRootInsteadOfStayingDisconnected() {
        val backend = FakeBackendGateway().apply {
            tokenPayload = tokenPayload.copy(authorizedPaths = listOf("/"))
        }
        val manager = BaiduAccountManager(backend, InMemorySecretStore())
        runBlocking {
            manager.beginLogin()
            manager.onOAuthResult("success", null)
        }
        assertTrue(manager.state.value is CloudAccountState.Connected)

        val video = CloudFile(
            fsId = 301L,
            fileName = "Peppa.mp4",
            path = "/英语/Peppa.mp4",
            sizeBytes = 1024L,
            category = 1,
            modifiedAtSeconds = 0L
        )
        val viewModel = CloudVideoPickerViewModel(
            appContext = ApplicationProvider.getApplicationContext<Application>(),
            cloudRepository = FakePickerRepository(listOf(video)),
            accountManager = manager
        )
        viewModel.start(CloudPickMode.VIDEO)
        shadowOf(Looper.getMainLooper()).idle()

        val state = viewModel.state.value
        assertTrue("connected full-disk account must not remain disconnected", state.connected)
        assertFalse(state.rootMode)
        assertEquals("/", state.path)
        assertEquals(
            listOf("Peppa.mp4"),
            state.items.filterIsInstance<CloudPickerRow.File>().map { it.file.fileName }
        )
    }

    @Test
    fun findsSameNameSubtitleInCurrentFolder() = runBlocking {
        val backend = FakeBackendGateway().apply {
            tokenPayload = tokenPayload.copy(authorizedPaths = listOf("/"))
        }
        val manager = BaiduAccountManager(backend, InMemorySecretStore())
        manager.beginLogin()
        manager.onOAuthResult("success", null)
        val video = CloudFile(301L, "Peppa.mp4", "/英语/Peppa.mp4", 1024L, 1, 0L)
        val subtitle = CloudFile(302L, "Peppa.en.srt", "/英语/Peppa.en.srt", 128L, 0, 0L)
        val other = CloudFile(303L, "Other.srt", "/英语/Other.srt", 128L, 0, 0L)
        val viewModel = CloudVideoPickerViewModel(
            appContext = ApplicationProvider.getApplicationContext<Application>(),
            cloudRepository = FakePickerRepository(listOf(video, subtitle, other)),
            accountManager = manager
        )
        viewModel.start(CloudPickMode.VIDEO)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(subtitle, viewModel.findMatchingSubtitle(video))
    }

    private class FakePickerRepository(
        private val files: List<CloudFile>
    ) : CloudMusicRepository {
        override suspend fun listFolder(path: String, start: Int, limit: Int): CloudDirectoryPage =
            throw UnsupportedOperationException()

        override suspend fun listAllTracksInFolder(path: String): List<CloudAudio> =
            throw UnsupportedOperationException()

        override suspend fun listAllTracksRecursive(path: String): List<CloudAudio> =
            throw UnsupportedOperationException()

        override suspend fun search(
            key: String,
            dir: String,
            recursive: Boolean,
            foldersOnly: Boolean
        ): com.android.musicplayer.data.model.CloudSearchResult =
            throw UnsupportedOperationException()

        override suspend fun listFiles(path: String, start: Int, limit: Int): CloudFilePage =
            CloudFilePage(
                folders = emptyList(),
                files = files,
                hasMore = false,
                nextStart = start + files.size
            )

        override suspend fun readFileBytes(fsId: Long, remotePath: String, maxBytes: Long): ByteArray =
            throw UnsupportedOperationException()

        override suspend fun resolveStreamUrl(fsId: Long, remotePath: String, forceRefresh: Boolean): String =
            throw UnsupportedOperationException()

        override suspend fun resolveHlsPlaylist(
            fsId: Long,
            remotePath: String,
            transcodeType: String,
            forceRefresh: Boolean
        ): CloudHlsPlaylist = throw UnsupportedOperationException()
    }
}
