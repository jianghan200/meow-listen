package com.android.musicplayer.learning.progress

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.usage.ListeningLanguage
import com.android.musicplayer.utils.AppPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LearningProgressStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("meow_learning_progress", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .edit().remove("learning_english_time_exchange")
            .remove("learning_daily_english_goal_minutes")
            .commit()
        LearningProgressStore.refresh(context)
    }

    @Test
    fun rules_capTimeStarsAndConvertEnglishMinutesOneToOne() {
        assertEquals(0, LearningProgressRules.timeStarBuckets(9 * 60_000L))
        assertEquals(1, LearningProgressRules.timeStarBuckets(10 * 60_000L))
        assertEquals(2, LearningProgressRules.timeStarBuckets(25 * 60_000L))
        assertEquals(3, LearningProgressRules.timeStarBuckets(120 * 60_000L))

        // Exchange disabled: unlimited Chinese, no gate.
        assertEquals(
            Long.MAX_VALUE,
            LearningProgressRules.remainingChineseExchangeMs(0L, 0L, exchangeEnabled = false)
        )
        // Enabled: 1 minute of English learning = 1 minute of Chinese listening, capped at 30.
        assertEquals(
            0L,
            LearningProgressRules.remainingChineseExchangeMs(0L, 0L, exchangeEnabled = true)
        )
        assertEquals(
            7 * 60_000L,
            LearningProgressRules.remainingChineseExchangeMs(
                10 * 60_000L,
                3 * 60_000L,
                exchangeEnabled = true
            )
        )
        assertEquals(
            30 * 60_000L,
            LearningProgressRules.remainingChineseExchangeMs(
                90 * 60_000L,
                0L,
                exchangeEnabled = true
            )
        )
        assertEquals(
            0L,
            LearningProgressRules.remainingChineseExchangeMs(
                90 * 60_000L,
                45 * 60_000L,
                exchangeEnabled = true
            )
        )
    }

    @Test
    fun storeSeparatesLanguageAndVideoMinutesAndAwardsTimeStarsOncePerBucket() {
        AppPreferences.setEnglishTimeExchangeEnabled(context, true)
        LearningProgressStore.refresh(context)

        LearningProgressStore.recordListening(context, ListeningLanguage.ENGLISH, 4 * 60_000L)
        LearningProgressStore.recordListening(context, ListeningLanguage.CHINESE, 2 * 60_000L)
        LearningProgressStore.recordListening(context, ListeningLanguage.UNSPECIFIED, 1 * 60_000L)
        LearningProgressStore.recordVideoStudy(context, 10 * 60_000L)

        val stats = LearningProgressStore.state.value
        assertEquals(4 * 60_000L, stats.englishListenMs)
        assertEquals(2 * 60_000L, stats.chineseListenMs)
        assertEquals(1 * 60_000L, stats.otherListenMs)
        assertEquals(10 * 60_000L, stats.videoStudyMs)
        assertEquals(14 * 60_000L, stats.englishLearningMs)
        assertEquals(12 * 60_000L, stats.remainingChineseExchangeMs)
        assertEquals(93, stats.goalProgress)
        assertEquals(listOf(1), LearningProgressStore.consumeTimeStarGrants(context))
        assertTrue(LearningProgressStore.consumeTimeStarGrants(context).isEmpty())

        LearningProgressStore.recordVideoStudy(context, 5 * 60_000L)
        assertTrue(LearningProgressStore.consumeTimeStarGrants(context).isEmpty())
        LearningProgressStore.recordVideoStudy(context, 5 * 60_000L)
        assertEquals(listOf(2), LearningProgressStore.consumeTimeStarGrants(context))

        LearningProgressStore.resetToday(context)
        assertEquals(0L, LearningProgressStore.state.value.videoStudyMs)
        assertEquals(0L, LearningProgressStore.state.value.englishListenMs)
    }

    @Test
    fun goalMinutesComeFromParentSettingsAndDefaultToFifteen() {
        val default = LearningProgressStore.state.value
        assertEquals(15, default.englishGoalMinutes)
        assertEquals(false, default.exchangeEnabled)

        AppPreferences.setDailyEnglishGoalMinutes(context, 30)
        AppPreferences.setEnglishTimeExchangeEnabled(context, true)
        LearningProgressStore.refresh(context)
        val updated = LearningProgressStore.state.value
        assertEquals(30, updated.englishGoalMinutes)
        assertTrue(updated.exchangeEnabled)
    }
}
