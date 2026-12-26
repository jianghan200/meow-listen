package com.android.musicplayer.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalNameComparatorTest {

    @Test
    fun `sorts names by leading number value`() {
        val names = listOf("10 Lessons", "2 Lessons", "1 Lessons")

        val sorted = names.sortedWith(NaturalNameComparator.comparator)

        assertEquals(listOf("1 Lessons", "2 Lessons", "10 Lessons"), sorted)
    }

    @Test
    fun `sorts numeric names before non numeric names`() {
        val names = listOf("Zoo", "02 Folder", "Alpha", "1 Folder")

        val sorted = names.sortedWith(NaturalNameComparator.comparator)

        assertEquals(listOf("1 Folder", "02 Folder", "Alpha", "Zoo"), sorted)
    }

    @Test
    fun `falls back to name sort when leading numbers match`() {
        val names = listOf("02 Beta", "2 Alpha", "2 Gamma")

        val sorted = names.sortedWith(NaturalNameComparator.comparator)

        assertEquals(listOf("2 Alpha", "02 Beta", "2 Gamma"), sorted)
    }

    @Test
    fun `handles leading numbers larger than long`() {
        val names = listOf("100000000000000000000 Folder", "9 Folder")

        val sorted = names.sortedWith(NaturalNameComparator.comparator)

        assertEquals(listOf("9 Folder", "100000000000000000000 Folder"), sorted)
    }

    @Test
    fun sortsNumeralsInsideChineseAndSeasonTitles() {
        val episodes = listOf("第 10 集", "第 2 集", "第 1 集", "第 11 集")
        assertEquals(listOf("第 1 集", "第 2 集", "第 10 集", "第 11 集"),
            episodes.sortedWith(NaturalNameComparator.comparator))
        val seasons = listOf("S10E1", "S02E11", "S2E2", "S2E01")
        assertEquals(listOf("S2E01", "S2E2", "S02E11", "S10E1"),
            seasons.sortedWith(NaturalNameComparator.comparator))
    }

    @Test
    fun ignoresPaddingUntilAfterTitleAndComparesEveryDigit() {
        val titles = listOf("0123456789-z", "123456789-b", "1234567811-a", "123456789-a")
        assertEquals(listOf("123456789-a", "123456789-b", "0123456789-z", "1234567811-a"),
            titles.sortedWith(NaturalNameComparator.comparator))
    }
}
