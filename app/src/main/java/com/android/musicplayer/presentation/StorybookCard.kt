package com.android.musicplayer.presentation

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import com.android.musicplayer.R

/** Explicit outline: layered bitmap drawables do not always expose rounded bounds. */
class StorybookCard @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    // A nodpi illustration must never dictate the measured size of a wrap_content card.
    override fun getSuggestedMinimumHeight() = minimumHeight
    override fun getSuggestedMinimumWidth() = minimumWidth

    init {
        clipStoryCorners(R.dimen.radius_card)
    }
}
