package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SubtitleParseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.charset.Charset

class SubtitleParserTest {

    @Test
    fun parsesSrtWithBilingualCueAndHtmlTags() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,250
            <i>Hello</i>, little cat!
            你好，小猫！

            2
            00:00:04,500 --> 00:00:06,000
            I like apples.
        """.trimIndent()
        val cues = SubtitleParser.parseText(srt)
        assertEquals(2, cues.size)
        assertEquals(1000, cues[0].startMs)
        assertEquals(3250, cues[0].endMs)
        assertEquals("Hello, little cat!", cues[0].text)
        assertEquals("你好，小猫！", cues[0].translation)
        assertEquals("I like apples.", cues[1].text)
        assertNull(cues[1].translation)
    }

    @Test
    fun parsesVttHeaderNotesAndCueSettings() {
        val vtt = """
            WEBVTT

            NOTE this is a comment

            cue-1
            00:01.000 --> 00:03.500 align:start position:10%
            Let's go!
            我们走吧！

            00:04.000 --> 00:05.000
            <v Cat>Meow!</v>
        """.trimIndent()
        val cues = SubtitleParser.parseText(vtt)
        assertEquals(2, cues.size)
        assertEquals(1000, cues[0].startMs)
        assertEquals(3500, cues[0].endMs)
        assertEquals("Let's go!", cues[0].text)
        assertEquals("我们走吧！", cues[0].translation)
        assertEquals("Meow!", cues[1].text)
    }

    @Test
    fun parsesTimestampsWithoutHours() {
        assertEquals(90_500L, SubtitleParser.parseTimestamp("01:30.500"))
        assertEquals(3_723_000L, SubtitleParser.parseTimestamp("01:02:03,000"))
        assertEquals(3_720_050L, SubtitleParser.parseTimestamp("01:02:00.05"))
        assertNull(SubtitleParser.parseTimestamp("not a time"))
        assertNull(SubtitleParser.parseTimestamp("01:61:00,000"))
    }

    @Test
    fun supportsUtf16WithoutBom() {
        val raw = """
            1
            00:00:01,000 --> 00:00:02,000
            Hello
        """.trimIndent()
        val bytes = raw.toByteArray(Charsets.UTF_16LE)
        val cues = SubtitleParser.parse(bytes)
        assertEquals("Hello", cues.single().text)
    }

    @Test
    fun supportsGbkSubtitles() {
        val raw = """
            1
            00:00:01,000 --> 00:00:02,000
            Hello
            你好
        """.trimIndent()
        val bytes = raw.toByteArray(Charset.forName("GBK"))
        val cues = SubtitleParser.parse(bytes)
        assertEquals("Hello", cues.single().text)
        assertEquals("你好", cues.single().translation)
    }

    @Test
    fun rejectsEmptyOrTimelineLessSubtitle() {
        assertThrows(SubtitleParseException::class.java) {
            SubtitleParser.parseText("")
        }
        assertThrows(SubtitleParseException::class.java) {
            SubtitleParser.parseText("just some text\nwithout timestamps")
        }
    }
}
