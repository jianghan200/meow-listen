package com.android.musicplayer.usage

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 使用时长统计的两类活动：熏听（音频）与视频学习。 */
enum class UsageActivity {
    LISTENING,
    VIDEO
}

/** 熏听内容所属语言；未在文件夹上标记时归入 UNSPECIFIED（不参与轮换拦截）。 */
enum class ListeningLanguage {
    UNSPECIFIED,
    CHINESE,
    ENGLISH;

    fun next(): ListeningLanguage = if (this == ENGLISH) CHINESE else ENGLISH
}

/**
 * 单类活动的时长规则。所有分钟数 0 表示不限制：
 * - [dailyMinutes]：每日累计总时长上限；
 * - [sessionMinutes]：单次连续使用上限；
 * - [restMinutes]：达到单次上限后必须休息的时长。
 */
data class ActivityLimit(
    val dailyMinutes: Int = 0,
    val sessionMinutes: Int = 0,
    val restMinutes: Int = DEFAULT_REST_MINUTES
) {
    companion object {
        const val DEFAULT_REST_MINUTES = 15
    }
}

/**
 * 家长设置的使用时间限制。视频开关独立于时长规则；中英文轮换需要英文、中文时长都大于 0。
 */
data class UsageLimitSettings(
    val videoPlaybackEnabled: Boolean = true,
    val listening: ActivityLimit = ActivityLimit(),
    val video: ActivityLimit = ActivityLimit(),
    val rotationEnglishMinutes: Int = 0,
    val rotationChineseMinutes: Int = 0
) {
    val languageRotationEnabled: Boolean
        get() = rotationEnglishMinutes > 0 && rotationChineseMinutes > 0

    fun limitFor(activity: UsageActivity): ActivityLimit =
        if (activity == UsageActivity.LISTENING) listening else video

    fun rotationMinutesFor(language: ListeningLanguage): Int = when (language) {
        ListeningLanguage.CHINESE -> rotationChineseMinutes
        ListeningLanguage.ENGLISH -> rotationEnglishMinutes
        ListeningLanguage.UNSPECIFIED -> 0
    }
}

enum class UsageBlockReason {
    VIDEO_DISABLED,
    DAILY_LIMIT,
    SESSION_LIMIT,
    RESTING,
    LANGUAGE_SWITCH,
    LANGUAGE_MISMATCH,
    EXCHANGE_REQUIRED
}

data class UsageBlock(
    val reason: UsageBlockReason,
    val activity: UsageActivity,
    /** 休息剩余时间，仅 RESTING / SESSION_LIMIT 使用。 */
    val remainingMs: Long = 0L,
    /** 触发上限的设置分钟数。 */
    val limitMinutes: Int = 0,
    val restMinutes: Int = 0,
    /** 当前应当使用的语言（LANGUAGE_SWITCH 表示切换后的语言，LANGUAGE_MISMATCH 表示当前阶段语言）。 */
    val language: ListeningLanguage? = null
)

/** 单类活动的当日累计与单次连续使用状态。 */
data class ActivityUsageState(
    val dayKey: String = "",
    val dailyUsedMs: Long = 0L,
    val sessionUsedMs: Long = 0L,
    val lastActiveAtMs: Long = 0L,
    val restUntilMs: Long = 0L
)

/** 中英文轮换的当前阶段与阶段内累计时长。 */
data class RotationState(
    val dayKey: String = "",
    val phase: ListeningLanguage = ListeningLanguage.ENGLISH,
    val phaseUsedMs: Long = 0L
)

interface UsageLimitStateStore {
    fun loadActivityState(activity: UsageActivity): ActivityUsageState
    fun saveActivityState(activity: UsageActivity, state: ActivityUsageState)
    fun loadRotationState(): RotationState
    fun saveRotationState(state: RotationState)
    fun resetAllState()
}

fun defaultUsageDayKey(timestampMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestampMs))

