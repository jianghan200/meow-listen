package com.android.musicplayer.presentation.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.StarRules
import com.android.musicplayer.learning.model.QuizQuestion
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class QuizMode { SEGMENT, EPISODE }

data class VideoQuizUiState(
    val loading: Boolean = true,
    val questions: List<QuizQuestion> = emptyList(),
    val index: Int = 0,
    val selectedIndex: Int? = null,
    val answeredCorrectly: Boolean = false,
    val wrongAttempts: Int = 0,
    val firstTryCorrect: Int = 0,
    val saving: Boolean = false,
    val finished: Boolean = false,
    val stars: Int = 0,
    val empty: Boolean = false,
    val loadError: Boolean = false,
    val saveError: Boolean = false,
    val completedWithoutQuiz: Boolean = false
) {
    val question: QuizQuestion? get() = questions.getOrNull(index)
    val total: Int get() = questions.size
}

class VideoQuizViewModel(
    private val repository: LessonRepository
) : ViewModel() {

    private val _state = MutableStateFlow(VideoQuizUiState())
    val state: StateFlow<VideoQuizUiState> = _state.asStateFlow()

    private var startedKey: String? = null
    private var mode: QuizMode = QuizMode.SEGMENT
    private var lessonId: String = ""
    private var segmentId: String? = null
    private var loadJob: Job? = null

    fun start(lessonId: String, segmentId: String?, mode: QuizMode) {
        val key = "$mode:$lessonId:${segmentId.orEmpty()}"
        if (startedKey == key) return
        startedKey = key
        this.mode = mode
        this.lessonId = lessonId
        this.segmentId = segmentId
        _state.value = VideoQuizUiState(loading = true)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val questions = if (mode == QuizMode.EPISODE) {
                    repository.getEpisodeQuiz(lessonId)
                } else {
                    repository.getLessonDetail(lessonId)
                        ?.segments
                        ?.firstOrNull { it.id == segmentId }
                        ?.quiz
                        .orEmpty()
                }
                if (questions.isEmpty()) {
                    if (mode == QuizMode.EPISODE) {
                        val done = runCatching { repository.completeEpisode(lessonId, 0, 0) }
                            .getOrDefault(false)
                        _state.value = VideoQuizUiState(
                            loading = false,
                            finished = done,
                            empty = !done,
                            completedWithoutQuiz = done
                        )
                    } else {
                        _state.value = VideoQuizUiState(loading = false, empty = true)
                    }
                } else {
                    _state.value = VideoQuizUiState(
                        loading = false,
                        questions = questions
                    )
                }
            } catch (e: Exception) {
                _state.value = VideoQuizUiState(loading = false, loadError = true)
            }
        }
    }

    fun selectOption(index: Int) {
        val current = _state.value
        if (current.loading || current.saving || current.finished || current.empty) return
        if (current.answeredCorrectly) return
        val question = current.question ?: return
        if (index !in question.options.indices) return
        if (index == question.answerIndex) {
            val firstTry = current.wrongAttempts == 0
            _state.update {
                it.copy(
                    selectedIndex = index,
                    answeredCorrectly = true,
                    firstTryCorrect = it.firstTryCorrect + if (firstTry) 1 else 0
                )
            }
        } else {
            _state.update {
                it.copy(
                    selectedIndex = index,
                    wrongAttempts = it.wrongAttempts + 1,
                    answeredCorrectly = false
                )
            }
        }
    }

    fun nextQuestion() {
        val current = _state.value
        if (!current.answeredCorrectly || current.saving || current.finished) return
        if (current.index + 1 < current.questions.size) {
            _state.update {
                it.copy(
                    index = it.index + 1,
                    selectedIndex = null,
                    answeredCorrectly = false,
                    wrongAttempts = 0
                )
            }
        } else {
            submit()
        }
    }

    fun retrySave() {
        val current = _state.value
        if (!current.finished && current.questions.isNotEmpty() && current.answeredCorrectly &&
            current.index == current.questions.lastIndex
        ) {
            submit()
        }
    }

    private fun submit() {
        val current = _state.value
        if (current.saving || current.finished) return
        val stars = StarRules.starsFor(current.firstTryCorrect, current.questions.size)
        _state.update { it.copy(saving = true, saveError = false, stars = stars) }
        viewModelScope.launch {
            try {
                val ok = if (mode == QuizMode.EPISODE) {
                    repository.completeEpisode(
                        lessonId = lessonId,
                        firstTryCorrect = current.firstTryCorrect,
                        totalQuestions = current.questions.size
                    )
                } else {
                    repository.completeSegment(
                        lessonId = lessonId,
                        segmentId = segmentId.orEmpty(),
                        firstTryCorrect = current.firstTryCorrect,
                        totalQuestions = current.questions.size
                    )
                }
                _state.update {
                    it.copy(
                        saving = false,
                        finished = true,
                        stars = if (ok) stars else it.stars,
                        saveError = false
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(saving = false, saveError = true) }
            }
        }
    }
}
