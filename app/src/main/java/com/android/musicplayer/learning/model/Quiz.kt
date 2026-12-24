package com.android.musicplayer.learning.model

enum class QuizQuestionType {
    WORD_MEANING,
    MEANING_TO_WORD,
    SENTENCE_BLANK
}

/**
 * A self-contained question. [answerIndex] always points into [options].
 * Correctness is decided by the caller, never by string comparison of UI text.
 */
data class QuizQuestion(
    val id: String,
    val type: QuizQuestionType,
    val prompt: String,
    val options: List<String>,
    val answerIndex: Int,
    val explanation: String,
    val word: String? = null,
    val exampleSentence: String? = null,
    val exampleTranslation: String? = null
)
