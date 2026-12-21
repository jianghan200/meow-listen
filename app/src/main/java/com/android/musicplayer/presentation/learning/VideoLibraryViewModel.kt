package com.android.musicplayer.presentation.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.SubtitleCue
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class VideoLibraryViewModel(
    private val lessonRepository: LessonRepository,
    private val wordbookRepository: WordbookRepository
) : ViewModel() {

    val lessons: StateFlow<List<LessonSummary>> = lessonRepository.observeSummaries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dueCount: StateFlow<Int> = wordbookRepository.observeDueCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val totalStars: StateFlow<Int> = lessonRepository.observeRewards()
        .map { rewards -> rewards.sumOf { it.stars } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<LibraryEvent>(extraBufferCapacity = 4)
    val events: kotlinx.coroutines.flow.SharedFlow<LibraryEvent> = _events

    fun deleteLesson(lessonId: String) {
        viewModelScope.launch {
            runCatching { lessonRepository.deleteLesson(lessonId) }
                .onFailure { _events.emit(LibraryEvent.Error) }
        }
    }

    fun renameLesson(lessonId: String, title: String) {
        viewModelScope.launch {
            runCatching { lessonRepository.renameLesson(lessonId, title) }
        }
    }

    fun replaceSubtitle(lessonId: String, cues: List<SubtitleCue>, source: String) {
        viewModelScope.launch {
            runCatching { lessonRepository.replaceSubtitle(lessonId, cues, source) }
                .onSuccess { _events.emit(LibraryEvent.SubtitleUpdated) }
                .onFailure { _events.emit(LibraryEvent.Error) }
        }
    }
}

sealed interface LibraryEvent {
    data object SubtitleUpdated : LibraryEvent
    data object Error : LibraryEvent
}
