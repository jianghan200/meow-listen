package com.android.musicplayer.presentation.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.WordbookItem
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class WordbookEntry(
    val item: WordbookItem,
    val sourceType: String?,
    val sourceLessonExists: Boolean
)

class WordbookViewModel(
    private val repository: WordbookRepository,
    private val lessonRepository: LessonRepository
) : ViewModel() {

    val words: StateFlow<List<WordbookEntry>> = combine(
        repository.observeWords(),
        lessonRepository.observeSummaries()
    ) { words, lessons ->
        val summaries = lessons.associateBy { it.id }
        words.map { item ->
            val summary = item.sourceLessonId?.let { summaries[it] }
            WordbookEntry(
                item = item,
                sourceType = summary?.sourceType,
                sourceLessonExists = summary != null
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dueCount: StateFlow<Int> = repository.observeDueCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
