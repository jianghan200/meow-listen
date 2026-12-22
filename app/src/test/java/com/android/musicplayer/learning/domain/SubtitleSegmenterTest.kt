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
}
