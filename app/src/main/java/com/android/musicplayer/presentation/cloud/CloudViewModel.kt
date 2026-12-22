package com.android.musicplayer.presentation.cloud

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.data.model.CloudDownloadState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.CloudDownloadDao
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.CloudPathPolicy
import com.android.musicplayer.download.CloudDownloadManager
import com.android.musicplayer.download.CloudDownloadStorage
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.domain.repository.FolderProfileRepository
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 网盘页的唯一状态拥有者。功能边界：只读浏览/搜索/播放 + 显式离线下载。
 * 下载完成后可按家长开关自动加入本地曲库；dlink/token 绝不暴露给界面或日志。
 */
class CloudViewModel(
    private val appContext: Context,
    private val accountManager: BaiduAccountManager,
    private val repository: CloudMusicRepository,
    downloadDao: CloudDownloadDao,
    private val downloadManager: CloudDownloadManager,
    private val downloadStorage: CloudDownloadStorage,
    private val folderProfileRepository: FolderProfileRepository
) : ViewModel() {

    private val _section = MutableStateFlow(CloudSection.BROWSE)
    val section: StateFlow<CloudSection> = _section.asStateFlow()

    private val _browser = MutableStateFlow(CloudBrowserState())
    val browser: StateFlow<CloudBrowserState> = _browser.asStateFlow()

    val account: StateFlow<CloudAccountState> = accountManager.state

    private val _wifiOnly = MutableStateFlow(AppPreferences.isCloudWifiOnly(appContext))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private val _autoAddToLibrary = MutableStateFlow(AppPreferences.isCloudAutoAddToLibrary(appContext))
    val autoAddToLibrary: StateFlow<Boolean> = _autoAddToLibrary.asStateFlow()

    val folderProfiles: StateFlow<List<FolderProfile>> = folderProfileRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val downloads: StateFlow<List<CloudDownload>> = downloadDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _events = MutableSharedFlow<CloudUiEvent>(extraBufferCapacity = 32)
    val events = _events.asSharedFlow()

    private var activeSessionId: String? = null
    private var nextStart = 0
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var refreshJob: Job? = null
    private var downloadAllJob: Job? = null
    private var pendingFolderDownload: List<CloudAudio> = emptyList()
    private var lastReconcileAt = 0L
    private val loginInProgress = AtomicBoolean(false)
    private var searchJob: Job? = null
    private var lastSearchScopePath: String? = null
    private var lastSearchFromRoots: Boolean = true
    private var exposedPaths: List<String> = emptyList()
    private var exposureSignature: String? = null

    init {
        viewModelScope.launch {
            accountManager.state.collect { handleAccountState(it) }
        }
        viewModelScope.launch {
            folderProfiles.collect { profiles ->
                val exposed = profiles.filter { it.isExposed }.map { it.path }.sorted()
                val signature = exposed.joinToString("\n")
                val previous = exposureSignature
                exposedPaths = exposed
                exposureSignature = signature
                if (previous != null && previous != signature) {
                    val account = accountManager.state.value
                    if (account is CloudAccountState.Connected && activeSessionId != null) {
                        initializeBrowser(account)
                    }
                }
            }
        }
        // 下载完成后广播刷新曲库，首页/曲库无需重启即可看到新歌。
        viewModelScope.launch {
            var knownCompleted: Set<String>? = null
            downloads.collect { list ->
                val completed = list.filter { it.state == CloudDownloadState.COMPLETED }
                    .map { it.songId }
                    .toSet()
                val previous = knownCompleted
                knownCompleted = completed
                if (previous != null && completed.any { it !in previous }) {
                    appContext.sendBroadcast(
                        Intent("com.android.musicplayer.REFRESH_DATA").setPackage(appContext.packageName)
                    )
                }
            }
        }
        // 仅用于恢复上次进程遗留的任务；不会在用户主动暂停后自动开始。
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { downloadManager.reconcileOnAppOpen() }
        }
    }

    // ---------------------------------------------------------------------
    // 账号与授权
    // ---------------------------------------------------------------------

    fun startLogin() {
        if (!loginInProgress.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val url = accountManager.beginLogin()
                _events.emit(CloudUiEvent.OpenBrowser(url))
            } catch (e: CloudException) {
                _events.emit(CloudUiEvent.ShowError(e.reason))
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            } finally {
                loginInProgress.set(false)
            }
        }
    }

    fun reopenAuthorization() {
        val accountState = accountManager.state.value
        if (accountState is CloudAccountState.Authorizing) {
            viewModelScope.launch {
                _events.emit(CloudUiEvent.OpenBrowser(accountState.authorizeUrl))
            }
        }
    }

    fun cancelAuthorization() {
        viewModelScope.launch {
            runCatching { accountManager.cancelAuthorization() }
        }
    }

    fun retryAuthorization() {
        viewModelScope.launch {
            try {
                accountManager.reconcilePending()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    /** Fragment 每次回到前台调用；用简单节流避免频繁唤醒网络。 */
    fun reconcilePendingIfNeeded() {
        if (accountManager.state.value !is CloudAccountState.Authorizing) return
        val now = System.currentTimeMillis()
        if (now - lastReconcileAt < RECONCILE_THROTTLE_MS) return
        lastReconcileAt = now
        viewModelScope.launch {
            runCatching { accountManager.reconcilePending() }
        }
    }

    fun logout() {
        viewModelScope.launch {
            // 退出前先暂停未完成任务，避免退登后其他任务继续使用失效凭据反复失败。
            runCatching { downloadManager.pauseAll() }
            accountManager.logout()
        }
    }

    private suspend fun handleAccountState(state: CloudAccountState) {
        when (state) {
            is CloudAccountState.Connected -> {
                val sessionId = accountManager.currentSessionId()
                if (sessionId != null && sessionId != activeSessionId) {
                    activeSessionId = sessionId
                    val exposed = folderProfileRepository.getExposedPaths().sorted()
                    exposedPaths = exposed
                    exposureSignature = exposed.joinToString("\n")
                    initializeBrowser(state)
                    // 重新连接后，把因授权失效失败的离线任务自动恢复。
                    runCatching { downloadManager.requeueAuthFailures() }
                }
            }
            else -> {
                if (activeSessionId != null || _browser.value.mode != CloudBrowseMode.NONE) {
                    activeSessionId = null
                    cancelBrowserJobs()
                    pendingFolderDownload = emptyList()
                    _browser.value = CloudBrowserState()
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 浏览
    // ---------------------------------------------------------------------

    fun setSection(section: CloudSection) {
        _section.value = section
    }

    fun setWifiOnly(enabled: Boolean) {
        AppPreferences.setCloudWifiOnly(appContext, enabled)
        _wifiOnly.value = enabled
    }

    fun setAutoAddToLibrary(enabled: Boolean) {
        AppPreferences.setCloudAutoAddToLibrary(appContext, enabled)
        _autoAddToLibrary.value = enabled
    }

    fun openFolder(folder: CloudFolder) {
        openFolderPath(folder.path)
    }

    fun navigateToCrumb(crumb: CloudCrumb) {
        if (crumb.path == null) {
            showRoots()
        } else {
            openFolderPath(crumb.path)
        }
    }

    fun navigateUp(): Boolean {
        val state = _browser.value
        if (state.mode == CloudBrowseMode.SEARCH) {
            if (lastSearchFromRoots) {
                showRoots()
            } else {
                val path = lastSearchScopePath
                if (path != null) openFolderPath(path) else showRoots()
            }
            return true
        }
        if (state.mode != CloudBrowseMode.FOLDER) return false
        val path = state.path ?: return false
        if (state.fullDisk && path == "/") return false
        if (!state.fullDisk && state.roots.any { it == path }) {
            showRoots()
            return true
        }
        val parent = parentPath(path)
        openFolderPath(parent)
        return true
    }

    fun refreshCurrentFolder() {
        val state = _browser.value
        val path = state.path
        if (state.mode != CloudBrowseMode.FOLDER || path == null || state.loading) return
        if (refreshJob?.isActive == true) return
        loadJob?.cancel()
        loadMoreJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                val loaded = fetchRows(path, 0, allowSkipEmpty = true)
                if (_browser.value.mode != CloudBrowseMode.FOLDER || _browser.value.path != path) return@launch
                nextStart = loaded.nextStart
                _browser.update {
                    it.copy(
                        items = loaded.rows,
                        loadingMore = false,
                        hasMore = loaded.hasMore,
                        error = null,
                        footerError = null
                    )
                }
                _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_refresh_done))
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (_browser.value.path == path) {
                    if (_browser.value.items.isEmpty()) {
                        _browser.update { it.copy(error = e.reason) }
                    } else {
                        _events.emit(CloudUiEvent.ShowError(e.reason))
                    }
                }
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    fun loadMore() {
        val state = _browser.value
        val path = state.path
        if (state.mode != CloudBrowseMode.FOLDER || path == null) return
        if (state.loading || state.loadingMore || !state.hasMore) return
        if (loadMoreJob?.isActive == true) return
        val start = nextStart
        loadMoreJob = viewModelScope.launch {
            _browser.update { it.copy(loadingMore = true, footerError = null) }
            try {
                val loaded = fetchRows(path, start, allowSkipEmpty = true)
                if (_browser.value.mode != CloudBrowseMode.FOLDER || _browser.value.path != path) return@launch
                nextStart = loaded.nextStart
                _browser.update { current ->
                    current.copy(
                        items = mergeRows(current.items, loaded.rows),
                        loadingMore = false,
                        hasMore = loaded.hasMore,
                        footerError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                _browser.update { it.copy(loadingMore = false, footerError = e.reason) }
            } catch (e: Exception) {
                _browser.update { it.copy(loadingMore = false, footerError = CloudFailureReason.UNKNOWN) }
            }
        }
    }

    fun openFolderByPath(rawPath: String) {
        openFolderPath(rawPath)
    }

    private fun openFolderPath(rawPath: String) {
        val roots = currentRoots() ?: return
        val path = CloudPathPolicy.normalize(rawPath)
        if (!CloudPathPolicy.isWithin(path, roots)) {
            emitError(CloudFailureReason.PERMISSION)
            return
        }
        cancelBrowserJobs()
        pendingFolderDownload = emptyList()
        val fullDisk = CloudPathPolicy.isFullDisk(roots)
        val crumbs = buildCrumbs(path, roots, fullDisk)
        _browser.value = CloudBrowserState(
            mode = CloudBrowseMode.FOLDER,
            fullDisk = fullDisk,
            roots = roots,
            path = path,
            crumbs = crumbs,
            loading = true
        )
        nextStart = 0
        loadJob = viewModelScope.launch {
            try {
                val loaded = fetchRows(path, 0, allowSkipEmpty = true)
                if (_browser.value.mode != CloudBrowseMode.FOLDER || _browser.value.path != path) return@launch
                nextStart = loaded.nextStart
                _browser.update {
                    it.copy(
                        items = loaded.rows,
                        loading = false,
                        hasMore = loaded.hasMore,
                        error = null,
                        footerError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (_browser.value.mode == CloudBrowseMode.FOLDER && _browser.value.path == path) {
                    _browser.update { it.copy(loading = false, error = e.reason) }
                }
            } catch (e: Exception) {
                if (_browser.value.mode == CloudBrowseMode.FOLDER && _browser.value.path == path) {
                    _browser.update { it.copy(loading = false, error = CloudFailureReason.UNKNOWN) }
                }
            }
        }
    }

    private fun showRoots() {
        val roots = currentRoots() ?: return
        cancelBrowserJobs()
        pendingFolderDownload = emptyList()
        _browser.value = CloudBrowserState(
            mode = CloudBrowseMode.ROOTS,
            fullDisk = false,
            roots = roots,
            items = rootRows(roots)
        )
    }

    private fun initializeBrowser(account: CloudAccountState.Connected) {
        cancelBrowserJobs()
        val roots = visibleRoots(account)
        if (roots.isEmpty()) {
            _browser.value = CloudBrowserState(mode = CloudBrowseMode.ROOTS, roots = emptyList())
            return
        }
        if (CloudPathPolicy.isFullDisk(roots)) {
            openFolderPath("/")
        } else {
            _browser.value = CloudBrowserState(
                mode = CloudBrowseMode.ROOTS,
                fullDisk = false,
                roots = roots,
                items = rootRows(roots)
            )
        }
    }

    private fun rootRows(roots: List<String>): List<CloudRow> =
        roots.sortedWith { a, b -> NaturalNameComparator.compare(rootLabel(a), rootLabel(b)) }
            .map { path ->
                CloudRow.Folder(
                    folder = CloudFolder(name = rootLabel(path), path = path),
                    isAuthorizedRoot = true
                )
            }

    private fun currentRoots(): List<String>? {
        val account = accountManager.state.value as? CloudAccountState.Connected ?: return null
        return visibleRoots(account)
    }

    /** 家长配置了“孩子可见文件夹”时，只暴露这些目录（必须在百度授权范围内）。 */
    private fun visibleRoots(account: CloudAccountState.Connected): List<String> {
        val authorized = CloudPathPolicy.normalizeRoots(account.authorizedPaths)
        if (authorized.isEmpty()) return emptyList()
        val exposed = CloudPathPolicy.normalizeRoots(exposedPaths)
            .filter { CloudPathPolicy.isWithin(it, authorized) }
        return if (exposed.isNotEmpty()) exposed else authorized
    }

    private fun rootLabel(path: String): String {
        if (path == "/") return appContext.getString(R.string.cloud_root_my_netdisk)
        return path.substringAfterLast('/').ifBlank { path }
    }

    private fun buildCrumbs(path: String, roots: List<String>, fullDisk: Boolean): List<CloudCrumb> {
        val crumbs = mutableListOf<CloudCrumb>()
        val afterRoot: String
        var base: String
        if (fullDisk) {
            crumbs += CloudCrumb(appContext.getString(R.string.cloud_root_my_netdisk), "/")
            afterRoot = path.trimStart('/')
            base = ""
        } else {
            crumbs += CloudCrumb(appContext.getString(R.string.cloud_root_authorized), null)
            val root = roots.firstOrNull { path == it || path.startsWith("$it/") } ?: roots.firstOrNull() ?: "/"
            crumbs += CloudCrumb(rootLabel(root), root)
            afterRoot = if (path == root) "" else path.removePrefix(root).trimStart('/')
            base = root.trimEnd('/')
            if (afterRoot.isBlank()) return crumbs
        }
        afterRoot.split('/').filter { it.isNotBlank() }.forEach { segment ->
            base = "$base/$segment"
            crumbs += CloudCrumb(segment, base)
        }
        return crumbs
    }

    private fun parentPath(path: String): String {
        val trimmed = path.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return if (index <= 0) "/" else trimmed.substring(0, index)
    }

    private fun cancelBrowserJobs() {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        refreshJob?.cancel()
        downloadAllJob?.cancel()
        searchJob?.cancel()
        loadJob = null
        loadMoreJob = null
        refreshJob = null
        downloadAllJob = null
        searchJob = null
    }

    private suspend fun fetchRows(path: String, start: Int, allowSkipEmpty: Boolean): LoadedRows {
        var cursor = start
        var rows: List<CloudRow> = emptyList()
        var hasMore = false
        var pages = 0
        while (true) {
            val page = repository.listFolder(path, cursor, PAGE_SIZE)
            rows = mergeRows(rows, pageToRows(page))
            cursor = page.nextStart
            hasMore = page.hasMore
            pages++
            if (!allowSkipEmpty || rows.isNotEmpty() || !hasMore || pages >= MAX_EMPTY_PAGE_SKIPS) break
        }
        return LoadedRows(rows, hasMore, cursor)
    }

    private fun pageToRows(page: com.android.musicplayer.data.model.CloudDirectoryPage): List<CloudRow> =
        page.folders.map { CloudRow.Folder(it) } + page.tracks.map { CloudRow.Track(it) }

    private fun mergeRows(existing: List<CloudRow>, incoming: List<CloudRow>): List<CloudRow> {
        val folders = LinkedHashMap<String, CloudRow.Folder>()
        val tracks = LinkedHashMap<Long, CloudRow.Track>()
        (existing + incoming).forEach { row ->
            when (row) {
                is CloudRow.Folder -> folders[row.folder.path] = row
                is CloudRow.Track -> tracks[row.track.fsId] = row
            }
        }
        val sortedFolders = folders.values.sortedWith { a, b ->
            NaturalNameComparator.compare(a.folder.name, b.folder.name)
        }
        val sortedTracks = tracks.values.sortedWith { a, b ->
            NaturalNameComparator.compare(a.track.fileName, b.track.fileName)
        }
        return sortedFolders + sortedTracks
    }

    private data class LoadedRows(
        val rows: List<CloudRow>,
        val hasMore: Boolean,
        val nextStart: Int
    )

    // ---------------------------------------------------------------------
    // 播放（只读云端或已离线文件），队列交给现有播放器
    // ---------------------------------------------------------------------

    fun playTrack(track: CloudAudio) {
        val rows = _browser.value.tracks
        if (rows.isEmpty()) return
        val queue = buildCloudQueue(rows)
        val current = queue.firstOrNull { it.id == Song.cloudSongId(track.fsId) } ?: return
        emitQueue(current, queue, currentFolderName())
    }

    fun playAllInCurrentFolder() {
        val tracks = _browser.value.tracks
        if (tracks.isEmpty()) return
        val queue = buildCloudQueue(tracks)
        val current = queue.firstOrNull() ?: return
        emitQueue(current, queue, currentFolderName())
    }

    fun playOffline(songId: String? = null) {
        val completed = downloads.value
            .filter { it.state == CloudDownloadState.COMPLETED }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.title, b.title) }
        val songs = completed.mapNotNull { download ->
            val file = downloadStorage.fileFor(download)
            if (file.exists() && file.length() > 0L) offlineSong(download, file) else null
        }
        if (songs.isEmpty()) {
            emitError(CloudFailureReason.NOT_FOUND)
            return
        }
        val current = if (songId != null) {
            songs.firstOrNull { it.id == songId } ?: run {
                emitError(CloudFailureReason.NOT_FOUND)
                return
            }
        } else {
            songs.first()
        }
        emitQueue(current, songs, appContext.getString(R.string.cloud_offline_queue_name))
    }

    private fun buildCloudQueue(tracks: List<CloudAudio>): List<Song> {
        val byId = downloads.value.associateBy { it.songId }
        return tracks.mapNotNull { track ->
            val download = byId[Song.cloudSongId(track.fsId)]
            val local = if (download?.state == CloudDownloadState.COMPLETED) {
                downloadStorage.fileFor(download).takeIf { it.exists() }
            } else {
                null
            }
            Song(
                id = Song.cloudSongId(track.fsId),
                title = track.title,
                artist = appContext.getString(R.string.unknown_artist),
                path = track.path,
                albumArt = null,
                album = null,
                genre = null,
                source = Song.SOURCE_BAIDU,
                remoteFsId = track.fsId,
                remotePath = track.path,
                mimeType = track.mimeType,
                localFilePath = local?.absolutePath
            )
        }
    }

    private fun offlineSong(download: CloudDownload, file: File): Song = Song(
        id = download.songId,
        title = download.title,
        artist = appContext.getString(R.string.unknown_artist),
        path = download.remotePath,
        albumArt = null,
        album = null,
        genre = null,
        source = Song.SOURCE_BAIDU,
        remoteFsId = download.fsId,
        remotePath = download.remotePath,
        mimeType = download.mimeType,
        localFilePath = file.absolutePath
    )

    private fun emitQueue(current: Song, songs: List<Song>, queueName: String) {
        viewModelScope.launch {
            _events.emit(CloudUiEvent.PlayQueue(current, ArrayList(songs), queueName))
        }
    }

    private fun emitError(reason: CloudFailureReason) {
        viewModelScope.launch { _events.emit(CloudUiEvent.ShowError(reason)) }
    }

    private fun currentFolderName(): String {
        val state = _browser.value
        if (state.mode == CloudBrowseMode.SEARCH) {
            return appContext.getString(R.string.cloud_search_queue_name, state.searchQuery)
        }
        return state.crumbs.lastOrNull()?.label?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.song_player_queue_source_cloud)
    }

    // ---------------------------------------------------------------------
    // 离线下载操作
    // ---------------------------------------------------------------------

    fun downloadTrack(track: CloudAudio) {
        viewModelScope.launch {
            try {
                val added = downloadManager.enqueue(listOf(track))
                if (added > 0) {
                    _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_download_added))
                } else {
                    _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_download_already_in_queue))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    fun requestDownloadCurrentFolder() {
        val state = _browser.value
        val path = state.path
        if (state.mode != CloudBrowseMode.FOLDER || path == null || state.loading || state.downloadAllPreparing) return
        startFolderDownload(path, currentFolderName())
    }

    fun requestDownloadFolder(folder: CloudFolder) {
        if (_browser.value.downloadAllPreparing) return
        startFolderDownload(folder.path, folder.name)
    }

    private fun startFolderDownload(path: String, folderName: String) {
        downloadAllJob?.cancel()
        downloadAllJob = viewModelScope.launch {
            _browser.update { it.copy(downloadAllPreparing = true) }
            _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_scanning_folder))
            try {
                val allTracks = repository.listAllTracksRecursive(path)
                val byId = downloads.value.associateBy { it.songId }
                val pending = allTracks.filter { track ->
                    val existing = byId[Song.cloudSongId(track.fsId)]
                    existing == null || existing.state == CloudDownloadState.FAILED ||
                        existing.state == CloudDownloadState.PAUSED
                }
                if (pending.isEmpty()) {
                    _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_download_all_none))
                } else {
                    pendingFolderDownload = pending
                    _events.emit(
                        CloudUiEvent.ConfirmDownloadFolder(
                            folderName = folderName,
                            count = pending.size,
                            totalBytes = pending.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                _events.emit(CloudUiEvent.ShowError(e.reason))
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            } finally {
                _browser.update { it.copy(downloadAllPreparing = false) }
            }
        }
    }

    fun confirmFolderDownload() {
        val tracks = pendingFolderDownload
        pendingFolderDownload = emptyList()
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            try {
                val added = downloadManager.enqueue(tracks)
                if (added > 0) {
                    _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_download_all_added, listOf(added)))
                } else {
                    _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_download_all_none))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    fun cancelFolderDownload() {
        pendingFolderDownload = emptyList()
    }

    fun pauseAllDownloads() {
        viewModelScope.launch { runCatching { downloadManager.pauseAll() } }
    }

    fun resumeAllDownloads() {
        viewModelScope.launch { runCatching { downloadManager.resumeAll() } }
    }

    fun retryDownload(songId: String) {
        viewModelScope.launch { runCatching { downloadManager.retry(songId) } }
    }

    fun cancelDownload(songId: String) {
        viewModelScope.launch {
            runCatching { downloadManager.cancel(songId) }
            _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_offline_cancelled))
        }
    }

    fun deleteCompletedDownload(songId: String) {
        viewModelScope.launch {
            val removed = runCatching { downloadManager.deleteCompleted(songId) }.getOrDefault(false)
            if (removed) {
                _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_offline_removed))
            }
        }
    }

    // ---------------------------------------------------------------------
    // 搜索（限定目录，可选只搜文件夹）
    // ---------------------------------------------------------------------

    fun search(query: String, foldersOnly: Boolean, recursive: Boolean) {
        val roots = currentRoots() ?: return
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            viewModelScope.launch { _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_search_empty_query)) }
            return
        }
        val state = _browser.value
        val scopePath = when (state.mode) {
            CloudBrowseMode.FOLDER -> state.path
            CloudBrowseMode.SEARCH -> if (lastSearchFromRoots) null else lastSearchScopePath
            else -> null
        }
        if (scopePath != null && !CloudPathPolicy.isWithin(scopePath, roots)) {
            emitError(CloudFailureReason.PERMISSION)
            return
        }
        lastSearchFromRoots = scopePath == null
        lastSearchScopePath = scopePath
        val searchDirs = if (scopePath != null) listOf(scopePath) else roots
        cancelBrowserJobs()
        val scopeLabel = when {
            scopePath == null -> appContext.getString(R.string.cloud_search_scope_all)
            scopePath == "/" -> appContext.getString(R.string.cloud_root_my_netdisk)
            else -> scopePath.substringAfterLast('/').ifBlank { scopePath }
        }
        _browser.value = CloudBrowserState(
            mode = CloudBrowseMode.SEARCH,
            fullDisk = CloudPathPolicy.isFullDisk(roots),
            roots = roots,
            path = scopePath,
            crumbs = listOf(CloudCrumb(appContext.getString(R.string.cloud_search_crumb, trimmed), null)),
            loading = true,
            searchQuery = trimmed,
            searchFoldersOnly = foldersOnly,
            searchRecursive = recursive,
            searchScopeLabel = scopeLabel
        )
        searchJob = viewModelScope.launch {
            try {
                val folders = LinkedHashMap<String, CloudFolder>()
                val tracks = LinkedHashMap<Long, CloudAudio>()
                for (dir in searchDirs) {
                    val result = repository.search(trimmed, dir, recursive, foldersOnly)
                    result.folders
                        .filter { CloudPathPolicy.isWithin(it.path, roots) }
                        .forEach { folders[it.path] = it }
                    result.tracks
                        .filter { CloudPathPolicy.isWithin(it.path, roots) }
                        .forEach { tracks[it.fsId] = it }
                }
                val current = _browser.value
                if (current.mode != CloudBrowseMode.SEARCH || current.searchQuery != trimmed) return@launch
                val rows = mergeRows(
                    emptyList(),
                    folders.values.map { CloudRow.Folder(it) } + tracks.values.map { CloudRow.Track(it) }
                )
                _browser.update {
                    it.copy(
                        items = rows,
                        loading = false,
                        hasMore = false,
                        error = null,
                        footerError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                val current = _browser.value
                if (current.mode == CloudBrowseMode.SEARCH && current.searchQuery == trimmed) {
                    _browser.update { it.copy(loading = false, error = e.reason) }
                }
            } catch (e: Exception) {
                val current = _browser.value
                if (current.mode == CloudBrowseMode.SEARCH && current.searchQuery == trimmed) {
                    _browser.update { it.copy(loading = false, error = CloudFailureReason.UNKNOWN) }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 文件夹配置：收藏、分类/标签、孩子可见范围
    // ---------------------------------------------------------------------

    fun toggleFavoriteFolder(folder: CloudFolder) {
        viewModelScope.launch {
            try {
                val updated = folderProfileRepository.toggleFavorite(folder.path, folder.name)
                _events.emit(
                    CloudUiEvent.ShowMessage(
                        if (updated.isFavorite) R.string.cloud_favorite_added else R.string.cloud_favorite_removed
                    )
                )
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    fun toggleFavoriteCurrentFolder() {
        val state = _browser.value
        val path = state.path ?: return
        if (state.mode != CloudBrowseMode.FOLDER) return
        val name = state.crumbs.lastOrNull()?.label?.takeIf { it.isNotBlank() }
            ?: path.substringAfterLast('/')
        toggleFavoriteFolder(CloudFolder(name = name, path = path))
    }

    fun updateFolderProfile(
        path: String,
        name: String?,
        category: FolderCategory,
        tags: List<String>
    ) {
        viewModelScope.launch {
            try {
                folderProfileRepository.setCategoryAndTags(path, name, category, tags)
                _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_folder_marked))
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    fun toggleFolderExposed(folder: CloudFolder) {
        viewModelScope.launch {
            try {
                val current = folderProfiles.value.firstOrNull { it.path == folder.path }
                    ?: folderProfileRepository.get(folder.path)
                val exposed = !(current?.isExposed ?: false)
                folderProfileRepository.setExposed(folder.path, folder.name, exposed)
                _events.emit(
                    CloudUiEvent.ShowMessage(
                        if (exposed) R.string.cloud_folder_exposed_on else R.string.cloud_folder_exposed_off
                    )
                )
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    fun clearExposedFolders() {
        viewModelScope.launch {
            try {
                folderProfiles.value.filter { it.isExposed }.forEach { profile ->
                    folderProfileRepository.setExposed(profile.path, profile.name, false)
                }
                _events.emit(CloudUiEvent.ShowMessage(R.string.cloud_folder_exposed_cleared))
            } catch (e: Exception) {
                _events.emit(CloudUiEvent.ShowError(CloudFailureReason.UNKNOWN))
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 200
        private const val MAX_EMPTY_PAGE_SKIPS = 5
        private const val RECONCILE_THROTTLE_MS = 4_000L
    }
}
