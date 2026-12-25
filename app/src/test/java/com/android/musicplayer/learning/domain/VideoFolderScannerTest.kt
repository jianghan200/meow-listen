package com.android.musicplayer.learning.domain

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VideoFolderScannerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun scansFolderRecursivelyAndMatchesSameNameSidecarSubtitles() = runBlocking {
        val root = temp.newFolder("Rocket Girl")

        fun file(dir: File, name: String) = File(dir, name).apply {
            parentFile?.mkdirs()
            writeText("test")
        }

        val firstVideo = file(root, "001_Rocket.mp4")
        file(root, "001_Rocket.srt")
        val secondVideo = file(root, "002_Rocket.mp4")
        file(root, "002_Rocket.en.vtt")
        val thirdVideo = file(root, "003_Rocket.mp4")
        file(root, "003_Rocket.zh.srt")
        file(root, "003_Rocket.en.srt")
        val fourthVideo = file(root, "004_Rocket.mp4")
        file(root, "004_Rocket_extra.srt")
        file(root, "._001_Rocket.mp4")
        file(root, "._001_Rocket.srt")
        file(File(root, "\$RECYCLE.BIN"), "junk.mp4")
        val nestedDir = File(root, "S02").apply { mkdirs() }
        val fifthVideo = file(nestedDir, "005.mp4")
        file(nestedDir, "005.srt")
        val hiddenDir = File(nestedDir, ".hidden").apply { mkdirs() }
        file(hiddenDir, "006.mp4")

        val folder = VideoFolderScanner(context).scan(Uri.fromFile(root))

        assertEquals("Rocket Girl", folder.folderName)
        assertTrue(folder.folderKey.startsWith("local:"))
        assertEquals(
            listOf(
                "001_Rocket.mp4",
                "002_Rocket.mp4",
                "003_Rocket.mp4",
                "004_Rocket.mp4",
                "S02/005.mp4"
            ),
            folder.videos.map { it.relativePath }
        )
        assertEquals("001_Rocket.srt", folder.videos[0].subtitleFileName)
        assertEquals("002_Rocket.en.vtt", folder.videos[1].subtitleFileName)
        assertEquals("003_Rocket.en.srt", folder.videos[2].subtitleFileName)
        assertNull("相似但不同名的字幕不能误配", folder.videos[3].subtitleUri)
        assertEquals("005.srt", folder.videos[4].subtitleFileName)

        val scanner = VideoFolderScanner(context)
        val firstSubtitle = scanner.findSubtitleForVideo(Uri.fromFile(firstVideo))
        assertNotNull(firstSubtitle)
        assertTrue(firstSubtitle!!.uri.path!!.endsWith("001_Rocket.srt"))
        val thirdSubtitle = scanner.findSubtitleForVideo(Uri.fromFile(thirdVideo))
        assertEquals("003_Rocket.en.srt", thirdSubtitle?.fileName)
        assertNull(scanner.findSubtitleForVideo(Uri.fromFile(fourthVideo)))

        val nestedSubtitle = scanner.findSubtitleForVideo(Uri.fromFile(fifthVideo))
        assertEquals("005.srt", nestedSubtitle?.fileName)
        assertNotNull(secondVideo)
    }
}
