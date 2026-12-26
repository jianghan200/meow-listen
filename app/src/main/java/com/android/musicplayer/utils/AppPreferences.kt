package com.android.musicplayer.utils

import android.content.Context
import com.android.musicplayer.learning.domain.VideoQuizFrequency
import com.android.musicplayer.usage.ActivityLimit
import com.android.musicplayer.usage.ActivityUsageState
import com.android.musicplayer.usage.ListeningLanguage
import com.android.musicplayer.usage.RotationState
import com.android.musicplayer.usage.UsageActivity
import com.android.musicplayer.usage.UsageLimitSettings
import java.security.MessageDigest

/**
 * 单点设置的持久化。所有键都集中在这里，避免各页面各写一套 SharedPreferences 名字。
 */
object AppPreferences {

    private const val PREFS = "app_prefs"
    private const val KEY_LAST_SCAN_AT = "last_scan_at"
    private const val KEY_LAST_SCAN_ADDED = "last_scan_added"
    private const val KEY_LOCK_ENABLED = "parental_lock_enabled"
    private const val KEY_LOCK_PIN = "parental_lock_pin"
    private const val KEY_LOCK_FAILURES = "parental_lock_failures"
    private const val KEY_SLEEP_DEADLINE = "sleep_timer_deadline"
    private const val KEY_NOISY_PAUSE = "playback_noisy_pause"
    private const val KEY_RESUME_POSITION = "playback_resume_position"
    private const val KEY_CLOUD_WIFI_ONLY = "cloud_download_wifi_only"
    private const val KEY_CLOUD_AUTO_ADD_LIBRARY = "cloud_download_auto_add_library"
    private const val KEY_CLOUD_VIDEO_JUMP_NO_REMIND = "cloud_video_jump_no_remind"
    private const val KEY_VIDEO_QUALITY_PREFERENCE = "video_quality_preference"
    private const val KEY_VIDEO_LIBRARY_VIEW_MODE = "video_library_view_mode"
    private const val KEY_VIDEO_QUIZ_INTERVAL_SECONDS = "learning_video_quiz_interval_seconds"
    private const val KEY_VIDEO_QUIZ_FREQUENCY = "learning_video_quiz_frequency"

    /** 片中小考默认约每 3 分钟 1 题；0 表示关闭片中小考，只保留片尾回顾。 */
    const val DEFAULT_VIDEO_QUIZ_INTERVAL_SECONDS = VideoQuizFrequency.DEFAULT_TIME_SECONDS

    // 使用时间限制（家长设置）
    private const val KEY_VIDEO_PLAYBACK_ENABLED = "usage_video_playback_enabled"
    private const val KEY_LISTENING_DAILY_MINUTES = "usage_listening_daily_minutes"
    private const val KEY_LISTENING_SESSION_MINUTES = "usage_listening_session_minutes"
    private const val KEY_LISTENING_REST_MINUTES = "usage_listening_rest_minutes"
    private const val KEY_VIDEO_DAILY_MINUTES = "usage_video_daily_minutes"
    private const val KEY_VIDEO_SESSION_MINUTES = "usage_video_session_minutes"
    private const val KEY_VIDEO_REST_MINUTES = "usage_video_rest_minutes"
    private const val KEY_ROTATION_ENGLISH_MINUTES = "usage_rotation_english_minutes"
    private const val KEY_ROTATION_CHINESE_MINUTES = "usage_rotation_chinese_minutes"
    private const val KEY_DAILY_ENGLISH_GOAL_MINUTES = "learning_daily_english_goal_minutes"
    private const val KEY_ENGLISH_TIME_EXCHANGE = "learning_english_time_exchange"

    private const val MAX_LOCK_FAILURES = 5

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- 曲库状态 ----------

    fun getLastScanAt(context: Context): Long = prefs(context).getLong(KEY_LAST_SCAN_AT, 0L)

    fun getLastScanAdded(context: Context): Int = prefs(context).getInt(KEY_LAST_SCAN_ADDED, 0)

    fun markScanFinished(context: Context, addedCount: Int) {
        prefs(context).edit()
            .putLong(KEY_LAST_SCAN_AT, System.currentTimeMillis())
            .putInt(KEY_LAST_SCAN_ADDED, addedCount)
            .apply()
    }

    // ---------- 家长锁 ----------

