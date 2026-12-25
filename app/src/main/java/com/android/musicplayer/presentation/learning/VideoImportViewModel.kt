package com.android.musicplayer.presentation.learning

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.learning.domain.CloudSubtitleReader
import com.android.musicplayer.learning.domain.CloudVideoFolderScanner
import com.android.musicplayer.learning.domain.CloudVideoMetadataReader
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.PickedVideo
import com.android.musicplayer.learning.domain.SubtitleFileReader
import com.android.musicplayer.learning.domain.SubtitleTooLargeException
import com.android.musicplayer.learning.domain.VideoFolderScanner
import com.android.musicplayer.learning.domain.VideoMetadataReader
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleParseException
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.utils.userMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

enum class ImportLoading { READING_VIDEO, PARSING_SUBTITLE, IMPORTING, IMPORTING_FOLDER }
enum class ImportRetryTarget {
    NONE, VIDEO, SUBTITLE, CLOUD_VIDEO, CLOUD_SUBTITLE, FOLDER, CLOUD_FOLDER
}

data class FolderImportProgress(
    val folderName: String,
    val done: Int,
    val total: Int
)

data class VideoImportUiState(
    val video: PickedVideo? = null,
    val loading: ImportLoading? = null,
    val error: String? = null,
    val retryTarget: ImportRetryTarget = ImportRetryTarget.NONE,
    val importedLessonId: String? = null,
    val importedLessonLocked: Boolean = false,
    val matchedSubtitleName: String? = null,
    val folderProgress: FolderImportProgress? = null,
    val importedFolderKey: String? = null,
    val importedFolderName: String? = null,
    val importedFolderCount: Int = 0,
    val importedFolderMatchedSubtitles: Int = 0,
    val importedFolderSkipped: Int = 0
)

