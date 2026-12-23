package com.android.musicplayer.utils

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * Android TV / 电视盒子判定。普通手机和平板即使投屏或横屏也不会误入电视界面。
 */
object TvMode {

    fun isTelevision(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and
            Configuration.UI_MODE_TYPE_MASK
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val packageManager = context.packageManager
        return packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
    }
}
