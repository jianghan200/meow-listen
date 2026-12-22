package com.android.musicplayer.learning.domain

/**
 * Shared star rules for segment and episode quizzes. Keeping this in one place stops the
 * UI result from disagreeing with the rewards persisted by the repository.
 */
object StarRules {
    fun starsFor(firstTryCorrect: Int, totalQuestions: Int): Int {
        if (totalQuestions <= 0) return 0
        return when {
            firstTryCorrect >= totalQuestions -> 3
            firstTryCorrect >= totalQuestions - 1 -> 2
            else -> 1
        }
    }
}
