package com.android.musicplayer.presentation

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import com.android.musicplayer.R

/** Explicit outline: layered bitmap drawables do not always expose rounded bounds. */
class StorybookStatCard @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    init {
        clipStoryCorners(R.dimen.radius_card)
    }
}
