package com.android.musicplayer.data.source.remote.baidu

import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import kotlinx.coroutines.CompletableDeferred
import java.util.ArrayDeque

class InMemorySecretStore : SecureSecretStore {
    val values = mutableMapOf<String, String>()
    var failWrites = false

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String): Boolean {
        if (failWrites) return false
        values[key] = value
        return true
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

class FakeBackendGateway : BaiduBackendGateway {
    override var isConfigured: Boolean = true
    var createCalls = 0
    var fetchCalls = 0
    var refreshCalls = 0
    var deleteCalls = 0
    var lastSecretHash: String? = null
    var nextSessionId = "session-1"
    var createError: Throwable? = null
    var fetchError: Throwable? = null
    var refreshError: Throwable? = null
    var deleteError: Throwable? = null
    var refreshGate: CompletableDeferred<Unit>? = null
    var refreshQueue: ArrayDeque<Result<BackendTokenPayload>> = ArrayDeque()

    var tokenPayload = BackendTokenPayload(
        accessToken = "access-1",
        expiresAt = Long.MAX_VALUE / 2,
        scope = "read",
        authorizedPaths = listOf("/音乐"),
        profile = BackendProfile(name = "小橘", avatarUrl = "https://example.com/a.png")
    )

    var refreshPayload = BackendTokenPayload(
        accessToken = "access-2",
        expiresAt = Long.MAX_VALUE / 2,
        scope = "read",
        authorizedPaths = listOf("/音乐"),
        profile = BackendProfile(name = "小橘", avatarUrl = "https://example.com/a.png")
    )

    override suspend fun createSession(secretHash: String): BackendSessionLaunch {
        createCalls++
        lastSecretHash = secretHash
        createError?.let { throw it }
        return BackendSessionLaunch(nextSessionId, "https://api.example.test/oauth/baidu/start?session=$nextSessionId")
    }

    override suspend fun fetchToken(sessionId: String, sessionSecret: String): BackendTokenPayload {
        fetchCalls++
        fetchError?.let { throw it }
        return tokenPayload
    }

    override suspend fun refreshToken(sessionId: String, sessionSecret: String): BackendTokenPayload {
        refreshCalls++
        refreshGate?.await()
        if (refreshQueue.isNotEmpty()) return refreshQueue.removeFirst().getOrThrow()
        refreshError?.let { throw it }
        return refreshPayload
    }

    override suspend fun deleteSession(sessionId: String, sessionSecret: String) {
        deleteCalls++
        deleteError?.let { throw it }
    }
}

class FakeXpanService : BaiduXpanService {
    var listHandler: suspend (String, String, Int, Int) -> XpanListResponse = { _, _, _, _ ->
        XpanListResponse(errno = 0, list = emptyList())
    }
    var metaHandler: suspend (String, List<Long>) -> List<XpanFile> = { _, _ -> emptyList() }
    var searchHandler: suspend (String, String, String, Int, Int, Int) -> XpanListResponse =
        { _, _, _, _, _, _ -> XpanListResponse(errno = 0, list = emptyList()) }
    var streamingHandler: suspend (String, String, String, String?) -> XpanStreamingResult = { _, _, _, _ ->
        XpanStreamingResult(
            playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nhttps://cdn.example/seg.ts\n#EXT-X-ENDLIST\n",
            requestUrl = "https://pan.baidu.com/rest/2.0/xpan/file?access_token=test-token&method=streaming"
        )
    }
    val listCalls = mutableListOf<ListCall>()
    val metaCalls = mutableListOf<Pair<String, List<Long>>>()
    val searchCalls = mutableListOf<SearchCall>()
    val streamingCalls = mutableListOf<Triple<String, String, String>>()

    override suspend fun listFolder(accessToken: String, dir: String, start: Int, limit: Int): XpanListResponse {
        listCalls += ListCall(accessToken, dir, start, limit)
        return listHandler(accessToken, dir, start, limit)
    }

    override suspend fun fileMetas(accessToken: String, fsIds: List<Long>): List<XpanFile> {
        metaCalls += accessToken to fsIds
        return metaHandler(accessToken, fsIds)
    }

    override suspend fun searchFiles(
        accessToken: String,
        key: String,
        dir: String,
        recursion: Int,
        page: Int,
        num: Int
    ): XpanListResponse {
        searchCalls += SearchCall(accessToken, key, dir, recursion, page, num)
        return searchHandler(accessToken, key, dir, recursion, page, num)
    }

    override suspend fun streaming(
        accessToken: String,
        path: String,
        transcodeType: String,
        adToken: String?
    ): XpanStreamingResult {
        streamingCalls += Triple(accessToken, path, transcodeType)
        return streamingHandler(accessToken, path, transcodeType, adToken)
    }

    data class ListCall(val token: String, val dir: String, val start: Int, val limit: Int)
    data class SearchCall(
        val token: String,
        val key: String,
        val dir: String,
        val recursion: Int,
        val page: Int,
        val num: Int
    )
}

fun xpanFolder(fsId: Long, path: String, name: String): XpanFile =
    XpanFile(fsId = fsId, path = path, fileName = name, isDir = 1)

fun xpanAudio(
    fsId: Long,
    path: String,
    name: String,
    size: Long = 1024,
    mtime: Long = 1_700_000_000
): XpanFile = XpanFile(
    fsId = fsId,
    path = path,
    fileName = name,
    size = size,
    isDir = 0,
    category = 2,
    serverMtime = mtime
)

fun authFailure(reason: CloudFailureReason = CloudFailureReason.AUTH_REQUIRED): CloudException =
    CloudException(reason, apiMessage = "test_auth_failure")
