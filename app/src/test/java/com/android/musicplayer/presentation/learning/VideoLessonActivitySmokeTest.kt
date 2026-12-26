package com.android.musicplayer.presentation.learning

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = MainApplication::class, shadows = [ShadowMultiDex::class])
class VideoLessonActivitySmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun lessonShowsContinuousSentenceControlsWithoutSegmentGate() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "Continuous Lesson",
                    videoUri = "content://test/continuous.mp4",
                    videoDisplayName = "continuous.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 2_000, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。"),
                        SubtitleCue(5_000, 7_000, "The cat likes apples.", "猫喜欢苹果。")
                    )
                )
            )
        }
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            var ready = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (activity.findViewById<View>(R.id.video_lesson_content_group).visibility == View.VISIBLE) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("lesson content should become visible", ready)
            val prev = activity.findViewById<View>(R.id.video_lesson_prev_sentence)
            val next = activity.findViewById<View>(R.id.video_lesson_next_sentence)
            assertNotNull(prev)
            assertNotNull(next)
            assertNotNull(activity.findViewById<View>(R.id.video_lesson_quiz_button))

            val progressText = activity.findViewById<TextView>(R.id.video_lesson_progress_text)
            assertEquals("第 1 / 3 句", progressText.text.toString())
            val time = activity.findViewById<TextView>(R.id.video_lesson_time)
            assertEquals("0:00 / 0:12", time.text.toString())
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun rotationPreservesPlaybackPositionAndUsesLandscapeControls() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "Rotation Lesson",
                    videoUri = "content://test/rotation.mp4",
                    videoDisplayName = "rotation.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 2_000, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。"),
                        SubtitleCue(5_000, 7_000, "The cat likes apples.", "猫喜欢苹果。")
                    )
                )
            )
        }
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 5_000L)
        ).setup()
        try {
            waitForContent(controller.get())
            assertEquals(
                "0:05 / 0:12",
                controller.get().findViewById<TextView>(R.id.video_lesson_time).text.toString()
            )
            assertEquals(
                "第 3 / 3 句",
                controller.get().findViewById<TextView>(R.id.video_lesson_progress_text)
                    .text.toString()
            )

            RuntimeEnvironment.setQualifiers("+land")
            controller.recreate()
            val landscape = controller.get()
            waitForContent(landscape)
            assertEquals(
                "0:05 / 0:12",
                landscape.findViewById<TextView>(R.id.video_lesson_time).text.toString()
            )
            assertEquals(
                "第 3 / 3 句",
                landscape.findViewById<TextView>(R.id.video_lesson_progress_text)
                    .text.toString()
            )
            assertEquals(
                "答题闯关",
                landscape.findViewById<TextView>(R.id.video_lesson_quiz_button).text.toString()
            )

            RuntimeEnvironment.setQualifiers("+port")
            controller.recreate()
            val portrait = controller.get()
            waitForContent(portrait)
            assertEquals(
                "0:05 / 0:12",
                portrait.findViewById<TextView>(R.id.video_lesson_time).text.toString()
            )
            assertEquals(
                "答题闯关（选做）",
                portrait.findViewById<TextView>(R.id.video_lesson_quiz_button).text.toString()
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            RuntimeEnvironment.setQualifiers("+port")
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun lessonResumesFromSavedPlaybackPosition() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "Resume Lesson",
                    videoUri = "content://test/resume.mp4",
                    videoDisplayName = "resume.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 2_000, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。"),
                        SubtitleCue(5_000, 7_000, "The cat likes apples.", "猫喜欢苹果。")
                    )
                )
            )
        }
        val context = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { repository.savePlaybackPosition(lessonId, 5_000L) }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            waitForContent(activity)
            assertEquals(
                "0:05 / 0:12",
                activity.findViewById<TextView>(R.id.video_lesson_time).text.toString()
            )
            assertEquals(
                "第 3 / 3 句",
                activity.findViewById<TextView>(R.id.video_lesson_progress_text)
                    .text.toString()
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    private fun waitForContent(activity: VideoLessonActivity) {
        var ready = false
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (activity.findViewById<View>(R.id.video_lesson_content_group).visibility == View.VISIBLE) {
                ready = true
                return@repeat
            }
            Thread.sleep(10)
        }
        assertTrue("lesson content should become visible", ready)
    }
}
