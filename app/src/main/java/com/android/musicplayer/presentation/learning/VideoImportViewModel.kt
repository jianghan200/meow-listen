package com.android.musicplayer.presentation.learning

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.learning.domain.CloudSubtitleReader
import com.android.musicplayer.learning.domain.CloudVideoMetadataReader
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.PickedVideo
import com.android.musicplayer.learning.domain.SubtitleFileReader
import com.android.musicplayer.learning.domain.SubtitleTooLargeException
import com.android.musicplayer.learning.domain.VideoMetadataException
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

enum class ImportLoading { READING_VIDEO, PARSING_SUBTITLE, IMPORTING }
enum class ImportRetryTarget { NONE, VIDEO, SUBTITLE, CLOUD_VIDEO, CLOUD_SUBTITLE }

data class VideoImportUiState(
    val video: PickedVideo? = null,
    val loading: ImportLoading? = null,
    val error: String? = null,
    val retryTarget: ImportRetryTarget = ImportRetryTarget.NONE,
    val importedLessonId: String? = null,
    val matchedSubtitleName: String? = null
)

class VideoImportViewModel(
    private val appContext: Context,
    private val lessonRepository: LessonRepository,
    private val cloudVideoMetadataReader: CloudVideoMetadataReader,
    private val cloudSubtitleReader: CloudSubtitleReader
) : ViewModel() {

    private val metadataReader = VideoMetadataReader(appContext)
    private val _state = MutableStateFlow(VideoImportUiState())
    val state: StateFlow<VideoImportUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var imported = false

    fun onVideoPicked(uri: Uri) {
        if (imported || _state.value.loading != null) return
        deleteOldThumbnailIfNeeded()
        _state.value = VideoImportUiState(loading = ImportLoading.READING_VIDEO)
        job?.cancel()
        job = viewModelScope.launch {
            try {
                if (!VideoMetadataReader.persistPermission(appContext, uri)) {
                    _state.value = VideoImportUiState(
                        loading = null,
                        error = appContext.getString(R.string.video_import_persist_failed),
                        retryTarget = ImportRetryTarget.VIDEO
                    )
                    return@launch
                }
                val video = metadataReader.read(uri)
                _state.value = VideoImportUiState(video = video)
            } catch (e: VideoMetadataException) {
                _state.value = VideoImportUiState(
                    loading = null,
                    error = e.message ?: appContext.getString(R.string.video_import_invalid_video),
                    retryTarget = ImportRetryTarget.VIDEO
                )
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
    }

    fun onCloudVideoPicked(file: CloudFile, matchedSubtitle: CloudFile? = null) {
        if (imported || _state.value.loading != null) return
        deleteOldThumbnailIfNeeded()
        _state.value = VideoImportUiState(loading = ImportLoading.READING_VIDEO)
        job?.cancel()
        job = viewModelScope.launch {
            val video = try {
                cloudVideoMetadataReader.read(file)
            } catch (e: CloudException) {
                _state.value = VideoImportUiState(
                    loading = null,
                    error = e.userMessage(appContext),
                    retryTarget = ImportRetryTarget.CLOUD_VIDEO
                )
                return@launch
            } catch (e: Exception) {
                _state.value = VideoImportUiState(
                    loading = null,
                    error = appContext.getString(R.string.video_import_cloud_video_failed),
                    retryTarget = ImportRetryTarget.CLOUD_VIDEO
                )
                return@launch
            }
            _state.value = VideoImportUiState(
                video = video,
                loading = if (matchedSubtitle != null) ImportLoading.PARSING_SUBTITLE else null,
                matchedSubtitleName = matchedSubtitle?.fileName
            )
            if (matchedSubtitle == null) return@launch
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

    private suspend fun commitImport(source: String, cues: List<SubtitleCue>) {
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
        imported = true
        _state.value = _state.value.copy(
            loading = null,
            error = null,
            retryTarget = ImportRetryTarget.NONE,
            importedLessonId = id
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
