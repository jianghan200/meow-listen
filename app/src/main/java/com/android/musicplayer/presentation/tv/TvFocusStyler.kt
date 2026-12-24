package com.android.musicplayer.presentation.tv

import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import com.android.musicplayer.R

/**
 * 遥控器焦点反馈：放大 + 抬升 + 4dp 高对比焦点框。
 * 所有电视端可操作元素都走这一处，避免“焦点看不见”或各处动画不一致。
 */
object TvFocusStyler {

    const val CARD_FOCUS_SCALE = 1.04f
    const val BUTTON_FOCUS_SCALE = 1.06f

    fun install(
        view: View,
        focusedScale: Float = CARD_FOCUS_SCALE,
        onFocusChanged: ((Boolean) -> Unit)? = null
    ) {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        if (view.foreground == null) {
            view.foreground = AppCompatResources.getDrawable(
                view.context,
                R.drawable.tv_focus_foreground
            )
        }
        view.setOnFocusChangeListener { target, hasFocus ->
            target.animate().cancel()
            target.animate()
                .scaleX(if (hasFocus) focusedScale else 1f)
                .scaleY(if (hasFocus) focusedScale else 1f)
                .translationZ(if (hasFocus) 12f else 0f)
                .setDuration(130L)
                .start()
            onFocusChanged?.invoke(hasFocus)
        }
    }
}
