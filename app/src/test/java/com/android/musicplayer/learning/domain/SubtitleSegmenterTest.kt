package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleSegmenterTest {

    private fun cue(start: Long, end: Long, text: String, translation: String? = null) =
        SubtitleCue(start, end, text, translation)

    @Test
    fun splitsOnLongPauseAndKeepsShortGapsTogether() {
        val cues = listOf(
            cue(0, 1_000, "Hello."),
            cue(1_200, 2_000, "Welcome home."),
            cue(5_000, 6_000, "Good night.")
        )
        val segments = SubtitleSegmenter.group(cues)
        assertEquals(2, segments.size)
        assertEquals("Hello. Welcome home.", segments[0].text)
        assertEquals(0, segments[0].startMs)
        assertEquals(2_000, segments[0].endMs)
        assertEquals("Good night.", segments[1].text)
    }

    @Test
    fun enforcesConfigCaps() {
        val cues = (0 until 8).map { index ->
            cue(index * 1_000L, index * 1_000L + 500, "word$index")
        }
        val segments = SubtitleSegmenter.group(
            cues,
            SubtitleSegmenter.Config(maxDurationMs = 2_200, maxCues = 3, maxChars = 100)
        )
        // Every cue is present exactly once, and caps prevent a segment from becoming huge.
        assertEquals(cues, segments.flatMap { it.cues })
        assertEquals(true, segments.all { it.cues.size <= 3 })
        assertEquals(true, segments.all { it.endMs - it.startMs <= 2_200 })
    }

    @Test
    fun joinsTranslationsAndDropsBlankTranslations() {
        val cues = listOf(
            cue(0, 1_000, "Hi.", "你好。"),
            cue(1_100, 2_000, "Bye.", "  "),
            cue(2_100, 3_000, "See you.", "再见。")
        )
        val segments = SubtitleSegmenter.group(cues)
        assertEquals(1, segments.size)
        assertEquals("Hi. Bye. See you.", segments.single().text)
        assertEquals("你好。 再见。", segments.single().translation)
    }

    @Test
    fun sortsUnsortedCues() {
        val cues = listOf(
            cue(5_000, 6_000, "second"),
            cue(1_000, 2_000, "first")
        )
        val segments = SubtitleSegmenter.group(cues)
        assertEquals(2, segments.size)
        assertEquals("first", segments[0].text)
        assertEquals("second", segments[1].text)
    }

    @Test
    fun collapsesBackToBackRepeatedCuesButKeepsShortInterjections() {
        val cues = listOf(
            cue(48_966, 49_189, "And I will eat them!\""),
            cue(49_190, 49_442, "And I will eat them!\""),
            cue(49_443, 50_024, "And I will eat them!\""),
            cue(50_025, 52_894, "And I will eat them!\""),
            cue(52_895, 53_071, "Bat flew up in the sky."),
            cue(53_072, 53_679, "Bat flew up in the sky."),
            cue(54_000, 54_400, "No!"),
            cue(54_401, 54_800, "No!")
        )
        val segments = SubtitleSegmenter.group(cues)
        val text = segments.joinToString(" ") { it.text }
        assertEquals(
            "And I will eat them!\" Bat flew up in the sky. No! No!",
            text
        )
        assertEquals(
            "duplicate cue windows should merge into one longer cue",
            4,
            segments.sumOf { it.cues.size }
        )
        assertEquals("Bat flew up in the sky.", segments.first().cues[1].text)
        assertEquals(52_895L, segments.first().cues[1].startMs)
        assertEquals(53_679L, segments.first().cues[1].endMs)
    }
}
