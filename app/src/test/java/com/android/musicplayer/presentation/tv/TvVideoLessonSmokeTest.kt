package com.android.musicplayer.presentation.tv

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
}
