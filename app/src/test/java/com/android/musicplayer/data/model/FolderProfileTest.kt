package com.android.musicplayer.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderProfileTest {

    @Test
    fun parseFolderTags_supportsChineseAndEnglishSeparatorsAndDedupes() {
        assertEquals(
            listOf("国学", "儿歌", "英文启蒙"),
            parseFolderTags("国学，儿歌, 英文启蒙；国学")
        )
    }

    @Test
    fun matcher_picksNearestAncestorFolder() {
        val profiles = listOf(
            FolderProfile(path = "/音乐", category = FolderCategory.CHINESE.name, tags = "国学"),
            FolderProfile(path = "/音乐/英文", category = FolderCategory.ENGLISH.name, tags = "儿歌"),
            FolderProfile(path = "/其他", category = FolderCategory.UNSPECIFIED.name)
        )

        assertEquals("/音乐/英文", FolderProfileMatcher.nearest(profiles, "/音乐/英文/动物")?.path)
        assertEquals("/音乐", FolderProfileMatcher.nearest(profiles, "/音乐/中文故事")?.path)
        assertNull(FolderProfileMatcher.nearest(profiles, "/秘密"))
    }
}
