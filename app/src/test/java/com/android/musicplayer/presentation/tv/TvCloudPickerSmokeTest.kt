package com.android.musicplayer.presentation.tv

import android.app.Application
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.CloudFolderPick
import com.android.musicplayer.presentation.learning.CloudPickMode
import com.android.musicplayer.presentation.learning.CloudVideoPickerActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun folderMode_hasRemoteFriendlyPickFolderButton() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildActivity(
            CloudVideoPickerActivity::class.java,
            CloudVideoPickerActivity.intentFor(context, CloudPickMode.FOLDER)
        ).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val pickFolder = activity.findViewById<View>(R.id.cloud_picker_pick_folder)
            assertNotNull("FOLDER mode must expose the pick-folder action", pickFolder)
            assertTrue(pickFolder.isFocusable)
            assertFalse(pickFolder.isFocusableInTouchMode)
            // 未连接网盘时按钮不可见，连接并进入目录后才出现。
            assertEquals(View.GONE, pickFolder.visibility)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun folderResultParsing_roundTripsPathAndName() {
        val data = android.content.Intent().apply {
            putExtra("cloud_folder_path", "/英语动画/Rocket Girl")
            putExtra("cloud_folder_name", "Rocket Girl")
        }
        val pick = CloudVideoPickerActivity.parseFolderResult(data)
        assertEquals(CloudFolderPick("/英语动画/Rocket Girl", "Rocket Girl"), pick)

        val fallback = CloudVideoPickerActivity.parseFolderResult(
            android.content.Intent().putExtra("cloud_folder_path", "/英语动画")
        )
        assertEquals("英语动画", fallback?.name)
        assertEquals(null, CloudVideoPickerActivity.parseFolderResult(android.content.Intent()))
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
