package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudSubtitleMatcherTest {

    private fun file(fsId: Long, name: String, folder: String = "/cartoons") = CloudFile(
        fsId = fsId,
        fileName = name,
        path = "$folder/$name",
        sizeBytes = 100L,
        category = 0,
        modifiedAtSeconds = 0L
    )

    @Test
    fun exactBaseNameIsPreferredOverLanguageSuffix() {
        val video = file(1L, "Peppa_Pig_S01E01.mp4")
        val candidates = listOf(
            file(2L, "Peppa_Pig_S01E01.en.srt"),
            file(3L, "Peppa_Pig_S01E01.srt"),
            file(4L, "Peppa_Pig_S01E01.vtt")
        )
        assertEquals("Peppa_Pig_S01E01.srt", CloudSubtitleMatcher.bestMatch(video, candidates)?.fileName)
        assertEquals(102, CloudSubtitleMatcher.score("Peppa_Pig_S01E01.mp4", "Peppa_Pig_S01E01.srt"))
        assertEquals(92, CloudSubtitleMatcher.score("Peppa_Pig_S01E01.mp4", "Peppa_Pig_S01E01.en.srt"))
    }

    @Test
    fun acceptsSeparatorVariantAndPrefersEnglishThenSrt() {
        assertEquals(
            92,
            CloudSubtitleMatcher.score("Peppa.Pig.S01E01.mp4", "Peppa_Pig_S01E01.en.srt")
        )
        assertEquals(
            82,
            CloudSubtitleMatcher.score("Peppa_Pig_S01E01.mp4", "Peppa_Pig_S01E01.zh.srt")
        )
        val video = file(1L, "Peppa_Pig_S01E01.mp4")
        val candidates = listOf(
            file(2L, "Peppa_Pig_S01E01.zh.srt"),
            file(3L, "Peppa_Pig_S01E01.en.vtt"),
            file(4L, "Peppa_Pig_S01E01.eng.srt")
        )
        assertEquals(
            "Peppa_Pig_S01E01.eng.srt",
            CloudSubtitleMatcher.bestMatch(video, candidates)?.fileName
        )
    }

    @Test
    fun rejectsDifferentBaseNamesAndDifferentFolders() {
        assertNull(CloudSubtitleMatcher.bestMatch(file(1L, "Episode1.mp4"), listOf(file(2L, "Episode10.srt"))))
        assertNull(CloudSubtitleMatcher.bestMatch(file(1L, "Episode1.mp4"), listOf(file(2L, "Episode1.part2.srt"))))
        assertNull(
            CloudSubtitleMatcher.bestMatch(
                file(1L, "Episode1.mp4"),
                listOf(file(2L, "Episode1.srt", folder = "/other"))
            )
        )
        assertNull(CloudSubtitleMatcher.bestMatch(file(1L, "Episode1.mp4"), listOf(file(2L, "Episode1.txt"))))
    }
}
