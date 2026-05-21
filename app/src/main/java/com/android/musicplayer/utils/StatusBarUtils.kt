package com.android.musicplayer.utils

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.android.musicplayer.R

object StatusBarUtils {

    /**
     * Sets up the status bar: color, insets padding on [appBar], and light/dark icon appearance.
     * Call this after setContentView in any Activity that has an AppBarLayout.
     */
    fun setupStatusBar(activity: Activity, appBar: View) {
        @Suppress("DEPRECATION")
        activity.window.statusBarColor = activity.getColor(R.color.appBarBackground)

        ViewCompat.setOnApplyWindowInsetsListener(appBar) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(
                view.paddingLeft,
                statusBarInsets.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }

        val isDarkMode = (activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller?.isAppearanceLightStatusBars = !isDarkMode
    }

    /**
     * Sets up the status bar for full-screen immersive layouts (e.g. SongPlayerActivity)
     * that don't have a traditional AppBarLayout. Applies status bar padding to [targetView].
     */
    fun setupStatusBarImmersive(activity: Activity, targetView: View) {
        @Suppress("DEPRECATION")
        activity.window.statusBarColor = activity.getColor(R.color.appBarBackground)

        ViewCompat.setOnApplyWindowInsetsListener(targetView) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(
                view.paddingLeft,
                statusBarInsets.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }

        val isDarkMode = (activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller?.isAppearanceLightStatusBars = !isDarkMode
    }
}
