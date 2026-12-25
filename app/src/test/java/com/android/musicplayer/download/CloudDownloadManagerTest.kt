package com.android.musicplayer.download

import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDirectoryPage
import com.android.musicplayer.data.model.CloudSearchResult
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.data.model.CloudDownloadState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFilePage
import com.android.musicplayer.data.model.CloudHlsPlaylist
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.CloudDownloadDao
import com.android.musicplayer.data.source.local.dao.SongDao
import com.android.musicplayer.domain.repository.CloudMusicRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class CloudDownloadManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var dao: FakeCloudDownloadDao
    private lateinit var storage: CloudDownloadStorage
    private lateinit var repository: FakeCloudRepository
    private lateinit var launcher: AtomicInteger
    private lateinit var network: MutableNetworkGate
    private lateinit var manager: CloudDownloadManager

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dao = FakeCloudDownloadDao()
        storage = CloudDownloadStorage { File(tempFolder.root, "cloud_music") }
        repository = FakeCloudRepository()
        launcher = AtomicInteger(0)
        network = MutableNetworkGate(DownloadNetworkState(allowed = true, waitingReason = null))
        manager = CloudDownloadManager(
            dao = dao,
            storage = storage,
            repository = repository,
            httpClient = OkHttpClient(),
            networkGate = network,
            serviceLauncher = DownloadServiceLauncher {
                launcher.incrementAndGet()
                true
            },
            clock = { 1_000L }
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }


    @Test
    fun foregroundServiceDenied_failsQueuedTasksWithActionableReason() = runBlocking {
        val deniedLauncher = AtomicInteger(0)
        val deniedManager = CloudDownloadManager(
            dao = dao,
            storage = storage,
            repository = repository,
            httpClient = OkHttpClient(),
            networkGate = network,
            serviceLauncher = DownloadServiceLauncher {
                deniedLauncher.incrementAndGet()
                false
            },
            clock = { 1_000L }
        )
        deniedManager.enqueue(listOf(audio(901, "后台限制.mp3")))
        awaitCondition {
            record(901)?.state == CloudDownloadState.FAILED &&
                record(901)?.errorReason == CloudFailureReason.BACKGROUND_LIMIT
        }
        assertTrue(deniedManager.foregroundState.value is DownloadForegroundState.Idle)
        assertEquals(1, deniedLauncher.get())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun enqueue_downloadsToAppStorage_updatesProgressAndSurvivesRepeatedEnqueue() = runBlocking {
        val body = ByteArray(64 * 1024) { (it % 251).toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(body)))
        repository.resolver = { _, _, _ -> server.url("/file/101.mp3?access_token=secret").toString() }
        val track = audio(101, "床边故事.mp3", body.size.toLong())

        assertEquals(1, manager.enqueue(listOf(track)))
        assertEquals(1, launcher.get())
        assertTrue(manager.foregroundState.value is DownloadForegroundState.Preparing)

        manager.onServiceStarted()
        awaitCompleted(track.fsId)
        val record = record(101)!!
        val file = storage.fileFor(record)
        assertTrue(file.exists())
        assertArrayEquals(body, file.readBytes())
        assertEquals(body.size.toLong(), record.downloadedBytes)
        assertNotNull(record.completedAt)
        assertNull(manager.foregroundState.value as? DownloadForegroundState.Preparing)
        assertTrue(manager.foregroundState.value is DownloadForegroundState.Idle)

        val request = server.takeRequest()
        assertEquals("pan.baidu.com", request.getHeader("User-Agent"))
        assertEquals("identity", request.getHeader("Accept-Encoding"))
        assertEquals("/file/101.mp3", request.path?.substringBefore("?"))
        assertFalse(File(storage.rootDirectory, "101.part").exists())

        // 已完成的任务再次点下载不会重复排队，也不会再次拉起服务。
        assertEquals(0, manager.enqueue(listOf(track)))
        assertEquals(1, launcher.get())
    }

    @Test
    fun resumeDownload_usesRangeFromExistingPartFile() = runBlocking {
        val firstPart = ByteArray(4096) { 7 }
        val secondPart = ByteArray(8192) { 9 }
        val track = audio(202, "海底.mp3", firstPart.size.toLong() + secondPart.size)
        repository.resolver = { _, _, _ -> server.url("/file/202.mp3").toString() }
        assertEquals(1, manager.enqueue(listOf(track)))
        val initial = record(202)!!
        val part = storage.partFileFor(initial)
        part.parentFile?.mkdirs()
        part.writeBytes(firstPart)
        dao.update(initial.copy(downloadedBytes = firstPart.size.toLong(), state = CloudDownloadState.QUEUED))

        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes ${firstPart.size}-${firstPart.size + secondPart.size - 1}/${firstPart.size + secondPart.size}")
                .setBody(Buffer().write(secondPart))
        )
        manager.onServiceStarted()
        awaitCompleted(202)

        val request = server.takeRequest()
        assertEquals("bytes=${firstPart.size}-", request.getHeader("Range"))
        val file = storage.fileFor(record(202)!!)
        assertArrayEquals(firstPart + secondPart, file.readBytes())
        assertFalse(part.exists())
    }

    @Test
    fun httpForbidden_refreshesDlinkOnceAndRetries() = runBlocking {
        val body = ByteArray(2048) { 3 }
        server.enqueue(MockResponse().setResponseCode(403).setBody("forbidden"))
        server.enqueue(MockResponse().setBody(Buffer().write(body)))
        repository.resolver = { _, _, forceRefresh ->
            server.url(if (forceRefresh) "/file/new.mp3?access_token=new" else "/file/old.mp3?access_token=old").toString()
        }
        val track = audio(303, "小星星.mp3", body.size.toLong())
        manager.enqueue(listOf(track))
        manager.onServiceStarted()
        awaitCompleted(303)

        assertEquals(listOf(false, true), repository.resolveCalls.map { it.forceRefresh })
        assertEquals("/file/old.mp3", server.takeRequest().path?.substringBefore("?"))
        assertEquals("/file/new.mp3", server.takeRequest().path?.substringBefore("?"))
        assertArrayEquals(body, storage.fileFor(record(303)!!).readBytes())
    }

    @Test
    fun meteredNetwork_waitsForKeyedWifiAndUpdatesForegroundNotice() = runBlocking {
        val body = ByteArray(1024) { 5 }
        server.enqueue(MockResponse().setBody(Buffer().write(body)))
        repository.resolver = { _, _, _ -> server.url("/file/404.mp3").toString() }
        network.state = DownloadNetworkState(allowed = false, waitingReason = DownloadWaitReason.WIFI)

        manager.enqueue(listOf(audio(404, "等待.mp3", body.size.toLong())))
        manager.onServiceStarted()
        awaitCondition { record(404)?.state == CloudDownloadState.WAITING }
        val waiting = manager.foregroundState.value as DownloadForegroundState.Active
        assertEquals(DownloadWaitReason.WIFI, waiting.waitingReason)
        assertEquals(0, server.requestCount)

        network.state = DownloadNetworkState(allowed = true, waitingReason = null)
        awaitCompleted(404)
    }



    @Test
    fun cancelWaitingTask_stopsWorkerWithoutWaitingForNetwork() = runBlocking {
        network.state = DownloadNetworkState(allowed = false, waitingReason = DownloadWaitReason.WIFI)
        manager.enqueue(listOf(audio(1101, "等待中取消.mp3", 1000)))
        manager.onServiceStarted()
        awaitCondition { record(1101)?.state == CloudDownloadState.WAITING }

        manager.cancel(Song.cloudSongId(1101))

        awaitCondition {
            record(1101) == null &&
                manager.foregroundState.value is DownloadForegroundState.Idle
        }
        assertEquals(0, server.requestCount)
    }


    @Test
    fun cancelDuringDlinkResolution_abortsBeforeStartingHttpRequest() = runBlocking {
        val resolveStarted = CompletableDeferred<Unit>()
        val resolveRelease = CompletableDeferred<String>()
        repository.resolver = { _, _, _ ->
            resolveStarted.complete(Unit)
            resolveRelease.await()
        }
        manager.enqueue(listOf(audio(1103, "解析中取消.mp3", 1000)))
        manager.onServiceStarted()
        withTimeout(5_000L) { resolveStarted.await() }

        manager.cancel(Song.cloudSongId(1103))
        resolveRelease.complete(server.url("/file/1103.mp3").toString())

        awaitCondition {
            record(1103) == null &&
                manager.foregroundState.value is DownloadForegroundState.Idle
        }
        assertEquals(0, server.requestCount)
        assertFalse(storage.fileForName("1103.mp3").exists())
        assertFalse(File(storage.rootDirectory, "1103.part").exists())
    }

    @Test
    fun cancelActiveDownload_removesPartFileAndStops() = runBlocking {
        val body = ByteArray(1024 * 1024) { 13 }
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(body))
                .throttleBody(16 * 1024L, 50L, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        repository.resolver = { _, _, _ -> server.url("/file/1102.mp3").toString() }
        manager.enqueue(listOf(audio(1102, "下载中取消.mp3", body.size.toLong())))
        manager.onServiceStarted()
        awaitCondition {
            record(1102)?.state == CloudDownloadState.DOWNLOADING &&
                storage.partFileFor(record(1102)!!).length() > 0L
        }
        val part = storage.partFileFor(record(1102)!!)

        manager.cancel(Song.cloudSongId(1102))

        awaitCondition {
            record(1102) == null &&
                manager.foregroundState.value is DownloadForegroundState.Idle
        }
        assertFalse(part.exists())
        assertFalse(storage.fileForName("1102.mp3").exists())
    }

    @Test
    fun foregroundTimeout_pausesAndMarksTasksAsBackgroundLimitFailure() = runBlocking {
        manager.enqueue(listOf(audio(1001, "超时.mp3", 1000)))
        manager.pauseAll()
        assertEquals(CloudDownloadState.PAUSED, record(1001)?.state)

        manager.onForegroundTimeout()

        assertEquals(CloudDownloadState.FAILED, record(1001)?.state)
        assertEquals(CloudFailureReason.BACKGROUND_LIMIT, record(1001)?.errorReason)
        assertTrue(manager.foregroundState.value is DownloadForegroundState.Idle)
    }

    @Test
    fun pauseAll_thenResumeAll_andCancelQueuedTask() = runBlocking {
        manager.enqueue(listOf(audio(505, "暂停.mp3", 1000)))
        assertEquals(CloudDownloadState.QUEUED, record(505)?.state)
        manager.pauseAll()
        assertEquals(CloudDownloadState.PAUSED, record(505)?.state)
        assertTrue(manager.foregroundState.value is DownloadForegroundState.Idle)

        assertEquals(1, manager.resumeAll())
        assertEquals(CloudDownloadState.QUEUED, record(505)?.state)
        assertEquals(2, launcher.get())

        manager.cancel(Song.cloudSongId(505))
        assertNull(record(505))
        assertNull(dao.find(Song.cloudSongId(505)))
    }


    @Test
    fun pauseAll_cancelsActiveTransfer_keepsPartFileAndAllowsResume() = runBlocking {
        val body = ByteArray(1024 * 1024) { 11 }
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(body))
                .throttleBody(16 * 1024L, 50L, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        repository.resolver = { _, _, _ -> server.url("/file/808.mp3").toString() }
        manager.enqueue(listOf(audio(808, "暂停中.mp3", body.size.toLong())))
        manager.onServiceStarted()
        awaitCondition {
            record(808)?.state == CloudDownloadState.DOWNLOADING &&
                storage.partFileFor(record(808)!!).length() > 0L
        }

        manager.pauseAll()

        val paused = record(808)!!
        assertEquals(CloudDownloadState.PAUSED, paused.state)
        assertTrue(manager.foregroundState.value is DownloadForegroundState.Idle)
        val part = storage.partFileFor(paused)
        assertTrue(part.exists())
        assertTrue(part.length() < body.size.toLong())
        assertFalse(storage.fileFor(paused).exists())

        assertEquals(1, manager.resumeAll())
        assertEquals(CloudDownloadState.QUEUED, record(808)?.state)
        assertEquals(2, launcher.get())
        manager.cancel(Song.cloudSongId(808))
        assertNull(record(808))
        assertFalse(part.exists())
    }

    @Test
    fun authFailure_marksWholeQueueFailedAndStopsWorker() = runBlocking {
        repository.resolver = { _, _, _ ->
            throw CloudException(CloudFailureReason.AUTH_REQUIRED, apiErrno = 20016)
        }
        manager.enqueue(
            listOf(
                audio(601, "第一首.mp3", 1000),
                audio(602, "第二首.mp3", 1000)
            )
        )
        manager.onServiceStarted()
        awaitCondition {
            record(601)?.state == CloudDownloadState.FAILED &&
                record(602)?.state == CloudDownloadState.FAILED
        }
        assertEquals(CloudFailureReason.AUTH_REQUIRED, record(601)?.errorReason)
        assertEquals(CloudFailureReason.AUTH_REQUIRED, record(602)?.errorReason)
        assertTrue(manager.foregroundState.value is DownloadForegroundState.Idle)
        assertEquals(1, repository.resolveCalls.size)

        assertEquals(true, manager.retry(Song.cloudSongId(601)))
        assertEquals(CloudDownloadState.QUEUED, record(601)?.state)
    }

    @Test
    fun deleteCompleted_removesDatabaseRowAndFile() = runBlocking {
        val body = ByteArray(1024) { 1 }
        server.enqueue(MockResponse().setBody(Buffer().write(body)))
        repository.resolver = { _, _, _ -> server.url("/file/707.mp3").toString() }
        manager.enqueue(listOf(audio(707, "删除.mp3", body.size.toLong())))
        manager.onServiceStarted()
        awaitCompleted(707)
        val file = storage.fileFor(record(707)!!)
        assertTrue(file.exists())

        assertEquals(true, manager.deleteCompleted(Song.cloudSongId(707)))
        assertNull(record(707))
        assertFalse(file.exists())
    }

    @Test
    fun completedDownload_isAutoAddedToLibrary_andRemovedWhenDeleted() = runBlocking {
        val body = ByteArray(2048) { 3 }
        server.enqueue(MockResponse().setBody(Buffer().write(body)))
        repository.resolver = { _, _, _ -> server.url("/file/301.mp3").toString() }
        val songDao = FakeSongDao()
        val libraryManager = CloudDownloadManager(
            dao = dao,
            storage = storage,
            repository = repository,
            httpClient = OkHttpClient(),
            networkGate = network,
            serviceLauncher = DownloadServiceLauncher { true },
            clock = { 1_000L },
            songDao = songDao,
            autoAddToLibrary = { true }
        )
        val track = audio(301, "三字经.mp3", body.size.toLong())

        libraryManager.enqueue(listOf(track))
        libraryManager.onServiceStarted()
        awaitCondition { songDao.songs.containsKey(Song.cloudSongId(301)) }

        val song = songDao.songs[Song.cloudSongId(301)]!!
        val record = record(301)!!
        assertEquals("三字经", song.title)
        assertEquals(storage.fileFor(record).absolutePath, song.path)

        assertTrue(libraryManager.deleteCompleted(Song.cloudSongId(301)))
        assertFalse(songDao.songs.containsKey(Song.cloudSongId(301)))
    }

    private suspend fun awaitCompleted(fsId: Long) {
        awaitCondition {
            record(fsId)?.state == CloudDownloadState.COMPLETED &&
                manager.foregroundState.value is DownloadForegroundState.Idle
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 8_000L, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("condition not met within ${timeoutMs}ms")
            delay(20)
        }
    }

    private suspend fun record(fsId: Long): CloudDownload? = dao.find(Song.cloudSongId(fsId))

    private fun audio(fsId: Long, fileName: String, size: Long = 1000): CloudAudio =
        CloudAudio(
            fsId = fsId,
            fileName = fileName,
            path = "/音乐/$fileName",
            title = fileName.substringBeforeLast('.'),
            sizeBytes = size,
            mimeType = "audio/mpeg",
            formatLabel = "MP3",
            modifiedAtSeconds = 1_700_000_000
        )
}