/**
 * 纯 Kotlin 的使用时间策略：不依赖 Android，时间与持久化都可注入，便于单元测试。
 *
 * 设计原则：
 * 1. 每天 0 点按本地日期重置当日累计（跨天不会把昨天的额度带到今天）。
 * 2. 单次连续使用达到上限后进入强制休息；若中途停止达到休息时长，也视为已休息，单次计时重新开始。
 * 3. 中英文轮换按阶段计时：英文阶段只允许英文/未分类内容，时长到达后切到中文阶段，反之亦然。
 */
class UsageLimitEngine(
    private val settingsProvider: () -> UsageLimitSettings,
    private val store: UsageLimitStateStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val dayKeyProvider: (Long) -> String = ::defaultUsageDayKey
) {

    /** 只检查当前是否可继续，不累计时间；会清理解除的休息与跨天状态。 */
    @Synchronized
    fun peek(
        activity: UsageActivity,
        language: ListeningLanguage = ListeningLanguage.UNSPECIFIED
    ): UsageBlock? = evaluate(activity, 0L, language)

    /** 累计一段有效使用时间，并返回本次是否触发限制；null 表示可以继续。 */
    @Synchronized
    fun record(
        activity: UsageActivity,
        deltaMillis: Long,
        language: ListeningLanguage = ListeningLanguage.UNSPECIFIED
    ): UsageBlock? = evaluate(activity, deltaMillis.coerceAtLeast(0L), language)

    @Synchronized
    fun usedTodayMillis(activity: UsageActivity): Long {
        val now = clock()
        val settings = settingsProvider()
        val state = normalizeActivity(
            store.loadActivityState(activity),
            dayKeyProvider(now),
            now,
            settings.limitFor(activity)
        )
        return state.dailyUsedMs
    }

    @Synchronized
    fun restingRemainingMs(activity: UsageActivity): Long {
        val now = clock()
        val settings = settingsProvider()
        val state = normalizeActivity(
            store.loadActivityState(activity),
            dayKeyProvider(now),
            now,
            settings.limitFor(activity)
        )
        return (state.restUntilMs - now).coerceAtLeast(0L)
    }

    @Synchronized
    fun currentRotationPhase(): ListeningLanguage {
        val now = clock()
        return normalizeRotation(store.loadRotationState(), dayKeyProvider(now)).phase
    }

    @Synchronized
    fun resetToday() {
        store.resetAllState()
    }

    private fun evaluate(
        activity: UsageActivity,
        deltaMs: Long,
        language: ListeningLanguage
    ): UsageBlock? {
        val now = clock()
        val today = dayKeyProvider(now)
        val settings = settingsProvider()
        val limit = settings.limitFor(activity)

        if (activity == UsageActivity.VIDEO && !settings.videoPlaybackEnabled) {
            return UsageBlock(UsageBlockReason.VIDEO_DISABLED, activity)
        }

        var state = normalizeActivity(
            store.loadActivityState(activity),
            today,
            now,
            limit
        )

        if (state.restUntilMs > now) {
            store.saveActivityState(activity, state)
            return UsageBlock(
                reason = UsageBlockReason.RESTING,
                activity = activity,
                remainingMs = state.restUntilMs - now,
                restMinutes = limit.restMinutes
            )
        }

        var rotation = if (activity == UsageActivity.LISTENING) {
            normalizeRotation(store.loadRotationState(), today)
        } else {
            null
        }

        if (activity == UsageActivity.LISTENING &&
            settings.languageRotationEnabled &&
            rotation != null
        ) {
            val phase = rotation.phase
            if (language != ListeningLanguage.UNSPECIFIED && language != phase) {
                store.saveRotationState(rotation)
                return UsageBlock(
                    reason = UsageBlockReason.LANGUAGE_MISMATCH,
                    activity = activity,
                    language = phase
                )
            }
        }

        val dailyLimitMs = limit.dailyMinutes.coerceAtLeast(0) * MINUTE_MS
        val sessionLimitMs = limit.sessionMinutes.coerceAtLeast(0) * MINUTE_MS

        if (deltaMs > 0L) {
            state = if (dailyLimitMs > 0L) {
                state.copy(dailyUsedMs = minOf(state.dailyUsedMs + deltaMs, dailyLimitMs))
            } else {
                state.copy(dailyUsedMs = state.dailyUsedMs + deltaMs)
            }
            if (sessionLimitMs > 0L) {
                state = state.copy(
                    sessionUsedMs = state.sessionUsedMs + deltaMs,
                    lastActiveAtMs = now
                )
            }
        }

        var sessionBlock: UsageBlock? = null
        if (sessionLimitMs > 0L && state.sessionUsedMs >= sessionLimitMs) {
            val restMs = limit.restMinutes.coerceAtLeast(0) * MINUTE_MS
            val remaining = if (restMs > 0L) restMs else 0L
            state = state.copy(
                sessionUsedMs = 0L,
                restUntilMs = if (restMs > 0L) now + restMs else 0L,
                lastActiveAtMs = now
            )
            sessionBlock = UsageBlock(
                reason = UsageBlockReason.SESSION_LIMIT,
                activity = activity,
                remainingMs = remaining,
                limitMinutes = limit.sessionMinutes,
                restMinutes = limit.restMinutes
            )
        }

        var rotationBlock: UsageBlock? = null
        if (activity == UsageActivity.LISTENING &&
            settings.languageRotationEnabled &&
            rotation != null
        ) {
            val quotaMs = settings.rotationMinutesFor(rotation.phase)
                .coerceAtLeast(0) * MINUTE_MS
            val updatedUsed = rotation.phaseUsedMs + deltaMs
            if (quotaMs > 0L && updatedUsed >= quotaMs) {
                val next = rotation.phase.next()
                rotation = RotationState(
                    dayKey = today,
                    phase = next,
                    phaseUsedMs = 0L
                )
                rotationBlock = UsageBlock(
                    reason = UsageBlockReason.LANGUAGE_SWITCH,
                    activity = activity,
                    language = next
                )
            } else {
                rotation = rotation.copy(dayKey = today, phaseUsedMs = updatedUsed)
            }
        }

        store.saveActivityState(activity, state)
        if (rotation != null) store.saveRotationState(rotation)

        if (dailyLimitMs > 0L && state.dailyUsedMs >= dailyLimitMs) {
            return UsageBlock(
                reason = UsageBlockReason.DAILY_LIMIT,
                activity = activity,
                limitMinutes = limit.dailyMinutes
            )
        }
        if (sessionBlock != null) return sessionBlock
        if (rotationBlock != null) return rotationBlock
        return null
    }

    private fun normalizeActivity(
        state: ActivityUsageState,
        today: String,
        now: Long,
        limit: ActivityLimit
    ): ActivityUsageState {
        var result = state
        if (result.dayKey != today) {
            result = result.copy(dayKey = today, dailyUsedMs = 0L)
        }
        if (result.restUntilMs > 0L && now >= result.restUntilMs) {
            result = result.copy(
                restUntilMs = 0L,
                sessionUsedMs = 0L,
                lastActiveAtMs = 0L
            )
        }
        if (result.restUntilMs <= 0L &&
            limit.sessionMinutes > 0 &&
            result.lastActiveAtMs > 0L
        ) {
            val restMs = limit.restMinutes.coerceAtLeast(0) * MINUTE_MS
            val idleResetMs = if (restMs > 0L) restMs else SESSION_IDLE_RESET_MS
            if (now - result.lastActiveAtMs >= idleResetMs) {
                result = result.copy(sessionUsedMs = 0L, lastActiveAtMs = 0L)
            }
        }
        return result
    }

    private fun normalizeRotation(state: RotationState, today: String): RotationState {
        if (state.dayKey != today || state.phase == ListeningLanguage.UNSPECIFIED) {
            return RotationState(dayKey = today, phase = ListeningLanguage.ENGLISH, phaseUsedMs = 0L)
        }
        return state
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val SESSION_IDLE_RESET_MS = 5 * MINUTE_MS
    }
}
