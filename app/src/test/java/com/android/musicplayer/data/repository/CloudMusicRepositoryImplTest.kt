package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.source.remote.baidu.BackendTokenPayload
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.FakeBackendGateway
import com.android.musicplayer.data.source.remote.baidu.FakeXpanService
import com.android.musicplayer.data.source.remote.baidu.InMemorySecretStore
import com.android.musicplayer.data.source.remote.baidu.XpanFile
import com.android.musicplayer.data.source.remote.baidu.XpanListResponse
import com.android.musicplayer.data.source.remote.baidu.xpanAudio
import com.android.musicplayer.data.source.remote.baidu.xpanFolder
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class CloudMusicRepositoryImplTest {

    private val backend = FakeBackendGateway()
    private val store = InMemorySecretStore()
    private val xpan = FakeXpanService()
    private val now = AtomicLong(1_000_000L)

    private lateinit var accountManager: BaiduAccountManager
    private lateinit var repository: CloudMusicRepositoryImpl

    @Before
    fun setUp() = runBlocking {
        backend.tokenPayload = backend.tokenPayload.copy(
            accessToken = "access-1",
            expiresAt = Long.MAX_VALUE / 2,
            authorizedPaths = listOf("/音乐")
        )
        backend.refreshPayload = backend.refreshPayload.copy(
            accessToken = "access-2",
            expiresAt = Long.MAX_VALUE / 2,
            authorizedPaths = listOf("/音乐")
        )
        accountManager = BaiduAccountManager(backend, store) { now.get() }
        accountManager.beginLogin()
        accountManager.onOAuthResult("success", null)
        repository = CloudMusicRepositoryImpl(xpan, accountManager) { now.get() }
    }

    @Test
    fun listFolder_filtersUnsupportedFiles_sortsAndDoesNotEscapeAuthorization() = runBlocking {
        xpan.listHandler = { _, _, _, _ ->
            XpanListResponse(
                errno = 0,
                list = listOf(
                    xpanFolder(1, "/音乐/周杰伦", "周杰伦"),
                    xpanFolder(2, "/音乐/儿歌", "儿歌"),
                    xpanFolder(3, "/秘密/越权目录", "越权目录"),
                    xpanAudio(202, "/音乐/02 - B.mp3", "02 - B.mp3", size = 4096),
                    xpanAudio(201, "/音乐/01 - A.flac", "01 - A.flac", size = 8192),
                    XpanFile(fsId = 301, path = "/音乐/readme.txt", fileName = "readme.txt", size = 10, isDir = 0, category = 4),
                    XpanFile(fsId = 302, path = "/音乐/cover.jpg", fileName = "cover.jpg", size = 10, isDir = 0, category = 3),
                    XpanFile(fsId = 303, path = "/音乐/readme", fileName = "readme", size = 10, isDir = 0, category = 4),
                    xpanAudio(203, "/音乐/../evil.mp3", "evil.mp3"),
                    XpanFile(fsId = 304, path = "/其他/out.mp3", fileName = "out.mp3", size = 10, isDir = 0, category = 2)
                )
            )
        }

        val page = repository.listFolder("/音乐/", 0, 9)

        assertEquals(listOf("儿歌", "周杰伦"), page.folders.map { it.name })
        assertEquals(listOf(201L, 202L), page.tracks.map { it.fsId })
        assertEquals("01 - A", page.tracks.first().title)
        assertEquals("FLAC", page.tracks.first().formatLabel)
        assertTrue(page.hasMore)
        assertEquals(10, page.nextStart)
        val call = xpan.listCalls.single()
        assertEquals("access-1", call.token)
        assertEquals("/音乐", call.dir)
        assertEquals(0, call.start)
        assertEquals(9, call.limit)
    }

    @Test
    fun listFolder_rejectsPathsOutsideAuthorizedRootsOrWithTraversal() = runBlocking {
        assertPermission { repository.listFolder("/秘密", 0, 10) }
        assertPermission { repository.listFolder("/音乐/../秘密", 0, 10) }
        assertPermission { repository.listFolder("/音乐/./秘密", 0, 10) }
        assertTrue(xpan.listCalls.isEmpty())
    }

    @Test
    fun listFolder_skipsVideoMp4WhileKeepingAudioMp4() = runBlocking {
        xpan.listHandler = { _, _, _, _ ->
            XpanListResponse(
                errno = 0,
                list = listOf(
                    XpanFile(fsId = 1, path = "/音乐/movie.mp4", fileName = "movie.mp4", size = 10, isDir = 0, category = 1),
                    XpanFile(fsId = 2, path = "/音乐/audio.m4a", fileName = "audio.m4a", size = 10, isDir = 0, category = 2),
                    XpanFile(fsId = 3, path = "/音乐/audio.mp4", fileName = "audio.mp4", size = 10, isDir = 0, category = 2)
                )
            )
        }
        val page = repository.listFolder("/音乐", 0, 10)
        assertEquals(listOf(2L, 3L), page.tracks.map { it.fsId })
    }

    @Test
    fun listFolder_reportsNoMoreWhenServerReturnsShortPage() = runBlocking {
        xpan.listHandler = { _, _, _, _ ->
            XpanListResponse(errno = 0, list = listOf(xpanAudio(1, "/音乐/a.mp3", "a.mp3")))
        }
        val page = repository.listFolder("/音乐", 0, 20)
        assertFalse(page.hasMore)
        assertEquals(1, page.nextStart)
    }

    @Test
    fun listFolder_skipsFoldersOutsideCurrentFolderOrWithTraversal() = runBlocking {
        xpan.listHandler = { _, _, _, _ ->
            XpanListResponse(
                errno = 0,
                list = listOf(
                    xpanFolder(1, "/音乐/正常", "正常"),
                    xpanFolder(2, "/秘密/越权", "越权"),
                    xpanFolder(3, "/音乐/../越权", "越权"),
                    xpanFolder(4, "/音乐/正常/嵌套", "嵌套")
                )
            )
        }
        val page = repository.listFolder("/音乐", 0, 10)
        assertEquals(listOf("正常"), page.folders.map { it.name })
    }

    @Test
    fun resolveStreamUrl_rejectsInsecureHttpDlink() = runBlocking {
        xpan.metaHandler = { _, fsIds ->
            listOf(XpanFile(fsId = fsIds.single(), dlink = "http://d.pcs.baidu.com/file/a?sign=xyz"))
        }
        assertCloudFailure(CloudFailureReason.SERVER) {
            repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        }
    }

    @Test
    fun listAllTracksInFolder_paginatesAndSortsNaturally() = runBlocking {
        xpan.listHandler = { _, _, start, limit ->
            if (start == 0) {
                XpanListResponse(
                    errno = 0,
                    list = (0 until 500).map { index ->
                        xpanAudio(1000L + index, "/音乐/track-$index.mp3", "track-$index.mp3")
                    }
                )
            } else {
                XpanListResponse(
                    errno = 0,
                    list = listOf(
                        xpanAudio(9002, "/音乐/track-9002.mp3", "track-9002.mp3"),
                        xpanAudio(9001, "/音乐/track-9001.mp3", "track-9001.mp3")
                    )
                )
            }
        }

        val tracks = repository.listAllTracksInFolder("/音乐")

        assertEquals(502, tracks.size)
        assertEquals(2, xpan.listCalls.size)
        assertEquals(0, xpan.listCalls[0].start)
        assertEquals(500, xpan.listCalls[1].start)
        assertEquals("track-0.mp3", tracks.first().fileName)
    }

    @Test
    fun listAllTracksInFolder_requiresConnectedSession() = runBlocking {
        accountManager.logout()
        assertCloudFailure(CloudFailureReason.NOT_CONNECTED) {
            repository.listAllTracksInFolder("/音乐")
        }
    }

    @Test
    fun resolveStreamUrl_buildsSignedUrlCachesAndRefreshesOnDemand() = runBlocking {
        xpan.metaHandler = { _, fsIds ->
            listOf(XpanFile(fsId = fsIds.single(), dlink = "https://d.pcs.baidu.com/file/a?sign=xyz"))
        }

        val first = repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        val firstUrl = first.toHttpUrl()
        assertEquals("d.pcs.baidu.com", firstUrl.host)
        assertEquals("xyz", firstUrl.queryParameter("sign"))
        assertEquals("access-1", firstUrl.queryParameter("access_token"))
        assertEquals(listOf(201L to "access-1"), xpan.metaCalls.single().second.zip(listOf("access-1")))
        assertEquals(1, xpan.metaCalls.size)

        // 缓存命中且不触发额外 filemetas。
        repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        assertEquals(1, xpan.metaCalls.size)

        // forceRefresh 强制绕过缓存。
        repository.resolveStreamUrl(201, "/音乐/01 - A.flac", forceRefresh = true)
        assertEquals(2, xpan.metaCalls.size)

        // 6 小时 TTL 后重新取直链。
        now.addAndGet(6L * 60 * 60 * 1000 + 1)
        repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        assertEquals(3, xpan.metaCalls.size)
    }

    @Test
    fun resolveStreamUrl_rejectsUnauthorizedPathEvenWithValidFsId() = runBlocking {
        xpan.metaHandler = { _, _ -> listOf(XpanFile(fsId = 201, dlink = "https://d.pcs.baidu.com/file/a?sign=x")) }
        assertPermission { repository.resolveStreamUrl(201, "/秘密/01 - A.flac") }
        assertPermission { repository.resolveStreamUrl(201, "/音乐/../秘密/01 - A.flac") }
        assertTrue(xpan.metaCalls.isEmpty())
    }

    @Test
    fun resolveStreamUrl_missingDlinkIsNotFound() = runBlocking {
        xpan.metaHandler = { _, _ -> listOf(XpanFile(fsId = 999, dlink = null)) }
        assertCloudFailure(CloudFailureReason.NOT_FOUND) {
            repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        }
    }

    @Test
    fun resolveStreamUrl_retriesOnceAfterAuthErrorAndUsesRefreshedToken() = runBlocking {
        var calls = 0
        xpan.metaHandler = { _, fsIds ->
            calls++
            if (calls == 1) {
                throw CloudException(CloudFailureReason.AUTH_REQUIRED, apiErrno = 20016, apiMessage = "xpan_errno_20016")
            }
            listOf(XpanFile(fsId = fsIds.single(), dlink = "https://d.pcs.baidu.com/file/a?sign=xyz"))
        }

        val url = repository.resolveStreamUrl(201, "/音乐/01 - A.flac")

        assertEquals("access-2", url.toHttpUrl().queryParameter("access_token"))
        assertEquals(1, backend.refreshCalls)
        assertEquals(2, xpan.metaCalls.size)
        assertEquals("access-1", xpan.metaCalls[0].first)
        assertEquals("access-2", xpan.metaCalls[1].first)
        assertTrue(accountManager.state.value is CloudAccountState.Connected)
    }

    @Test
    fun resolveStreamUrl_marksAuthRequiredIfRefreshedTokenStillRejected() = runBlocking {
        xpan.listHandler = { _, _, _, _ -> XpanListResponse(errno = 0, list = emptyList()) }
        xpan.metaHandler = { _, _ ->
            throw CloudException(CloudFailureReason.AUTH_REQUIRED, apiErrno = 20017, apiMessage = "xpan_errno_20017")
        }

        try {
            repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
            fail("expected CloudException")
        } catch (e: CloudException) {
            assertEquals(CloudFailureReason.AUTH_REQUIRED, e.reason)
        }

        val state = accountManager.state.value as CloudAccountState.Disconnected
        assertEquals(CloudFailureReason.AUTH_REQUIRED, state.failure)
        assertTrue(store.values.isEmpty())
        assertEquals(2, xpan.metaCalls.size)
    }

    @Test
    fun dlinkCache_isScopedToConnectedSession() = runBlocking {
        xpan.metaHandler = { _, fsIds ->
            listOf(XpanFile(fsId = fsIds.single(), dlink = "https://d.pcs.baidu.com/file/a?sign=xyz"))
        }
        repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        assertEquals(1, xpan.metaCalls.size)

        accountManager.logout()
        backend.nextSessionId = "session-2"
        backend.tokenPayload = backend.tokenPayload.copy(accessToken = "access-other-user")
        accountManager.beginLogin()
        accountManager.onOAuthResult("success", null)

        val url = repository.resolveStreamUrl(201, "/音乐/01 - A.flac")
        assertEquals(2, xpan.metaCalls.size)
        assertEquals("access-other-user", url.toHttpUrl().queryParameter("access_token"))
    }

    @Test
    fun apiListCall_retriesAfterAuthError() = runBlocking {
        var calls = 0
        xpan.listHandler = { token, _, _, _ ->
            calls++
            if (calls == 1) {
                throw CloudException(CloudFailureReason.AUTH_REQUIRED, apiErrno = 20016)
            }
            assertEquals("access-2", token)
            XpanListResponse(errno = 0, list = listOf(xpanAudio(1, "/音乐/a.mp3", "a.mp3")))
        }

        val page = repository.listFolder("/音乐", 0, 10)
        assertEquals(1, page.tracks.size)
        assertEquals(1, backend.refreshCalls)
        assertEquals(2, xpan.listCalls.size)
    }

    @Test
    fun listAllTracksRecursive_walksSubfoldersAndCollectsAllTracks() = runBlocking {
        xpan.listHandler = { _, dir, _, _ ->
            when (dir) {
                "/音乐" -> XpanListResponse(
                    errno = 0,
                    list = listOf(
                        xpanFolder(10, "/音乐/英文", "英文"),
                        xpanAudio(101, "/音乐/中文儿歌.mp3", "中文儿歌.mp3", size = 100)
                    )
                )
                "/音乐/英文" -> XpanListResponse(
                    errno = 0,
                    list = listOf(
                        xpanFolder(11, "/音乐/英文/国学", "国学"),
                        xpanAudio(102, "/音乐/英文/abc.mp3", "abc.mp3", size = 200)
                    )
                )
                "/音乐/英文/国学" -> XpanListResponse(
                    errno = 0,
                    list = listOf(xpanAudio(103, "/音乐/英文/国学/三字经.mp3", "三字经.mp3", size = 300))
                )
                else -> XpanListResponse(errno = 0, list = emptyList())
            }
        }

        val tracks = repository.listAllTracksRecursive("/音乐")

        assertEquals(setOf(101L, 102L, 103L), tracks.map { it.fsId }.toSet())
        assertEquals(setOf("/音乐", "/音乐/英文", "/音乐/英文/国学"), xpan.listCalls.map { it.dir }.toSet())
    }

    @Test
    fun search_passesScopeAndRecursion_andFiltersFoldersOnlyAndUnauthorizedResults() = runBlocking {
        xpan.searchHandler = { _, _, _, _, _, _ ->
            XpanListResponse(
                errno = 0,
                list = listOf(
                    xpanFolder(20, "/音乐/英文/国学", "国学"),
                    xpanAudio(201, "/音乐/英文/国学/弟子规.mp3", "弟子规.mp3", size = 300),
                    xpanAudio(202, "/秘密/越权.mp3", "越权.mp3", size = 300),
                    XpanFile(fsId = 203, path = "/音乐/英文/readme.txt", fileName = "readme.txt", size = 10, isDir = 0, category = 4)
                )
            )
        }

        val foldersOnly = repository.search("国学", "/音乐/英文", recursive = true, foldersOnly = true)

        assertTrue(foldersOnly.tracks.isEmpty())
        assertEquals(listOf("/音乐/英文/国学"), foldersOnly.folders.map { it.path })
        val call = xpan.searchCalls.single()
        assertEquals("国学", call.key)
        assertEquals("/音乐/英文", call.dir)
        assertEquals(1, call.recursion)
        assertEquals("access-1", call.token)

        val all = repository.search("国学", "/音乐/英文", recursive = false, foldersOnly = false)
        assertEquals(listOf("/音乐/英文/国学"), all.folders.map { it.path })
        assertEquals(listOf(201L), all.tracks.map { it.fsId })
        assertEquals(0, xpan.searchCalls.last().recursion)
    }

    @Test
    fun search_rejectsUnauthorizedDirectoryWithoutNetworkCall() = runBlocking {
        assertPermission {
            repository.search("国学", "/秘密", recursive = true, foldersOnly = false)
        }
        assertTrue(xpan.searchCalls.isEmpty())
    }

    @Test
    fun listFiles_returnsFoldersAndAllFileTypesWithinTheAuthorizedFolder() = runBlocking {
        xpan.listHandler = { _, _, _, _ ->
            XpanListResponse(
                errno = 0,
                list = listOf(
                    xpanFolder(1, "/音乐/学习/动画", "动画"),
                    xpanFolder(2, "/秘密/越权", "越权"),
                    XpanFile(fsId = 301, path = "/音乐/学习/Peppa.mp4", fileName = "Peppa.mp4", size = 2048, isDir = 0, category = 1, serverMtime = 123),
                    XpanFile(fsId = 302, path = "/音乐/学习/Peppa.srt", fileName = "Peppa.srt", size = 512, isDir = 0, category = 4, serverMtime = 124),
                    xpanAudio(303, "/音乐/学习/song.mp3", "song.mp3"),
                    XpanFile(fsId = 304, path = "/音乐/学习/../越权/x.mp4", fileName = "x.mp4", size = 1, isDir = 0, category = 1),
                    XpanFile(fsId = 305, path = "/其他/out.mp4", fileName = "out.mp4", size = 1, isDir = 0, category = 1)
                )
            )
        }

        val page = repository.listFiles("/音乐/学习", 0, 10)

        assertEquals(listOf("动画"), page.folders.map { it.name })
        assertEquals(listOf("Peppa.mp4", "Peppa.srt", "song.mp3"), page.files.map { it.fileName })
        assertEquals(listOf(301L, 302L, 303L), page.files.map { it.fsId })
        assertEquals("/音乐/学习/Peppa.mp4", page.files.first().path)
        assertEquals(1, page.files.first().category)
        assertEquals(7, page.nextStart)
        assertFalse(page.hasMore)
        assertPermission { repository.listFiles("/秘密", 0, 10) }
    }

    @Test
    fun readFileBytes_downloadsSignedDlinkWithUserAgentAndEnforcesLimit() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val body = "1\n00:00:00,000 --> 00:00:02,000\nHello!\n"
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            server.enqueue(MockResponse().setResponseCode(200).setBody("0123456789"))
            xpan.metaHandler = { _, _ ->
                listOf(XpanFile(fsId = 301, dlink = "https://d.pcs.baidu.com/file/sub.srt?sign=xyz"))
            }
            val downloader = CloudMusicRepositoryImpl(
                api = xpan,
                accountManager = accountManager,
                fileHttpClient = redirectingClient(server),
                clock = { now.get() }
            )

            val bytes = downloader.readFileBytes(301, "/音乐/sub.srt", 4096L)
            assertEquals(body, bytes.toString(Charsets.UTF_8))
            val request = server.takeRequest()
            assertEquals("/file/sub.srt", request.requestUrl?.encodedPath)
            assertEquals("xyz", request.requestUrl?.queryParameter("sign"))
            assertEquals("access-1", request.requestUrl?.queryParameter("access_token"))
            assertEquals("pan.baidu.com", request.getHeader("User-Agent"))

            val tooLarge = runCatching {
                downloader.readFileBytes(301, "/音乐/sub.srt", 4L)
            }.exceptionOrNull() as CloudException
            assertEquals("file_too_large", tooLarge.apiMessage)
            assertEquals(2, server.requestCount)

            assertPermission { downloader.readFileBytes(301, "/秘密/sub.srt", 4L) }
            assertEquals(2, server.requestCount)
            assertEquals(1, xpan.metaCalls.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun readFileBytes_refreshesDlinkOnceAfterHttp401() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            xpan.metaHandler = { _, _ ->
                listOf(XpanFile(fsId = 301, dlink = "https://d.pcs.baidu.com/file/sub.srt?sign=1"))
            }
            val downloader = CloudMusicRepositoryImpl(
                api = xpan,
                accountManager = accountManager,
                fileHttpClient = redirectingClient(server),
                clock = { now.get() }
            )

            val bytes = downloader.readFileBytes(301, "/音乐/sub.srt", 16L)

            assertEquals("ok", bytes.toString(Charsets.UTF_8))
            assertEquals(2, xpan.metaCalls.size)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resolveHlsPlaylist_requestsQualityAndPollsUntilEndList() = runBlocking {
        var calls = 0
        xpan.streamingHandler = { _, _, _, _ ->
            calls++
            val body = if (calls < 2) {
                "#EXTM3U\n#EXTINF:4,\nseg1.ts\n"
            } else {
                "#EXTM3U\n#EXTINF:4,\nseg1.ts\n#EXT-X-ENDLIST\n"
            }
            com.android.musicplayer.data.source.remote.baidu.XpanStreamingResult(
                playlist = body,
                requestUrl = "https://pan.baidu.com/rest/2.0/xpan/file?access_token=access-1&method=streaming"
            )
        }

        val playlist = repository.resolveHlsPlaylist(501, "/音乐/动画.mp4", "M3U8_AUTO_720")

        assertEquals(2, calls)
        assertEquals(2, xpan.streamingCalls.size)
        assertTrue(xpan.streamingCalls.all { it.third == "M3U8_AUTO_720" })
        assertEquals("access-1", xpan.streamingCalls.first().first)
        assertTrue(playlist.content.contains("#EXT-X-ENDLIST"))
    }

    @Test
    fun resolveHlsPlaylist_handlesAdTokenChallenge() = runBlocking {
        var calls = 0
        var retriedAdToken: String? = null
        xpan.streamingHandler = { _, _, _, adToken ->
            calls++
            if (calls == 1) {
                com.android.musicplayer.data.source.remote.baidu.XpanStreamingResult(
                    playlist = "",
                    requestUrl = "https://pan.baidu.com/rest/2.0/xpan/file?method=streaming",
                    errno = 133,
                    adToken = "ad-token",
                    adTimeSeconds = 8,
                    waitSeconds = 0
                )
            } else {
                retriedAdToken = adToken
                com.android.musicplayer.data.source.remote.baidu.XpanStreamingResult(
                    playlist = "#EXTM3U\n#EXTINF:4,\nseg1.ts\n#EXT-X-ENDLIST\n",
                    requestUrl = "https://pan.baidu.com/rest/2.0/xpan/file?method=streaming"
                )
            }
        }

        val playlist = repository.resolveHlsPlaylist(502, "/音乐/动画.mp4", "M3U8_AUTO_480")

        assertEquals(2, calls)
        assertEquals("ad-token", retriedAdToken)
        assertTrue(playlist.content.contains("#EXT-X-ENDLIST"))
    }

    private fun redirectingClient(server: MockWebServer): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val rewritten = request.url.newBuilder()
                .scheme("http")
                .host(server.hostName)
                .port(server.port)
                .build()
            chain.proceed(request.newBuilder().url(rewritten).build())
        }.build()

    private suspend fun assertPermission(block: suspend () -> Unit) {
        assertCloudFailure(CloudFailureReason.PERMISSION, block)
    }

    private suspend fun assertCloudFailure(reason: CloudFailureReason, block: suspend () -> Unit) {
        try {
            block()
            fail("expected CloudException($reason)")
        } catch (e: CloudException) {
            assertEquals(reason, e.reason)
        }
    }
}
