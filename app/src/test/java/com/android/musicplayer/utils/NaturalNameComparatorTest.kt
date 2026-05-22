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
}
