package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SrsState
import com.android.musicplayer.learning.model.WordLearningState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrsSchedulerTest {

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun correctFirstReviewSchedulesTomorrow() {
        val now = 1_000_000L
        val result = SrsScheduler.review(SrsState(), correct = true, now = now)
        assertEquals(1, result.state.repetitions)
        assertEquals(1, result.state.intervalDays)
        assertEquals(now + day, result.dueAt)
        assertEquals(WordLearningState.LEARNING, result.state.state)
        assertEquals(25, result.state.mastery)
    }

    @Test
    fun intervalsGrowAndMasterEventually() {
        var state = SrsState()
        var now = 0L
        val intervals = mutableListOf<Int>()
        repeat(5) {
            val result = SrsScheduler.review(state, correct = true, now = now)
            state = result.state
            intervals.add(state.intervalDays)
            now = result.dueAt
        }
        assertEquals(listOf(1, 3, 7, 15, 30), intervals)
        assertEquals(WordLearningState.MASTERED, state.state)
    }

    @Test
    fun wrongAnswerReturnsSoonAndNeverGoesBelowZeroMastery() {
        val state = SrsState(repetitions = 3, intervalDays = 7, mastery = 5)
        val now = 10_000L
        val result = SrsScheduler.review(state, correct = false, now = now)
        assertEquals(0, result.state.repetitions)
        assertEquals(0, result.state.intervalDays)
        assertEquals(0, result.state.mastery)
        assertEquals(now + 10 * 60 * 1000, result.dueAt)
        assertTrue(result.state.easeFactor >= 1.3)
    }
}
