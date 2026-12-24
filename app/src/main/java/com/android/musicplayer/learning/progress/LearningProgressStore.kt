package com.android.musicplayer.learning.progress

import android.content.Context
import android.content.SharedPreferences
import com.android.musicplayer.usage.ListeningLanguage
import com.android.musicplayer.utils.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/**
 * 今天的英语学习时间、中文熏听时间与看动画时间。
 *
 * 时间只保存在本机，不参与云端快照；家长账号同步的是生词本和奖励（星星）。
 */
data class TodayLearningStats(
    val dayKey: String = "",
    val englishListenMs: Long = 0L,
    val chineseListenMs: Long = 0L,
    val otherListenMs: Long = 0L,
    val videoStudyMs: Long = 0L,
    val exchangeEnabled: Boolean = false,
    val englishGoalMinutes: Int = LearningProgressRules.DEFAULT_ENGLISH_GOAL_MINUTES,
    val timeStarBuckets: Int = 0
) {
    /** 主动英语学习 = 英文熏听 + 看动画；也是“英语时间换中文时间”的额度来源。 */
    val englishLearningMs: Long get() = englishListenMs + videoStudyMs
    val totalListeningMs: Long get() = englishListenMs + chineseListenMs + otherListenMs
    val goalMs: Long get() = englishGoalMinutes.coerceAtLeast(1) * 60_000L

    /** 开启兑换时，今天最多可听的中文分钟数（英语学习分钟 1:1，封顶 30 分钟）。 */
    val chineseAllowanceMs: Long
        get() = LearningProgressRules.chineseAllowanceMs(englishLearningMs, exchangeEnabled)

    val remainingChineseExchangeMs: Long
        get() = LearningProgressRules.remainingChineseExchangeMs(
            englishLearningMs = englishLearningMs,
            chineseListenMs = chineseListenMs,
            exchangeEnabled = exchangeEnabled
        )

    val goalProgress: Int
        get() = if (goalMs <= 0L) 0 else ((englishLearningMs * 100) / goalMs).toInt().coerceIn(0, 100)
}

object LearningProgressRules {
    const val TIME_STAR_MINUTES = 10
    const val TIME_STAR_DAILY_CAP = 3
    const val EXCHANGE_DAILY_CAP_MINUTES = 30
    const val DEFAULT_ENGLISH_GOAL_MINUTES = 15
    private const val MINUTE_MS = 60_000L

    /** 每看动画 10 分钟获得 1 颗小星星，每天最多 3 颗。 */
    fun timeStarBuckets(videoStudyMs: Long): Int =
        (videoStudyMs.coerceAtLeast(0L) / (TIME_STAR_MINUTES * MINUTE_MS))
            .toInt()
            .coerceIn(0, TIME_STAR_DAILY_CAP)

    fun chineseAllowanceMs(englishLearningMs: Long, exchangeEnabled: Boolean): Long {
        if (!exchangeEnabled) return Long.MAX_VALUE
        val cap = EXCHANGE_DAILY_CAP_MINUTES * MINUTE_MS
        return min(englishLearningMs.coerceAtLeast(0L), cap)
    }

    /**
     * 剩余可兑换的中文时间。开启兑换时只有英语学习时间 > 0 才有额度；
     * 英文学习 1 分钟 = 中文熏听 1 分钟，剩余为 0 时不能继续播放中文内容。
     */
    fun remainingChineseExchangeMs(
        englishLearningMs: Long,
        chineseListenMs: Long,
        exchangeEnabled: Boolean
    ): Long {
        if (!exchangeEnabled) return Long.MAX_VALUE
        return (chineseAllowanceMs(englishLearningMs, exchangeEnabled) - chineseListenMs.coerceAtLeast(0L))
            .coerceAtLeast(0L)
    }
}

/**
 * 本机学习时间账本。由播放进度回调与看动画计时器同步写入，UI 通过 [state] 实时读取。
 * 跨天会自动归零；只保留“今天”，不向云端上传累计时长。
 */
object LearningProgressStore {
    private const val PREFS = "meow_learning_progress"
    private const val KEY_DAY = "day_key"
    private const val KEY_ENGLISH_LISTEN = "english_listen_ms"
    private const val KEY_CHINESE_LISTEN = "chinese_listen_ms"
    private const val KEY_OTHER_LISTEN = "other_listen_ms"
    private const val KEY_VIDEO_STUDY = "video_study_ms"
    private const val KEY_TIME_STAR_CLAIMED = "time_star_claimed"