class VideoImportViewModel(
    private val appContext: Context,
    private val lessonRepository: LessonRepository,
    private val cloudVideoFolderScanner: CloudVideoFolderScanner,
    @Suppress("unused")
    private val cloudVideoMetadataReader: CloudVideoMetadataReader,
    private val cloudSubtitleReader: CloudSubtitleReader
) : ViewModel() {

    private val metadataReader = VideoMetadataReader(appContext)
    private val folderScanner = VideoFolderScanner(appContext)
    private val _state = MutableStateFlow(VideoImportUiState())
    val state: StateFlow<VideoImportUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var imported = false

    fun onVideoPicked(uri: Uri) {
        if (imported || _state.value.loading != null) return
        deleteOldThumbnailIfNeeded()
        job?.cancel()
        try {
            if (!VideoMetadataReader.persistPermission(appContext, uri)) {
                _state.value = VideoImportUiState(
                    loading = null,
                    error = appContext.getString(R.string.video_import_persist_failed),
                    retryTarget = ImportRetryTarget.VIDEO
                )
                return
            }
            val quick = metadataReader.readQuick(uri)
            _state.value = VideoImportUiState(video = quick)

            // Local file: if a same-name SRT/VTT sits next to the video, import it
            // automatically instead of asking the parent to pick the subtitle again.
            if (uri.scheme == "file") {
                job = viewModelScope.launch {
                    val matched = runCatching { folderScanner.findSubtitleForVideo(uri) }.getOrNull()
                        ?: return@launch
                    if (imported || _state.value.video == null) return@launch
                    _state.value = _state.value.copy(
                        matchedSubtitleName = matched.fileName,
                        loading = ImportLoading.PARSING_SUBTITLE,
                        error = null
                    )
                    try {
                        val loaded = SubtitleFileReader.load(appContext, matched.uri)
                        _state.value = _state.value.copy(loading = ImportLoading.IMPORTING)
                        commitImport(
                            loaded.source,
                            loaded.cues,
                            matchedSubtitleName = matched.fileName
                        )
                    } catch (e: SubtitleTooLargeException) {
                        subtitleImportFailed(
                            error = e.message ?: appContext.getString(
                                R.string.video_import_subtitle_file_too_large
                            ),
                            retryTarget = ImportRetryTarget.SUBTITLE
                        )
                    } catch (e: SubtitleParseException) {
                        subtitleImportFailed(
                            error = e.message ?: appContext.getString(R.string.video_import_failed_title),
                            retryTarget = ImportRetryTarget.SUBTITLE
                        )
                    } catch (e: Exception) {
                        subtitleImportFailed(
                            error = appContext.getString(R.string.video_error_generic),
                            retryTarget = ImportRetryTarget.SUBTITLE
                        )
                    }
                }
            }
        } catch (e: SecurityException) {
            _state.value = VideoImportUiState(
                loading = null,
                error = appContext.getString(R.string.video_import_persist_failed),
                retryTarget = ImportRetryTarget.VIDEO
            )
        } catch (e: Exception) {
            _state.value = VideoImportUiState(
                loading = null,
                error = appContext.getString(R.string.video_error_generic),
                retryTarget = ImportRetryTarget.VIDEO
            )
        }
    }

    /**
     * Imports every video inside a user-selected folder. Each video is paired with
     * its same-name subtitle in the same directory; videos without a subtitle are
     * imported as "待添加字幕" and can also auto-match when playback starts.
     */
    fun onFolderPicked(folderUri: Uri) {
        if (imported || _state.value.loading != null) return
        deleteOldThumbnailIfNeeded()
        job?.cancel()
        _state.value = VideoImportUiState(loading = ImportLoading.IMPORTING_FOLDER)
        job = viewModelScope.launch {
            val scanned = try {
                folderScanner.scan(folderUri)
            } catch (e: SecurityException) {
                folderImportFailed(appContext.getString(R.string.video_import_folder_no_permission))
                return@launch
            } catch (e: Exception) {
                folderImportFailed(appContext.getString(R.string.video_import_folder_read_failed))
                return@launch
            }
            if (scanned.videos.isEmpty()) {
                folderImportFailed(
                    appContext.getString(R.string.video_import_folder_empty, scanned.folderName)
                )
                return@launch
            }

            var importedCount = 0
            var matchedSubtitleCount = 0
            var skippedCount = 0
            _state.value = _state.value.copy(
                folderProgress = FolderImportProgress(
                    folderName = scanned.folderName,
                    done = 0,
                    total = scanned.videos.size
                )
            )
            scanned.videos.forEachIndexed { index, candidate ->
                var thumbnailPath: String? = null
                try {
                    val video = metadataReader.read(candidate.videoUri)
                    thumbnailPath = video.thumbnailPath
                    val loadedSubtitle = candidate.subtitleUri?.let { subtitleUri ->
                        runCatching { SubtitleFileReader.load(appContext, subtitleUri) }.getOrNull()
                    }
                    val cues = loadedSubtitle?.cues.orEmpty()
                    val source = if (cues.isNotEmpty()) {
                        loadedSubtitle?.source ?: SubtitleSource.NONE
                    } else {
                        SubtitleSource.NONE
                    }
                    lessonRepository.importLesson(
                        LessonImportInput(
                            title = video.title,
                            videoUri = video.uri.toString(),
                            videoDisplayName = video.displayName,
                            videoMimeType = video.mimeType,
                            videoDurationMs = video.durationMs,
                            thumbnailPath = video.thumbnailPath,
                            subtitleSource = source,
                            cues = cues,
                            sourceType = video.sourceType,
                            remoteFsId = video.remoteFsId,
                            remotePath = video.remotePath,
                            folderKey = scanned.folderKey,
                            folderName = scanned.folderName,
                            unlockImmediately = true
                        )
                    )
                    importedCount += 1
                    if (cues.isNotEmpty()) matchedSubtitleCount += 1
                } catch (e: Exception) {
                    skippedCount += 1
                    thumbnailPath?.let { path -> runCatching { File(path).delete() } }
                }
                _state.value = _state.value.copy(
                    folderProgress = FolderImportProgress(
                        folderName = scanned.folderName,
                        done = index + 1,
                        total = scanned.videos.size
                    )
                )
            }
            if (importedCount == 0) {
                folderImportFailed(
                    appContext.getString(R.string.video_import_folder_no_playable, scanned.folderName)
                )
                return@launch
            }
            imported = true
            _state.value = VideoImportUiState(
                importedFolderKey = scanned.folderKey,
                importedFolderName = scanned.folderName,
                importedFolderCount = importedCount,
                importedFolderMatchedSubtitles = matchedSubtitleCount,
                importedFolderSkipped = skippedCount
            )
        }
    }

    private fun folderImportFailed(message: String) {
        _state.value = VideoImportUiState(
            error = message,
            retryTarget = ImportRetryTarget.FOLDER
        )
    }

    /**
     * Imports every video inside a user-selected Baidu Netdisk folder. Same model as
     * the local folder import: only the Netdisk address is stored (no dlink/metadata
     * network work), subtitles are matched by file name in the same cloud directory
     * and downloaded lazily per video, and unmatched videos import as “待添加字幕”.
     */
    fun onCloudFolderPicked(pick: CloudFolderPick) {
        if (imported || _state.value.loading != null) return
        deleteOldThumbnailIfNeeded()
        job?.cancel()
        _state.value = VideoImportUiState(loading = ImportLoading.IMPORTING_FOLDER)
        job = viewModelScope.launch {
            val scanned = try {
                cloudVideoFolderScanner.scan(pick.path, pick.name)
            } catch (e: CloudException) {
                cloudFolderImportFailed(e.userMessage(appContext))
                return@launch
            } catch (e: Exception) {
                cloudFolderImportFailed(appContext.getString(R.string.video_error_generic))
                return@launch
            }
            if (scanned.videos.isEmpty()) {
                cloudFolderImportFailed(
                    appContext.getString(R.string.video_import_folder_empty, scanned.folderName)
                )
                return@launch
            }

            var importedCount = 0
            var matchedSubtitleCount = 0
            var skippedCount = 0
            _state.value = _state.value.copy(
                folderProgress = FolderImportProgress(
                    folderName = scanned.folderName,
                    done = 0,
                    total = scanned.videos.size
                )
            )
            scanned.videos.forEachIndexed { index, candidate ->
                try {
                    val video = CloudVideoMetadataReader.fromFile(candidate.video)
                    val loadedSubtitle = candidate.subtitle?.let { subtitle ->
                        runCatching { cloudSubtitleReader.load(subtitle) }.getOrNull()
                    }
                    val cues = loadedSubtitle?.cues.orEmpty()
                    val source = if (cues.isNotEmpty()) {
                        loadedSubtitle?.source ?: SubtitleSource.NONE
                    } else {
                        SubtitleSource.NONE
                    }
                    lessonRepository.importLesson(
                        LessonImportInput(
                            title = video.title,
                            videoUri = video.uri.toString(),
                            videoDisplayName = video.displayName,
                            videoMimeType = video.mimeType,
                            videoDurationMs = video.durationMs,
                            thumbnailPath = video.thumbnailPath,
                            subtitleSource = source,
                            cues = cues,
                            sourceType = video.sourceType,
                            remoteFsId = video.remoteFsId,
                            remotePath = video.remotePath,
                            folderKey = scanned.folderKey,
                            folderName = scanned.folderName,
                            unlockImmediately = true
                        )
                    )
                    importedCount += 1
                    if (cues.isNotEmpty()) matchedSubtitleCount += 1
                } catch (e: Exception) {
                    skippedCount += 1
                }
                _state.value = _state.value.copy(
                    folderProgress = FolderImportProgress(
                        folderName = scanned.folderName,
                        done = index + 1,
                        total = scanned.videos.size
                    )
                )
            }
            if (importedCount == 0) {
                cloudFolderImportFailed(
                    appContext.getString(
                        R.string.video_import_folder_no_playable,
                        scanned.folderName
                    )
                )
                return@launch
            }
            imported = true
            _state.value = VideoImportUiState(
                importedFolderKey = scanned.folderKey,
                importedFolderName = scanned.folderName,
                importedFolderCount = importedCount,
                importedFolderMatchedSubtitles = matchedSubtitleCount,
                importedFolderSkipped = skippedCount
            )
        }
    }

    private fun cloudFolderImportFailed(message: String) {
        _state.value = VideoImportUiState(
            error = message,
            retryTarget = ImportRetryTarget.CLOUD_FOLDER
        )
    }

    fun onCloudVideoPicked(file: CloudFile, matchedSubtitle: CloudFile? = null) {
        if (imported || _state.value.loading != null) return
        deleteOldThumbnailIfNeeded()
        job?.cancel()
        // Store only the Netdisk address; no dlink/network metadata work while adding.
        val video = CloudVideoMetadataReader.fromFile(file)
        _state.value = VideoImportUiState(
            video = video,
            matchedSubtitleName = matchedSubtitle?.fileName
        )
        if (matchedSubtitle == null) return
        _state.value = _state.value.copy(loading = ImportLoading.PARSING_SUBTITLE)
        job = viewModelScope.launch {
            try {
                val loaded = cloudSubtitleReader.load(matchedSubtitle)
                _state.value = _state.value.copy(loading = ImportLoading.IMPORTING)
                commitImport(loaded.source, loaded.cues)
            } catch (e: CloudException) {
                subtitleImportFailed(
                    error = e.userMessage(appContext),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            } catch (e: SubtitleTooLargeException) {
                subtitleImportFailed(
                    error = e.message ?: appContext.getString(R.string.video_import_subtitle_file_too_large),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            } catch (e: SubtitleParseException) {
                subtitleImportFailed(
                    error = e.message ?: appContext.getString(R.string.video_import_failed_title),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            } catch (e: Exception) {
                subtitleImportFailed(
                    error = appContext.getString(R.string.video_error_generic),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            }
        }
    }

    fun onSubtitlePicked(uri: Uri) {
        if (_state.value.video == null || imported || _state.value.loading != null) return
        _state.value = _state.value.copy(loading = ImportLoading.PARSING_SUBTITLE, error = null)
        job?.cancel()
        job = viewModelScope.launch {
            try {
                val loaded = SubtitleFileReader.load(appContext, uri)
                _state.value = _state.value.copy(loading = ImportLoading.IMPORTING)
                commitImport(loaded.source, loaded.cues)
            } catch (e: SubtitleTooLargeException) {
                subtitleImportFailed(
                    error = e.message ?: appContext.getString(R.string.video_import_subtitle_file_too_large),
                    retryTarget = ImportRetryTarget.SUBTITLE
                )
            } catch (e: SubtitleParseException) {
                subtitleImportFailed(
                    error = e.message ?: appContext.getString(R.string.video_import_failed_title),
                    retryTarget = ImportRetryTarget.SUBTITLE
                )
            } catch (e: Exception) {
                subtitleImportFailed(
                    error = appContext.getString(R.string.video_error_generic),
                    retryTarget = ImportRetryTarget.SUBTITLE
                )
            }
        }
    }

    fun onCloudSubtitlePicked(file: CloudFile) {
        if (_state.value.video == null || imported || _state.value.loading != null) return
        _state.value = _state.value.copy(loading = ImportLoading.PARSING_SUBTITLE, error = null)
        job?.cancel()
        job = viewModelScope.launch {
            try {
                val loaded = cloudSubtitleReader.load(file)
                _state.value = _state.value.copy(loading = ImportLoading.IMPORTING)
                commitImport(loaded.source, loaded.cues)
            } catch (e: CloudException) {
                subtitleImportFailed(
                    error = e.userMessage(appContext),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            } catch (e: SubtitleTooLargeException) {
                subtitleImportFailed(
                    error = e.message ?: appContext.getString(R.string.video_import_subtitle_file_too_large),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            } catch (e: SubtitleParseException) {
                subtitleImportFailed(
                    error = e.message ?: appContext.getString(R.string.video_import_failed_title),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            } catch (e: Exception) {
                subtitleImportFailed(
                    error = appContext.getString(R.string.video_error_generic),
                    retryTarget = ImportRetryTarget.CLOUD_SUBTITLE
                )
            }
        }
    }

    fun importWithoutSubtitle() {
        if (_state.value.video == null || imported || _state.value.loading != null) return
        _state.value = _state.value.copy(loading = ImportLoading.IMPORTING, error = null)
        job?.cancel()
        job = viewModelScope.launch {
            try {
                commitImport(SubtitleSource.NONE, emptyList())
            } catch (e: Exception) {
                subtitleImportFailed(
                    error = appContext.getString(R.string.video_error_generic),
                    retryTarget = ImportRetryTarget.NONE
                )
            }
        }
    }

    private suspend fun commitImport(
        source: String,
        cues: List<SubtitleCue>,
        matchedSubtitleName: String? = null
    ) {
        val video = _state.value.video ?: return
        val id = lessonRepository.importLesson(
            LessonImportInput(
                title = video.title,
                videoUri = video.uri.toString(),
                videoDisplayName = video.displayName,
                videoMimeType = video.mimeType,
                videoDurationMs = video.durationMs,
                thumbnailPath = video.thumbnailPath,
                subtitleSource = source,
                cues = cues,
                sourceType = video.sourceType,
                remoteFsId = video.remoteFsId,
                remotePath = video.remotePath
            )
        )
        val unlocked = runCatching { lessonRepository.getLessonSummary(id)?.unlocked != false }
            .getOrDefault(true)
        imported = true
        _state.value = _state.value.copy(
            loading = null,
            error = null,
            retryTarget = ImportRetryTarget.NONE,
            importedLessonId = id,
            importedLessonLocked = !unlocked,
            matchedSubtitleName = matchedSubtitleName ?: _state.value.matchedSubtitleName
        )
    }

    private fun subtitleImportFailed(error: String, retryTarget: ImportRetryTarget) {
        _state.value = _state.value.copy(
            loading = null,
            error = error,
            retryTarget = retryTarget
        )
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null, retryTarget = ImportRetryTarget.NONE)
    }

    fun consumeImportedLesson() {
        _state.value = _state.value.copy(importedLessonId = null)
    }

    override fun onCleared() {
        if (!imported) deleteCurrentThumbnail()
        super.onCleared()
    }

    private fun deleteOldThumbnailIfNeeded() {
        if (imported) return
        deleteCurrentThumbnail()
    }

    private fun deleteCurrentThumbnail() {
        val path = _state.value.video?.thumbnailPath ?: return
        runCatching { File(path).delete() }
        _state.value.video?.let { video ->
            _state.value = _state.value.copy(video = video.copy(thumbnailPath = null))
        }
    }
}
