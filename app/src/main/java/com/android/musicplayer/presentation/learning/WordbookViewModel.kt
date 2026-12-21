package com.android.musicplayer.presentation.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.WordbookItem
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class WordbookViewModel(
    private val repository: WordbookRepository
) : ViewModel() {

    val words: StateFlow<List<WordbookItem>> = repository.observeWords()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dueCount: StateFlow<Int> = repository.observeDueCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
