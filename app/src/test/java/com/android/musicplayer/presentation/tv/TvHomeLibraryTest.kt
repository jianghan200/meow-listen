package com.android.musicplayer.presentation.tv

import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.MusicFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TvHomeLibraryTest {
    @Test
    fun cloudOnlyShelfCanPlayEvenWithoutLocalTracks() {
        val items = tvFolders(emptyList(), listOf(FolderProfile("/Stories", isFavorite = true)))
        val shelf = TvShelf(items, emptyList(), recent = false, hasLibrary = false)
        assertFalse(shelf.empty)
        assertFalse(shelf.hasLibrary)
        assertEquals("Stories", items.single().displayName)
    }

    @Test
    fun childVisibilityRespectsPathBoundariesAndShortcutPriority() {
        val items = tvFolders(
            listOf(
                MusicFolder(path = "/usb/10", name = "10"),
                MusicFolder(path = "/usb/2", name = "2"),
                MusicFolder(path = "/usb/pin", name = "My songs", isShortcut = true)
            ),
            listOf(
                FolderProfile("/云盘/英语", isExposed = true),
                FolderProfile("/云盘/英语/儿歌", isFavorite = true),
                FolderProfile("/云盘/英语备份", isFavorite = true)
            )
        )
        assertEquals(listOf("My songs", "2", "10"), items.filterIsInstance<TvFolderItem.Local>().map { it.folder.name })
        assertEquals("儿歌", items.filterIsInstance<TvFolderItem.Cloud>().single().displayName)
    }
}
