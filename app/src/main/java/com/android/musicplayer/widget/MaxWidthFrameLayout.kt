package com.android.musicplayer.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import com.android.musicplayer.R

/**
 * 全宽容器：内部子 View 在平板上限制到 [contentMaxWidth] 并水平居中，手机上保持全宽。
 *
 * 通过 `app:contentMaxWidth="@dimen/content_max_width"` 指定最大子内容宽度。
 * 只对 MATCH_PARENT 的子 View 强制限宽；WRAP_CONTENT 与固定宽度按原约束处理。
 */
class MaxWidthFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val maxChildWidth: Int

    init {
        val a = context.obtainStyledAttributes(
            attrs,
            R.styleable.MaxWidthFrameLayout,
            defStyleAttr,
            0
        )
        maxChildWidth = a.getDimensionPixelSize(
            R.styleable.MaxWidthFrameLayout_contentMaxWidth,
            Int.MAX_VALUE
        )
        a.recycle()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val horizontalPadding = paddingLeft + paddingRight
        val availableWidth = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            (widthSize - horizontalPadding).coerceAtLeast(0)
        }
        val childAreaWidth = minOf(availableWidth, maxChildWidth)

        var maxChildHeight = 0
        var maxChildRowWidth = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val lp = child.layoutParams as LayoutParams
            val childWidthLimit = (childAreaWidth - lp.leftMargin - lp.rightMargin)
                .coerceAtLeast(0)
            val childWidthSpec = when (lp.width) {
                LayoutParams.MATCH_PARENT ->
                    MeasureSpec.makeMeasureSpec(childWidthLimit, MeasureSpec.EXACTLY)
                LayoutParams.WRAP_CONTENT ->
                    MeasureSpec.makeMeasureSpec(childWidthLimit, MeasureSpec.AT_MOST)
                else ->
                    MeasureSpec.makeMeasureSpec(
                        minOf(lp.width, childWidthLimit),
                        MeasureSpec.EXACTLY
                    )
            }
            val childHeightSpec = getChildMeasureSpec(
                heightMeasureSpec,
                paddingTop + paddingBottom + lp.topMargin + lp.bottomMargin,
                lp.height
            )
            child.measure(childWidthSpec, childHeightSpec)
            maxChildHeight = maxOf(
                maxChildHeight,
                child.measuredHeight + lp.topMargin + lp.bottomMargin
            )
            maxChildRowWidth = maxOf(
                maxChildRowWidth,
                child.measuredWidth + lp.leftMargin + lp.rightMargin
            )
        }

        val measuredWidth = when (widthMode) {
            MeasureSpec.EXACTLY -> widthSize
            MeasureSpec.AT_MOST -> minOf(widthSize, maxChildRowWidth + horizontalPadding)
            else -> maxChildRowWidth + horizontalPadding
        }
        val measuredHeight = resolveSize(
            maxChildHeight + paddingTop + paddingBottom,
            heightMeasureSpec
        )
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val contentWidth = (right - left) - paddingLeft - paddingRight
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val lp = child.layoutParams as LayoutParams
            val childRowWidth = child.measuredWidth + lp.leftMargin + lp.rightMargin
            val childLeft = paddingLeft +
                ((contentWidth - childRowWidth) / 2).coerceAtLeast(0) +
                lp.leftMargin
            val childTop = paddingTop + lp.topMargin
            child.layout(
                childLeft,
                childTop,
                childLeft + child.measuredWidth,
                childTop + child.measuredHeight
            )
        }
    }
}