private class MutableNetworkGate(var state: DownloadNetworkState) : DownloadNetworkGate {
    override fun current(): DownloadNetworkState = state
}

private data class ResolveCall(val fsId: Long, val path: String, val forceRefresh: Boolean)

private class FakeCloudRepository : CloudMusicRepository {
    val resolveCalls = mutableListOf<ResolveCall>()
    var resolver: suspend (Long, String, Boolean) -> String = { _, _, _ ->
        throw CloudException(CloudFailureReason.SERVER, apiMessage = "no_resolver")
    }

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
    ): CloudSearchResult = throw UnsupportedOperationException()

    override suspend fun listFiles(path: String, start: Int, limit: Int): CloudFilePage =
        throw UnsupportedOperationException()

    override suspend fun readFileBytes(fsId: Long, remotePath: String, maxBytes: Long): ByteArray =
        throw UnsupportedOperationException()

    override suspend fun resolveStreamUrl(fsId: Long, remotePath: String, forceRefresh: Boolean): String {
        resolveCalls += ResolveCall(fsId, remotePath, forceRefresh)
        return resolver(fsId, remotePath, forceRefresh)
    }

    override suspend fun resolveHlsPlaylist(
        fsId: Long,
        remotePath: String,
        transcodeType: String,
        forceRefresh: Boolean
    ): CloudHlsPlaylist = throw UnsupportedOperationException()
}

