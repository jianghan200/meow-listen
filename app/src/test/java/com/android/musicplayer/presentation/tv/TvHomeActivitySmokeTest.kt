package com.android.musicplayer.presentation.tv

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.VideoImportActivity
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.presentation.main.MainActivity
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = MainApplication::class,
    shadows = [ShadowMultiDex::class],
    qualifiers = "w960dp-h540dp-land-television"
)
class TvHomeActivitySmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvHome_showsDedicatedNavAndSwitchesSections() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_listen).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.tv_watch).visibility)
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_listen))
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_watch))
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_growth))
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_settings))

        val heroPlay = activity.findViewById<View>(R.id.tv_hero_play)
        assertTrue(heroPlay.isFocusable)
        assertTrue("TV home should start with remote focus on the main action", heroPlay.hasFocus())
        assertNotNull(activity.findViewById<View>(R.id.tv_hero_shuffle))

        activity.findViewById<View>(R.id.tv_nav_watch).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_watch).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.tv_listen).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_watch_empty).visibility)

        activity.findViewById<View>(R.id.tv_nav_growth).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_growth).visibility)
        assertNotNull(activity.findViewById<View>(R.id.tv_growth_rewards))

        activity.findViewById<View>(R.id.tv_nav_settings).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_settings).visibility)
        assertNotNull(activity.findViewById<View>(R.id.tv_setting_manage))

        controller.pause().stop().destroy()
    }

    @Test
    fun tvHome_watchEmptyActionOpensImport() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        activity.findViewById<View>(R.id.tv_nav_watch).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        activity.findViewById<View>(R.id.tv_watch_empty_action).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(VideoImportActivity::class.java.name, started.component?.className)
        controller.pause().stop().destroy()
    }

    @Test
    fun tvHome_lessonsAppearInGridAndOpenTvLesson() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "TV Lesson",
                    videoUri = "content://test/tv.mp4",
                    videoDisplayName = "tv.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 60_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(SubtitleCue(0, 2_000, "Hello cat.", "你好小猫。"))
                )
            )
        }
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        try {
            activity.findViewById<View>(R.id.tv_nav_watch).performClick()
            var ready = false
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idle()
                val grid = activity.findViewById<RecyclerView>(R.id.tv_lesson_grid)
                if (grid.visibility == View.VISIBLE && grid.adapter?.itemCount == 1 &&
                    grid.childCount > 0
                ) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(20)
            }
            assertTrue("lesson grid should show the inserted lesson", ready)
            val grid = activity.findViewById<RecyclerView>(R.id.tv_lesson_grid)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.tv_watch_empty).visibility)
            val item = grid.getChildAt(0)
            assertNotNull(item)
            item.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val started = shadowOf(activity).nextStartedActivity
            assertEquals(VideoLessonActivity::class.java.name, started.component?.className)
            assertEquals(
                lessonId,
                started.getStringExtra(VideoLessonActivity.EXTRA_LESSON_ID)
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    @Config(
        sdk = [34],
        application = MainApplication::class,
        shadows = [ShadowMultiDex::class],
        qualifiers = "w960dp-h540dp-land-television"
    )
    fun mainActivity_onTelevisionRedirectsToTvHome() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(context, MainActivity::class.java)
        ).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.isFinishing)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(TvHomeActivity::class.java.name, started.component?.className)
        controller.pause().stop().destroy()
    }

    @Test
    fun tvSettings_cloudRowOpensQrBindActivity() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            activity.findViewById<View>(R.id.tv_nav_settings).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val cloudRow = activity.findViewById<View>(R.id.tv_setting_cloud)
            assertNotNull(cloudRow)
            assertTrue(cloudRow.isFocusable)
            cloudRow.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                TvCloudBindActivity::class.java.name,
                shadowOf(activity).nextStartedActivity.component?.className
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvMode_isDetectedFromTelevisionQualifier() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(TvMode.isTelevision(context))
    }
}
