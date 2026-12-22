package com.android.musicplayer.download

import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.data.model.CloudDownloadState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.CloudDownloadDao
import com.android.musicplayer.data.source.local.dao.SongDao
import com.android.musicplayer.data.source.remote.baidu.BaiduCloudApiClient
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.utils.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class DownloadWaitReason { WIFI, NETWORK }

sealed interface DownloadForegroundState {
    data object Idle : DownloadForegroundState
    data object Preparing : DownloadForegroundState
    data class Active(
        val title: String,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val waitingReason: DownloadWaitReason? = null
    ) : DownloadForegroundState
}

/**
 * 离线下载的唯一调度者：
 * - Room 是任务状态的唯一持久化来源，Service 只负责前台通知和保活。
 * - 所有网络/文件操作都在 IO 线程执行；进度节流写库，避免 200ms 级别刷库。
 * - 暂停全部会取消当前连接并保留 .part 文件；恢复后通过 Range 续传。
 */
class CloudDownloadManager(
    private val dao: CloudDownloadDao,
    private val storage: CloudDownloadStorage,
    private val repository: CloudMusicRepository,
    private val httpClient: OkHttpClient,
    private val networkGate: DownloadNetworkGate,
    private val serviceLauncher: DownloadServiceLauncher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val songDao: SongDao? = null,
    private val autoAddToLibrary: () -> Boolean = { true }
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerLock = Any()
    private val controlMutex = Mutex()
    private var workerRunning = false
    private var workerJob: Job? = null
    private val workGeneration = AtomicLong(0)
    @Volatile
    private var pauseAllRequested = false
    private val cancelRequested: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    @Volatile
    private var activeSongId: String? = null
    @Volatile
    private var activeCall: okhttp3.Call? = null

    private val _foregroundState = MutableStateFlow<DownloadForegroundState>(DownloadForegroundState.Idle)
    val foregroundState: StateFlow<DownloadForegroundState> = _foregroundState.asStateFlow()

    /**
     * 应用回到前台时调用：修复上次进程被杀留下的中断状态、清理已丢失文件的完成记录，
     * 并在有未暂停任务时恢复下载服务。若当前已有活跃 Worker，则不碰它正在写的任务。
     */
    suspend fun reconcileOnAppOpen() {
        controlMutex.withLock {
            if (workerRunning) return
            val all = dao.loadAll()
            val validPartFsIds = mutableSetOf<Long>()
            for (item in all) {
                when (item.state) {
                    CloudDownloadState.COMPLETED -> {
                        val file = storage.fileFor(item)
                        val valid = file.exists() && file.length() > 0L &&
                            (item.downloadedBytes <= 0L || file.length() == item.downloadedBytes)
                        if (!valid) {
                            dao.delete(item.songId)
                            storage.deleteAllFiles(item)
                        } else {
                            syncCompletedToLibrary(item)
                        }
                    }
                    else -> validPartFsIds += item.fsId
                }
            }
            storage.cleanupOrphanParts(validPartFsIds)
            dao.resetInterrupted(clock())
            if (!pauseAllRequested && dao.nextQueued() != null) {
                signalWorkAndStartService()
            } else if (dao.nextQueued() == null) {
                _foregroundState.value = DownloadForegroundState.Idle
            }
        }
    }

    /**
     * 从“网盘文件”加入新下载。已完成、排队中或下载中的任务会被跳过；
     * 已暂停或失败的同名任务会重新排队。返回实际新增/重新排队的数量。
     */
    suspend fun enqueue(tracks: List<CloudAudio>): Int {
        if (tracks.isEmpty()) return 0
        val now = clock()
        var queued = 0
        for (track in tracks) {
            val songId = Song.cloudSongId(track.fsId)
            val existing = dao.find(songId)
            if (existing == null) {
                val entity = CloudDownload(
                    songId = songId,
                    fsId = track.fsId,
                    remotePath = track.path,
                    title = track.title,
                    mimeType = track.mimeType,
                    sizeBytes = track.sizeBytes,
                    fileName = storage.fileNameFor(track.fileName, track.fsId),
                    state = CloudDownloadState.QUEUED,
                    createdAt = now,
                    updatedAt = now
                )
                if (dao.insertIfAbsent(entity) != -1L) queued++
            } else {
                val finalFile = storage.fileFor(existing)
                val completedButMissing = existing.state == CloudDownloadState.COMPLETED &&
                    (!finalFile.exists() || (existing.downloadedBytes > 0L && finalFile.length() != existing.downloadedBytes))
                if (completedButMissing) {
                    storage.deleteAllFiles(existing)
                    val reset = existing.copy(
                        title = track.title,
                        sizeBytes = track.sizeBytes,
                        state = CloudDownloadState.QUEUED,
                        errorReason = null,
                        downloadedBytes = 0L,
                        updatedAt = now,
                        completedAt = null
                    )
                    if (dao.update(reset) != 0) queued++
                } else if (existing.state == CloudDownloadState.PAUSED || existing.state == CloudDownloadState.FAILED) {
                    val requeued = existing.copy(
                        state = CloudDownloadState.QUEUED,
                        errorReason = null,
                        updatedAt = now
                    )
                    if (dao.update(requeued) != 0) queued++
                }
            }
        }
        if (queued > 0) {
            pauseAllRequested = false
            signalWorkAndStartService()
        }
        return queued
    }

    /** 全部暂停：取消当前连接，把所有未完成任务转为 PAUSED，并让前台通知消失。 */
    suspend fun pauseAll() {
        controlMutex.withLock {
            pauseAllRequested = true
            activeCall?.cancel()
            workerJob?.cancel()
            val job = workerJob
            if (job != null) {
                runCatching { job.join() }
            }
            dao.pauseUnfinished(clock())
            synchronized(workerLock) {
                workerRunning = false
                workerJob = null
                _foregroundState.value = DownloadForegroundState.Idle
            }
        }
    }

    /**
     * Android 15 dataSync 前台服务累计时长到点：先安全暂停（取消连接、保留 .part），
     * 再把本次暂停的任务标记为可解释的后台限制失败，避免用户误以为是普通暂停。
     */
    suspend fun onForegroundTimeout() {
        pauseAll()
        dao.failPaused(CloudFailureReason.BACKGROUND_LIMIT.name, clock())
        _foregroundState.value = DownloadForegroundState.Idle
    }

    /** 恢复所有被暂停的任务。 */
    suspend fun resumeAll(): Int {
        val requeued = dao.requeuePaused(clock())
        if (requeued > 0) {
            pauseAllRequested = false
            signalWorkAndStartService()
        }
        return requeued
    }

    /** 重新连接百度网盘后，把因授权失效失败的歌曲自动重新排队。 */
    suspend fun requeueAuthFailures(): Int {
        val requeued = dao.requeueAuthFailures(clock())
        if (requeued > 0) {
            pauseAllRequested = false
            signalWorkAndStartService()
        }
        return requeued
    }

    /** 重试单首失败/暂停歌曲。 */
    suspend fun retry(songId: String): Boolean {
        val entity = dao.find(songId) ?: return false
        if (entity.state != CloudDownloadState.FAILED && entity.state != CloudDownloadState.PAUSED) return false
        val updated = entity.copy(
            state = CloudDownloadState.QUEUED,
            errorReason = null,
            updatedAt = clock()
        )
        if (dao.update(updated) == 0) return false
        pauseAllRequested = false
        signalWorkAndStartService()
        return true
    }

    /**
     * 取消未完成任务。当前正在下载的任务通过取消 OkHttp Call 立即中断，
     * 由工作协程负责清理文件与记录；排队/等待/暂停/失败任务直接清理。
     */
    suspend fun cancel(songId: String) {
        // Worker 正在处理（包括解析直链、等待网络）时由 Worker 收到标记后清理，不能在别处删行，
        // 否则会出现 Worker 已拿到旧记录、又写出最终文件却没有数据库行的孤儿文件。
        if (activeSongId == songId) {
            cancelRequested += songId
            activeCall?.cancel()
            return
        }
        val entity = dao.find(songId) ?: return
        if (entity.state == CloudDownloadState.COMPLETED) return
        dao.delete(songId)
        storage.deleteAllFiles(entity)
        cancelRequested -= songId
    }

    /** 只允许删除已完成项；未完成项走 cancel，避免误删进行中的文件。 */
    suspend fun deleteCompleted(songId: String): Boolean {
        val entity = dao.find(songId) ?: return false
        if (entity.state != CloudDownloadState.COMPLETED) return false
        if (dao.deleteCompleted(songId) == 0) return false
        storage.deleteAllFiles(entity)
        runCatching { songDao?.deleteById(songId) }
        return true
    }

    /**
     * Service 被系统销毁时（非正常空闲退出）调用：暂停所有未完成任务，避免在没有前台通知的
     * 情况下继续消耗流量。下次打开 App 或用户再次开始时可继续。
     */
    fun onServiceDestroyed() {
        if (_foregroundState.value !is DownloadForegroundState.Idle) {
            scope.launch { runCatching { pauseAll() } }
        }
    }

    /**
     * Android 限制后台启动 dataSync 前台服务（例如 Android 15 的时长配额）时调用：
     * 不启动 Worker，把等待中的任务标记为可重试失败，避免队列永远停在“准备下载”。
     */
    fun onForegroundStartFailed() {
        var notify = false
        synchronized(workerLock) {
            if (!workerRunning) {
                _foregroundState.value = DownloadForegroundState.Idle
                notify = true
            }
        }
        if (notify) {
            scope.launch { runCatching { dao.failQueued(CloudFailureReason.BACKGROUND_LIMIT.name, clock()) } }
        }
    }

    /** 由 CloudDownloadService 在 onStartCommand 中调用。 */
    fun onServiceStarted() {
        synchronized(workerLock) {
            if (_foregroundState.value is DownloadForegroundState.Idle) {
                _foregroundState.value = DownloadForegroundState.Preparing
            }
        }
        scope.launch { startWorkerIfNeeded() }
    }

    private suspend fun startWorkerIfNeeded() {
        controlMutex.withLock {
            if (pauseAllRequested) {
                _foregroundState.value = DownloadForegroundState.Idle
                return
            }
            if (workerRunning) {
                workGeneration.incrementAndGet()
                return
            }
            dao.resetInterrupted(clock())
            if (dao.nextQueued() == null) {
                synchronized(workerLock) { _foregroundState.value = DownloadForegroundState.Idle }
                return
            }
            synchronized(workerLock) {
                if (workerRunning) {
                    workGeneration.incrementAndGet()
                    return
                }
                workerRunning = true
            }
            workerJob = scope.launch { runWorker() }
        }
    }

    private fun signalWorkAndStartService() {
        synchronized(workerLock) {
            workGeneration.incrementAndGet()
            if (!workerRunning) _foregroundState.value = DownloadForegroundState.Preparing
        }
        if (!serviceLauncher.launch()) {
            onForegroundStartFailed()
        }
    }

    private suspend fun runWorker() {
        try {
            while (currentCoroutineContext().isActive) {
                if (pauseAllRequested) return
                val observed = workGeneration.get()
                val next = dao.nextQueued()
                if (next == null) {
                    var exit = false
                    synchronized(workerLock) {
                        if (workGeneration.get() == observed && !pauseAllRequested) {
                            workerRunning = false
                            workerJob = null
                            _foregroundState.value = DownloadForegroundState.Idle
                            exit = true
                        }
                    }
                    if (exit) return
                    continue
                }
                process(next)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 未预期异常：释放状态，下面的 finally 会按队列情况决定是否重启 worker。
        } finally {
            val wasRunning = synchronized(workerLock) {
                if (workerRunning) {
                    workerRunning = false
                    workerJob = null
                    _foregroundState.value = DownloadForegroundState.Idle
                    true
                } else {
                    false
                }
            }
            if (wasRunning && !pauseAllRequested) {
                scope.launch { startWorkerIfNeeded() }
            }
        }
    }

    private suspend fun process(initial: CloudDownload) {
        val songId = initial.songId
        var current = initial
        var networkFailures = 0
        activeSongId = songId
        try {
            if (cancelRequested.remove(songId)) {
                cleanupCancelled(initial)
                return
            }
            while (currentCoroutineContext().isActive) {
                if (pauseAllRequested) return
                if (cancelRequested.contains(songId)) {
                    cleanupCancelled(current)
                    cancelRequested -= songId
                    return
                }
                val latest = dao.find(songId) ?: return
                current = latest
                if (current.state != CloudDownloadState.QUEUED &&
                    current.state != CloudDownloadState.WAITING &&
                    current.state != CloudDownloadState.DOWNLOADING
                ) return

                val network = networkGate.current()
                if (!network.allowed) {
                    current = markWaiting(current, network.waitingReason ?: DownloadWaitReason.NETWORK)
                    awaitNetwork(songId)
                    continue
                }

                val partLength = storage.partFileFor(current).let { if (it.exists()) it.length() else 0L }
                current = current.copy(
                    state = CloudDownloadState.DOWNLOADING,
                    errorReason = null,
                    downloadedBytes = partLength,
                    updatedAt = clock()
                )
                if (dao.update(current) == 0) return
                _foregroundState.value = DownloadForegroundState.Active(
                    title = current.title,
                    downloadedBytes = partLength,
                    totalBytes = current.sizeBytes,
                    waitingReason = null
                )

                try {
                    val completed = downloadOnce(current)
                    if (cancelRequested.remove(songId)) {
                        cleanupCancelled(completed)
                        return
                    }
                    dao.update(completed)
                    syncCompletedToLibrary(completed)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CloudException) {
                    if (pauseAllRequested) throw CancellationException()
                    if (cancelRequested.remove(songId)) {
                        cleanupCancelled(current)
                        return
                    }
                    if (e.reason == CloudFailureReason.NETWORK) {
                        networkFailures++
                        if (networkFailures <= MAX_NETWORK_RETRIES) {
                            current = markWaiting(current, DownloadWaitReason.NETWORK)
                            delay(networkRetryDelay(networkFailures))
                            continue
                        }
                    }
                    val latestEntity = dao.find(songId) ?: return
                    failTask(latestEntity, e.reason)
                    if (e.reason in AUTH_REASONS) {
                        dao.failQueued(e.reason.name, clock())
                    }
                    return
                } catch (e: IOException) {
                    if (pauseAllRequested) throw CancellationException()
                    if (cancelRequested.remove(songId)) {
                        cleanupCancelled(current)
                        return
                    }
                    networkFailures++
                    if (networkFailures <= MAX_NETWORK_RETRIES) {
                        current = markWaiting(current, DownloadWaitReason.NETWORK)
                        delay(networkRetryDelay(networkFailures))
                        continue
                    }
                    val latestEntity = dao.find(songId) ?: return
                    failTask(latestEntity, CloudFailureReason.NETWORK)
                    return
                } catch (e: DownloadCancelledException) {
                    cleanupCancelled(current)
                    cancelRequested -= songId
                    return
                } catch (e: Exception) {
                    if (pauseAllRequested) throw CancellationException()
                    val latestEntity = dao.find(songId) ?: return
                    failTask(latestEntity, CloudFailureReason.UNKNOWN)
                    return
                } finally {
                    activeCall = null
                }
            }
        } catch (e: DownloadCancelledException) {
            cleanupCancelled(current)
            cancelRequested -= songId
        } catch (e: CancellationException) {
            // 暂停全部会取消 Worker；此时由 pauseAll 统一写 PAUSED，清除本次取消标记避免下次恢复误删。
            cancelRequested -= songId
            throw e
        } finally {
            activeSongId = null
            cancelRequested.remove(songId)
        }
    }

    private suspend fun markWaiting(download: CloudDownload, reason: DownloadWaitReason): CloudDownload {
        val updated = download.copy(
            state = CloudDownloadState.WAITING,
            updatedAt = clock()
        )
        dao.update(updated)
        _foregroundState.value = DownloadForegroundState.Active(
            title = updated.title,
            downloadedBytes = updated.downloadedBytes,
            totalBytes = updated.sizeBytes,
            waitingReason = reason
        )
        return updated
    }

    private suspend fun awaitNetwork(songId: String) {
        while (currentCoroutineContext().isActive) {
            if (!networkGate.current().allowed) {
                if (cancelRequested.contains(songId)) throw DownloadCancelledException()
                delay(1_500L)
            } else {
                return
            }
        }
    }

    private suspend fun failTask(download: CloudDownload, reason: CloudFailureReason) {
        val partLength = storage.partFileFor(download).let { if (it.exists()) it.length() else 0L }
        val updated = download.copy(
            state = CloudDownloadState.FAILED,
            errorReason = reason,
            downloadedBytes = partLength,
            updatedAt = clock()
        )
        dao.update(updated)
    }

    /** 下载完成后按家长开关自动写入本地曲库；歌曲路径指向 App 专属目录里的离线文件。 */
    private suspend fun syncCompletedToLibrary(download: CloudDownload) {
        val daoRef = songDao ?: return
        if (!autoAddToLibrary()) return
        val file = storage.fileFor(download)
        if (!file.exists() || file.length() <= 0L) return
        runCatching {
            daoRef.insert(
                Song(
                    id = download.songId,
                    title = download.title,
                    artist = null,
                    path = file.absolutePath,
                    albumArt = null,
                    album = null,
                    genre = null
                )
            )
        }
    }

    private suspend fun cleanupCancelled(download: CloudDownload) {
        dao.delete(download.songId)
        storage.deleteAllFiles(download)
    }

    private suspend fun downloadOnce(initial: CloudDownload): CloudDownload {
        val partFile = storage.partFileFor(initial)
        val finalFile = storage.fileFor(initial)
        if (finalFile.exists()) {
            if (initial.sizeBytes <= 0L || finalFile.length() == initial.sizeBytes) {
                storage.deletePartFile(initial)
                return completed(initial, finalFile.length())
            }
            runCatching { finalFile.delete() }
        }

        var linkRefreshCount = 0
        var restartCount = 0
        while (currentCoroutineContext().isActive) {
            currentCoroutineContext().ensureActive()
            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            if (existingBytes > 0L && initial.sizeBytes > 0L && existingBytes > initial.sizeBytes) {
                runCatching { partFile.delete() }
            }
            val offset = if (partFile.exists()) partFile.length() else 0L
            val remaining = if (initial.sizeBytes > offset) initial.sizeBytes - offset else 0L
            if (initial.sizeBytes > 0L && storage.usableBytes() < remaining + MIN_FREE_BYTES) {
                throw CloudException(CloudFailureReason.STORAGE_FULL, apiMessage = "insufficient_storage")
            }

            if (cancelRequested.contains(initial.songId)) throw DownloadCancelledException()
            val url = repository.resolveStreamUrl(initial.fsId, initial.remotePath, forceRefresh = linkRefreshCount > 0)
            if (cancelRequested.contains(initial.songId)) throw DownloadCancelledException()
            val requestBuilder = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", BaiduCloudApiClient.PAN_USER_AGENT)
                .header("Accept-Encoding", "identity")
            if (offset > 0L) requestBuilder.header("Range", "bytes=$offset-")
            val call = httpClient.newCall(requestBuilder.build())
            activeCall = call
            // 取消可能发生在解析直链期间（此时还没有可取消的 Call）；创建请求后立即补一次检查。
            if (cancelRequested.contains(initial.songId)) call.cancel()
            val response = try {
                call.await()
            } catch (e: IOException) {
                activeCall = null
                throw e
            }

            var retryNow = false
            try {
                var startOffset = offset
                var responseTotal = initial.sizeBytes
                when (response.code) {
                    200 -> {
                        startOffset = 0L
                        responseTotal = response.body?.contentLength()?.takeIf { it > 0L } ?: initial.sizeBytes
                    }
                    206 -> {
                        val contentRange = parseContentRange(response.header("Content-Range"))
                        if (offset > 0L && contentRange != null && contentRange.first != offset) {
                            if (restartCount < 1) {
                                restartCount++
                                runCatching { partFile.delete() }
                                retryNow = true
                            } else {
                                throw CloudException(CloudFailureReason.INCOMPLETE, apiMessage = "range_mismatch")
                            }
                        } else {
                            startOffset = offset
                            responseTotal = contentRange?.second?.takeIf { it > 0L } ?: initial.sizeBytes
                        }
                    }
                    401, 403 -> {
                        if (linkRefreshCount < 1) {
                            linkRefreshCount++
                            retryNow = true
                        } else {
                            throw CloudException(
                                if (response.code == 401) CloudFailureReason.AUTH_REQUIRED else CloudFailureReason.PERMISSION,
                                apiMessage = "download_http_${response.code}"
                            )
                        }
                    }
                    404, 410 -> throw CloudException(CloudFailureReason.NOT_FOUND, apiMessage = "download_http_${response.code}")
                    416 -> {
                        if (initial.sizeBytes > 0L && partFile.exists() && partFile.length() == initial.sizeBytes) {
                            // 文件已经完整（例如服务端以 416 响应越界的 Range）。
                            finalizePartFile(initial, partFile, finalFile)
                            return completed(initial, finalFile.length())
                        } else if (restartCount < 1) {
                            restartCount++
                            runCatching { partFile.delete() }
                            retryNow = true
                        } else {
                            throw CloudException(CloudFailureReason.INCOMPLETE, apiMessage = "range_416")
                        }
                    }
                    429 -> throw CloudException(CloudFailureReason.QUOTA, apiMessage = "download_http_429")
                    in 500..599 -> throw IOException("download_http_${response.code}")
                    else -> throw CloudException(CloudFailureReason.SERVER, apiMessage = "download_http_${response.code}")
                }
                if (!retryNow) {
                    val body = response.body ?: throw IOException("empty_download_body")
                    val outputStream = try {
                        FileOutputStream(partFile, startOffset > 0L)
                    } catch (e: IOException) {
                        throw CloudException(CloudFailureReason.STORAGE_FULL, cause = e)
                    }
                    var written = startOffset
                    var lastPersistAt = 0L
                    try {
                        body.byteStream().use { input ->
                            outputStream.use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    try {
                                        output.write(buffer, 0, read)
                                    } catch (e: IOException) {
                                        throw CloudException(CloudFailureReason.STORAGE_FULL, cause = e)
                                    }
                                    written += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastPersistAt >= PROGRESS_PERSIST_INTERVAL_MS) {
                                        lastPersistAt = now
                                        dao.update(
                                            initial.copy(
                                                state = CloudDownloadState.DOWNLOADING,
                                                downloadedBytes = written,
                                                updatedAt = clock()
                                            )
                                        )
                                        _foregroundState.value = DownloadForegroundState.Active(
                                            title = initial.title,
                                            downloadedBytes = written,
                                            totalBytes = responseTotal,
                                            waitingReason = null
                                        )
                                    }
                                }
                            }
                        }
                    } catch (e: CloudException) {
                        throw e
                    } catch (e: IOException) {
                        throw e
                    } finally {
                        runCatching { outputStream.close() }
                    }
                    val finalLength = if (partFile.exists()) partFile.length() else written.toLong()
                    if (responseTotal > 0L && finalLength < responseTotal) {
                        throw IOException("incomplete_download")
                    }
                    if (responseTotal > 0L && finalLength > responseTotal) {
                        runCatching { partFile.delete() }
                        throw CloudException(CloudFailureReason.INCOMPLETE, apiMessage = "size_mismatch")
                    }
                    finalizePartFile(initial, partFile, finalFile)
                    return completed(initial, finalFile.length())
                }
            } finally {
                runCatching { response.close() }
                if (activeCall === call) activeCall = null
            }
            if (retryNow) continue
        }
        throw CancellationException()
    }

    private fun finalizePartFile(download: CloudDownload, partFile: File, finalFile: File) {
        if (finalFile.exists()) runCatching { finalFile.delete() }
        if (partFile.renameTo(finalFile)) return
        try {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        } catch (e: IOException) {
            throw CloudException(CloudFailureReason.STORAGE_FULL, apiMessage = "rename_failed", cause = e)
        }
    }

    private fun completed(download: CloudDownload, size: Long): CloudDownload {
        val now = clock()
        return download.copy(
            state = CloudDownloadState.COMPLETED,
            errorReason = null,
            downloadedBytes = size,
            updatedAt = now,
            completedAt = now
        )
    }

    /** Content-Range: bytes 1024-2047/4096 → (1024, 4096)。 */
    private fun parseContentRange(header: String?): Pair<Long, Long?>? {
        if (header == null) return null
        val match = CONTENT_RANGE_REGEX.matchEntire(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull()
        return start to total
    }

    private fun networkRetryDelay(attempt: Int): Long =
        when (attempt) {
            1 -> 1_500L
            2 -> 4_000L
            else -> 8_000L
        }

    private class DownloadCancelledException : Exception()

    companion object {
        private const val MAX_NETWORK_RETRIES = 3
        private const val MIN_FREE_BYTES = 8L * 1024L * 1024L
        private const val PROGRESS_PERSIST_INTERVAL_MS = 500L
        private val CONTENT_RANGE_REGEX = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")
        private val AUTH_REASONS = setOf(
            CloudFailureReason.AUTH_REQUIRED,
            CloudFailureReason.NOT_CONNECTED,
            CloudFailureReason.NOT_CONFIGURED
        )
    }
}
