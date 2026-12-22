package com.android.musicplayer.utils

import android.content.Context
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
}
