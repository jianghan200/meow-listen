package com.android.musicplayer.presentation.tv

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.QuizMode
import com.android.musicplayer.presentation.learning.VideoQuizActivity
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
class TvQuizOverlaySmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvQuiz_usesCenteredOverlayCardAndTwoColumnFocusableOptions() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "TV Quiz Lesson",
                    videoUri = "content://test/tv-quiz.mp4",
                    videoDisplayName = "tv-quiz.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 30_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 2_000, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(2_100, 4_000, "The cat likes apples.", "猫喜欢苹果。"),
                        SubtitleCue(4_100, 6_000, "The dog can run.", "狗会跑。")
                    )
                )
            )
        }
        val detail = runBlocking { repository.getLessonDetail(lessonId) }
        val segmentId = detail?.segments?.firstOrNull { it.quiz.isNotEmpty() }?.id
        assertNotNull("imported lesson should have a quiz segment", segmentId)
        val controller = Robolectric.buildActivity(
            VideoQuizActivity::class.java,
            Intent(context, VideoQuizActivity::class.java)
                .putExtra(VideoQuizActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoQuizActivity.EXTRA_SEGMENT_ID, segmentId)
                .putExtra(VideoQuizActivity.EXTRA_MODE, QuizMode.SEGMENT.name)
        ).setup()
        try {
            val activity = controller.get()
            var ready = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (activity.findViewById<View>(R.id.quiz_content_group).visibility == View.VISIBLE) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("quiz question should become visible", ready)

            val card = activity.findViewById<View>(R.id.quiz_card)
            assertNotNull(card)
            assertEquals(
                (880 * activity.resources.displayMetrics.density).toInt(),
                card.layoutParams.width
            )
            val options = activity.findViewById<LinearLayout>(R.id.quiz_options)
            assertEquals(2, options.childCount)
            val firstRow = options.getChildAt(0) as LinearLayout
            assertEquals(2, firstRow.childCount)
            val firstOption = firstRow.getChildAt(0)
            assertTrue(firstOption.isFocusable)
            assertFalse(firstOption.isFocusableInTouchMode)
            assertNotNull(firstOption.foreground)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }
}