private class FakeCloudDownloadDao : CloudDownloadDao {
    private val mutex = Mutex()
    private val rows = linkedMapOf<String, CloudDownload>()
    private val flow = MutableStateFlow<List<CloudDownload>>(emptyList())

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock {
        block().also { flow.value = rows.values.sortedBy { it.createdAt } }
    }

    override fun observeAll(): Flow<List<CloudDownload>> = flow

    override suspend fun find(songId: String): CloudDownload? = locked { rows[songId] }

    override suspend fun nextQueued(): CloudDownload? = locked {
        rows.values.filter { it.state == CloudDownloadState.QUEUED }
            .sortedWith(compareBy<CloudDownload> { it.createdAt }.thenBy { it.songId })
            .firstOrNull()
    }

    override suspend fun loadAll(): List<CloudDownload> = locked { rows.values.toList() }

    override suspend fun activeCount(): Int = locked {
        rows.values.count { it.state in setOf(CloudDownloadState.QUEUED, CloudDownloadState.DOWNLOADING, CloudDownloadState.WAITING) }
    }

    override suspend fun insertIfAbsent(download: CloudDownload): Long = locked {
        if (rows.containsKey(download.songId)) -1L else {
            rows[download.songId] = download
            1L
        }
    }

    override suspend fun update(download: CloudDownload): Int = locked {
        if (rows.containsKey(download.songId)) {
            rows[download.songId] = download
            1
        } else 0
    }

