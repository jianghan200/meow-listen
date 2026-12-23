package com.android.musicplayer.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLimitEngineTest {

    private class FakeStore : UsageLimitStateStore {
        val activity = mutableMapOf<UsageActivity, ActivityUsageState>()
        var rotation = RotationState()
        var resetCount = 0

        override fun loadActivityState(activity: UsageActivity): ActivityUsageState =
            this.activity[activity] ?: ActivityUsageState()

        override fun saveActivityState(activity: UsageActivity, state: ActivityUsageState) {
            this.activity[activity] = state
        }

        override fun loadRotationState(): RotationState = rotation

        override fun saveRotationState(state: RotationState) {
            rotation = state
        }

        override fun resetAllState() {
            resetCount++
            activity.clear()
            rotation = RotationState()
        }
    }

    private var now = 1_700_000_000_000L
    private val firstDay = now
    private val store = FakeStore()
    private var settings = UsageLimitSettings()

    private fun engine() = UsageLimitEngine(
        settingsProvider = { settings },
        store = store,
        clock = { now },
        dayKeyProvider = { timestamp ->
            if (timestamp >= firstDay + DAY_MS) "2026-12-24" else "2026-12-23"
        }
    )

    @Test
    fun videoDisabled_blocksPlaybackUntilReenabled() {
        settings = UsageLimitSettings(videoPlaybackEnabled = false)
        val engine = engine()
        val block = engine.peek(UsageActivity.VIDEO)
        assertEquals(UsageBlockReason.VIDEO_DISABLED, block?.reason)
        assertEquals(UsageBlockReason.VIDEO_DISABLED, engine.record(UsageActivity.VIDEO, 10_000L)?.reason)

        settings = settings.copy(videoPlaybackEnabled = true)
        assertNull(engine.peek(UsageActivity.VIDEO))
    }

    @Test
    fun dailyLimitBlocksForRestOfDay_andResetsTomorrow() {
        settings = UsageLimitSettings(
            listening = ActivityLimit(dailyMinutes = 30),
            video = ActivityLimit(dailyMinutes = 20)
        )
        val engine = engine()
        assertNull(engine.record(UsageActivity.LISTENING, 10 * MINUTE))
        assertNull(engine.record(UsageActivity.LISTENING, 10 * MINUTE))
        val block = engine.record(UsageActivity.LISTENING, 10 * MINUTE)
        assertEquals(UsageBlockReason.DAILY_LIMIT, block?.reason)
        assertEquals(30, block?.limitMinutes)
        assertEquals(30 * MINUTE, engine.usedTodayMillis(UsageActivity.LISTENING))

        assertEquals(
            UsageBlockReason.DAILY_LIMIT,
            engine.peek(UsageActivity.LISTENING)?.reason
        )
        assertEquals(
            UsageBlockReason.DAILY_LIMIT,
            engine.record(UsageActivity.LISTENING, MINUTE)?.reason
        )

        // 视频额度独立计算。
        assertEquals(
            UsageBlockReason.DAILY_LIMIT,
            engine.record(UsageActivity.VIDEO, 20 * MINUTE)?.reason
        )
        assertEquals(UsageBlockReason.DAILY_LIMIT, engine.peek(UsageActivity.VIDEO)?.reason)

        // 跨天重置，只重置当日累计。
        val nextDay = now + 2 * DAY_MS
        now = nextDay
        assertNull(engine.peek(UsageActivity.LISTENING))
        assertEquals(0L, engine.usedTodayMillis(UsageActivity.LISTENING))
        assertNull(engine.record(UsageActivity.LISTENING, 5 * MINUTE))
    }

    @Test
    fun unlimitedSettingsNeverBlock() {
        settings = UsageLimitSettings(
            listening = ActivityLimit(0, 0, 0),
            video = ActivityLimit(0, 0, 0)
        )
        val engine = engine()
        repeat(100) {
            assertNull(engine.record(UsageActivity.LISTENING, 10 * MINUTE))
            assertNull(engine.record(UsageActivity.VIDEO, 10 * MINUTE))
        }
        assertNull(engine.peek(UsageActivity.LISTENING))
        assertNull(engine.peek(UsageActivity.VIDEO))
    }

    @Test
    fun sessionLimitRequiresRestThenAllowsAgain() {
        settings = UsageLimitSettings(
            video = ActivityLimit(dailyMinutes = 0, sessionMinutes = 10, restMinutes = 5)
        )
        val engine = engine()
        assertNull(engine.record(UsageActivity.VIDEO, 6 * MINUTE))
        val block = engine.record(UsageActivity.VIDEO, 4 * MINUTE)
        assertEquals(UsageBlockReason.SESSION_LIMIT, block?.reason)
        assertEquals(10, block?.limitMinutes)
        assertEquals(5 * MINUTE, block?.remainingMs)
        assertTrue(engine.restingRemainingMs(UsageActivity.VIDEO) in 1..(5 * MINUTE))

        val resting = engine.peek(UsageActivity.VIDEO)
        assertEquals(UsageBlockReason.RESTING, resting?.reason)
        assertEquals(UsageBlockReason.RESTING, engine.record(UsageActivity.VIDEO, MINUTE)?.reason)

        now += 5 * MINUTE
        assertNull(engine.peek(UsageActivity.VIDEO))
        assertNull(engine.record(UsageActivity.VIDEO, 9 * MINUTE))
        assertEquals(
            UsageBlockReason.SESSION_LIMIT,
            engine.record(UsageActivity.VIDEO, MINUTE)?.reason
        )
    }

    @Test
    fun restingLongEnoughBetweenPlaysResetsSessionCounter() {
        settings = UsageLimitSettings(
            listening = ActivityLimit(sessionMinutes = 10, restMinutes = 5)
        )
        val engine = engine()
        assertNull(engine.record(UsageActivity.LISTENING, 6 * MINUTE))
        // 暂停 4 分钟不到休息时长，恢复后继续累计，5+6 触发单次上限。
        now += 4 * MINUTE
        assertEquals(
            UsageBlockReason.SESSION_LIMIT,
            engine.record(UsageActivity.LISTENING, 5 * MINUTE)?.reason
        )
        // 休息满 5 分钟后重新开始。
        now += 5 * MINUTE
        assertNull(engine.record(UsageActivity.LISTENING, 6 * MINUTE))

        // 中途停止达到休息时长，下一次重新累计。
        now += 6 * MINUTE
        assertNull(engine.record(UsageActivity.LISTENING, 6 * MINUTE))
    }

    @Test
    fun zeroRestResetsSessionAfterPauseAtLimit() {
        settings = UsageLimitSettings(
            listening = ActivityLimit(sessionMinutes = 10, restMinutes = 0)
        )
        val engine = engine()
        assertEquals(
            UsageBlockReason.SESSION_LIMIT,
            engine.record(UsageActivity.LISTENING, 10 * MINUTE)?.reason
        )
        // 不休息时，达到上限先暂停一次，之后可以重新开始新的单次计时。
        assertNull(engine.peek(UsageActivity.LISTENING))
        assertEquals(
            UsageBlockReason.SESSION_LIMIT,
            engine.record(UsageActivity.LISTENING, 10 * MINUTE)?.reason
        )
        assertNull(engine.peek(UsageActivity.LISTENING))
    }

    @Test
    fun languageRotationSwitchesBetweenEnglishAndChinese() {
        settings = UsageLimitSettings(
            rotationEnglishMinutes = 10,
            rotationChineseMinutes = 5
        )
        val engine = engine()
        assertEquals(ListeningLanguage.ENGLISH, engine.currentRotationPhase())

        val mismatch = engine.record(UsageActivity.LISTENING, MINUTE, ListeningLanguage.CHINESE)
        assertEquals(UsageBlockReason.LANGUAGE_MISMATCH, mismatch?.reason)
        assertEquals(ListeningLanguage.ENGLISH, mismatch?.language)

        // 未标记语言的内容不拦截，但计入当前阶段时长。
        assertNull(engine.record(UsageActivity.LISTENING, 6 * MINUTE, ListeningLanguage.UNSPECIFIED))
        val toChinese = engine.record(
            UsageActivity.LISTENING,
            4 * MINUTE,
            ListeningLanguage.ENGLISH
        )
        assertEquals(UsageBlockReason.LANGUAGE_SWITCH, toChinese?.reason)
        assertEquals(ListeningLanguage.CHINESE, toChinese?.language)
        assertEquals(ListeningLanguage.CHINESE, engine.currentRotationPhase())

        val needChinese = engine.peek(UsageActivity.LISTENING, ListeningLanguage.ENGLISH)
        assertEquals(UsageBlockReason.LANGUAGE_MISMATCH, needChinese?.reason)
        assertEquals(ListeningLanguage.CHINESE, needChinese?.language)

        val toEnglish = engine.record(
            UsageActivity.LISTENING,
            5 * MINUTE,
            ListeningLanguage.CHINESE
        )
        assertEquals(UsageBlockReason.LANGUAGE_SWITCH, toEnglish?.reason)
        assertEquals(ListeningLanguage.ENGLISH, toEnglish?.language)
        assertEquals(ListeningLanguage.ENGLISH, engine.currentRotationPhase())
    }

    @Test
    fun rotationRequiresBothDurations() {
        settings = UsageLimitSettings(rotationEnglishMinutes = 10, rotationChineseMinutes = 0)
        val engine = engine()
        assertNull(engine.record(UsageActivity.LISTENING, 60 * MINUTE, ListeningLanguage.CHINESE))
        assertNull(engine.peek(UsageActivity.LISTENING, ListeningLanguage.CHINESE))
    }

    @Test
    fun resetTodayClearsUsageAndRotation() {
        settings = UsageLimitSettings(
            listening = ActivityLimit(dailyMinutes = 10),
            rotationEnglishMinutes = 10,
            rotationChineseMinutes = 5
        )
        val engine = engine()
        assertEquals(UsageBlockReason.DAILY_LIMIT, engine.record(UsageActivity.LISTENING, 10 * MINUTE)?.reason)
        engine.resetToday()
        assertNull(engine.peek(UsageActivity.LISTENING))
        assertEquals(0L, engine.usedTodayMillis(UsageActivity.LISTENING))
        assertEquals(1, store.resetCount)
        assertEquals(ListeningLanguage.ENGLISH, engine.currentRotationPhase())
    }

    @Test
    fun folderPathNormalizationHandlesCloudAndLocalPaths() {
        assertEquals(
            "/音乐/儿歌",
            listeningFolderPathFor("/音乐/儿歌/twinkle.mp3", "/storage/song.mp3", null)
        )
        assertEquals(
            "/storage/emulated/0/Music/English",
            listeningFolderPathFor(null, "/storage/emulated/0/Music/English/a.mp3", null)
        )
        assertEquals("/", listeningFolderPathFor("/root.mp3", null, null))
        assertNull(listeningFolderPathFor(null, null, null))
    }

    private companion object {
        const val MINUTE = UsageLimitEngine.MINUTE_MS
        const val DAY_MS = 24 * 60 * MINUTE
    }
}
