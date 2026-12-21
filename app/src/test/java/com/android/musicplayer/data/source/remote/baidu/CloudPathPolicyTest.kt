package com.android.musicplayer.data.source.remote.baidu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudPathPolicyTest {

    @Test
    fun normalize_preservesRootAndStripsTrailingSlashOnly() {
        assertEquals("/", CloudPathPolicy.normalize(""))
        assertEquals("/", CloudPathPolicy.normalize("/"))
        assertEquals("/音乐/周杰伦", CloudPathPolicy.normalize("/音乐/周杰伦/"))
        assertEquals("/音乐", CloudPathPolicy.normalize("音乐"))
    }

    @Test
    fun normalizeRoots_removesDuplicatesAndBlankValues() {
        assertEquals(
            listOf("/", "/音乐"),
            CloudPathPolicy.normalizeRoots(listOf("", "/", "/音乐", "/音乐/"))
        )
    }

    @Test
    fun isWithin_allowsExactRootAndChildren() {
        val roots = listOf("/音乐", "/故事")
        assertTrue(CloudPathPolicy.isWithin("/音乐", roots))
        assertTrue(CloudPathPolicy.isWithin("/音乐/周杰伦", roots))
        assertTrue(CloudPathPolicy.isWithin("/故事/", roots))
        assertFalse(CloudPathPolicy.isWithin("/音乐节", roots))
        assertFalse(CloudPathPolicy.isWithin("/秘密", roots))
    }

    @Test
    fun fullDiskRoot_allowsAnyPath() {
        val roots = listOf("/")
        assertTrue(CloudPathPolicy.isFullDisk(roots))
        assertTrue(CloudPathPolicy.isWithin("/任意/目录", roots))
    }

    @Test
    fun fullDisk_isFalseForSpecificFolders() {
        assertFalse(CloudPathPolicy.isFullDisk(listOf("/音乐")))
        assertFalse(CloudPathPolicy.isWithin("/音乐/../秘密", listOf("/音乐")))
        assertFalse(CloudPathPolicy.isWithin("/音乐/./秘密", listOf("/音乐")))
        assertEquals(
            listOf("/音乐"),
            CloudPathPolicy.normalizeRoots(listOf("/音乐", "/音乐/../秘密"))
        )
    }
}
