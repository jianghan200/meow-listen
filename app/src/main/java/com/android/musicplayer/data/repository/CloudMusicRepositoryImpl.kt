package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDirectoryPage
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.model.CloudSearchResult
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.BaiduXpanService
import com.android.musicplayer.data.source.remote.baidu.CloudPathPolicy
import com.android.musicplayer.data.source.remote.baidu.XpanFile
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

class CloudMusicRepositoryImpl(
    private val api: BaiduXpanService,
    private val accountManager: BaiduAccountManager,
    private val clock: () -> Long = System::currentTimeMillis
) : CloudMusicRepository {

    private data class CachedDlink(val url: String, val fetchedAt: Long)

    private val dlinkMutex = Mutex()
    private val dlinkCache = ConcurrentHashMap<String, CachedDlink>()

    override suspend fun listFolder(path: String, start: Int, limit: Int): CloudDirectoryPage {
        val connected = requireConnected()
        val authorized = requireAuthorizedPath(path, connected.authorizedPaths)
        val queryStart = start.coerceAtLeast(0)
        val queryLimit = limit.coerceIn(1, MAX_PAGE_SIZE)
        val response = withAuthRetry { token ->
            api.listFolder(token, authorized, queryStart, queryLimit)
        }
        val raw = response.list.orEmpty()
        val folders = raw.asSequence()
            .filter { it.isDir == 1 }
            .mapNotNull { it.toCloudFolder(authorized) }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.name, b.name) }
            .toList()
        val tracks = raw.asSequence()
            .filter { it.isDir != 1 }
            .mapNotNull { it.toCloudAudio(authorized) }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.fileName, b.fileName) }
            .toList()
        return CloudDirectoryPage(
            folders = folders,
            tracks = tracks,
            hasMore = raw.size >= queryLimit,
            nextStart = queryStart + raw.size
        )
    }

    override suspend fun listAllTracksInFolder(path: String): List<CloudAudio> {
        val seen = LinkedHashMap<Long, CloudAudio>()
        var start = 0
        var pages = 0
        while (pages < MAX_FOLDER_SCAN_PAGES) {
            val page = listFolder(path, start, FOLDER_SCAN_PAGE_SIZE)
            page.tracks.forEach { seen[it.fsId] = it }
            if (!page.hasMore) break
            start = page.nextStart
            pages++
        }
        return seen.values.sortedWith { a, b -> NaturalNameComparator.compare(a.fileName, b.fileName) }
    }

    override suspend fun listAllTracksRecursive(path: String): List<CloudAudio> {
        val connected = requireConnected()
        val root = requireAuthorizedPath(path, connected.authorizedPaths)
        val tracks = LinkedHashMap<Long, CloudAudio>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(root)
        var foldersVisited = 0
        var pagesFetched = 0
        while (queue.isNotEmpty() &&
            foldersVisited < MAX_RECURSIVE_FOLDERS &&
            pagesFetched < MAX_RECURSIVE_PAGES
        ) {
            val dir = queue.removeFirst()
            if (!visited.add(dir)) continue
            foldersVisited++
            var start = 0
            while (pagesFetched < MAX_RECURSIVE_PAGES) {
                val page = listFolder(dir, start, FOLDER_SCAN_PAGE_SIZE)
                pagesFetched++
                page.tracks.forEach { tracks[it.fsId] = it }
                page.folders.forEach { folder ->
                    if (folder.path !in visited) queue.add(folder.path)
                }
                if (!page.hasMore) break
                start = page.nextStart
            }
        }
        return tracks.values.sortedWith { a, b ->
            NaturalNameComparator.compare(a.path, b.path)
        }
    }

    override suspend fun search(
        key: String,
        dir: String,
        recursive: Boolean,
        foldersOnly: Boolean
    ): CloudSearchResult {
        val connected = requireConnected()
        val authorizedDir = requireAuthorizedPath(dir, connected.authorizedPaths)
        val query = key.trim()
        if (query.isEmpty()) return CloudSearchResult(emptyList(), emptyList(), false)
        val folders = LinkedHashMap<String, CloudFolder>()
        val tracks = LinkedHashMap<Long, CloudAudio>()
        var hasMore = false
        var page = 0
        while (page < MAX_SEARCH_PAGES) {
            val response = withAuthRetry { token ->
                api.searchFiles(
                    accessToken = token,
                    key = query,
                    dir = authorizedDir,
                    recursion = if (recursive) 1 else 0,
                    page = page,
                    num = SEARCH_PAGE_SIZE
                )
            }
            val raw = response.list.orEmpty()
            raw.forEach { file ->
                val rawPath = file.path ?: return@forEach
                val normalized = CloudPathPolicy.normalize(rawPath)
                if (!CloudPathPolicy.isWithin(normalized, connected.authorizedPaths)) return@forEach
                if (normalized == authorizedDir) return@forEach
                if (file.isDir == 1) {
                    file.toCloudFolderAny()?.let { folders[it.path] = it }
                } else if (!foldersOnly) {
                    file.toCloudAudioAny()?.let { tracks[it.fsId] = it }
                }
            }
            if (raw.size < SEARCH_PAGE_SIZE) {
                hasMore = false
                break
            }
            hasMore = true
            page++
        }
        return CloudSearchResult(
            folders = folders.values.sortedWith { a, b -> NaturalNameComparator.compare(a.name, b.name) },
            tracks = tracks.values.sortedWith { a, b -> NaturalNameComparator.compare(a.fileName, b.fileName) },
            hasMore = hasMore
        )
    }

    override suspend fun resolveStreamUrl(
        fsId: Long,
        remotePath: String,
        forceRefresh: Boolean
    ): String {
        val connected = requireConnected()
        // 播放/下载同样必须遵守目录授权边界，不能借旧的 fs_id 绕过用户当前的授权范围。
        requireAuthorizedPath(remotePath, connected.authorizedPaths)
        val sessionId = accountManager.currentSessionId()
            ?: throw CloudException(CloudFailureReason.NOT_CONNECTED)
        val cacheKey = "$sessionId:$fsId"
        val dlink = dlinkMutex.withLock {
            val cached = dlinkCache[cacheKey]
            if (!forceRefresh && cached != null && clock() - cached.fetchedAt < DLINK_TTL_MS) {
                cached.url
            } else {
                val metas = withAuthRetry { token -> api.fileMetas(token, listOf(fsId)) }
                val found = metas.firstOrNull { it.fsId == fsId }?.dlink?.takeIf { it.isNotBlank() }
                    ?: throw CloudException(
                        CloudFailureReason.NOT_FOUND,
                        apiMessage = "dlink_unavailable"
                    )
                if (dlinkCache.size >= MAX_DLINK_CACHE_ENTRIES) {
                    dlinkCache.clear()
                }
                dlinkCache[cacheKey] = CachedDlink(found, clock())
                found
            }
        }
        val token = accountManager.requireAccessToken()
        return appendAccessToken(dlink, token)
    }

    private suspend fun <T> withAuthRetry(block: suspend (String) -> T): T {
        val token = accountManager.requireAccessToken()
        try {
            return block(token)
        } catch (e: CloudException) {
            if (e.reason != CloudFailureReason.AUTH_REQUIRED) throw e
            // 本地 token 可能被服务端提前作废：强制刷新一次。若刷新失败并判定需要重新授权，
            // AccountManager 已经更新登录态；这里只透传错误。
            val refreshedToken = accountManager.requireAccessToken(forceRefresh = true)
            try {
                return block(refreshedToken)
            } catch (retryError: CloudException) {
                if (retryError.reason == CloudFailureReason.AUTH_REQUIRED) {
                    accountManager.markAuthRequired()
                }
                throw retryError
            }
        }
    }

    private fun requireConnected(): CloudAccountState.Connected =
        accountManager.state.value as? CloudAccountState.Connected
            ?: throw CloudException(CloudFailureReason.NOT_CONNECTED)

    private fun requireAuthorizedPath(path: String, roots: List<String>): String {
        val normalized = CloudPathPolicy.normalize(path)
        val normalizedRoots = CloudPathPolicy.normalizeRoots(roots)
        if (normalizedRoots.isEmpty() || !CloudPathPolicy.isWithin(normalized, normalizedRoots)) {
            throw CloudException(CloudFailureReason.PERMISSION, apiMessage = "path_not_authorized")
        }
        return normalized
    }

    private fun XpanFile.toCloudFolderAny(): CloudFolder? {
        val rawPath = path ?: return null
        val normalizedPath = CloudPathPolicy.normalize(rawPath)
        if (!CloudPathPolicy.isValid(normalizedPath)) return null
        val name = fileName?.takeIf { it.isNotBlank() }
            ?: normalizedPath.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: return null
        return CloudFolder(name = name, path = normalizedPath, fsId = fsId.takeIf { it > 0L })
    }

    private fun XpanFile.toCloudAudioAny(): CloudAudio? {
        if (fsId <= 0L) return null
        val rawPath = path ?: return null
        val normalizedPath = CloudPathPolicy.normalize(rawPath)
        if (!CloudPathPolicy.isValid(normalizedPath)) return null
        if (category == 1) return null
        val name = fileName?.takeIf { it.isNotBlank() }
            ?: normalizedPath.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: return null
        val format = AudioFormats.infoForFileName(name) ?: return null
        return CloudAudio(
            fsId = fsId,
            fileName = name,
            path = normalizedPath,
            title = AudioFormats.titleForFileName(name),
            sizeBytes = size.coerceAtLeast(0L),
            mimeType = format.mimeType,
            formatLabel = format.label,
            modifiedAtSeconds = serverMtime
        )
    }

    private fun XpanFile.toCloudFolder(parentPath: String): CloudFolder? {
        val rawPath = path ?: return null
        val normalizedPath = CloudPathPolicy.normalize(rawPath)
        if (!isDirectChild(normalizedPath, parentPath)) return null
        val name = fileName?.takeIf { it.isNotBlank() }
            ?: normalizedPath.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: return null
        return CloudFolder(name = name, path = normalizedPath, fsId = fsId.takeIf { it > 0L })
    }

    private fun XpanFile.toCloudAudio(parentPath: String): CloudAudio? {
        if (fsId <= 0L) return null
        val rawPath = path ?: return null
        val normalizedPath = CloudPathPolicy.normalize(rawPath)
        if (!isDirectChild(normalizedPath, parentPath)) return null
        // 百度文件分类：1 为视频。跳过 .mp4 视频，避免把视频误当音乐加入队列。
        if (category == 1) return null
        val name = fileName?.takeIf { it.isNotBlank() }
            ?: normalizedPath.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: return null
        val format = AudioFormats.infoForFileName(name) ?: return null
        return CloudAudio(
            fsId = fsId,
            fileName = name,
            path = normalizedPath,
            title = AudioFormats.titleForFileName(name),
            sizeBytes = size.coerceAtLeast(0L),
            mimeType = format.mimeType,
            formatLabel = format.label,
            modifiedAtSeconds = serverMtime
        )
    }

    private fun isDirectChild(normalizedPath: String, parentPath: String): Boolean {
        if (!CloudPathPolicy.isValid(normalizedPath)) return false
        val prefix = "${parentPath.trimEnd('/')}/"
        if (!normalizedPath.startsWith(prefix)) return false
        val remainder = normalizedPath.removePrefix(prefix)
        return remainder.isNotEmpty() && '/' !in remainder
    }

    private fun appendAccessToken(dlink: String, accessToken: String): String {
        val parsed = dlink.toHttpUrlOrNull()
            ?: throw CloudException(CloudFailureReason.NOT_FOUND, apiMessage = "invalid_dlink")
        // access_token 会附加到直链查询串，发布版禁止把凭据交给明文 HTTP 直链。
        if (!parsed.isHttps) {
            throw CloudException(CloudFailureReason.SERVER, apiMessage = "insecure_dlink")
        }
        val url = parsed.newBuilder()
            .setQueryParameter("access_token", accessToken)
            .build()
            .toString()
        return url
    }

    companion object {
        const val MAX_PAGE_SIZE = 1000
        private const val FOLDER_SCAN_PAGE_SIZE = 500
        private const val MAX_FOLDER_SCAN_PAGES = 40
        private const val MAX_RECURSIVE_FOLDERS = 2_000
        private const val MAX_RECURSIVE_PAGES = 400
        private const val SEARCH_PAGE_SIZE = 100
        private const val MAX_SEARCH_PAGES = 5
        private const val DLINK_TTL_MS = 6L * 60L * 60L * 1000L
        private const val MAX_DLINK_CACHE_ENTRIES = 512
    }
}
