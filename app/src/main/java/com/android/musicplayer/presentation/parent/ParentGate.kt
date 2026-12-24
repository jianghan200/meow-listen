package com.android.musicplayer.presentation.parent

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.android.musicplayer.R
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.TvMode

/**
 * 儿童模式 / 家长模式之间的轻量边界：
 * - 孩子区（熏听 / 看动画 / 成长 / 生词本）永远不需要密码；
 * - 家长区（设置、导入、管理动画、账号与同步）在家长锁开启时需要 PIN。
 * 一次验证在 5 分钟内对多个家长入口生效，避免反复输入。
 */
object ParentGate {
    private const val SESSION_WINDOW_MS = 5 * 60_000L
    private var unlockedAtElapsed = 0L

    fun isParentLockEnabled(context: Context): Boolean =
        AppPreferences.isParentalLockEnabled(context)

    fun isSessionUnlocked(): Boolean =
        unlockedAtElapsed > 0L &&
            SystemClock.elapsedRealtime() - unlockedAtElapsed <= SESSION_WINDOW_MS

    fun markUnlocked() {
        unlockedAtElapsed = SystemClock.elapsedRealtime()
    }

    fun clearSession() {
        unlockedAtElapsed = 0L
    }

    /**
     * 如果家长锁已开启且本会话尚未验证，会弹出 PIN 输入框并返回 false；
     * 验证成功后调用 [onUnlocked]。没有开启家长锁时立即放行。
     */
    fun require(
        activity: Activity,
        @StringRes reasonRes: Int = R.string.parent_gate_message,
        onUnlocked: () -> Unit
    ): Boolean {
        if (!isParentLockEnabled(activity) || isSessionUnlocked()) {
            onUnlocked()
            return true
        }
        showPinDialog(activity, reasonRes, onUnlocked)
        return false
    }

    private fun showPinDialog(
        activity: Activity,
        @StringRes reasonRes: Int,
        onUnlocked: () -> Unit
    ) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = activity.getString(R.string.parental_lock_hint)
            isSingleLine = true
        }
        val density = activity.resources.displayMetrics.density
        val wrap = FrameLayout(activity).apply {
            setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(activity, R.style.AppTheme_Dialog)
            .setTitle(R.string.parent_gate_title)
            .setMessage(reasonRes)
            .setView(wrap)
            .setPositiveButton(R.string.parental_lock_ok, null)
            .setNegativeButton(R.string.settings_cancel, null)
            .create()
        dialog.show()
        if (TvMode.isTelevision(activity)) {
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            input.post {
                if (input.isShown && !input.hasFocus()) input.requestFocus()
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pin = input.text?.toString().orEmpty()
            if (AppPreferences.verifyPin(activity, pin)) {
                markUnlocked()
                dialog.dismiss()
                onUnlocked()
            } else {
                val remaining = AppPreferences.remainingPinAttempts(activity)
                input.setText("")
                input.error = activity.getString(R.string.parental_lock_wrong, remaining)
                if (remaining <= 0) {
                    dialog.dismiss()
                    Toast.makeText(
                        activity,
                        R.string.parent_gate_too_many_attempts,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}
