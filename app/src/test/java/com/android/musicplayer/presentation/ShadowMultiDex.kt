package com.android.musicplayer.presentation

import android.content.Context
import androidx.multidex.MultiDex
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Robolectric JVM has no Dalvik VM; production minSdk 23 already uses native multidex. */
@Implements(MultiDex::class)
class ShadowMultiDex {
    companion object {
        @JvmStatic
        @Implementation
        fun install(context: Context?) {
            // no-op
        }
    }
}
