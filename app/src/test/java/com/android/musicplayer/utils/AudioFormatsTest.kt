package com.android.musicplayer.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFormatsTest {

    @Test
    fun recognizesSupportedFormatsCaseInsensitively() {
        assertEquals("FLAC", AudioFormats.infoForFileName("01 - 月亮邮局.FLAC")?.label)
        assertEquals("audio/mpeg", AudioFormats.infoForFileName("song.mp3")?.mimeType)
        assertTrue(AudioFormats.isSupported("track.m4a"))
        assertTrue(AudioFormats.isSupported("voice.opus"))
    }

    @Test
    fun rejectsUnsupportedAndExtensionlessFiles() {
        assertNull(AudioFormats.infoForFileName("movie.mp4x"))
        assertNull(AudioFormats.infoForFileName("cover.jpg"))
        assertNull(AudioFormats.infoForFileName("README"))
        assertFalse(AudioFormats.isSupported("song.ape"))
        assertNull(AudioFormats.infoForFileName("song."))
    }

    @Test
    fun titleRemovesOnlyTheFinalExtension() {
        assertEquals("01 - 月亮邮局", AudioFormats.titleForFileName("01 - 月亮邮局.flac"))
        assertEquals("live.2024", AudioFormats.titleForFileName("live.2024.mp3"))
        assertEquals("无扩展名", AudioFormats.titleForFileName("无扩展名"))
        assertEquals(".mp3", AudioFormats.titleForFileName(".mp3"))
    }

    @Test
    fun formatBytesUsesReadableUnits() {
        assertEquals("0 B", AudioFormats.formatBytes(0))
        assertEquals("512 B", AudioFormats.formatBytes(512))
        assertTrue(AudioFormats.formatBytes(5L * 1024 * 1024).endsWith("MB"))
        assertTrue(AudioFormats.formatBytes(2L * 1024 * 1024 * 1024).endsWith("GB"))
        assertEquals("—", AudioFormats.formatBytes(-1))
    }
}
