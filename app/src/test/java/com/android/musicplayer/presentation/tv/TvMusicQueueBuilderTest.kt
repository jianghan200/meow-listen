package com.android.musicplayer.presentation.tv

import com.android.musicplayer.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TvMusicQueueBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun songsForFolder_prefersLibrarySongsInsideFolderInNaturalOrder() {
        val root = tempFolder.newFolder("English Songs")
        val outside = tempFolder.newFolder("Other")
        val library = listOf(
            Song("metadata", "._10 Goodbye", null, "$root/._10.mp3", null),
            Song("2", "10 Goodbye", "Artist", "$root/10.mp3", null, null, null),
            Song("1", "02 Hello", "Artist", "$root/2.mp3", null, null, null),
            Song("3", "Outside", "Artist", "$outside/1.mp3", null, null, null)
        )

        val result = TvMusicQueueBuilder.songsForFolder(
            root.absolutePath,
            library,
            "未知艺术家"
        )

        assertEquals(listOf("1", "2"), result.map { it.id })
    }

    @Test(expected = java.util.concurrent.CancellationException::class)
    fun songsForFolder_stopsWhenSelectionChanges() {
        val root = tempFolder.newFolder("Drive")
        repeat(12) { java.io.File(root, "$it.mp3").createNewFile() }
        var checks = 0
        TvMusicQueueBuilder.songsForFolder(root.absolutePath, emptyList(), "Unknown") {
            if (++checks == 4) throw java.util.concurrent.CancellationException()
        }
    }

    @Test
    fun songsForFolder_scansNestedAudioAndIgnoresUnsupportedFiles() {
        val root = tempFolder.newFolder("English")
        val nested = tempFolder.newFolder("English", "Unit 1")
        java.io.File(nested, "02 Good Morning.mp3").writeBytes(byteArrayOf(1))
        java.io.File(nested, "01 Hello.m4a").writeBytes(byteArrayOf(2))
        java.io.File(nested, "cover.jpg").writeBytes(byteArrayOf(3))
        java.io.File(nested, ".hidden.mp3").writeBytes(byteArrayOf(4))

        val result = TvMusicQueueBuilder.songsForFolder(
            root.absolutePath,
            emptyList(),
            "未知艺术家"
        )

        assertEquals(listOf("01 Hello", "02 Good Morning"), result.map { it.title })
        assertEquals("未知艺术家", result.first().artist)
        assertEquals("未知艺术家", result.last().artist)
        assertTrue(result.all { it.path.startsWith(root.canonicalPath) })
    }
}
