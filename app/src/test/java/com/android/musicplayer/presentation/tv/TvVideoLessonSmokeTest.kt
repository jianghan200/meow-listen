package com.android.musicplayer.presentation.tv

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = MainApplication::class,
    shadows = [ShadowMultiDex::class],
    qualifiers = "w960dp-h540dp-land-television"
)
class TvVideoLessonSmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvLesson_keepsPlayFocusVisibleAndUsable() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "TV Lesson",
                    videoUri = "content://test/tv-lesson.mp4",
                    videoDisplayName = "tv-lesson.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 2_000, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。")
                    )
                )
            )
        }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            assertTrue(TvMode.isTelevision(activity))
            var ready = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (activity.findViewById<View>(R.id.video_lesson_content_group).visibility ==
                    View.VISIBLE
                ) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("lesson content should become visible", ready)
            shadowOf(Looper.getMainLooper()).idle()
            val play = activity.findViewById<View>(R.id.video_lesson_play)
            assertNotNull(play)
            assertEquals(View.VISIBLE, play.visibility)
            assertTrue(play.isFocusable)
            assertTrue("TV lesson should put remote focus on play", play.hasFocus())
            assertEquals(
                "答题闯关",
                activity.findViewById<android.widget.TextView>(R.id.video_lesson_quiz_button)
                    .text.toString()
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_withoutSubtitle_autoAttachesSameNameSidecarOnPlayback() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val dir = java.io.File(context.cacheDir, "auto_sidecar_${System.currentTimeMillis()}").apply { mkdirs() }
        val video = java.io.File(dir, "001 Test.mp4").apply { writeText("fake video") }
        val subtitle = java.io.File(dir, "001 Test.srt").apply {
            writeText(
                "1\n00:00:00,000 --> 00:00:02,000\nThe cat is happy.\n\n" +
                    "2\n00:00:02,100 --> 00:00:04,000\nThe dog can run.\n"
            )
        }
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "001 Test",
                    videoUri = Uri.fromFile(video).toString(),
                    videoDisplayName = video.name,
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.NONE,
                    cues = emptyList()
                )
            )
        }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            var attached = false
            repeat(300) {
                shadowOf(Looper.getMainLooper()).idle()
                if (runBlocking { repository.getLessonSummary(lessonId)?.status } ==
                    LessonStatus.READY
                ) {
                    attached = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("playback should auto-attach same-name subtitle", attached)
            shadowOf(Looper.getMainLooper()).idle()
            val detail = runBlocking { repository.getLessonDetail(lessonId) }
            assertEquals(1, detail?.segments?.size)
            assertTrue(activity.findViewById<View>(R.id.video_lesson_missing_group).visibility != View.VISIBLE)
            assertTrue(subtitle.exists())
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
            dir.deleteRecursively()
        }
    }

    @Test
    fun tvLesson_showsFullscreenVideoAndFocusableWordChips() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)

            val stage = activity.findViewById<View>(R.id.video_lesson_stage)
            assertEquals(
                ViewGroup.LayoutParams.MATCH_PARENT,
                stage.layoutParams.width
            )
            assertEquals(
                ViewGroup.LayoutParams.MATCH_PARENT,
                stage.layoutParams.height
            )
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_video_top_overlay).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_video_bottom_overlay).visibility)
            assertEquals(
                View.GONE,
                activity.findViewById<View>(R.id.video_lesson_subtitle_overlay).visibility
            )

            val wordRow = activity.findViewById<LinearLayout>(R.id.tv_video_word_row)
            assertEquals(4, wordRow.childCount)
            val first = wordRow.getChildAt(0)
            assertTrue(first.isFocusable)
            assertFalse(first.isFocusableInTouchMode)
            assertEquals("The", (first as TextView).text.toString())
            assertNotNull(first.foreground)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_wordChipOpensDefinitionAndAddsToWordbook() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val wordbook = GlobalContext.get().get<WordbookRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        runBlocking { runCatching { wordbook.removeWord("cat") } }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val wordRow = activity.findViewById<LinearLayout>(R.id.tv_video_word_row)
            val catChip = (0 until wordRow.childCount)
                .map { wordRow.getChildAt(it) as TextView }
                .first { it.text.toString() == "cat" }
            catChip.performClick()
            var overlayReady = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                val meaning = activity.findViewById<TextView>(R.id.tv_word_meaning).text.toString()
                if (activity.findViewById<View>(R.id.tv_word_dialog_scrim).visibility == View.VISIBLE &&
                    meaning.isNotBlank() && !meaning.contains("正在查词")
                ) {
                    overlayReady = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("word dialog should load definition", overlayReady)
            assertEquals("cat", activity.findViewById<TextView>(R.id.tv_word_title).text.toString())
            assertTrue(
                "dictionary should explain cat",
                activity.findViewById<TextView>(R.id.tv_word_meaning).text.toString().isNotBlank()
            )

            activity.findViewById<View>(R.id.tv_word_add_button).performClick()
            var added = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (runBlocking { wordbook.getWordbookItem("cat") } != null) {
                    added = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("cat should be added to wordbook", added)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                activity.getString(R.string.word_added),
                activity.findViewById<TextView>(R.id.tv_word_add_button).text.toString()
            )
            assertFalse(activity.findViewById<View>(R.id.tv_word_add_button).isEnabled)

            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                View.GONE,
                activity.findViewById<View>(R.id.tv_word_dialog_scrim).visibility
            )
            assertFalse(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runCatching { runBlocking { wordbook.removeWord("cat") } }
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    private fun importCueLesson(
        repository: LessonRepository,
        cueText: String
    ): String = runBlocking {
        repository.importLesson(
            LessonImportInput(
                title = "TV Fullscreen Lesson",
                videoUri = "content://test/tv-fullscreen.mp4",
                videoDisplayName = "tv-fullscreen.mp4",
                videoMimeType = "video/mp4",
                videoDurationMs = 12_000,
                thumbnailPath = null,
                subtitleSource = SubtitleSource.SRT,
                cues = listOf(
                    SubtitleCue(0, 2_000, cueText, "猫很开心。"),
                    SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。")
                )
            )
        )
    }

    private fun waitForLessonContent(activity: VideoLessonActivity) {
        var ready = false
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (activity.findViewById<View>(R.id.video_lesson_content_group).visibility ==
                View.VISIBLE
            ) {
                ready = true
                return@repeat
            }
            Thread.sleep(10)
        }
        assertTrue("lesson content should become visible", ready)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