    override suspend fun delete(songId: String): Int = locked {
        if (rows.remove(songId) != null) 1 else 0
    }

    override suspend fun failPaused(reason: String, now: Long): Int = locked {
        var count = 0
        rows.replaceAll { _, row ->
            if (row.state == CloudDownloadState.PAUSED) {
                count++
                row.copy(
                    state = CloudDownloadState.FAILED,
                    errorReason = CloudFailureReason.valueOf(reason),
                    updatedAt = now
                )
            } else row
        }
        count
    }

    override suspend fun deleteCompleted(songId: String): Int = locked {
        val row = rows[songId]
        if (row?.state == CloudDownloadState.COMPLETED) {
            rows.remove(songId)
            1
        } else 0
    }

    override suspend fun pauseUnfinished(now: Long): Int = locked {
        var count = 0
        rows.replaceAll { _, row ->
            if (row.state in setOf(CloudDownloadState.QUEUED, CloudDownloadState.DOWNLOADING, CloudDownloadState.WAITING)) {
                count++
                row.copy(state = CloudDownloadState.PAUSED, errorReason = null, updatedAt = now)
            } else row
        }
        count
    }

    override suspend fun requeuePaused(now: Long): Int = locked {
        var count = 0
        rows.replaceAll { _, row ->
            if (row.state == CloudDownloadState.PAUSED) {
                count++
                row.copy(state = CloudDownloadState.QUEUED, errorReason = null, updatedAt = now)
            } else row
        }
        count
    }

