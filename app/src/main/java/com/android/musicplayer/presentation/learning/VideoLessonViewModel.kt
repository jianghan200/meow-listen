package com.android.musicplayer.presentation.learning

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.account.LearningAiException
import com.android.musicplayer.learning.account.LearningAiRepository
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LessonDetail
import com.android.musicplayer.learning.model.SegmentContent
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class LessonLoadError { NOT_FOUND, LOCKED, GENERIC }
enum class AiContext { SUBTITLE, PRONUNCIATION }

sealed interface LessonEvent {
    data object Deleted : LessonEvent
    data object SubtitleGenerated : LessonEvent
    data class AiFailure(val code: String, val context: AiContext) : LessonEvent
}

data class LessonUiState(
    val loading: Boolean = true,
    val detail: LessonDetail? = null,
    val currentSegmentIndex: Int = 0,
    val translationVisible: Boolean = false,
    val error: LessonLoadError? = null,
    val nextLessonId: String? = null,
    val subtitleUpdating: Boolean = false,
    val aiSubtitleBusy: Boolean = false,
    val pronunciationBusy: Boolean = false,
    val pronunciationSegmentId: String? = null,
    val pronunciationScore: Int? = null,
    val pronunciationRecognized: String? = null
)

class VideoLessonViewModel(
    private val repository: LessonRepository,
    private val aiRepository: LearningAiRepository
) : ViewModel() {

    private val _state = MutableStateFlow(LessonUiState())
    val state: StateFlow<LessonUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<LessonEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<LessonEvent> = _events.asSharedFlow()

    private var lessonId: String? = null
    private var refreshJob: Job? = null

    fun load(id: String) {
        val changed = lessonId != id
        lessonId = id
        if (changed) {
            _state.value = LessonUiState(loading = true)
        }
        refreshInternal()
    }

    fun refresh() = refreshInternal()

    fun currentSegment(): SegmentContent? {
        val value = _state.value
        return value.detail?.segments?.getOrNull(value.currentSegmentIndex)
    }

    private fun refreshInternal() {
        val id = lessonId ?: return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (_state.value.detail == null) {
                _state.update { it.copy(loading = true, error = null) }
            }
            try {
                val detail = repository.getLessonDetail(id)
                if (detail == null) {
                    _state.update {
                        it.copy(
                            loading = false,
                            detail = null,
                            error = LessonLoadError.NOT_FOUND
                        )
                    }
                    return@launch
                }
                if (!detail.summary.unlocked) {
                    _state.update {
                        it.copy(
                            loading = false,
                            detail = detail,
                            error = LessonLoadError.LOCKED
                        )
                    }
                    return@launch
                }
                val segments = detail.segments
                val unlocked = detail.unlockedSegmentCount.coerceAtLeast(0)
                val maxIndex = if (segments.isEmpty()) 0 else (unlocked - 1).coerceAtLeast(0)
                val index = if (segments.isEmpty()) 0 else detail.summary.currentSegmentIndex.coerceIn(0, maxIndex)
                val nextId = if (detail.episodeQuizPassed) repository.getNextLessonId(id) else null
                _state.update {
                    it.copy(
                        loading = false,
                        detail = detail,
                        currentSegmentIndex = index,
                        error = null,
                        nextLessonId = nextId,
                        subtitleUpdating = false
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        error = LessonLoadError.GENERIC,
                        subtitleUpdating = false
                    )
                }
            }
        }
    }

    fun updateThumbnail(path: String) {
        val id = lessonId ?: return
        viewModelScope.launch {
            runCatching { repository.updateThumbnail(id, path) }
            _state.update { value ->
                val detail = value.detail ?: return@update value
                value.copy(
                    detail = detail.copy(
                        summary = detail.summary.copy(thumbnailPath = path)
                    )
                )
            }
        }
    }

    fun selectSegment(index: Int) {
        val id = lessonId ?: return
        val detail = _state.value.detail ?: return
        if (index < 0 || index >= detail.unlockedSegmentCount) return
        if (index == _state.value.currentSegmentIndex) return
        viewModelScope.launch {
            repository.setCurrentSegment(id, index)
            _state.update { it.copy(currentSegmentIndex = index) }
        }
    }

    fun toggleTranslation() {
        _state.update { it.copy(translationVisible = !it.translationVisible) }
    }

    fun replaceSubtitle(cues: List<SubtitleCue>, source: String) {
        val id = lessonId ?: return
        _state.update { it.copy(subtitleUpdating = true) }
        viewModelScope.launch {
            try {
                repository.replaceSubtitle(id, cues, source)
                refreshInternal()
            } catch (e: Exception) {
                _state.update { it.copy(subtitleUpdating = false) }
            }
        }
    }

    fun renameLesson(title: String) {
        val id = lessonId ?: return
        viewModelScope.launch {
            repository.renameLesson(id, title)
            refreshInternal()
        }
    }

    fun deleteLesson() {
        val id = lessonId ?: return
        viewModelScope.launch {
            repository.deleteLesson(id)
            _events.emit(LessonEvent.Deleted)
        }
    }

    fun completeCurrentSegmentWithoutQuiz() {
        val segment = currentSegment() ?: return
        completeSegmentWithoutQuiz(segment.id)
    }

    fun completeSegmentWithoutQuiz(segmentId: String) {
        completeSegment(segmentId, 0, 0)
    }

    /** 片中小考答完后结算该片段：只有第一次答对才加星，但答对即算完成片段。 */
    fun completeSegment(segmentId: String, firstTryCorrect: Int, totalQuestions: Int) {
        val id = lessonId ?: return
        viewModelScope.launch {
            repository.completeSegment(id, segmentId, firstTryCorrect, totalQuestions)
            refreshInternal()
        }
    }

    fun completeEpisodeWithoutQuiz() {
        val id = lessonId ?: return
        viewModelScope.launch {
            repository.completeEpisode(id, 0, 0)
            refreshInternal()
        }
    }

    fun saveRecording(segmentId: String, path: String?) {
        viewModelScope.launch {
            repository.saveRecording(segmentId, path)
            _state.update { value ->
                val detail = value.detail ?: return@update value
                val updated = detail.copy(
                    segments = detail.segments.map { segment ->
                        if (segment.id == segmentId) segment.copy(recordingPath = path) else segment
                    }
                )
                value.copy(detail = updated)
            }
        }
    }

    fun generateAiSubtitles() {
        val id = lessonId ?: return
        if (_state.value.aiSubtitleBusy) return
        val summary = _state.value.detail?.summary ?: return
        if (summary.isCloud) {
            // Cloud audio is streaming; extracting only its audio track is not
            // implemented yet. Point the parent at Netdisk/local subtitles.
            _events.tryEmit(LessonEvent.AiFailure("cloud_unsupported", AiContext.SUBTITLE))
            return
        }
        val uri = summary.videoUri
        _state.update { it.copy(aiSubtitleBusy = true) }
        viewModelScope.launch {
            try {
                val cues = aiRepository.generateSubtitles(Uri.parse(uri))
                repository.replaceSubtitle(id, cues, SubtitleSource.AI)
                refreshInternal()
                _events.emit(LessonEvent.SubtitleGenerated)
            } catch (e: LearningAiException) {
                _events.emit(LessonEvent.AiFailure(e.code, AiContext.SUBTITLE))
            } catch (e: Exception) {
                _events.emit(LessonEvent.AiFailure("generic", AiContext.SUBTITLE))
            } finally {
                _state.update { it.copy(aiSubtitleBusy = false) }
            }
        }
    }

    fun assessPronunciation(segmentId: String, audioFile: File, referenceText: String) {
        if (_state.value.pronunciationBusy) return
        val detail = _state.value.detail ?: return
        if (detail.segments.none { it.id == segmentId }) return
        _state.update { it.copy(pronunciationBusy = true) }
        viewModelScope.launch {
            try {
                val result = aiRepository.assessPronunciation(audioFile, referenceText)
                val score = result.scores.pronunciation.coerceIn(0, 100)
                val stars = when {
                    score >= 90 -> 3
                    score >= 75 -> 2
                    score >= 60 -> 1
                    else -> 0
                }
                repository.savePronunciation(segmentId, score, stars)
                _state.update { value ->
                    val currentDetail = value.detail ?: return@update value
                    val updated = currentDetail.copy(
                        segments = currentDetail.segments.map { segment ->
                            if (segment.id == segmentId) {
                                segment.copy(
                                    pronunciationScore = score,
                                    pronunciationStars = stars
                                )
                            } else {
                                segment
                            }
                        }
                    )
                    value.copy(
                        detail = updated,
                        pronunciationSegmentId = segmentId,
                        pronunciationScore = score,
                        pronunciationRecognized = result.recognizedText
                    )
                }
            } catch (e: LearningAiException) {
                _events.emit(LessonEvent.AiFailure(e.code, AiContext.PRONUNCIATION))
            } catch (e: Exception) {
                _events.emit(LessonEvent.AiFailure("generic", AiContext.PRONUNCIATION))
            } finally {
                _state.update { it.copy(pronunciationBusy = false) }
            }
        }
    }
}
