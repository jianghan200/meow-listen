package com.android.musicplayer.presentation.learning

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.CloudPathPolicy
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.learning.domain.CloudLearningFiles
import com.android.musicplayer.learning.domain.CloudSubtitleMatcher
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.NaturalNameComparator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * FOLDER imports every video inside the browsed cloud folder (video learning);
 * AUDIO browses cloud audio so a parent can add a Netdisk listening folder.
 */
enum class CloudPickMode { VIDEO, SUBTITLE, FOLDER, AUDIO }

/** Result of picking a whole cloud folder (FOLDER / AUDIO modes). */
data class CloudFolderPick(
    val path: String,
    val name: String
)

sealed interface CloudPickerRow {
    val key: String

    data class Folder(
        val folder: CloudFolder,
        val authorizedRoot: Boolean = false
    ) : CloudPickerRow {
        override val key: String get() = "folder:${folder.path}"
    }

    data class File(val file: CloudFile) : CloudPickerRow {
        override val key: String get() = "file:${file.fsId}"
    }
}

data class CloudPickerUiState(
    val mode: CloudPickMode = CloudPickMode.VIDEO,
    val connected: Boolean = false,
    val rootMode: Boolean = false,
    val fullDisk: Boolean = false,
    val roots: List<String> = emptyList(),
    val path: String? = null,
    val items: List<CloudPickerRow> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: CloudFailureReason? = null
) {
    val canGoUp: Boolean
        get() = connected && !rootMode && !(fullDisk && path == "/")
}

private data class PickerBatch(
    val rows: List<CloudPickerRow>,
    val hasMore: Boolean,
    val nextStart: Int
)

/**
 * Browses the already-authorized Netdisk scope for a single video or subtitle.
 *
 * It deliberately reuses BaiduAccountManager and CloudMusicRepository instead
 * of starting a second OAuth flow: music already owns the connection, token
 * refresh, directory authorization and dlink handling. If there is no active
 * connection the picker points the parent back to the existing Netdisk page,
 * where the established OAuth flow can run.
 */
