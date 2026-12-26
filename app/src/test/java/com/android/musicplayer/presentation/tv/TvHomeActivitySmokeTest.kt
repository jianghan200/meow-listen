package com.android.musicplayer.presentation.tv

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.KeyEvent
import android.widget.TextView
import com.android.musicplayer.data.model.Song.Companion.createMediaItem
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.songplayer.PlaybackQueueStore
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.source.local.AppDatabase
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.VideoImportActivity
import com.android.musicplayer.presentation.learning.VideoLibraryActivity
import com.android.musicplayer.presentation.main.MainActivity
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = MainApplication::class,
    shadows = [ShadowMultiDex::class],
    qualifiers = "w960dp-h540dp-land-television"
)
class TvHomeActivitySmokeTest {

    private fun awaitVisible(view: View) {
        repeat(150) {
            shadowOf(Looper.getMainLooper()).idle()
            if (view.isShown) return
            Thread.sleep(20)
        }
        assertTrue("Expected view to become visible", view.isShown)
    }

    @Test
    fun emptyShelf_returnsToLastFocusedSourceAndOpensMusicManager() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        try {
            val source = activity.findViewById<View>(R.id.tv_add_music)
            awaitVisible(source)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(180))
            assertTrue(source.requestFocus())
            assertTrue(source.hasFocus())
            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Actual focus: ${activity.currentFocus}", activity.findViewById<View>(R.id.tv_nav_listen).hasFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(source.hasFocus())
            source.performClick()
            assertEquals(
                com.android.musicplayer.presentation.settings.FolderManageActivity::class.java.name,
                shadowOf(activity).nextStartedActivity.component?.className
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun singleFolder_hasReachableManageActionAndIgnoresAppleDoubleFiles() {
        val db = GlobalContext.get().get<AppDatabase>()
        val music = Song("1", "Story", null, "/usb/Story.mp3", null)
        val metadata = Song("2", "._Story", null, "/usb/._Story.mp3", null)
        val folderId = runBlocking {
            db.songDao.insert(metadata)
            db.songDao.insert(music)
            db.musicFolderDao.insert(MusicFolder(path = "/usb", name = "Stories"))
        }
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        try {
            val folders = activity.findViewById<RecyclerView>(R.id.tv_folder_list)
            awaitVisible(folders)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
            assertEquals(2, folders.adapter!!.itemCount)
            assertEquals(listOf(music), runBlocking { db.songDao.preview(1) })
            assertEquals(listOf(music), runBlocking { TvHomeLibrary(db).shuffle() })
            assertTrue(folders.getChildAt(0).requestFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            assertTrue(folders.getChildAt(1).hasFocus())
            folders.getChildAt(1).performClick()
            assertEquals(
                com.android.musicplayer.presentation.settings.FolderManageActivity::class.java.name,
                shadowOf(activity).nextStartedActivity.component?.className
            )
        } finally {
            controller.pause().stop().destroy()
            runBlocking {
                db.songDao.delete(metadata)
                db.songDao.delete(music)
                db.musicFolderDao.deleteById(folderId)
            }
        }
    }

    @Test
    fun dpadLeft_movesWithinShelfBeforeReturningToTheRail() {
        val db = GlobalContext.get().get<AppDatabase>()
        val songs = (1..4).map { Song("$it", "Track $it", null, "/music/$it.mp3", null) }
        runBlocking { songs.forEach { db.songDao.insert(it) } }
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        try {
            val row = activity.findViewById<RecyclerView>(R.id.tv_recent_list)
            awaitVisible(row)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
            assertTrue(row.getChildAt(1).requestFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
            assertTrue(row.getChildAt(0).hasFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
            assertTrue(activity.findViewById<View>(R.id.tv_nav_listen).hasFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
            awaitVisible(activity.findViewById(R.id.tv_watch_empty))
            assertTrue(activity.findViewById<View>(R.id.tv_nav_watch).hasFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(activity.findViewById<View>(R.id.tv_watch_empty_action).hasFocus())
        } finally {
            controller.pause().stop().destroy()
            runBlocking { songs.forEach { db.songDao.delete(it) } }
        }
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-television-night")
    fun queueShowsCurrentItemAndPauseStateWithoutChangingPlaybackOnDismiss() {
        val songs = (1..5).map { Song("$it", "Track_$it", "Unknown Artist", "/music/$it.mp3", null) }
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        val player = activity.songPlayerViewModel
        try {
            shadowOf(Looper.getMainLooper()).idle()
            PlaybackQueueStore.set(songs, "folder", "Stories")
            player.updateMediaItem(songs[2].createMediaItem())
            player.setPlayingStatus(true)
            val label = activity.findViewById<TextView>(R.id.tv_now_playing_state)
            assertEquals(activity.getString(R.string.tv_listen_hero_chip_playing), label.text)
            player.setPlayingStatus(false)
            assertEquals(activity.getString(R.string.tv_listen_hero_chip_continue), label.text)
            assertEquals("Track 3", activity.findViewById<TextView>(R.id.tv_now_playing_title).text)
            assertEquals("Stories", activity.findViewById<TextView>(R.id.tv_now_playing_artist).text)
            val queue = activity.findViewById<View>(R.id.tv_queue)
            assertTrue(queue.isShown)
            player.setChangePosition(12_000L, 90_000L)
            assertTrue(activity.findViewById<View>(R.id.tv_rewind).isShown)
            assertTrue(activity.findViewById<View>(R.id.tv_forward).isShown)
            val hero = activity.findViewById<View>(R.id.tv_hero_play)
            assertTrue(hero.requestFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU))
            assertTrue(activity.findViewById<View>(R.id.tv_now_playing_play_pause).hasFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            assertTrue(hero.hasFocus())
            queue.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
            assertEquals(5, dialog.listView.count)
            assertEquals(2, dialog.listView.selectedItemPosition)
            assertTrue(dialog.listView.selectedView.isActivated)
            dialog.listView.setSelection(1)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            assertTrue(dialog.listView.selectedView.isActivated)
            dialog.dismiss()
            assertEquals("3", player.mediaItemData.value?.mediaId)
            assertEquals(false, player.isPlayingData.value)
        } finally {
            PlaybackQueueStore.clear()
            player.updateMediaItem(null)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun musicPreview_isBoundedAndDirectoryPathsAreLiteral() = runBlocking {
        val db = GlobalContext.get().get<AppDatabase>()
        val library = GlobalContext.get().get<TvHomeLibrary>()
        val songs = (1..25).map {
            val dir = when (it) {
                1 -> "ABC"
                2 -> "A_%2"
                else -> "A_%"
            }
            Song("$it", "Track $it", null, "/music/$dir/$it.mp3", null, isPinned = it == 25)
        }
        try {
            songs.forEach { db.songDao.insert(it) }
            val shelf = library.read()
            assertEquals(10, shelf.songs.size)
            assertEquals("25", shelf.songs.first().id)
            assertEquals(23, db.songDao.underDirectory("/music/A_%/").size)
            assertEquals(25, library.shuffle().size)
        } finally {
            songs.forEach { db.songDao.delete(it) }
        }
    }

    @Test
    fun episodeGrid_onlyCreatesVisibleRowsAndSupportsRemotePaging() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val ids = runBlocking {
            (1..30).map { index ->
                repository.importLesson(LessonImportInput(
                    title = "Episode $index", videoUri = "content://test/$index.mp4",
                    videoDisplayName = "$index.mp4", videoMimeType = "video/mp4",
                    videoDurationMs = 60_000, thumbnailPath = null, subtitleSource = SubtitleSource.SRT,
                    cues = listOf(SubtitleCue(0, 2_000, "Hello.", "你好。")),
                    folderKey = "episodes", folderName = "剧集", unlockImmediately = true
                ))
            }
        }
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(context, VideoLibraryActivity::class.java)
            .putExtra(VideoLibraryActivity.EXTRA_FOLDER_KEY, "episodes")
        val controller = Robolectric.buildActivity(VideoLibraryActivity::class.java, intent).setup()
        val activity = controller.get()
        try {
            val grid = activity.findViewById<RecyclerView>(R.id.video_library_list)
            for (attempt in 0 until 150) {
                shadowOf(Looper.getMainLooper()).idle()
                if (grid.hasFocus()) break
                Thread.sleep(20)
            }
            assertEquals(30, grid.adapter?.itemCount)
            assertTrue("Only visible episodes should be attached", grid.childCount in 1..29)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(180))
            assertTrue(grid.hasFocus())
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN))
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(180))
            val page = grid.getChildAdapterPosition(grid.focusedChild!!)
            assertTrue("Page Down should move to the next row, focused $page, grid ${grid.layoutManager}", page >= 3)
            controller.pause().stop().restart().start().resume().visible()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(page, grid.getChildAdapterPosition(grid.focusedChild!!))
            val focusedEpisode = grid.focusedChild!!
            assertTrue(!focusedEpisode.findViewById<View>(R.id.lesson_tile_more).isFocusable)
            val toggle = activity.findViewById<View>(R.id.video_library_view_toggle)
            assertTrue(
                "TV toolbar must accept D-pad focus",
                toggle.requestFocus() || toggle.requestFocusFromTouch()
            )
            toggle.performClick()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(240))
            assertTrue(grid.hasFocus())
            assertEquals(page, grid.getChildAdapterPosition(grid.focusedChild!!))
            assertNotNull(grid.focusedChild!!.findViewById<View>(R.id.lesson_row_title))
            AppPreferences.setParentalLock(context, "1234")
            ParentGate.clearSession()
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU))
            shadowOf(Looper.getMainLooper()).idle()
            val pinDialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertTrue(pinDialog.isShowing)
            assertTrue("Management must ask for PIN first", pinDialog.listView == null)
            pinDialog.dismiss()
        } finally {
            AppPreferences.clearParentalLock(context)
            ParentGate.clearSession()
            AppPreferences.setVideoLibraryViewMode(context, "GRID")
            controller.pause().stop().destroy()
            runBlocking { ids.forEach { repository.deleteLesson(it) } }
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun tvHome_showsDedicatedNavAndSwitchesSections() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_listen).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.tv_watch_stub).visibility)
        assertTrue(activity.findViewById<View>(R.id.tv_watch) == null)
        assertTrue(activity.findViewById<View>(R.id.tv_growth) == null)
        assertTrue(activity.findViewById<View>(R.id.tv_settings) == null)
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_listen))
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_watch))
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_growth))
        assertNotNull(activity.findViewById<View>(R.id.tv_nav_settings))

        val heroPlay = activity.findViewById<View>(R.id.tv_hero_play)
        assertTrue(heroPlay.isFocusable)
        assertTrue("TV home should start with remote focus on the main action", heroPlay.hasFocus())
        assertNotNull(activity.findViewById<View>(R.id.tv_hero_shuffle))

        activity.findViewById<View>(R.id.tv_nav_watch).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_watch).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.tv_listen).visibility)
        awaitVisible(activity.findViewById(R.id.tv_watch_empty))

        activity.findViewById<View>(R.id.tv_nav_growth).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_growth).visibility)
        assertNotNull(activity.findViewById<View>(R.id.tv_growth_rewards))

        activity.findViewById<View>(R.id.tv_nav_settings).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_settings).visibility)
        assertNotNull(activity.findViewById<View>(R.id.tv_setting_manage))
        assertNotNull(activity.findViewById<View>(R.id.tv_setting_quiz))

        controller.pause().stop().destroy()
    }

    @Test
    fun tvHome_quizFrequencyTileLetsParentChoosePacing() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        AppPreferences.setVideoQuizIntervalSeconds(
            context,
            AppPreferences.DEFAULT_VIDEO_QUIZ_INTERVAL_SECONDS
        )
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            activity.findViewById<View>(R.id.tv_nav_settings).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val desc = activity.findViewById<android.widget.TextView>(R.id.tv_setting_quiz_desc)
            assertEquals("约每 3 分钟 1 题", desc.text.toString())

            activity.findViewById<View>(R.id.tv_setting_quiz).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
            assertNotNull("quiz pacing tile should open a choice dialog", dialog)
            val list = dialog!!.listView
            assertEquals(10, list.adapter.count)
            list.performItemClick(list.adapter.getView(6, null, null), 6, 0L)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(300, AppPreferences.getVideoQuizIntervalSeconds(context))
            assertEquals(
                com.android.musicplayer.learning.domain.VideoQuizFrequency.Time(300),
                AppPreferences.getVideoQuizFrequency(context)
            )
            assertEquals("约每 5 分钟 1 题", desc.text.toString())

            activity.findViewById<View>(R.id.tv_setting_quiz).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val lineDialog = ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
            assertNotNull(lineDialog)
            val lineList = lineDialog!!.listView
            lineList.performItemClick(lineList.adapter.getView(7, null, null), 7, 0L)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                com.android.musicplayer.learning.domain.VideoQuizFrequency.Lines(5),
                AppPreferences.getVideoQuizFrequency(context)
            )
            assertEquals("每 5 句台词 1 题", desc.text.toString())
        } finally {
            AppPreferences.setVideoQuizIntervalSeconds(
                context,
                AppPreferences.DEFAULT_VIDEO_QUIZ_INTERVAL_SECONDS
            )
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun tvHome_watchEmptyActionOpensImport() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        activity.findViewById<View>(R.id.tv_nav_watch).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        awaitVisible(activity.findViewById(R.id.tv_watch_empty))
        activity.findViewById<View>(R.id.tv_watch_empty_action).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        // 电视端不再直接进入逐个视频导入页，而是先选来源（本机/网盘）。
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            as? androidx.appcompat.app.AlertDialog
        assertNotNull("watch empty action should open the source chooser", dialog)
        val list = dialog!!.listView
        list.performItemClick(list.adapter.getView(0, null, null), 0, 0L)
        shadowOf(Looper.getMainLooper()).idle()

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(VideoImportActivity::class.java.name, started.component?.className)
        assertEquals(
            VideoImportActivity.TV_FOLDER_SOURCE_LOCAL,
            started.getStringExtra(VideoImportActivity.EXTRA_TV_FOLDER_SOURCE)
        )
        controller.pause().stop().destroy()
    }

    @Test
    fun tvHome_settingsMusicFolderRowOpensFolderManage() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            activity.findViewById<View>(R.id.tv_nav_settings).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val row = activity.findViewById<View>(R.id.tv_setting_music_folder)
            assertNotNull(row)
            assertTrue(row.isFocusable)
            row.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                com.android.musicplayer.presentation.settings.FolderManageActivity::class.java.name,
                shadowOf(activity).nextStartedActivity.component?.className
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvHome_watchShowsFolderCardsAndOpensFolderDetail() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "TV Lesson",
                    videoUri = "content://test/tv.mp4",
                    videoDisplayName = "tv.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 60_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(SubtitleCue(0, 2_000, "Hello cat.", "你好小猫。")),
                    folderKey = "test-folder",
                    folderName = "测试文件夹"
                )
            )
        }
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        try {
            activity.findViewById<View>(R.id.tv_nav_watch).performClick()
            var ready = false
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idle()
                val grid = activity.findViewById<RecyclerView>(R.id.tv_lesson_grid)
                if (grid.visibility == View.VISIBLE && grid.adapter?.itemCount == 1 &&
                    grid.childCount > 0
                ) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(20)
            }
            assertTrue("watch grid should show the folder card", ready)
            val grid = activity.findViewById<RecyclerView>(R.id.tv_lesson_grid)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.tv_watch_empty).visibility)
            val item = grid.getChildAt(0)
            assertNotNull(item)
            item.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            // 点击文件夹卡片进入文件夹内的视频列表（管理能力合并在这里）。
            val started = shadowOf(activity).nextStartedActivity
            assertEquals(VideoLibraryActivity::class.java.name, started.component?.className)
            assertEquals(
                "test-folder",
                started.getStringExtra(VideoLibraryActivity.EXTRA_FOLDER_KEY)
            )
            assertEquals(
                "测试文件夹",
                started.getStringExtra(VideoLibraryActivity.EXTRA_FOLDER_NAME)
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvHome_standaloneLessonsGetOwnFolderCard() {
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "Single Video",
                    videoUri = "content://test/single.mp4",
                    videoDisplayName = "single.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 60_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(SubtitleCue(0, 2_000, "Hello cat.", "你好小猫。"))
                )
            )
        }
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        try {
            activity.findViewById<View>(R.id.tv_nav_watch).performClick()
            var ready = false
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idle()
                val grid = activity.findViewById<RecyclerView>(R.id.tv_lesson_grid)
                if (grid.visibility == View.VISIBLE && grid.adapter?.itemCount == 1 &&
                    grid.childCount > 0
                ) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(20)
            }
            assertTrue(ready)
            val grid = activity.findViewById<RecyclerView>(R.id.tv_lesson_grid)
            val item = grid.getChildAt(0)
            item.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val started = shadowOf(activity).nextStartedActivity
            assertEquals(VideoLibraryActivity::class.java.name, started.component?.className)
            assertEquals(
                VideoLibraryActivity.STANDALONE_FOLDER_KEY,
                started.getStringExtra(VideoLibraryActivity.EXTRA_FOLDER_KEY)
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    @Config(
        sdk = [34],
        application = MainApplication::class,
        shadows = [ShadowMultiDex::class],
        qualifiers = "w960dp-h540dp-land-television"
    )
    fun mainActivity_onTelevisionRedirectsToTvHome() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(context, MainActivity::class.java)
        ).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.isFinishing)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(TvHomeActivity::class.java.name, started.component?.className)
        controller.pause().stop().destroy()
    }

    @Test
    fun tvSettings_cloudRowOpensQrBindActivity() {
        val controller = Robolectric.buildActivity(TvHomeActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            activity.findViewById<View>(R.id.tv_nav_settings).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val cloudRow = activity.findViewById<View>(R.id.tv_setting_cloud)
            assertNotNull(cloudRow)
            assertTrue(cloudRow.isFocusable)
            cloudRow.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                TvCloudBindActivity::class.java.name,
                shadowOf(activity).nextStartedActivity.component?.className
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tvMode_isDetectedFromTelevisionQualifier() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(TvMode.isTelevision(context))
    }
}
