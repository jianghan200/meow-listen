package com.android.musicplayer.presentation.tv

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.presentation.ShadowMultiDex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = MainApplication::class,
    shadows = [ShadowMultiDex::class],
    qualifiers = "w960dp-h540dp-land-television"
)
class TvLocalPickerSmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvLocalPicker_switchesTitleForVideoAndSubtitleModes() {
        val context = ApplicationProvider.getApplicationContext<Application>()

        val videoController = Robolectric.buildActivity(
            TvLocalMediaPickerActivity::class.java,
            TvLocalMediaPickerActivity.intent(context, TvMediaPickMode.VIDEO)
        ).setup()
        val video = videoController.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertEquals(
                video.getString(R.string.tv_local_picker_title_video),
                video.findViewById<androidx.appcompat.widget.Toolbar>(
                    R.id.tv_local_picker_toolbar
                ).title.toString()
            )
            val back = video.findViewById<View>(R.id.tv_local_picker_back)
            assertNotNull(back)
            assertTrue(back.isFocusable)
            assertFalse(back.isFocusableInTouchMode)
            assertNotNull(back.foreground)
            val pickFolder = video.findViewById<View>(R.id.tv_local_picker_pick_folder)
            assertNotNull(pickFolder)
            assertTrue(pickFolder.isFocusable)
            assertNotNull(pickFolder.foreground)
        } finally {
            videoController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }

        val subtitleController = Robolectric.buildActivity(
            TvLocalMediaPickerActivity::class.java,
            TvLocalMediaPickerActivity.intent(context, TvMediaPickMode.SUBTITLE)
        ).setup()
        val subtitle = subtitleController.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertEquals(
                subtitle.getString(R.string.tv_local_picker_title_subtitle),
                subtitle.findViewById<androidx.appcompat.widget.Toolbar>(
                    R.id.tv_local_picker_toolbar
                ).title.toString()
            )
            val retry = subtitle.findViewById<View>(R.id.tv_local_picker_retry)
            assertTrue(retry.isFocusable)
            assertNotNull(retry.foreground)
        } finally {
            subtitleController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
