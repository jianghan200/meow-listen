package com.android.musicplayer.presentation.settings

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.presentation.learning.VideoLibraryActivity
import com.android.musicplayer.usage.ActivityLimit
import com.android.musicplayer.usage.UsageActivity
import com.android.musicplayer.usage.UsageBlockReason
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.utils.AppPreferences
import com.google.android.material.switchmaterial.SwitchMaterial
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = MainApplication::class, shadows = [ShadowMultiDex::class])
class UsageLimitSettingsTest {

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        AppPreferences.setVideoPlaybackAllowed(context, true)
        AppPreferences.setActivityLimit(context, UsageActivity.LISTENING, ActivityLimit())
        AppPreferences.setActivityLimit(context, UsageActivity.VIDEO, ActivityLimit())
        AppPreferences.setLanguageRotation(context, 0, 0)
        AppPreferences.resetUsageState(context)
    }

    @After
    fun tearDown() {
        AppPreferences.setVideoPlaybackAllowed(context, true)
        AppPreferences.setActivityLimit(context, UsageActivity.LISTENING, ActivityLimit())
        AppPreferences.setActivityLimit(context, UsageActivity.VIDEO, ActivityLimit())
        AppPreferences.setLanguageRotation(context, 0, 0)
        AppPreferences.resetUsageState(context)
        stopKoin()
    }

    @Test
    fun usagePreferences_roundTripAndReset() {
        assertTrue(AppPreferences.isVideoPlaybackAllowed(context))
        AppPreferences.setVideoPlaybackAllowed(context, false)
        assertFalse(AppPreferences.isVideoPlaybackAllowed(context))
        assertFalse(AppPreferences.getUsageLimitSettings(context).videoPlaybackEnabled)

        AppPreferences.setActivityLimit(
            context,
            UsageActivity.LISTENING,
            ActivityLimit(dailyMinutes = 45, sessionMinutes = 20, restMinutes = 10)
        )
        AppPreferences.setActivityLimit(
            context,
            UsageActivity.VIDEO,
            ActivityLimit(dailyMinutes = 30, sessionMinutes = 15, restMinutes = 5)
        )
        AppPreferences.setLanguageRotation(context, 20, 10)

        val settings = AppPreferences.getUsageLimitSettings(context)
        assertEquals(45, settings.listening.dailyMinutes)
        assertEquals(20, settings.listening.sessionMinutes)
        assertEquals(10, settings.listening.restMinutes)
        assertEquals(30, settings.video.dailyMinutes)
        assertEquals(15, settings.video.sessionMinutes)
        assertEquals(5, settings.video.restMinutes)
        assertEquals(20, settings.rotationEnglishMinutes)
        assertEquals(10, settings.rotationChineseMinutes)
        assertTrue(settings.languageRotationEnabled)

        val blocked = UsageLimitController.onListeningProgress(context, 45 * 60_000L, null)
        assertNotNull(blocked)
        assertEquals("DAILY_LIMIT", blocked?.reason?.name)
        UsageLimitController.resetToday(context)
        assertEquals(0L, UsageLimitController.usedTodayMillis(context, UsageActivity.LISTENING))
        assertEquals(null, UsageLimitController.checkListeningStart(context, null))
    }

    @Test
    fun englishTimeExchange_blocksChineseUntilEnglishStudyAccruesCredit() {
        AppPreferences.setEnglishTimeExchangeEnabled(context, true)
        LearningProgressStore.resetToday(context)
        LearningProgressStore.refresh(context)
        val profileRepository = org.koin.core.context.GlobalContext.get()
            .get<com.android.musicplayer.domain.repository.FolderProfileRepository>()
        kotlinx.coroutines.runBlocking {
            profileRepository.save(
                FolderProfile("/zh", "中文", FolderCategory.CHINESE.name, updatedAt = 1L)
            )
            profileRepository.save(
                FolderProfile("/en", "英语", FolderCategory.ENGLISH.name, updatedAt = 1L)
            )
        }
        repeat(50) {
            shadowOf(Looper.getMainLooper()).idle()
            if (UsageLimitController.classifyFolderPath("/zh") ==
                com.android.musicplayer.usage.ListeningLanguage.CHINESE
            ) return@repeat
            Thread.sleep(20)
        }
        try {
            val blockedStart = UsageLimitController.checkListeningStart(context, "/zh")
            assertEquals(UsageBlockReason.EXCHANGE_REQUIRED, blockedStart?.reason)
            // 未标记语言的文件夹不参与兑换，也不误伤。
            assertEquals(null, UsageLimitController.checkListeningStart(context, "/other"))

            assertEquals(null, UsageLimitController.onListeningProgress(context, 5 * 60_000L, "/en"))
            assertEquals(null, UsageLimitController.checkListeningStart(context, "/zh"))

            // 5 分钟英语时间刚好换 5 分钟中文时间；用完后再请求中文会被温和拦截。
            assertEquals(null, UsageLimitController.onListeningProgress(context, 4 * 60_000L, "/zh"))
            val exhausted = UsageLimitController.onListeningProgress(context, 60_000L, "/zh")
            assertEquals(UsageBlockReason.EXCHANGE_REQUIRED, exhausted?.reason)
        } finally {
            AppPreferences.setEnglishTimeExchangeEnabled(context, false)
            LearningProgressStore.resetToday(context)
        }
    }

    @Test
    @Config(
        sdk = [34],
        application = MainApplication::class,
        shadows = [ShadowMultiDex::class],
        qualifiers = "w960dp-h540dp-land-television"
    )
    fun tvUsageLimitScreen_showsGoalAndTimeExchangeRowsWithFocus() {
        val controller = Robolectric.buildActivity(UsageLimitActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val goal = activity.findViewById<View>(R.id.row_learning_goal)
            val exchange = activity.findViewById<View>(R.id.row_time_exchange)
            assertNotNull(goal)
            assertNotNull(exchange)
            assertTrue(goal.isFocusable)
            assertFalse(goal.isFocusableInTouchMode)
            assertNotNull(goal.foreground)
            assertTrue(exchange.isFocusable)
            assertNotNull(exchange.foreground)
            assertNotNull(activity.findViewById<View>(R.id.row_learning_goal).findViewById<TextView>(R.id.row_value))
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun settingsScreen_videoTogglePersists() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val row = activity.findViewById<View>(R.id.row_video_playback)
            assertNotNull(row)
            val switch = row.findViewById<SwitchMaterial>(R.id.row_switch)
            assertTrue(switch.isChecked)
            switch.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(AppPreferences.isVideoPlaybackAllowed(activity))
            assertFalse(switch.isChecked)
            assertNotNull(activity.findViewById<View>(R.id.row_usage_limits))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun videoDisabled_blocksVideoLibraryAndLesson() {
        AppPreferences.setVideoPlaybackAllowed(context, false)

        val libraryController = Robolectric.buildActivity(VideoLibraryActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(libraryController.get().isFinishing)
        } finally {
            libraryController.pause().stop().destroy()
        }

        val lessonController = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, "lesson-blocked")
        ).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(lessonController.get().isFinishing)
        } finally {
            lessonController.pause().stop().destroy()
        }
    }

    @Test
    fun usageLimitActivity_showsConfiguredValuesAndUnlimitedDefaults() {
        AppPreferences.setActivityLimit(
            context,
            UsageActivity.LISTENING,
            ActivityLimit(dailyMinutes = 30, sessionMinutes = 15, restMinutes = 10)
        )
        AppPreferences.setLanguageRotation(context, 20, 10)
        val controller = Robolectric.buildActivity(UsageLimitActivity::class.java).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val listenDaily = activity.findViewById<View>(R.id.row_listen_daily)
            val value = listenDaily.findViewById<TextView>(R.id.row_value)
            assertEquals("30 分钟", value.text.toString())
            val videoDaily = activity.findViewById<View>(R.id.row_video_daily)
            assertEquals(
                "不限制",
                videoDaily.findViewById<TextView>(R.id.row_value).text.toString()
            )
            val summary = activity.findViewById<TextView>(R.id.usage_rotation_summary)
            assertTrue(summary.text.toString().contains("英文 20分钟"))
            assertTrue(summary.text.toString().contains("中文 10分钟"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
