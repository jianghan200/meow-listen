package com.android.musicplayer.presentation.tv

import android.app.Application
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.CloudPickMode
import com.android.musicplayer.presentation.learning.CloudVideoPickerActivity
import org.junit.After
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
class TvCloudPickerSmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvCloudPicker_usesRemoteFriendlyLayoutAndFocusableRows() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildActivity(
            CloudVideoPickerActivity::class.java,
            CloudVideoPickerActivity.intentFor(context, CloudPickMode.VIDEO)
        ).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertNotNull(activity.findViewById<View>(R.id.cloud_picker_tv_back))
            val connect = activity.findViewById<View>(R.id.cloud_picker_connect)
            assertNotNull(connect)
            assertTrue(connect.isFocusable)
            assertFalse(connect.isFocusableInTouchMode)

            val folderRow = LayoutInflater.from(activity)
                .inflate(R.layout.item_cloud_folder, null)
            assertTrue(folderRow.isFocusable)
            assertFalse(folderRow.isFocusableInTouchMode)
            assertNotNull(folderRow.foreground)

            val fileRow = LayoutInflater.from(activity)
                .inflate(R.layout.item_cloud_pick_file, null)
            assertTrue(fileRow.isFocusable)
            assertFalse(fileRow.isFocusableInTouchMode)
            assertNotNull(fileRow.foreground)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