    override suspend fun resetInterrupted(now: Long): Int = locked {
        var count = 0
        rows.replaceAll { _, row ->
            if (row.state == CloudDownloadState.DOWNLOADING || row.state == CloudDownloadState.WAITING) {
                count++
                row.copy(state = CloudDownloadState.QUEUED, updatedAt = now)
            } else row
        }
        count
    }

    override suspend fun requeueAuthFailures(now: Long): Int = locked {
        var count = 0
        rows.replaceAll { _, row ->
            if (row.state == CloudDownloadState.FAILED &&
                row.errorReason in setOf(
                    CloudFailureReason.AUTH_REQUIRED,
                    CloudFailureReason.NOT_CONNECTED,
                    CloudFailureReason.NOT_CONFIGURED
                )
            ) {
                count++
                row.copy(state = CloudDownloadState.QUEUED, errorReason = null, updatedAt = now)
            } else row
        }
        count
    }

    override suspend fun clearCompleted() = locked {
        rows.entries.removeAll { it.value.state == CloudDownloadState.COMPLETED }
        Unit
    }

    override suspend fun failQueued(reason: String, now: Long): Int = locked {
        var count = 0
        rows.replaceAll { _, row ->
            if (row.state == CloudDownloadState.QUEUED) {
                count++
                row.copy(
                    state = CloudDownloadState.FAILED,
                    errorReason = CloudFailureReason.valueOf(reason),
                    updatedAt = now
                )
            } else row
        }
        count
    }
}


