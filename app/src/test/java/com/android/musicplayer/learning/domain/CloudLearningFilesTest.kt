package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLearningFilesTest {

    private fun file(name: String, category: Int = 0) = CloudFile(
        fsId = 1L,
        fileName = name,
        path = "/英语/$name",
        sizeBytes = 1024L,
        category = category,
        modifiedAtSeconds = 0L
    )

    @Test
    fun videoClassificationAcceptsBaiduVideoAndCommonContainers() {
        assertTrue(CloudLearningFiles.isVideo(file("Peppa_Pig.mp4", category = 1)))
        assertTrue(CloudLearningFiles.isVideo(file("movie.mkv")))
        assertTrue(CloudLearningFiles.isVideo(file("clip.MOV")))
        assertFalse(CloudLearningFiles.isVideo(file("song.mp3", category = 2)))
        assertFalse(CloudLearningFiles.isVideo(file("sound.mp4", category = 2)))
        assertFalse(CloudLearningFiles.isVideo(file("cover.jpg", category = 3)))
        // Media3 cannot reliably play AVI, so the picker must not offer it.
        assertFalse(CloudLearningFiles.isVideo(file("old.avi", category = 1)))
        assertFalse(CloudLearningFiles.isVideo(file("subtitle.srt", category = 4)))
    }

    @Test
    fun subtitleClassificationOnlyAcceptsSrtAndVtt() {
        assertTrue(CloudLearningFiles.isSubtitle(file("Peppa.srt", category = 4)))
        assertTrue(CloudLearningFiles.isSubtitle(file("Peppa.VTT", category = 4)))
        assertFalse(CloudLearningFiles.isSubtitle(file("Peppa.ass", category = 4)))
        assertFalse(CloudLearningFiles.isSubtitle(file("Peppa.mp4", category = 1)))
        assertFalse(CloudLearningFiles.isSubtitle(file("readme.txt", category = 4)))
    }

    @Test
    fun labelsAndMimeTypesAreDerivedFromTheExtension() {
        assertEquals("MP4", CloudLearningFiles.formatLabel(file("Peppa_Pig.mp4", category = 1)))
        assertEquals("video/mp4", CloudLearningFiles.videoMimeType("Peppa.MP4"))
        assertEquals("video/webm", CloudLearningFiles.videoMimeType("song.webm"))
        assertEquals("SRT", CloudLearningFiles.formatLabel(file("Peppa.srt", category = 4)))
        assertEquals("视频", CloudLearningFiles.formatLabel(file("noext", category = 1)))
    }
}
