package com.android.musicplayer.learning.model

enum class WordLearningState {
    NEW,
    LEARNING,
    REVIEW,
    MASTERED
}

data class SrsState(
    val repetitions: Int = 0,
    val intervalDays: Int = 0,
    val easeFactor: Double = 2.3,
    val mastery: Int = 0,
    val state: WordLearningState = WordLearningState.NEW
)
