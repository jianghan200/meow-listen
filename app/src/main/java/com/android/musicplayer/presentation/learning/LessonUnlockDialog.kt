package com.android.musicplayer.presentation.learning

import android.content.DialogInterface
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.utils.TvMode
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * 动画逐集解锁的两种路径：
 * 1. 正常路径：完成上一集（免费、推荐）；
 * 2. 星星路径：用 6 颗小星星提前解锁下一集（可逆、由孩子主动确认）。
 */
object LessonUnlockDialog {
    const val UNLOCK_STAR_COST = 6

    fun show(
        activity: AppCompatActivity,
        lesson: LessonSummary,
        repository: LessonRepository
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        activity.lifecycleScope.launch {
            val balance = runCatching {
                repository.getAllRewards().sumOf { it.stars }.coerceAtLeast(0)
            }.getOrDefault(0)
            if (activity.isFinishing || activity.isDestroyed) return@launch
            val enough = balance >= UNLOCK_STAR_COST
            val message = activity.getString(
                if (enough) R.string.unlock_lesson_body_enough else R.string.unlock_lesson_body_not_enough,
                lesson.title,
                UNLOCK_STAR_COST,
                balance
            )
            val dialog = MaterialAlertDialogBuilder(activity, R.style.AppTheme_Dialog)
                .setTitle(activity.getString(R.string.unlock_lesson_title, lesson.title))
                .setMessage(message)
                .setPositiveButton(
                    if (enough) activity.getString(R.string.unlock_lesson_use_stars, UNLOCK_STAR_COST)
                    else activity.getString(R.string.unlock_lesson_need_more)
                ) { _, _ ->
                    if (!enough) {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.unlock_lesson_stars_short),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setPositiveButton
                    }
                    activity.lifecycleScope.launch {
                        val unlocked = runCatching {
                            repository.unlockLessonWithStars(lesson.id, UNLOCK_STAR_COST)
                        }.getOrDefault(false)
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(
                                activity,
                                if (unlocked) activity.getString(R.string.unlock_lesson_success)
                                else activity.getString(R.string.unlock_lesson_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                .setNegativeButton(R.string.unlock_lesson_later, null)
                .create()
            dialog.show()
            if (TvMode.isTelevision(activity)) {
                // 默认焦点放在“再想想”，避免孩子误触花掉星星。
                dialog.window?.decorView?.post {
                    dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.requestFocus()
                }
            }
        }
    }
}
