package com.android.musicplayer.presentation.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.domain.Lexicon
import com.android.musicplayer.learning.domain.QuizGenerator
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WordReviewUiState(
    val loading: Boolean = true,
    val questions: List<QuizQuestion> = emptyList(),
    val index: Int = 0,
    val selectedIndex: Int? = null,
    val answered: Boolean = false,
    val correct: Boolean = false,
    val correctCount: Int = 0,
    val finished: Boolean = false,
    val empty: Boolean = false,
    val loadError: Boolean = false,
    val emojis: Map<String, String?> = emptyMap()
) {
    val question: QuizQuestion? get() = questions.getOrNull(index)
    val total: Int get() = questions.size
}

class WordReviewViewModel(
    private val wordbookRepository: WordbookRepository,
    private val lexicon: Lexicon
) : ViewModel() {

    private val _state = MutableStateFlow(WordReviewUiState())
    val state: StateFlow<WordReviewUiState> = _state.asStateFlow()

    private var loaded = false

    fun load(reviewAll: Boolean = false) {
        if (loaded) return
        loaded = true
        viewModelScope.launch {
            try {
                val due = (if (reviewAll) {
                    wordbookRepository.getAllItems().filter { it.deletedAt == null }
                } else {
                    wordbookRepository.getDueWords()
                }).take(MAX_REVIEW_ITEMS)
                if (due.isEmpty()) {
                    _state.value = WordReviewUiState(loading = false, empty = true)
                    return@launch
                }
                val entries = due.map {
                    LexiconEntry(
                        word = it.word,
                        phonetic = it.phonetic,
                        meaningZh = it.meaningZh,
                        emoji = it.emoji,
                        level = it.level,
                        partOfSpeech = it.partOfSpeech
                    )
                }
                val seed = "review:" + due.joinToString("|") { "${it.word}:${it.dueAt}" }
                val questions = QuizGenerator.forWords(
                    seed,
                    entries,
                    lexicon,
                    entries.size,
                    mixedTypes = true
                )
                val emojis = due.associate { it.word to it.emoji }
                _state.value = if (questions.isEmpty()) {
                    WordReviewUiState(loading = false, empty = true, emojis = emojis)
                } else {
                    WordReviewUiState(
                        loading = false,
                        questions = questions,
                        emojis = emojis
                    )
                }
            } catch (e: Exception) {
                _state.value = WordReviewUiState(loading = false, loadError = true, empty = true)
            }
        }
    }

    fun answer(index: Int) {
        val current = _state.value
        if (current.loading || current.answered || current.finished) return
        val question = current.question ?: return
        if (index !in question.options.indices) return
        val correct = index == question.answerIndex
        _state.update {
            it.copy(
                selectedIndex = index,
                answered = true,
                correct = correct,
                correctCount = it.correctCount + if (correct) 1 else 0
            )
        }
        val word = question.word
        if (!word.isNullOrBlank()) {
            viewModelScope.launch {
                runCatching { wordbookRepository.review(word, correct) }
            }
        }
    }

    fun next() {
        val current = _state.value
        if (!current.answered || current.finished) return
        if (current.index + 1 < current.questions.size) {
            _state.update {
                it.copy(
                    index = it.index + 1,
                    selectedIndex = null,
                    answered = false,
                    correct = false
                )
            }
        } else {
            _state.update { it.copy(finished = true) }
        }
    }

    companion object {
        private const val MAX_REVIEW_ITEMS = 20
    }
}