    fun isParentalLockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LOCK_ENABLED, false) &&
            prefs(context).getString(KEY_LOCK_PIN, null) != null

    fun setParentalLock(context: Context, pin: String) {
        prefs(context).edit()
            .putBoolean(KEY_LOCK_ENABLED, true)
            .putString(KEY_LOCK_PIN, hash(pin))
            .putInt(KEY_LOCK_FAILURES, 0)
            .apply()
    }

    fun clearParentalLock(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_LOCK_ENABLED, false)
            .remove(KEY_LOCK_PIN)
            .putInt(KEY_LOCK_FAILURES, 0)
            .apply()
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val stored = prefs(context).getString(KEY_LOCK_PIN, null) ?: return false
        val ok = stored == hash(pin)
        if (ok) {
            prefs(context).edit().putInt(KEY_LOCK_FAILURES, 0).apply()
        } else {
            prefs(context).edit().putInt(KEY_LOCK_FAILURES, getPinFailures(context) + 1).apply()
        }
        return ok
    }

    fun getPinFailures(context: Context): Int = prefs(context).getInt(KEY_LOCK_FAILURES, 0)

    fun canResetPin(context: Context): Boolean = getPinFailures(context) >= MAX_LOCK_FAILURES

    fun remainingPinAttempts(context: Context): Int =
        (MAX_LOCK_FAILURES - getPinFailures(context)).coerceAtLeast(0)

    private fun hash(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(("meowting:" + pin).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ---------- 定时关闭 ----------

    /** 0 表示未开启。 */
    fun getSleepDeadline(context: Context): Long = prefs(context).getLong(KEY_SLEEP_DEADLINE, 0L)

    fun setSleepDeadline(context: Context, deadline: Long) {
        prefs(context).edit().putLong(KEY_SLEEP_DEADLINE, deadline).apply()
    }

    fun getSleepRemainingMinutes(context: Context): Int {
        val deadline = getSleepDeadline(context)
        if (deadline <= 0L) return 0
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0L) return 0
        return ((remaining + 59_999L) / 60_000L).toInt()
    }

    // ---------- 播放行为 ----------

    fun isNoisyPauseEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOISY_PAUSE, true)

    fun setNoisyPauseEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOISY_PAUSE, enabled).apply()
    }

    fun isResumePositionEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RESUME_POSITION, true)

    fun setResumePositionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_RESUME_POSITION, enabled).apply()
    }

    // ---------- 百度网盘离线下载 ----------

    /** 默认只在 Wi-Fi/不计费网络下载，避免在用户不知情时消耗移动数据。 */
    fun isCloudWifiOnly(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLOUD_WIFI_ONLY, true)

    fun setCloudWifiOnly(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLOUD_WIFI_ONLY, enabled).apply()
    }

    /** 离线下载完成后默认把歌曲加入本地曲库，家长可以关闭。 */
    fun isCloudAutoAddToLibrary(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLOUD_AUTO_ADD_LIBRARY, true)

    fun setCloudAutoAddToLibrary(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLOUD_AUTO_ADD_LIBRARY, enabled).apply()
    }

    // ---------- 生词本跳转网盘视频 ----------

    fun isCloudVideoJumpReminderDisabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLOUD_VIDEO_JUMP_NO_REMIND, false)

    fun setCloudVideoJumpReminderDisabled(context: Context, disabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLOUD_VIDEO_JUMP_NO_REMIND, disabled).apply()
    }

    // ---------- 视频清晰度 ----------

    /** "AUTO" or a VideoQuality enum name. */
    fun getVideoQualityPreference(context: Context): String =
        prefs(context).getString(KEY_VIDEO_QUALITY_PREFERENCE, "AUTO") ?: "AUTO"

    fun setVideoQualityPreference(context: Context, value: String) {
        prefs(context).edit().putString(KEY_VIDEO_QUALITY_PREFERENCE, value).apply()
    }

    /** 视频文件夹浏览方式：GRID（默认）或 LIST。 */
    fun getVideoLibraryViewMode(context: Context): String =
        prefs(context).getString(KEY_VIDEO_LIBRARY_VIEW_MODE, "GRID") ?: "GRID"

    fun setVideoLibraryViewMode(context: Context, value: String) {
        prefs(context).edit().putString(KEY_VIDEO_LIBRARY_VIEW_MODE, value).apply()
    }

    /** 片中小考频率：按时间（15秒~5分钟）、按台词句数（每5句/10句）或关闭。 */
    fun getVideoQuizFrequency(context: Context): VideoQuizFrequency {
        val raw = prefs(context).getString(KEY_VIDEO_QUIZ_FREQUENCY, null)
        if (raw != null) decodeVideoQuizFrequency(raw)?.let { return it }
        // 兼容旧版本只保存秒数的键；0 表示关闭。
        val legacySeconds = prefs(context).getInt(
            KEY_VIDEO_QUIZ_INTERVAL_SECONDS,
            DEFAULT_VIDEO_QUIZ_INTERVAL_SECONDS
        ).coerceAtLeast(0)
        return if (legacySeconds <= 0) {
            VideoQuizFrequency.Off
        } else {
            VideoQuizFrequency.Time(legacySeconds)
        }
    }

    fun setVideoQuizFrequency(context: Context, frequency: VideoQuizFrequency) {
        val legacySeconds = when (frequency) {
            is VideoQuizFrequency.Time -> frequency.seconds.coerceAtLeast(1)
            else -> 0
        }
        prefs(context).edit()
            .putString(KEY_VIDEO_QUIZ_FREQUENCY, encodeVideoQuizFrequency(frequency))
            .putInt(KEY_VIDEO_QUIZ_INTERVAL_SECONDS, legacySeconds)
            .apply()
    }

    private fun encodeVideoQuizFrequency(frequency: VideoQuizFrequency): String = when (frequency) {
        is VideoQuizFrequency.Time -> "time:${frequency.seconds.coerceAtLeast(1)}"
        is VideoQuizFrequency.Lines -> "lines:${frequency.count.coerceAtLeast(1)}"
        VideoQuizFrequency.Off -> "off"
    }

    private fun decodeVideoQuizFrequency(raw: String): VideoQuizFrequency? {
        if (raw == "off") return VideoQuizFrequency.Off
        val separator = raw.indexOf(':')
        if (separator <= 0) return null
        val value = raw.substring(separator + 1).toIntOrNull()?.takeIf { it > 0 } ?: return null
        return when (raw.substring(0, separator)) {
            "time" -> VideoQuizFrequency.Time(value)
            "lines" -> VideoQuizFrequency.Lines(value)
            else -> null
        }
    }

    /** 兼容旧调用：按时间频率返回秒数；按句数或关闭时返回 0。 */
    fun getVideoQuizIntervalSeconds(context: Context): Int =
        when (val frequency = getVideoQuizFrequency(context)) {
            is VideoQuizFrequency.Time -> frequency.seconds
            else -> 0
        }

    /** 兼容旧调用：seconds <= 0 表示关闭片中小考。 */
    fun setVideoQuizIntervalSeconds(context: Context, seconds: Int) {
        setVideoQuizFrequency(
            context,
            if (seconds <= 0) VideoQuizFrequency.Off else VideoQuizFrequency.Time(seconds)
        )
    }

    // ---------- 使用时间限制（仅家长设置页可修改） ----------

    fun isVideoPlaybackAllowed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VIDEO_PLAYBACK_ENABLED, true)

    fun setVideoPlaybackAllowed(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VIDEO_PLAYBACK_ENABLED, enabled).apply()
    }

    fun getUsageLimitSettings(context: Context): UsageLimitSettings {
        val p = prefs(context)
        return UsageLimitSettings(
            videoPlaybackEnabled = p.getBoolean(KEY_VIDEO_PLAYBACK_ENABLED, true),
            listening = ActivityLimit(
                dailyMinutes = p.getInt(KEY_LISTENING_DAILY_MINUTES, 0).coerceAtLeast(0),
                sessionMinutes = p.getInt(KEY_LISTENING_SESSION_MINUTES, 0).coerceAtLeast(0),
                restMinutes = p.getInt(
                    KEY_LISTENING_REST_MINUTES,
                    ActivityLimit.DEFAULT_REST_MINUTES
                ).coerceAtLeast(0)
            ),
            video = ActivityLimit(
                dailyMinutes = p.getInt(KEY_VIDEO_DAILY_MINUTES, 0).coerceAtLeast(0),
                sessionMinutes = p.getInt(KEY_VIDEO_SESSION_MINUTES, 0).coerceAtLeast(0),
                restMinutes = p.getInt(
                    KEY_VIDEO_REST_MINUTES,
                    ActivityLimit.DEFAULT_REST_MINUTES
                ).coerceAtLeast(0)
            ),
            rotationEnglishMinutes = p.getInt(KEY_ROTATION_ENGLISH_MINUTES, 0).coerceAtLeast(0),
            rotationChineseMinutes = p.getInt(KEY_ROTATION_CHINESE_MINUTES, 0).coerceAtLeast(0)
        )
    }

    fun setActivityLimit(context: Context, activity: UsageActivity, limit: ActivityLimit) {
        val editor = prefs(context).edit()
        when (activity) {
            UsageActivity.LISTENING -> {
                editor.putInt(KEY_LISTENING_DAILY_MINUTES, limit.dailyMinutes.coerceAtLeast(0))
                editor.putInt(KEY_LISTENING_SESSION_MINUTES, limit.sessionMinutes.coerceAtLeast(0))
                editor.putInt(KEY_LISTENING_REST_MINUTES, limit.restMinutes.coerceAtLeast(0))
            }
            UsageActivity.VIDEO -> {
                editor.putInt(KEY_VIDEO_DAILY_MINUTES, limit.dailyMinutes.coerceAtLeast(0))
                editor.putInt(KEY_VIDEO_SESSION_MINUTES, limit.sessionMinutes.coerceAtLeast(0))
                editor.putInt(KEY_VIDEO_REST_MINUTES, limit.restMinutes.coerceAtLeast(0))
            }
        }
        editor.apply()
    }

    fun setLanguageRotation(context: Context, englishMinutes: Int, chineseMinutes: Int) {
        prefs(context).edit()
            .putInt(KEY_ROTATION_ENGLISH_MINUTES, englishMinutes.coerceAtLeast(0))
            .putInt(KEY_ROTATION_CHINESE_MINUTES, chineseMinutes.coerceAtLeast(0))
            .apply()
    }

    // ---------- 学习目标与“英语时间换中文时间” ----------

    fun getDailyEnglishGoalMinutes(context: Context): Int =
        prefs(context).getInt(KEY_DAILY_ENGLISH_GOAL_MINUTES, 15).coerceAtLeast(5)

    fun setDailyEnglishGoalMinutes(context: Context, minutes: Int) {
        prefs(context).edit()
            .putInt(KEY_DAILY_ENGLISH_GOAL_MINUTES, minutes.coerceAtLeast(5))
            .apply()
    }

    /** 默认关闭：中文是母语，不应默认需要“挣”。家长主动开启后，英文学习 1 分钟换中文熏听 1 分钟。 */
    fun isEnglishTimeExchangeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENGLISH_TIME_EXCHANGE, false)

    fun setEnglishTimeExchangeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENGLISH_TIME_EXCHANGE, enabled).apply()
    }

    private fun activityUsagePrefix(activity: UsageActivity): String =
        if (activity == UsageActivity.LISTENING) "usage_listening_" else "usage_video_"

    fun getActivityUsageState(context: Context, activity: UsageActivity): ActivityUsageState {
        val p = prefs(context)
        val prefix = activityUsagePrefix(activity)
        return ActivityUsageState(
            dayKey = p.getString(prefix + "day_key", "") ?: "",
            dailyUsedMs = p.getLong(prefix + "daily_used_ms", 0L),
            sessionUsedMs = p.getLong(prefix + "session_used_ms", 0L),
            lastActiveAtMs = p.getLong(prefix + "last_active_at_ms", 0L),
            restUntilMs = p.getLong(prefix + "rest_until_ms", 0L)
        )
    }

    fun saveActivityUsageState(
        context: Context,
        activity: UsageActivity,
        state: ActivityUsageState
    ) {
        val prefix = activityUsagePrefix(activity)
        prefs(context).edit()
            .putString(prefix + "day_key", state.dayKey)
            .putLong(prefix + "daily_used_ms", state.dailyUsedMs)
            .putLong(prefix + "session_used_ms", state.sessionUsedMs)
            .putLong(prefix + "last_active_at_ms", state.lastActiveAtMs)
            .putLong(prefix + "rest_until_ms", state.restUntilMs)
            .apply()
    }

    fun getRotationState(context: Context): RotationState {
        val p = prefs(context)
        val phase = runCatching {
            ListeningLanguage.valueOf(p.getString("usage_rotation_phase", null).orEmpty())
        }.getOrDefault(ListeningLanguage.ENGLISH)
        return RotationState(
            dayKey = p.getString("usage_rotation_day_key", "") ?: "",
            phase = if (phase == ListeningLanguage.UNSPECIFIED) ListeningLanguage.ENGLISH else phase,
            phaseUsedMs = p.getLong("usage_rotation_phase_used_ms", 0L)
        )
    }

    fun saveRotationState(context: Context, state: RotationState) {
        prefs(context).edit()
            .putString("usage_rotation_day_key", state.dayKey)
            .putString("usage_rotation_phase", state.phase.name)
            .putLong("usage_rotation_phase_used_ms", state.phaseUsedMs)
            .apply()
    }

    fun resetUsageState(context: Context) {
        prefs(context).edit()
            .remove("usage_listening_day_key")
            .remove("usage_listening_daily_used_ms")
            .remove("usage_listening_session_used_ms")
            .remove("usage_listening_last_active_at_ms")
            .remove("usage_listening_rest_until_ms")
            .remove("usage_video_day_key")
            .remove("usage_video_daily_used_ms")
            .remove("usage_video_session_used_ms")
            .remove("usage_video_last_active_at_ms")
            .remove("usage_video_rest_until_ms")
            .remove("usage_rotation_day_key")
            .remove("usage_rotation_phase")
            .remove("usage_rotation_phase_used_ms")
            .apply()
    }
}
