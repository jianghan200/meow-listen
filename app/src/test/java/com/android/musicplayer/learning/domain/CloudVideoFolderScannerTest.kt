package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDirectoryPage
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.data.model.CloudFilePage
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.model.CloudHlsPlaylist
import com.android.musicplayer.data.model.CloudSearchResult
import com.android.musicplayer.domain.repository.CloudMusicRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudVideoFolderScannerTest {

    private fun file(
        dir: String,
        name: String,
        fsId: Long = name.hashCode().toLong(),
        category: Int = 1
    ): CloudFile = CloudFile(
        fsId = fsId,
        fileName = name,
        path = "$dir/$name",
        sizeBytes = 1024L,
        category = category,
        modifiedAtSeconds = 0L
    )

    @Test
    fun scan_pairsSameNameSubtitlesAndSortsNaturally() = runBlocking {
        val repository = FakeCloudRepository(
            mapOf(
                "/英语动画/Rocket Girl" to listOf(
                    file("/英语动画/Rocket Girl", "002.mp4"),
                    file("/英语动画/Rocket Girl", "001.mp4", category = 1),
                    file("/英语动画/Rocket Girl", "001.en.srt", category = 0),
                    file("/英语动画/Rocket Girl", "notes.txt", category = 0),
                    file("/英语动画/Rocket Girl", "._001.mp4")
                )
            )
        )
        val scanner = CloudVideoFolderScanner(repository)

        val scanned = scanner.scan("/英语动画/Rocket Girl")

        assertEquals("baidu:/英语动画/Rocket Girl", scanned.folderKey)
        assertEquals("Rocket Girl", scanned.folderName)
        assertEquals(listOf("001.mp4", "002.mp4"), scanned.videos.map { it.video.fileName })
        assertEquals("001.en.srt", scanned.videos.first().subtitle?.fileName)
        assertNull(scanned.videos[1].subtitle)
    }

    @Test
    fun scan_recursesIntoSubFoldersWithDepthLimit() = runBlocking {
        val repository = FakeCloudRepository(
            mapOf(
                "/动画" to listOf(),
                "/动画/Season 1" to listOf(
                    file("/动画/Season 1", "S01E01.mp4"),
                    file("/动画/Season 1", "S01E01.srt", category = 0)
                )
            ),
            extraFolders = mapOf(
                "/动画" to listOf(CloudFolder(name = "Season 1", path = "/动画/Season 1"))
            )
        )
        val scanner = CloudVideoFolderScanner(repository)

        val scanned = scanner.scan("/动画")

        assertEquals(1, scanned.videos.size)
        assertEquals("S01E01.mp4", scanned.videos[0].video.fileName)
        assertEquals("S01E01.srt", scanned.videos[0].subtitle?.fileName)
        assertEquals("Season 1/S01E01.mp4", scanned.videos[0].relativePath)
    }

    @Test
    fun scan_emptyFolderReturnsNoVideos() = runBlocking {
        val repository = FakeCloudRepository(mapOf("/空文件夹" to listOf()))
        val scanner = CloudVideoFolderScanner(repository)

        val scanned = scanner.scan("/空文件夹", "空文件夹")

        assertEquals("baidu:/空文件夹", scanned.folderKey)
        assertEquals("空文件夹", scanned.folderName)
        assertEquals(0, scanned.videos.size)
    }

    @Test
    fun scan_usesProvidedFolderName() = runBlocking {
        val repository = FakeCloudRepository(
            mapOf("/英语动画" to listOf(file("/英语动画", "a.mp4")))
        )
        val scanner = CloudVideoFolderScanner(repository)

        val scanned = scanner.scan("/英语动画", "自定义名称")

        assertEquals("自定义名称", scanned.folderName)
    }

    private class FakeCloudRepository(
        private val filesByDir: Map<String, List<CloudFile>>,
        private val extraFolders: Map<String, List<CloudFolder>> = emptyMap()
    ) : CloudMusicRepository {
        override suspend fun listFolder(
            path: String,
            start: Int,
            limit: Int
        ): CloudDirectoryPage = throw UnsupportedOperationException()

        override suspend fun listAllTracksInFolder(path: String): List<CloudAudio> =
            throw UnsupportedOperationException()

        override suspend fun listAllTracksRecursive(path: String): List<CloudAudio> =
            throw UnsupportedOperationException()

        override suspend fun search(
            key: String,
            dir: String,
            recursive: Boolean,
            foldersOnly: Boolean
        ): CloudSearchResult = throw UnsupportedOperationException()

        override suspend fun listFiles(path: String, start: Int, limit: Int): CloudFilePage =
            CloudFilePage(
                folders = extraFolders[path].orEmpty(),
                files = filesByDir[path].orEmpty(),
                hasMore = false,
                nextStart = start
            )

        override suspend fun readFileBytes(
            fsId: Long,
            remotePath: String,
            maxBytes: Long
        ): ByteArray = throw UnsupportedOperationException()

        override suspend fun resolveStreamUrl(
            fsId: Long,
            remotePath: String,
            forceRefresh: Boolean
        ): String = throw UnsupportedOperationException()

        override suspend fun resolveHlsPlaylist(
            fsId: Long,
            remotePath: String,
            transcodeType: String,
            forceRefresh: Boolean
        ): CloudHlsPlaylist = throw UnsupportedOperationException()
    }
}
