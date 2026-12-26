package com.android.musicplayer.presentation.tv

import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import com.android.musicplayer.R
import com.google.android.material.card.MaterialCardView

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
        // MaterialCardView owns a ripple foreground which can replace android:foreground.
        // Its stroke follows the actual corner radius, including compact episode tiles.
        val card = view as? MaterialCardView
        val baseStroke = card?.strokeWidth ?: 0
        val baseColors = card?.strokeColorStateList
        val density = view.resources.displayMetrics.density
        if (view.foreground == null && card == null) {
            view.foreground = AppCompatResources.getDrawable(
                view.context,
                R.drawable.tv_focus_foreground
            )
        }
        view.setOnFocusChangeListener { target, hasFocus ->
            if (card != null) {
                card.strokeWidth = if (hasFocus) (4 * density).toInt() else baseStroke
                if (hasFocus) card.setStrokeColor(target.context.getColor(R.color.tv_focus_ring))
                else card.setStrokeColor(baseColors)
            }
            // Keep expansion within a 4dp gutter, even on very wide rows.
            val scale = if (hasFocus) minOf(focusedScale, 1f + 8f * density / target.width.coerceAtLeast(1)) else 1f
            target.animate().cancel()
            target.animate()
                .scaleX(scale)
                .scaleY(scale)
                .translationZ(if (hasFocus) 5f * density else 0f)
                .setDuration(130L)
                .start()
            onFocusChanged?.invoke(hasFocus)
        }
    }
}
