package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SrsState
import com.android.musicplayer.learning.model.WordLearningState

/**
 * A child-sized spaced-repetition schedule.
 *
 * The exact intervals matter less than consistency and momentum: a missed word comes back
 * in the same session (ten minutes later), and a correct word moves out to 1, 3, 7, 15,
 * 30, 60, 120 days.  There is no "failed forever" state.
 */
object SrsScheduler {

    data class Result(
        val state: SrsState,
        val dueAt: Long,
        val lastReviewedAt: Long
    )

    private val correctIntervals = intArrayOf(1, 3, 7, 15, 30, 60, 120, 180)
    private const val WRONG_DELAY_MS = 10L * 60L * 1000L
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun review(current: SrsState, correct: Boolean, now: Long): Result {
        if (!correct) {
            val next = current.copy(
                repetitions = 0,
                intervalDays = 0,
                easeFactor = (current.easeFactor - 0.15).coerceAtLeast(1.3),
                mastery = (current.mastery - 10).coerceAtLeast(0),
                state = WordLearningState.LEARNING
            )
            return Result(next, now + WRONG_DELAY_MS, now)
        }

        val repetitions = current.repetitions + 1
        val interval = correctIntervals[(repetitions - 1).coerceIn(0, correctIntervals.lastIndex)]
        val mastery = (current.mastery + if (current.state == WordLearningState.NEW) 25 else 15)
            .coerceAtMost(100)
        val state = when {
            repetitions >= 5 || mastery >= 90 -> WordLearningState.MASTERED
            repetitions >= 2 -> WordLearningState.REVIEW
            else -> WordLearningState.LEARNING
        }
        val next = current.copy(
            repetitions = repetitions,
            intervalDays = interval,
            easeFactor = (current.easeFactor + 0.05).coerceAtMost(2.8),
            mastery = mastery,
            state = state
        )
        return Result(next, now + interval * DAY_MS, now)
    }

    fun initial(now: Long): Result = Result(SrsState(), now, now)
}