    private val lock = Any()
    private var preferences: SharedPreferences? = null
    private var preferencesContext: Context? = null
    private val _state = MutableStateFlow(TodayLearningStats())
    val state: StateFlow<TodayLearningStats> = _state.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            val app = context.applicationContext
            // 正常情况下整个进程只有一个 Application；测试或特殊环境下 Application
            // 重建时同步切换 SharedPreferences，避免读到旧进程/旧实例的缓存。
            if (preferencesContext !== app || preferences == null) {
                preferencesContext = app
                preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            }
            val prefs = preferences ?: return
            val stats = loadToday(app, prefs)
            _state.value = stats
        }
    }

    fun refresh(context: Context) {
        init(context)
    }

    fun recordListening(context: Context, language: ListeningLanguage, deltaMillis: Long) {
        if (deltaMillis <= 0L) return
        init(context)
        synchronized(lock) {
            val app = context.applicationContext
            val prefs = preferences ?: return
            val current = loadToday(app, prefs)
            val updated = when (language) {
                ListeningLanguage.ENGLISH -> current.copy(
                    englishListenMs = current.englishListenMs + deltaMillis
                )
                ListeningLanguage.CHINESE -> current.copy(
                    chineseListenMs = current.chineseListenMs + deltaMillis
                )
                ListeningLanguage.UNSPECIFIED -> current.copy(
                    otherListenMs = current.otherListenMs + deltaMillis
                )
            }
            persist(prefs, updated)
            _state.value = updated
        }
    }

    fun recordVideoStudy(context: Context, deltaMillis: Long) {
        if (deltaMillis <= 0L) return
        init(context)
        synchronized(lock) {
            val app = context.applicationContext
            val prefs = preferences ?: return
            val current = loadToday(app, prefs)
            val updated = current.copy(
                videoStudyMs = current.videoStudyMs + deltaMillis,
                timeStarBuckets = LearningProgressRules.timeStarBuckets(
                    current.videoStudyMs + deltaMillis
                )
            )
            persist(prefs, updated)
            _state.value = updated
        }
    }

    /** 返回本时段刚跨过的 10 分钟星星档位（如 [1]、[2]、[3]），每个档位每天只返回一次。 */
    fun consumeTimeStarGrants(context: Context): List<Int> {
        init(context)
        synchronized(lock) {
            val app = context.applicationContext
            val prefs = preferences ?: return emptyList()
            val stats = loadToday(app, prefs)
            val claimed = prefs.getInt(KEY_TIME_STAR_CLAIMED, 0)
            val reached = stats.timeStarBuckets.coerceAtMost(LearningProgressRules.TIME_STAR_DAILY_CAP)
            if (reached <= claimed) return emptyList()
            val granted = (claimed + 1..reached).toList()
            prefs.edit().putInt(KEY_TIME_STAR_CLAIMED, reached).apply()
            return granted
        }
    }

    /** 预留：家长一键重置今日统计时同步清零本账本。 */
    fun resetToday(context: Context) {
        init(context)
        synchronized(lock) {
            val app = context.applicationContext
            val prefs = preferences ?: return
            val today = currentDayKey()
            val stats = TodayLearningStats(
                dayKey = today,
                exchangeEnabled = AppPreferences.isEnglishTimeExchangeEnabled(app),
                englishGoalMinutes = AppPreferences.getDailyEnglishGoalMinutes(app)
            )
            prefs.edit()
                .clear()
                .putString(KEY_DAY, today)
                .apply()
            _state.value = stats
        }
    }

    private fun loadToday(
        context: Context,
        prefs: SharedPreferences
    ): TodayLearningStats {
        val today = currentDayKey()
        val storedDay = prefs.getString(KEY_DAY, null)
        if (storedDay != today) {
            prefs.edit()
                .putString(KEY_DAY, today)
                .putLong(KEY_ENGLISH_LISTEN, 0L)
                .putLong(KEY_CHINESE_LISTEN, 0L)
                .putLong(KEY_OTHER_LISTEN, 0L)
                .putLong(KEY_VIDEO_STUDY, 0L)
                .putInt(KEY_TIME_STAR_CLAIMED, 0)
                .apply()
        }
        val videoMs = if (storedDay == today) prefs.getLong(KEY_VIDEO_STUDY, 0L) else 0L
        return TodayLearningStats(
            dayKey = today,
            englishListenMs = if (storedDay == today) prefs.getLong(KEY_ENGLISH_LISTEN, 0L) else 0L,
            chineseListenMs = if (storedDay == today) prefs.getLong(KEY_CHINESE_LISTEN, 0L) else 0L,
            otherListenMs = if (storedDay == today) prefs.getLong(KEY_OTHER_LISTEN, 0L) else 0L,
            videoStudyMs = videoMs,
            exchangeEnabled = AppPreferences.isEnglishTimeExchangeEnabled(context),
            englishGoalMinutes = AppPreferences.getDailyEnglishGoalMinutes(context),
            timeStarBuckets = LearningProgressRules.timeStarBuckets(videoMs)
        )
    }

    private fun persist(prefs: SharedPreferences, stats: TodayLearningStats) {
        prefs.edit()
            .putString(KEY_DAY, stats.dayKey)
            .putLong(KEY_ENGLISH_LISTEN, stats.englishListenMs)
            .putLong(KEY_CHINESE_LISTEN, stats.chineseListenMs)
            .putLong(KEY_OTHER_LISTEN, stats.otherListenMs)
            .putLong(KEY_VIDEO_STUDY, stats.videoStudyMs)
            .apply()
    }

    private fun currentDayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}
