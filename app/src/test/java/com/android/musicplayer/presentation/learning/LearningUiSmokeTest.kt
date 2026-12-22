package com.android.musicplayer.presentation.learning

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = MainApplication::class, shadows = [ShadowMultiDex::class])
class LearningUiSmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun videoLibrary_inflatesEmptyStateAndAccountEntry() {
        val activity = Robolectric.buildActivity(VideoLibraryActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        val empty = activity.findViewById<View>(R.id.video_library_empty)
        assertEquals(View.VISIBLE, empty.visibility)
        assertNotNull(activity.findViewById<View>(R.id.video_library_import))
        assertNotNull(activity.findViewById<TextView>(R.id.video_library_account_chip))
        assertNotNull(activity.findViewById<TextView>(R.id.video_library_stars))
    }

    @Test
    fun accountScreen_signedOut_showsAuthFormNotDashboard() {
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.account_auth_group).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.account_dashboard_group).visibility)
        assertNotNull(activity.findViewById<View>(R.id.account_email))
        assertNotNull(activity.findViewById<View>(R.id.account_password))
    }

    @Test
    fun wordbook_inflatesEmptyState() {
        val activity = Robolectric.buildActivity(WordbookActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        val empty = activity.findViewById<View>(R.id.wordbook_empty)
        assertEquals(View.VISIBLE, empty.visibility)
        assertEquals(
            activity.getString(R.string.wordbook_empty_title),
            activity.findViewById<TextView>(R.id.empty_state_title).text.toString()
        )
    }

    @Test
    fun videoImportOffersLocalAndCloudSources() {
        val activity = Robolectric.buildActivity(VideoImportActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.video_import_choose_card).visibility)
        assertNotNull(activity.findViewById<View>(R.id.video_import_pick_video))
        assertNotNull(activity.findViewById<View>(R.id.video_import_pick_cloud_video))
    }

    @Test
    fun cloudVideoPicker_withoutConnectionExplainsHowToConnect() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = CloudVideoPickerActivity.intentFor(context, CloudPickMode.VIDEO)
        val activity = Robolectric.buildActivity(CloudVideoPickerActivity::class.java, intent).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cloud_picker_disconnected_group).visibility)
        assertNotNull(activity.findViewById<View>(R.id.cloud_picker_connect))
    }

    @Test
    fun wordDetail_showsEnglishDefinitionAndSavedVideoContext() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(WordbookActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val lessonRepository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            lessonRepository.importLesson(
                LessonImportInput(
                    title = "Apple Lesson",
                    videoUri = "content://test/apple.mp4",
                    videoDisplayName = "apple.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(SubtitleCue(5_000, 7_000, "I like apples.", "我喜欢苹果。"))
                )
            )
        }
        val dir = File(context.cacheDir, "word_context_test").apply { mkdirs() }
        val frame = File(dir, "frame.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val audio = File(dir, "clip.m4a").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val entry = LexiconEntry(
            word = "apple",
            phonetic = "æpl",
            meaningZh = "苹果",
            emoji = "🍎",
            level = 2,
            partOfSpeech = "n.",
            definitionEn = "n. a round fruit"
        )
        try {
            WordDetailBottomSheet.show(
                activity.supportFragmentManager,
                entry,
                "I like apples.",
                "我喜欢苹果。",
                lessonId,
                WordContextUi(
                    lessonId = lessonId,
                    lessonTitle = "Apple Lesson",
                    startMs = 5_000,
                    endMs = 7_000,
                    imagePath = frame.absolutePath,
                    audioPath = audio.absolutePath
                )
            )
            activity.supportFragmentManager.executePendingTransactions()
            shadowOf(Looper.getMainLooper()).idle()
            val fragment = activity.supportFragmentManager
                .findFragmentByTag("WordDetailBottomSheet") as WordDetailBottomSheet
            val root = fragment.requireView()
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.word_en_definition_group).visibility)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.word_context_group).visibility)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.word_context_jump).visibility)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.word_context_audio).visibility)
            assertEquals(true, root.findViewById<View>(R.id.word_example_group).isClickable)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.word_example_audio_hint).visibility)
            assertEquals(
                "本机视频 · 《Apple Lesson》 · 0:05",
                root.findViewById<TextView>(R.id.word_context_video).text.toString()
            )
        } finally {
            runBlocking { lessonRepository.deleteLesson(lessonId) }
            frame.delete()
            audio.delete()
        }
    }

    @Test
    fun wordDetail_allowsAddingWordWithoutDictionaryMeaning() {
        val activity = Robolectric.buildActivity(WordbookActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        WordDetailBottomSheet.show(
            activity.supportFragmentManager,
            LexiconEntry(
                word = "Peppa",
                phonetic = null,
                meaningZh = "",
                emoji = null,
                level = 2
            ),
            "Peppa is happy.",
            "佩奇很开心。",
            null
        )
        activity.supportFragmentManager.executePendingTransactions()
        shadowOf(Looper.getMainLooper()).idle()
        val fragment = activity.supportFragmentManager
            .findFragmentByTag("WordDetailBottomSheet") as WordDetailBottomSheet
        val addButton = fragment.requireView().findViewById<View>(R.id.word_add_button)
        assertEquals(true, addButton.isEnabled)
    }

    @Test
    fun cloudVideoJumpReminderPreferencePersists() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        com.android.musicplayer.utils.AppPreferences
            .setCloudVideoJumpReminderDisabled(context, true)
        assertEquals(
            true,
            com.android.musicplayer.utils.AppPreferences
                .isCloudVideoJumpReminderDisabled(context)
        )
        com.android.musicplayer.utils.AppPreferences
            .setCloudVideoJumpReminderDisabled(context, false)
    }

    @Test
    fun membershipScreen_signedOut_showsLoginOrServiceState() {
        val activity = Robolectric.buildActivity(MembershipActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.membership_content_group).visibility)
        assertNotNull(activity.findViewById<TextView>(R.id.membership_status_title))
        assertNotNull(activity.findViewById<View>(R.id.membership_loading_group))
    }
}