class CloudVideoPickerViewModel(
    private val appContext: Context,
    private val cloudRepository: CloudMusicRepository,
    private val accountManager: BaiduAccountManager
) : ViewModel() {

    private val _state = MutableStateFlow(CloudPickerUiState())
    val state: StateFlow<CloudPickerUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<CloudFailureReason>(extraBufferCapacity = 8)
    val events: SharedFlow<CloudFailureReason> = _events.asSharedFlow()

    private var started = false
    private var mode = CloudPickMode.VIDEO
    private var activeRoots: List<String> = emptyList()
    private var nextStart = 0
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var latestAccount: CloudAccountState = accountManager.state.value

    init {
        viewModelScope.launch {
            accountManager.state.collect { account ->
                latestAccount = account
                if (started) applyAccount(account)
            }
        }
    }

    fun start(pickMode: CloudPickMode) {
        if (started) return
        started = true
        mode = pickMode
        _state.update { it.copy(mode = pickMode) }
        applyAccount(latestAccount)
    }

    fun openFolder(folder: CloudFolder) {
        if (!_state.value.connected) return
        openPath(folder.path)
    }

    fun goUp(): Boolean {
        val current = _state.value
        if (!current.connected || current.rootMode) return false
        val path = current.path ?: return false
        val fullDisk = CloudPathPolicy.isFullDisk(activeRoots)
        if (fullDisk && path == "/") return false
        if (!fullDisk && path in activeRoots) {
            showRoots(activeRoots)
            return true
        }
        val parent = parentPath(path)
        if (parent == path) return false
        openPath(parent)
        return true
    }

    fun refresh() {
        val current = _state.value
        if (!current.connected || current.loading) return
        if (current.rootMode) {
            showRoots(activeRoots)
        } else {
            current.path?.let(::openPath)
        }
    }

    /** The cloud folder the parent is currently browsing, for folder picking. */
    fun currentFolder(): CloudFolderPick? {
        val current = _state.value
        if (!current.connected || current.rootMode) return null
        val path = current.path ?: return null
        val name = path.trimEnd('/').substringAfterLast('/').ifBlank { path }
        return CloudFolderPick(path = path, name = name)
    }

    /**
     * Instant lookup constrained to rows already loaded on the panel. Selecting a video
     * never triggers extra folder requests; the user can still attach any subtitle later.
     */
    fun findLoadedMatchingSubtitle(video: CloudFile): CloudFile? {
        if (_state.value.mode != CloudPickMode.VIDEO) return null
        val loaded = _state.value.items.filterIsInstance<CloudPickerRow.File>().map { it.file }
        return CloudSubtitleMatcher.bestMatch(video, loaded)
    }

    /**
     * Searches the video's folder for a same-name SRT/VTT sidecar.  Already-loaded
     * rows are checked first, then remaining pages are scanned (bounded), so the
     * common case costs no extra request and a large folder cannot spin forever.
     */
    suspend fun findMatchingSubtitle(video: CloudFile): CloudFile? {
        val current = _state.value
        if (current.mode != CloudPickMode.VIDEO) return null
        val loaded = current.items.filterIsInstance<CloudPickerRow.File>().map { it.file }
        CloudSubtitleMatcher.bestMatch(video, loaded)?.let { return it }

        val folder = video.path.substringBeforeLast('/', "").ifEmpty { "/" }
        var start = 0
        var pages = 0
        val found = ArrayList<CloudFile>()
        while (pages < MAX_SUBTITLE_SEARCH_PAGES) {
            val page = try {
                cloudRepository.listFiles(folder, start, PAGE_SIZE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                break
            }
            found.addAll(page.files.filter { CloudLearningFiles.isSubtitle(it) })
            val best = CloudSubtitleMatcher.bestMatch(video, found)
            if (best != null && CloudSubtitleMatcher.score(video.fileName, best.fileName) >= 100) {
                return best
            }
            pages++
            if (!page.hasMore || page.nextStart <= start) break
            start = page.nextStart
        }
        return CloudSubtitleMatcher.bestMatch(video, found)
    }

    fun loadMore() {
        val current = _state.value
        val path = current.path
        if (!current.connected || current.rootMode || current.loading || current.loadingMore ||
            !current.hasMore || path == null || loadMoreJob?.isActive == true
        ) return
        loadMoreJob = viewModelScope.launch {
            _state.update { if (it.path == path) it.copy(loadingMore = true) else it }
            try {
                val batch = fetchBatch(path, nextStart)
                if (!isCurrent(path)) return@launch
                nextStart = batch.nextStart
                _state.update { value ->
                    if (value.path != path) {
                        value
                    } else {
                        value.copy(
                            items = mergeRows(value.items, batch.rows),
                            loadingMore = false,
                            hasMore = batch.hasMore
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (isCurrent(path)) {
                    _state.update { it.copy(loadingMore = false) }
                    _events.emit(e.reason)
                }
            } catch (e: Exception) {
                if (isCurrent(path)) {
                    _state.update { it.copy(loadingMore = false) }
                    _events.emit(CloudFailureReason.UNKNOWN)
                }
            }
        }
    }

    private fun applyAccount(account: CloudAccountState) {
        when (account) {
            is CloudAccountState.Connected -> {
                val roots = CloudPathPolicy.normalizeRoots(account.authorizedPaths)
                if (_state.value.connected && activeRoots == roots) return
                activeRoots = roots
                if (roots.isNotEmpty() && CloudPathPolicy.isFullDisk(roots)) {
                    openPath("/")
                } else {
                    showRoots(roots)
                }
            }
            else -> {
                loadJob?.cancel()
                loadMoreJob?.cancel()
                activeRoots = emptyList()
                _state.value = CloudPickerUiState(mode = mode, connected = false)
            }
        }
    }

    private fun showRoots(roots: List<String>) {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        _state.value = CloudPickerUiState(
            mode = mode,
            connected = true,
            rootMode = true,
            fullDisk = false,
            roots = roots,
            items = roots
                .sortedWith { a, b -> NaturalNameComparator.compare(rootLabel(a), rootLabel(b)) }
                .map { path ->
                    CloudPickerRow.Folder(
                        folder = CloudFolder(name = rootLabel(path), path = path),
                        authorizedRoot = true
                    )
                }
        )
    }

    private fun openPath(rawPath: String) {
        // activeRoots is only non-empty for a connected session. Do not check
        // _state.connected here: the first call arrives from applyAccount()
        // before the state flips from its initial disconnected value (this
        // matters for full-disk accounts, which open "/" immediately).
        val roots = activeRoots
        if (roots.isEmpty()) return
        val normalized = CloudPathPolicy.normalize(rawPath)
        if (!CloudPathPolicy.isWithin(normalized, roots)) return
        loadJob?.cancel()
        loadMoreJob?.cancel()
        nextStart = 0
        _state.value = CloudPickerUiState(
            mode = mode,
            connected = true,
            rootMode = false,
            fullDisk = CloudPathPolicy.isFullDisk(roots),
            roots = roots,
            path = normalized,
            loading = true
        )
        loadJob = viewModelScope.launch {
            try {
                val batch = fetchBatch(normalized, 0)
                if (!isCurrent(normalized)) return@launch
                nextStart = batch.nextStart
                _state.update { value ->
                    if (value.path != normalized) {
                        value
                    } else {
                        value.copy(
                            items = batch.rows,
                            loading = false,
                            hasMore = batch.hasMore,
                            error = null
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (isCurrent(normalized) && _state.value.items.isEmpty()) {
                    // Keep the last navigation target so retry reloads the same folder.
                    _state.update { it.copy(loading = false, error = e.reason) }
                }
            } catch (e: Exception) {
                if (isCurrent(normalized) && _state.value.items.isEmpty()) {
                    _state.update { it.copy(loading = false, error = CloudFailureReason.UNKNOWN) }
                }
            }
        }
    }

    private suspend fun fetchBatch(path: String, start: Int): PickerBatch {
        var cursor = start
        var hasMore = false
        var pages = 0
        val folders = LinkedHashMap<String, CloudPickerRow.Folder>()
        val files = LinkedHashMap<Long, CloudPickerRow.File>()
        while (pages < MAX_PAGES_PER_BATCH) {
            val page = cloudRepository.listFiles(path, cursor, PAGE_SIZE)
            page.folders.forEach { folders[it.path] = CloudPickerRow.Folder(it) }
            page.files.forEach { file ->
                val accepted = when (mode) {
                    CloudPickMode.VIDEO -> CloudLearningFiles.isVideo(file)
                    CloudPickMode.SUBTITLE -> CloudLearningFiles.isSubtitle(file)
                    CloudPickMode.FOLDER ->
                        CloudLearningFiles.isVideo(file) || CloudLearningFiles.isSubtitle(file)
                    CloudPickMode.AUDIO -> isCloudAudio(file)
                }
                if (accepted) files[file.fsId] = CloudPickerRow.File(file)
            }
            cursor = page.nextStart
            hasMore = page.hasMore
            pages++
            if (!hasMore || folders.size + files.size >= TARGET_ITEMS) break
        }
        return PickerBatch(
            rows = sortedRows(folders, files),
            hasMore = hasMore,
            nextStart = cursor
        )
    }

    private fun mergeRows(existing: List<CloudPickerRow>, incoming: List<CloudPickerRow>): List<CloudPickerRow> {
        val folders = LinkedHashMap<String, CloudPickerRow.Folder>()
        val files = LinkedHashMap<Long, CloudPickerRow.File>()
        (existing + incoming).forEach { row ->
            when (row) {
                is CloudPickerRow.Folder -> folders[row.folder.path] = row
                is CloudPickerRow.File -> files[row.file.fsId] = row
            }
        }
        return sortedRows(folders, files)
    }

    private fun sortedRows(
        folders: Map<String, CloudPickerRow.Folder>,
        files: Map<Long, CloudPickerRow.File>
    ): List<CloudPickerRow> {
        val sortedFolders = folders.values.sortedWith { a, b ->
            NaturalNameComparator.compare(a.folder.name, b.folder.name)
        }
        val sortedFiles = files.values.sortedWith { a, b ->
            NaturalNameComparator.compare(a.file.fileName, b.file.fileName)
        }
        return sortedFolders + sortedFiles
    }

    private fun isCurrent(path: String): Boolean {
        val value = _state.value
        return value.connected && !value.rootMode && value.path == path
    }

    private fun isCloudAudio(file: CloudFile): Boolean =
        file.category != 1 && AudioFormats.isSupported(file.fileName)

    private fun rootLabel(path: String): String {
        if (path == "/") return appContext.getString(R.string.cloud_root_my_netdisk)
        return path.substringAfterLast('/').ifBlank { path }
    }

    private fun parentPath(path: String): String {
        val trimmed = path.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return if (index <= 0) "/" else trimmed.substring(0, index)
    }

    companion object {
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES_PER_BATCH = 5
        private const val TARGET_ITEMS = 30
        private const val MAX_SUBTITLE_SEARCH_PAGES = 25
    }
}
