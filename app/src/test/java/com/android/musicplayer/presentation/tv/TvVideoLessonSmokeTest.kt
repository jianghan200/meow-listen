package com.android.musicplayer.presentation.tv

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.VideoQuizFrequency
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.presentation.ShadowMultiDex
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.TvMode
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = MainApplication::class,
    shadows = [ShadowMultiDex::class],
    qualifiers = "w960dp-h540dp-land-television"
)
class TvVideoLessonSmokeTest {

    @Before
    fun resetQuizSettings() {
        AppPreferences.setVideoQuizIntervalSeconds(
            ApplicationProvider.getApplicationContext(),
            AppPreferences.DEFAULT_VIDEO_QUIZ_INTERVAL_SECONDS
        )
    }

    @After
    fun tearDown() {
        AppPreferences.setVideoQuizIntervalSeconds(
            ApplicationProvider.getApplicationContext(),
            AppPreferences.DEFAULT_VIDEO_QUIZ_INTERVAL_SECONDS
        )
        stopKoin()
    }

    @Test
    fun tvLesson_keepsPlayFocusVisibleAndUsable() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "TV Lesson",
                    videoUri = "content://test/tv-lesson.mp4",
                    videoDisplayName = "tv-lesson.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 2_000, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。")
                    )
                )
            )
        }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            assertTrue(TvMode.isTelevision(activity))
            var ready = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (activity.findViewById<View>(R.id.video_lesson_content_group).visibility ==
                    View.VISIBLE
                ) {
                    ready = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("lesson content should become visible", ready)
            shadowOf(Looper.getMainLooper()).idle()
            val flowOverlay = activity.findViewById<View>(R.id.tv_flow_overlay)
            assertEquals(
                "Fresh TV entry should show pre-study before the main video",
                View.VISIBLE,
                flowOverlay.visibility
            )
            assertEquals(
                "看前看点",
                activity.findViewById<TextView>(R.id.tv_flow_tag).text.toString()
            )
            assertEquals(
                "看动画时，留意这几个词",
                activity.findViewById<TextView>(R.id.tv_flow_title).text.toString()
            )
            assertTrue(
                "Pre-study should preview words / key points to notice",
                activity.findViewById<LinearLayout>(R.id.tv_flow_words).childCount > 0
            )
            val preStudyStart = activity.findViewById<View>(R.id.tv_flow_primary)
            assertEquals(View.VISIBLE, preStudyStart.visibility)
            assertTrue("Pre-study primary action should hold remote focus", preStudyStart.hasFocus())

            preStudyStart.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.GONE, flowOverlay.visibility)

            val play = activity.findViewById<View>(R.id.video_lesson_play)
            assertNotNull(play)
            assertEquals(View.VISIBLE, play.visibility)
            assertTrue(play.isFocusable)
            assertTrue("After pre-study the play control should be reachable", play.hasFocus())
            assertEquals(
                "答题闯关",
                activity.findViewById<android.widget.TextView>(R.id.video_lesson_quiz_button)
                    .text.toString()
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_withoutSubtitle_autoAttachesSameNameSidecarOnPlayback() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val dir = java.io.File(context.cacheDir, "auto_sidecar_${System.currentTimeMillis()}").apply { mkdirs() }
        val video = java.io.File(dir, "001 Test.mp4").apply { writeText("fake video") }
        val subtitle = java.io.File(dir, "001 Test.srt").apply {
            writeText(
                "1\n00:00:00,000 --> 00:00:02,000\nThe cat is happy.\n\n" +
                    "2\n00:00:02,100 --> 00:00:04,000\nThe dog can run.\n"
            )
        }
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "001 Test",
                    videoUri = Uri.fromFile(video).toString(),
                    videoDisplayName = video.name,
                    videoMimeType = "video/mp4",
                    videoDurationMs = 12_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.NONE,
                    cues = emptyList()
                )
            )
        }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            var attached = false
            repeat(300) {
                shadowOf(Looper.getMainLooper()).idle()
                if (runBlocking { repository.getLessonSummary(lessonId)?.status } ==
                    LessonStatus.READY
                ) {
                    attached = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("playback should auto-attach same-name subtitle", attached)
            shadowOf(Looper.getMainLooper()).idle()
            val detail = runBlocking { repository.getLessonDetail(lessonId) }
            assertEquals(1, detail?.segments?.size)
            assertTrue(activity.findViewById<View>(R.id.video_lesson_missing_group).visibility != View.VISIBLE)
            assertTrue(subtitle.exists())
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
            dir.deleteRecursively()
        }
    }

    @Test
    fun tvLesson_showsFullscreenVideoAndFocusableWordChips() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)

            val stage = activity.findViewById<View>(R.id.video_lesson_stage)
            assertEquals(
                ViewGroup.LayoutParams.MATCH_PARENT,
                stage.layoutParams.width
            )
            assertEquals(
                ViewGroup.LayoutParams.MATCH_PARENT,
                stage.layoutParams.height
            )
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_video_top_overlay).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tv_video_bottom_overlay).visibility)
            assertEquals(
                View.GONE,
                activity.findViewById<View>(R.id.video_lesson_subtitle_overlay).visibility
            )

            val wordRow = activity.findViewById<LinearLayout>(R.id.tv_video_word_row)
            assertEquals(4, wordRow.childCount)
            val first = wordRow.getChildAt(0)
            assertTrue(first.isFocusable)
            assertFalse(first.isFocusableInTouchMode)
            assertEquals("The", (first as TextView).text.toString())
            assertNotNull(first.foreground)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_wordChipOpensDefinitionAndAddsToWordbook() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val wordbook = GlobalContext.get().get<WordbookRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        runBlocking { runCatching { wordbook.removeWord("cat") } }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val wordRow = activity.findViewById<LinearLayout>(R.id.tv_video_word_row)
            val catChip = (0 until wordRow.childCount)
                .map { wordRow.getChildAt(it) as TextView }
                .first { it.text.toString() == "cat" }
            catChip.performClick()
            var overlayReady = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                val meaning = activity.findViewById<TextView>(R.id.tv_word_meaning).text.toString()
                if (activity.findViewById<View>(R.id.tv_word_dialog_scrim).visibility == View.VISIBLE &&
                    meaning.isNotBlank() && !meaning.contains("正在查词")
                ) {
                    overlayReady = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("word dialog should load definition", overlayReady)
            assertEquals("cat", activity.findViewById<TextView>(R.id.tv_word_title).text.toString())
            assertTrue(
                "dictionary should explain cat",
                activity.findViewById<TextView>(R.id.tv_word_meaning).text.toString().isNotBlank()
            )

            activity.findViewById<View>(R.id.tv_word_add_button).performClick()
            var added = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (runBlocking { wordbook.getWordbookItem("cat") } != null) {
                    added = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("cat should be added to wordbook", added)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                activity.getString(R.string.word_added),
                activity.findViewById<TextView>(R.id.tv_word_add_button).text.toString()
            )
            assertFalse(activity.findViewById<View>(R.id.tv_word_add_button).isEnabled)

            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                View.GONE,
                activity.findViewById<View>(R.id.tv_word_dialog_scrim).visibility
            )
            assertFalse(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runCatching { runBlocking { wordbook.removeWord("cat") } }
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_backWhileControlsVisibleReturnsToPlaybackThenExits() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            assertEquals(
                "Controls start visible",
                View.VISIBLE,
                activity.findViewById<View>(R.id.tv_video_top_overlay).visibility
            )

            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Back with controls visible should not leave the lesson", activity.isFinishing)
            assertTrue(
                "Back should first return to normal playback without a confirmation dialog",
                ShadowDialog.getLatestDialog()?.isShowing != true
            )
            assertEquals(
                "Controls should be tucked away after the first Back",
                View.GONE,
                activity.findViewById<View>(R.id.tv_video_top_overlay).visibility
            )

            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Second Back while playing should exit directly", activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_backWhilePlayingExitsWithoutConfirmation() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val setVisible = VideoLessonActivity::class.java.getDeclaredMethod(
                "setTvControlsVisible",
                Boolean::class.javaPrimitiveType
            )
            setVisible.isAccessible = true
            setVisible.invoke(activity, false)
            shadowOf(Looper.getMainLooper()).idle()

            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Back while watching should exit immediately", activity.isFinishing)
            assertTrue(
                "No confirmation dialog should interrupt exiting",
                ShadowDialog.getLatestDialog()?.isShowing != true
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_pausedDpadDownMovesFocusToWordChips() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val play = activity.findViewById<View>(R.id.video_lesson_play)
            play.requestFocus()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(play.hasFocus())

            activity.dispatchKeyEvent(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)
            )
            shadowOf(Looper.getMainLooper()).idle()
            val wordRow = activity.findViewById<LinearLayout>(R.id.tv_video_word_row)
            assertTrue(wordRow.childCount > 0)
            assertTrue(
                "D-pad down after pausing should focus the first word chip",
                wordRow.getChildAt(0).hasFocus()
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_midQuizAutoContinuesOneSecondAfterCorrectAnswer() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        AppPreferences.setVideoQuizIntervalSeconds(context, 1)
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val detail = runBlocking { repository.getLessonDetail(lessonId)!! }
        val segment = detail.segments.first()
        assertTrue("test fixture should generate a mid-quiz question", segment.quiz.isNotEmpty())
        val question = segment.quiz.first()
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val handlePosition = VideoLessonActivity::class.java
                .getDeclaredMethod("handlePositionChanged", Long::class.javaPrimitiveType)
            handlePosition.isAccessible = true
            val first = (segment.endMs - 1_500L).coerceAtLeast(segment.startMs + 1L)
            handlePosition.invoke(activity, first)
            handlePosition.invoke(activity, segment.endMs - 500L)
            handlePosition.invoke(activity, segment.endMs - 100L)
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idle()

            val overlay = activity.findViewById<View>(R.id.tv_flow_overlay)
            assertEquals(View.VISIBLE, overlay.visibility)
            assertEquals(
                "小考点",
                activity.findViewById<TextView>(R.id.tv_flow_tag).text.toString()
            )
            val options = flowOptionButtons(activity)
            assertEquals("quiz options should be rendered in a 2x2 grid", question.options.size, options.size)
            assertTrue("first quiz option should hold focus", options.first().hasFocus())
            assertFalse(
                "manual continue button is no longer needed",
                activity.findViewById<View>(R.id.tv_flow_primary).isShown
            )

            options[question.answerIndex].performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val feedback = activity.findViewById<TextView>(R.id.tv_flow_feedback)
            assertEquals(View.VISIBLE, feedback.visibility)
            assertTrue(feedback.text.toString().contains("答对"))
            assertFalse(feedback.text.toString().contains("继续看"))
            assertEquals(
                "The quiz stays briefly to show feedback instead of vanishing instantly",
                View.VISIBLE,
                overlay.visibility
            )
            assertFalse(
                "There is no extra continue button after a correct answer",
                activity.findViewById<View>(R.id.tv_flow_primary).isShown
            )

            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_100))
            assertEquals(
                "After the one-second feedback the lesson resumes automatically",
                View.GONE,
                overlay.visibility
            )

            var completed = false
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                val updated = runBlocking { repository.getLessonDetail(lessonId) }
                if (updated?.segments?.firstOrNull()?.completed == true) {
                    completed = true
                    return@repeat
                }
                Thread.sleep(10)
            }
            assertTrue("mid-quiz completion should be persisted", completed)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_lineFrequencyPromptsAtFifthCueEnd() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        AppPreferences.setVideoQuizFrequency(context, VideoQuizFrequency.Lines(5))
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = runBlocking {
            repository.importLesson(
                LessonImportInput(
                    title = "TV Line Paced Lesson",
                    videoUri = "content://test/tv-line-pacing.mp4",
                    videoDisplayName = "tv-line-pacing.mp4",
                    videoMimeType = "video/mp4",
                    videoDurationMs = 20_000,
                    thumbnailPath = null,
                    subtitleSource = SubtitleSource.SRT,
                    cues = listOf(
                        SubtitleCue(0, 800, "The cat is happy.", "猫很开心。"),
                        SubtitleCue(900, 1_700, "The dog can run.", "狗会跑。"),
                        SubtitleCue(1_800, 2_600, "The apple is big.", "苹果很大。"),
                        SubtitleCue(2_700, 3_500, "The cat can run.", "猫会跑。"),
                        SubtitleCue(3_600, 4_400, "The dog is happy.", "狗很开心。")
                    )
                )
            )
        }
        val detail = runBlocking { repository.getLessonDetail(lessonId)!! }
        val lastCueEnd = detail.segments.flatMap { it.cues }.maxOf { it.endMs }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val handlePosition = VideoLessonActivity::class.java
                .getDeclaredMethod("handlePositionChanged", Long::class.javaPrimitiveType)
            handlePosition.isAccessible = true
            // 分几次推进，避免被当成拖动跳转；在第 5 句结尾前 400ms 触发。
            listOf(1_000L, 2_000L, 3_200L, 3_800L, lastCueEnd - 400L).forEach { position ->
                handlePosition.invoke(activity, position)
            }
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "Every 5 cues should prompt at the end of the fifth cue",
                View.VISIBLE,
                activity.findViewById<View>(R.id.tv_flow_overlay).visibility
            )
            assertEquals(
                "小考点",
                activity.findViewById<TextView>(R.id.tv_flow_tag).text.toString()
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    @Test
    fun tvLesson_defaultQuizIntervalDoesNotPromptInShortLesson() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        val segment = runBlocking { repository.getLessonDetail(lessonId)!! }.segments.first()
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val handlePosition = VideoLessonActivity::class.java
                .getDeclaredMethod("handlePositionChanged", Long::class.javaPrimitiveType)
            handlePosition.isAccessible = true
            handlePosition.invoke(activity, (segment.endMs - 1_500L).coerceAtLeast(1L))
            handlePosition.invoke(activity, segment.endMs - 500L)
            handlePosition.invoke(activity, segment.endMs - 100L)
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "Default pacing (about every 3 minutes) should stay quiet in a short lesson",
                View.GONE,
                activity.findViewById<View>(R.id.tv_flow_overlay).visibility
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    private fun flowOptionButtons(activity: VideoLessonActivity): List<MaterialButton> {
        val result = ArrayList<MaterialButton>()
        fun collect(view: View) {
            if (view is MaterialButton) result.add(view)
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
        }
        collect(activity.findViewById(R.id.tv_flow_options))
        return result
    }

    @Test
    fun tvLesson_playbackEndShowsEndQuizThenStartsEpisodeQuiz() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = GlobalContext.get().get<LessonRepository>()
        val lessonId = importCueLesson(repository, "The cat is happy.")
        runBlocking {
            repository.getLessonDetail(lessonId)?.segments?.forEach { segment ->
                repository.completeSegment(lessonId, segment.id, 1, 1)
            }
        }
        val controller = Robolectric.buildActivity(
            VideoLessonActivity::class.java,
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .putExtra(VideoLessonActivity.EXTRA_SEEK_MS, 0L)
        ).setup()
        try {
            val activity = controller.get()
            waitForLessonContent(activity)
            val endPlayback = VideoLessonActivity::class.java
                .getDeclaredMethod("handlePlaybackEnded")
            endPlayback.isAccessible = true
            endPlayback.invoke(activity)
            shadowOf(Looper.getMainLooper()).idle()

            val overlay = activity.findViewById<View>(R.id.tv_flow_overlay)
            assertEquals(View.VISIBLE, overlay.visibility)
            assertEquals(
                "片尾考题",
                activity.findViewById<TextView>(R.id.tv_flow_tag).text.toString()
            )
            val primary = activity.findViewById<View>(R.id.tv_flow_primary)
            assertEquals(
                "开始片尾考题",
                (primary as TextView).text.toString()
            )
            primary.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull("end quiz should launch the episode quiz activity", started)
            assertEquals(
                com.android.musicplayer.presentation.learning.VideoQuizActivity::class.java.name,
                started!!.component?.className
            )
            assertEquals(
                com.android.musicplayer.presentation.learning.QuizMode.EPISODE.name,
                started!!.getStringExtra(
                    com.android.musicplayer.presentation.learning.VideoQuizActivity.EXTRA_MODE
                )
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking { repository.deleteLesson(lessonId) }
        }
    }

    private fun importCueLesson(
        repository: LessonRepository,
        cueText: String
    ): String = runBlocking {
        repository.importLesson(
            LessonImportInput(
                title = "TV Fullscreen Lesson",
                videoUri = "content://test/tv-fullscreen.mp4",
                videoDisplayName = "tv-fullscreen.mp4",
                videoMimeType = "video/mp4",
                videoDurationMs = 12_000,
                thumbnailPath = null,
                subtitleSource = SubtitleSource.SRT,
                cues = listOf(
                    SubtitleCue(0, 2_000, cueText, "猫很开心。"),
                    SubtitleCue(2_100, 4_000, "The dog can run.", "狗会跑。")
                )
            )
        )
    }

    private fun waitForLessonContent(activity: VideoLessonActivity) {
        var ready = false
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (activity.findViewById<View>(R.id.video_lesson_content_group).visibility ==
                View.VISIBLE
            ) {
                ready = true
                return@repeat
            }
            Thread.sleep(10)
        }
        assertTrue("lesson content should become visible", ready)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
