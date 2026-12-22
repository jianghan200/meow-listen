package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SegmentContent
import com.android.musicplayer.learning.model.SubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonCueTimelineTest {

    private fun segment(
        id: String,
        position: Int,
        cues: List<SubtitleCue>,
        text: String = cues.joinToString(" ") { it.text }
    ) = SegmentContent(
        id = id,
        position = position,
        startMs = cues.minOfOrNull { it.startMs } ?: 0L,
        endMs = cues.maxOfOrNull { it.endMs } ?: 0L,
        text = text,
        translation = null,
        cues = cues,
        keywords = emptyList(),
        phrase = null,
        quiz = emptyList(),
        completed = false,
        quizPassed = false,
        lastPositionMs = 0L,
        recordingPath = null,
        pronunciationScore = null,
        pronunciationStars = null,
        firstTryCorrect = 0,
        totalQuestions = 0
    )

    @Test
    fun flattensCuesAcrossGroupsAndKeepsContinuousTiming() {
        val timeline = LessonCueTimeline.fromSegments(
            listOf(
                segment(
                    "group-1",
                    0,
                    listOf(
                        SubtitleCue(0, 1_000, "Hello."),
                        SubtitleCue(1_200, 2_000, "Welcome.")
                    )
                ),
                segment(
                    "group-2",
                    1,
                    listOf(SubtitleCue(5_000, 6_000, "Good night.", "晚安。"))
                )
            )
        )

        assertEquals(3, timeline.size)
        assertEquals(listOf("Hello.", "Welcome.", "Good night."), timeline.cues.map { it.text })
        assertEquals(listOf("group-1", "group-1", "group-2"), timeline.cues.map { it.segmentId })
        assertTrue(timeline.cues[2].translation == "晚安。")
    }

    @Test
    fun indexAtUsesTheLatestStartedCueAndClampsAtBothEnds() {
        val timeline = LessonCueTimeline.fromSegments(
            listOf(
                segment(
                    "g1",
                    0,
                    listOf(
                        SubtitleCue(2_000, 3_000, "One."),
                        SubtitleCue(4_000, 5_000, "Two.")
                    )
                ),
                segment("g2", 1, listOf(SubtitleCue(8_000, 9_000, "Three.")))
            )
        )

        assertEquals(0, timeline.indexAt(0))
        assertEquals(0, timeline.indexAt(1_999))
        assertEquals(0, timeline.indexAt(2_000))
        assertEquals(1, timeline.indexAt(4_000))
        // A silent gap keeps the previous sentence selected.
        assertEquals(1, timeline.indexAt(6_000))
        assertEquals(2, timeline.indexAt(8_000))
        assertEquals(2, timeline.indexAt(99_000))
    }

    @Test
    fun previousAndNextStayWithinTheTimeline() {
        val timeline = LessonCueTimeline.fromSegments(
            listOf(
                segment(
                    "g1",
                    0,
                    listOf(SubtitleCue(0, 1_000, "One."), SubtitleCue(1_100, 2_000, "Two."))
                )
            )
        )

        assertNull(timeline.previousIndex(0))
        assertEquals(0, timeline.previousIndex(1))
        assertEquals(1, timeline.nextIndex(0))
        assertNull(timeline.nextIndex(1))
    }

    @Test
    fun fallsBackToSegmentTextWhenLegacySegmentsHaveNoCueJson() {
        val timeline = LessonCueTimeline.fromSegments(
            listOf(segment("legacy", 0, emptyList(), text = "The cat is happy."))
        )

        assertEquals(1, timeline.size)
        assertEquals("The cat is happy.", timeline.cues.single().text)
    }
}