private class FakeSongDao : SongDao {
    val songs = linkedMapOf<String, Song>()

    override suspend fun insert(song: Song): Long {
        songs[song.id] = song
        return 1L
    }

    override suspend fun loadAll(): List<Song> = songs.values.toList()

    override suspend fun delete(song: Song) {
        songs.remove(song.id)
    }

    override suspend fun deleteAll() {
        songs.clear()
    }

    override suspend fun deleteById(songId: String): Int = if (songs.remove(songId) != null) 1 else 0

    override suspend fun loadOneBySongId(songId: Long): Song? = songs[songId.toString()]

    override suspend fun loadOneBySongTitle(songTitle: String): Song? =
        songs.values.firstOrNull { it.title == songTitle }

    override suspend fun loadSongsByArtist(artistName: String): List<Song> =
        songs.values.filter { it.artist == artistName }.sortedBy { it.title }

    override suspend fun loadSongsByAlbum(albumName: String): List<Song> =
        songs.values.filter { it.album == albumName }.sortedBy { it.title }

    override suspend fun loadSongsByGenre(genreName: String): List<Song> =
        songs.values.filter { it.genre == genreName }.sortedBy { it.title }

    override suspend fun loadAllOrderedByPinned(): List<Song> =
        songs.values.sortedWith(compareBy({ !it.isPinned }, { it.title }))

    override suspend fun hasSongs() = songs.isNotEmpty()
    override suspend fun preview(limit: Int) = loadAllOrderedByPinned().take(limit)
    override suspend fun underDirectory(prefix: String) = songs.values.filter { it.path.startsWith(prefix) }

    override suspend fun update(song: Song) {
        songs[song.id] = song
    }
}
