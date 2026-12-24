package com.android.musicplayer.learning.domain

/**
 * Shared star rules for segment and episode quizzes. Keeping this in one place stops the
 * UI result from disagreeing with the rewards persisted by the repository.
 */
object StarRules {
    fun starsFor(firstTryCorrect: Int, totalQuestions: Int): Int {
        if (totalQuestions <= 0) return 0
        // 小练习每段只有 1 题：第一次答对奖励 1 颗星（答错仍可再试直到学会，但本次不加星）；
        // 结课挑战题量更多，按第一次答对比例结算 1–3 颗星。
        if (totalQuestions == 1) return if (firstTryCorrect >= 1) 1 else 0
        return when {
            firstTryCorrect >= totalQuestions -> 3
            firstTryCorrect >= totalQuestions - 1 -> 2
            else -> 1
        }
    }
}
