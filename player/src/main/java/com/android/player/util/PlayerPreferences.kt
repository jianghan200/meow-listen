package com.android.player.util

import android.content.Context

/**
 * 播放器模块读取 app 层的两个播放开关。
 * 键名必须与 app 模块 AppPreferences 中的 KEY_NOISY_PAUSE / KEY_RESUME_POSITION 保持一致
 * （player 模块不能反向依赖 app，这里只共享 SharedPreferences 名字与键）。
 */
object PlayerPreferences {

    private const val PREFS_NAME = "app_prefs"
    private const val KEY_NOISY_PAUSE = "playback_noisy_pause"
    private const val KEY_RESUME_POSITION = "playback_resume_position"

    fun isNoisyPauseEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOISY_PAUSE, true)

    fun isResumePositionEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RESUME_POSITION, true)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
