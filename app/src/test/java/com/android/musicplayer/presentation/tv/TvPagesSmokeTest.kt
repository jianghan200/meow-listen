package com.android.musicplayer.presentation.tv

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.LearningHubActivity
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.presentation.learning.VideoImportActivity
import com.android.musicplayer.presentation.learning.VideoLibraryActivity
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import com.android.musicplayer.presentation.settings.SettingsActivity
import com.android.musicplayer.presentation.settings.UsageLimitActivity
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
class TvPagesSmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvVideoImport_usesDedicatedLayoutAndFocusesCloudSource() {
        val controller = Robolectric.buildActivity(VideoImportActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertNotNull(activity.findViewById<View>(R.id.video_import_tv_back))
            assertNotNull(activity.findViewById<View>(R.id.video_import_pick_cloud_video))
            val cloud = activity.findViewById<View>(R.id.video_import_pick_cloud_video)
            assertEquals(View.VISIBLE, cloud.visibility)
            assertTrue(cloud.isFocusable)
            assertFalse(cloud.isFocusableInTouchMode)
            assertNotNull(cloud.foreground)

            val local = activity.findViewById<View>(R.id.video_import_pick_video)
            local.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val started = shadowOf(activity).nextStartedActivityForResult
            assertNotNull(started)
            assertEquals(
                TvLocalMediaPickerActivity::class.java.name,
                started.intent.component?.className
            )

            val folder = activity.findViewById<View>(R.id.video_import_pick_folder)
            assertNotNull(folder)
            assertTrue(folder.isFocusable)
            assertNotNull(folder.foreground)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvVideoLibrary_usesGridAndDedicatedHeader() {
        val controller = Robolectric.buildActivity(VideoLibraryActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertNotNull(activity.findViewById<View>(R.id.video_library_tv_back))
            val list = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                R.id.video_library_list
            )
            assertTrue(list.layoutManager is GridLayoutManager)
            val import = activity.findViewById<View>(R.id.video_library_import)
            assertTrue(import.isFocusable)
            assertNotNull(import.foreground)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvVideoLibrary_showsImportedFolderCardAndOpensFolder() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "001 Folder Episode",
                    videoUri = "file:///storage/disk/FolderShow/001.mp4",
                    videoDisplayName = "001.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 60_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(SubtitleCue(0, 2_000, "Hello folder.", "你好文件夹。")),
                    folderKey = "local:/storage/disk/FolderShow",
                    folderName = "FolderShow",
                    unlockImmediately = true
                )
            )
        }
        val controller = Robolectric.buildActivity(VideoLibraryActivity::class.java).setup()
        val activity = controller.get()
        try {
            var ready = false
            repeat(150) {
                shadowOf(Looper.getMainLooper()).idle()
                val group = activity.findViewById<View>(R.id.video_library_folders_group)
                val folderList = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.video_library_folder_list
                )
                if (group.visibility == View.VISIBLE &&
                    folderList.adapter?.itemCount == 1 &&
                    folderList.childCount > 0
                ) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(20)
            }
            assertTrue("imported folder should appear as a folder card", ready)
            val lessonList = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                R.id.video_library_list
            )
            assertEquals(0, lessonList.adapter?.itemCount)

            val folderList = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                R.id.video_library_folder_list
            )
            folderList.getChildAt(0).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val started = shadowOf(activity).nextStartedActivity
            assertEquals(VideoLibraryActivity::class.java.name, started.component?.className)
            assertEquals(
                "local:/storage/disk/FolderShow",
                started.getStringExtra(VideoLibraryActivity.EXTRA_FOLDER_KEY)
            )
            assertEquals(
                "FolderShow",
                started.getStringExtra(VideoLibraryActivity.EXTRA_FOLDER_NAME)
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvSettingsAndUsageLimits_makeRowsFocusableWithFocusRing() {
        val settingsController = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val settings = settingsController.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val row = settings.findViewById<View>(R.id.row_folders)
            assertNotNull(row)
            assertTrue(row.isFocusable)
            assertFalse(row.isFocusableInTouchMode)
            assertNotNull(row.foreground)
            val usageRow = settings.findViewById<View>(R.id.row_usage_limits)
            assertTrue(usageRow.isFocusable)
            assertNotNull(usageRow.foreground)
        } finally {
            settingsController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }

        val usageController = Robolectric.buildActivity(UsageLimitActivity::class.java).setup()
        val usage = usageController.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val row = usage.findViewById<View>(R.id.row_listen_daily)
            assertNotNull(row)
            assertTrue(row.isFocusable)
            assertFalse(row.isFocusableInTouchMode)
            assertNotNull(row.foreground)
        } finally {
            usageController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvLearningHub_showsTodayMinutesRewardsRulesAndSyncWithTvFocus() {
        val controller = Robolectric.buildActivity(
            com.android.musicplayer.presentation.learning.LearningHubActivity::class.java
        ).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val unlock = activity.findViewById<View>(R.id.hub_unlock_button)
            val start = activity.findViewById<View>(R.id.hub_start_watch)
            val manage = activity.findViewById<View>(R.id.hub_wordbook_manage)
            val sync = activity.findViewById<View>(R.id.hub_sync_action)
            assertNotNull(activity.findViewById<View>(R.id.hub_hero_title))
            assertNotNull(activity.findViewById<View>(R.id.hub_exchange_body))
            assertNotNull(activity.findViewById<View>(R.id.hub_stars_balance))
            assertNotNull(unlock)
            assertTrue(unlock.isFocusable)
            assertTrue(manage.isFocusable)
            assertFalse(manage.isFocusableInTouchMode)
            assertNotNull(manage.foreground)
            assertTrue(sync.isFocusable)
            assertNotNull(sync.foreground)
            assertTrue(start.isFocusable)
            assertTrue(start.hasFocus())
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvParentGate_requiresPinSessionBeforeParentAction() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AppPreferences.setParentalLock(app, "1234")
        ParentGate.clearSession()
        val controller = Robolectric.buildActivity(LearningHubActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            var called = false
            assertFalse(ParentGate.require(activity) { called = true })
            assertFalse(called)

            ParentGate.markUnlocked()
            assertTrue(ParentGate.isSessionUnlocked())
            assertTrue(ParentGate.require(activity) { called = true })
            assertTrue(called)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            AppPreferences.clearParentalLock(app)
            ParentGate.clearSession()
        }
    }

    @Test
    fun tvInfoPages_giveFocusToScrollableContent() {
        val rewardsController = Robolectric.buildActivity(
            com.android.musicplayer.presentation.learning.RewardsActivity::class.java
        ).setup()
        val rewards = rewardsController.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val scroll = rewards.findViewById<View>(R.id.rewards_scroll)
            assertNotNull(scroll)
            assertTrue(scroll.isFocusable)
            assertFalse(scroll.isFocusableInTouchMode)
        } finally {
            rewardsController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }

        val reportController = Robolectric.buildActivity(
            com.android.musicplayer.presentation.learning.ParentReportActivity::class.java
        ).setup()
        val report = reportController.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val scroll = report.findViewById<View>(R.id.report_scroll)
            assertNotNull(scroll)
            assertTrue(scroll.isFocusable)
            assertFalse(scroll.isFocusableInTouchMode)
        } finally {
            reportController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
