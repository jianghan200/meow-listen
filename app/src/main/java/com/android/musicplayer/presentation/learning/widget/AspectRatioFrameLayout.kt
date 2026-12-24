package com.android.musicplayer.presentation.learning.widget

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * A FrameLayout whose height follows a fixed aspect ratio.  The lesson stage uses 16:9 so
 * the video appears at the same size before and after the player learns the video size.
 */
class AspectRatioFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var aspectRatio: Float = DEFAULT_RATIO

    /** 电视全屏舞台：在父容器宽高范围内等比缩放，避免超出屏幕或留下偏移。 */
    var fitBounds: Boolean = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        if (widthMode == MeasureSpec.UNSPECIFIED || aspectRatio <= 0f) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        if (fitBounds && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val heightSize = MeasureSpec.getSize(heightMeasureSpec)
            var measuredWidth = widthSize
            var measuredHeight = (measuredWidth / aspectRatio).roundToInt()
            if (measuredHeight > heightSize) {
                measuredHeight = heightSize
                measuredWidth = (measuredHeight * aspectRatio).roundToInt()
            }
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
            )
            return
        }
        val desiredHeight = (widthSize / aspectRatio).roundToInt()
        val heightSpec = MeasureSpec.makeMeasureSpec(desiredHeight, MeasureSpec.EXACTLY)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(widthSize, MeasureSpec.EXACTLY),
            heightSpec
        )
    }

    companion object {
        private const val DEFAULT_RATIO = 16f / 9f
    }
}
