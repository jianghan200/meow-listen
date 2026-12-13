package com.android.musicplayer.playback

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.android.musicplayer.utils.AppPreferences

/**
 * 定时关闭：把截止时间放在 AppPreferences 里，进程内用 Handler 守候。
 * 到点发一条广播，由播放基类负责暂停，避免和 player 模块产生编译期依赖。
 */
object SleepTimerController {

    const val ACTION_SLEEP_TIMER_FIRED = "com.android.musicplayer.action.SLEEP_TIMER_FIRED"

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    private val fireRunnable = Runnable {
        val context = appContext ?: return@Runnable
        AppPreferences.setSleepDeadline(context, 0L)
        context.sendBroadcast(Intent(ACTION_SLEEP_TIMER_FIRED))
    }

    fun sync(context: Context) {
        appContext = context.applicationContext
        handler.removeCallbacks(fireRunnable)
        val deadline = AppPreferences.getSleepDeadline(context)
        if (deadline <= 0L) return
        val delay = deadline - System.currentTimeMillis()
        if (delay <= 0L) {
            fireRunnable.run()
        } else {
            handler.postDelayed(fireRunnable, delay)
        }
    }
}
