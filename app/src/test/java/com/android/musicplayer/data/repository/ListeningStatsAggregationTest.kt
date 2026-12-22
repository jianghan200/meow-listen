package com.android.musicplayer.data.repository

import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.source.local.dao.ListeningAttributionRow
import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningStatsAggregationTest {

    @Test
    fun categoryStats_countsDistinctSessionsInsteadOfProgressRows() {
        val profiles = listOf(
            FolderProfile(path = "/音乐/英文", category = FolderCategory.ENGLISH.name)
        )
        val rows = listOf(
            ListeningAttributionRow("session-1", "/音乐/英文/abc", null, null, 500L),
            ListeningAttributionRow("session-1", "/音乐/英文/abc", null, null, 500L),
            ListeningAttributionRow("session-1", "/音乐/英文/abc", null, null, 500L),
            ListeningAttributionRow("session-2", "/音乐/英文/abc", null, null, 800L),
            ListeningAttributionRow("session-3", "/音乐/中文故事", null, null, 300L),
            ListeningAttributionRow("session-4", "/音乐/中文故事", null, null, 200L)
        )

        val stats = aggregateCategoryListeningStats(rows, profiles).associateBy { it.category }

        assertEquals(2300L, stats.getValue(FolderCategory.ENGLISH.name).listenedMillis)
        assertEquals(2, stats.getValue(FolderCategory.ENGLISH.name).sessionCount)
        assertEquals(500L, stats.getValue(FolderCategory.UNSPECIFIED.name).listenedMillis)
        assertEquals(2, stats.getValue(FolderCategory.UNSPECIFIED.name).sessionCount)
    }
}
