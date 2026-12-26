package com.android.musicplayer.learning.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.learning.account.LearningSessionTracker
import com.android.musicplayer.learning.data.local.LearningDatabase
import com.android.musicplayer.learning.data.repository.LessonRepositoryImpl
import com.android.musicplayer.learning.data.repository.WordbookRepositoryImpl
import com.android.musicplayer.learning.domain.InMemoryLexicon
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestion
import com.android.musicplayer.learning.model.QuizQuestionType
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.android.musicplayer.learning.model.WordLearningState
import com.google.gson.Gson
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LearningRepositoryTest {

    private lateinit var db: LearningDatabase
    private lateinit var lessons: LessonRepositoryImpl
    private lateinit var words: WordbookRepositoryImpl
    private var now = 1_700_000_000_000L
    private val lexicon = InMemoryLexicon(
        listOf(
            LexiconEntry("cat", "kæt", "猫", "🐱", 2, "n.", listOf("cats")),
            LexiconEntry("dog", "dɒg", "狗", "🐶", 2, "n.", listOf("dogs")),
            LexiconEntry("happy", "hæpi", "开心的", "😊", 2, "adj."),
            LexiconEntry("big", "bɪg", "大的", "🐘", 2, "adj.", listOf("bigger", "biggest")),
            LexiconEntry("apple", "æpl", "苹果", "🍎", 2, "n.", listOf("apples")),
            LexiconEntry("run", "rʌn", "跑", "🏃", 2, "v.", listOf("running", "ran")),
            LexiconEntry("like", "laɪk", "喜欢", "❤️", 2, "v."),
            LexiconEntry("the", "ðə", "这；那", null, 1, "art."),
            LexiconEntry("is", "ɪz", "是", null, 1, "v."),
            LexiconEntry("can", "kæn", "能", null, 1, "v.")
        )
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LearningDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        lessons = LessonRepositoryImpl(
            db = db,
            lessonDao = db.lessonDao,
            segmentDao = db.segmentDao,
            lessonProgressDao = db.lessonProgressDao,
            segmentProgressDao = db.segmentProgressDao,
            rewardDao = db.rewardDao,
            sessionDao = db.learningSessionDao,
            wordDao = db.wordDao,
            lexicon = lexicon,
            clock = { now }
        )
        words = WordbookRepositoryImpl(wordDao = db.wordDao, lexicon = lexicon, clock = { now })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun cues(): List<SubtitleCue> = listOf(
        SubtitleCue(0, 2_000, "The cat is happy."),
        SubtitleCue(2_100, 4_000, "The cat likes apples."),
        SubtitleCue(7_000, 9_000, "The dog can run."),
        SubtitleCue(9_100, 11_000, "The dog is big.")
    )

    private suspend fun import(title: String): String = lessons.importLesson(
        LessonImportInput(
            title = title,
            videoUri = "content://test/$title",
            videoDisplayName = "$title.mp4",
            videoMimeType = "video/mp4",
            videoDurationMs = 12_000,
            thumbnailPath = null,
            subtitleSource = SubtitleSource.SRT,
            cues = cues()
        )
    )

    @Test
    fun playbackPositionIsPersistedAndClearedWhenEpisodeCompletes() = runBlocking {
        val id = import("Resume Episode")
        assertEquals(0L, lessons.getLessonDetail(id)!!.summary.lastPositionMs)

        lessons.savePlaybackPosition(id, 4_200L)
        assertEquals(4_200L, lessons.getLessonDetail(id)!!.summary.lastPositionMs)

        val detail = lessons.getLessonDetail(id)!!
        detail.segments.forEach { segment ->
            lessons.completeSegment(id, segment.id, 1, 1)
        }
        assertTrue(lessons.completeEpisode(id, 1, 1))
        assertEquals(0L, lessons.getLessonDetail(id)!!.summary.lastPositionMs)
    }

    @Test
    fun legacyRepeatedSubtitleCuesAreRepairedInTextAndQuiz() = runBlocking {
        val id = import("Duplicate Subtitles")
        val stored = db.segmentDao.getForLesson(id).first()
        val repeatedCues = listOf(
            SubtitleCue(0, 1_000, "The cat is happy."),
            SubtitleCue(1_001, 2_000, "The cat is happy."),
            SubtitleCue(2_001, 3_000, "The cat is happy.")
        )
        val legacyText = repeatedCues.joinToString(" ") { it.text }
        val legacyQuiz = QuizQuestion(
            id = "legacy",
            type = QuizQuestionType.SENTENCE_BLANK,
            prompt = "选一选，把句子补充完整：\n____ cat is happy. The cat is happy. The cat is happy.",
            options = listOf("The", "A", "An", "Some"),
            answerIndex = 0,
            explanation = "",
            word = "cat",
            exampleSentence = legacyText
        )
        val gson = Gson()
        db.segmentDao.update(
            stored.copy(
                text = legacyText,
                cuesJson = gson.toJson(repeatedCues),
                quizJson = gson.toJson(listOf(legacyQuiz)),
                endMs = 3_000
            )
        )

        val repaired = lessons.getLessonDetail(id)!!.segments.first { it.id == stored.id }
        assertEquals("The cat is happy.", repaired.text)
        assertEquals(1, repaired.cues.size)
        val question = repaired.quiz.single()
        assertFalse(question.prompt.startsWith("选一选"))
        assertFalse(
            "quiz prompt must not repeat the sentence",
            question.prompt.contains("The cat is happy. The cat is happy.")
        )
        assertTrue(question.prompt.contains("____"))

        val persisted = db.segmentDao.getById(stored.id)!!
        assertEquals("The cat is happy.", persisted.text)
        val persistedQuiz = gson.fromJson(persisted.quizJson, Array<QuizQuestion>::class.java).single()
        assertEquals(question.prompt, persistedQuiz.prompt)
    }

    @Test
    fun importCreatesSegmentsAndFirstLessonIsUnlocked() = runBlocking {
        val id = import("Episode 1")
        val detail = lessons.getLessonDetail(id)
        assertNotNull(detail)
        val d = detail!!
        assertEquals(2, d.segments.size)
        assertEquals(LessonStatus.READY, d.summary.status)
        assertTrue(d.summary.unlocked)
        assertEquals(2, d.unlockedSegmentCount)
        assertTrue(d.segments[0].keywords.isNotEmpty())
        assertTrue(d.segments[0].quiz.isNotEmpty())
        assertEquals("当前 lesson 的两个 segment 应分属不同的片段", 2, d.segments.size)

        val summary = lessons.observeSummaries().first().single()
        assertEquals(2, summary.segmentCount)
        assertEquals(0, summary.completedSegments)
    }

    @Test
    fun secondLessonIsLockedUntilEpisodeQuizPasses() = runBlocking {
        val first = import("Episode 1")
        val second = import("Episode 2")
        var detail = lessons.getLessonDetail(second)!!
        assertFalse(detail.summary.unlocked)
        assertEquals(0, detail.unlockedSegmentCount)

        // Completing the first segment must unlock the second segment, not the next lesson.
        assertTrue(lessons.completeSegment(first, lessons.getLessonDetail(first)!!.segments[0].id, 2, 2))
        detail = lessons.getLessonDetail(second)!!
        assertFalse(detail.summary.unlocked)
        assertEquals(2, lessons.getLessonDetail(first)!!.unlockedSegmentCount)

        val firstDetail = lessons.getLessonDetail(first)!!
        assertTrue(lessons.completeSegment(first, firstDetail.segments[1].id, 2, 2))
        assertTrue(lessons.completeEpisode(first, 2, 2))

        detail = lessons.getLessonDetail(second)!!
        assertTrue(detail.summary.unlocked)
        assertEquals(2, detail.unlockedSegmentCount)
        assertTrue(lessons.getReport().stars > 0)
    }

    @Test
    fun grantRewardIsIdempotentAndSpendingCannotOverdrawStars() = runBlocking {
        assertTrue(lessons.grantReward("test:gift", "STAR", "小奖励", null, 2))
        assertFalse(lessons.grantReward("test:gift", "STAR", "小奖励", null, 2))
        assertEquals(2, lessons.getAllRewards().sumOf { it.stars })

        assertFalse(lessons.spendStars(3, "兑换", null))
        assertEquals(2, lessons.getAllRewards().sumOf { it.stars })
        assertTrue(lessons.spendStars(2, "兑换中文时间", "兑换 10 分钟"))
        assertEquals(0, lessons.getAllRewards().sumOf { it.stars })
        assertTrue(lessons.getAllRewards().any { it.type == "SPEND" && it.stars == -2 })
    }

    @Test
    fun starsUnlockTheNextLockedLessonOnce() = runBlocking {
        val first = import("Episode 1")
        val second = import("Episode 2")
        assertTrue(lessons.getLessonDetail(first)!!.summary.unlocked)
        assertFalse(lessons.getLessonDetail(second)!!.summary.unlocked)

        // Not enough stars yet.
        assertTrue(lessons.grantReward("test:five", "STAR", "星星", null, 5))
        assertFalse(lessons.unlockLessonWithStars(second, 6))
        assertFalse(lessons.getLessonDetail(second)!!.summary.unlocked)

        // Sixth star arrives, then unlock spends exactly 6 stars and unlocks.
        assertTrue(lessons.grantReward("test:six", "STAR", "星星", null, 1))
        assertTrue(lessons.unlockLessonWithStars(second, 6))
        assertTrue(lessons.getLessonDetail(second)!!.summary.unlocked)
        assertEquals(
            lessons.getLessonDetail(second)!!.segments.size,
            lessons.getLessonDetail(second)!!.unlockedSegmentCount
        )
        assertEquals(0, lessons.getAllRewards().sumOf { it.stars })
        assertFalse(lessons.unlockLessonWithStars(second, 6))
        assertEquals(0, lessons.getAllRewards().sumOf { it.stars })
    }

    @Test
    fun lessonsInDifferentFoldersUnlockIndependently() = runBlocking {
        suspend fun importFolder(folder: String, name: String): String = lessons.importLesson(
            LessonImportInput(
                title = name,
                videoUri = "file:///storage/disk/$folder/$name.mp4",
                videoDisplayName = "$name.mp4",
                videoMimeType = "video/mp4",
                videoDurationMs = 12_000,
                thumbnailPath = null,
                subtitleSource = SubtitleSource.SRT,
                cues = cues()
            )
        )
        val seriesAFirst = importFolder("SeriesA", "01")
        val seriesBFirst = importFolder("SeriesB", "01")
        val seriesASecond = importFolder("SeriesA", "02")

        assertTrue(lessons.getLessonDetail(seriesAFirst)!!.summary.unlocked)
        assertTrue(lessons.getLessonDetail(seriesBFirst)!!.summary.unlocked)
        assertFalse(lessons.getLessonDetail(seriesASecond)!!.summary.unlocked)
    }

    @Test
    fun folderImportGroupsLessonsAndUnlocksAllVideos() = runBlocking {
        suspend fun importInFolder(name: String, subtitle: Boolean): String = lessons.importLesson(
            LessonImportInput(
                title = name,
                videoUri = "file:///storage/disk/Show/$name.mp4",
                videoDisplayName = "$name.mp4",
                videoMimeType = "video/mp4",
                videoDurationMs = 12_000,
                thumbnailPath = null,
                subtitleSource = if (subtitle) SubtitleSource.SRT else SubtitleSource.NONE,
                cues = if (subtitle) cues() else emptyList(),
                folderKey = "local:/storage/disk/Show",
                folderName = "Show",
                unlockImmediately = true
            )
        )
        val first = importInFolder("01", subtitle = true)
        val second = importInFolder("02", subtitle = false)
        val summaries = lessons.observeSummaries().first()
        assertEquals(2, summaries.size)
        val firstSummary = summaries.first { it.id == first }
        val secondSummary = summaries.first { it.id == second }
        assertEquals("local:/storage/disk/Show", firstSummary.folderKey)
        assertEquals("Show", firstSummary.folderName)
        assertEquals(LessonStatus.READY, firstSummary.status)
        assertEquals(LessonStatus.NEEDS_SUBTITLE, secondSummary.status)
        // Folder import is a parent-curated batch: every video is immediately watchable.
        assertTrue(firstSummary.unlocked)
        assertTrue(secondSummary.unlocked)

        // Re-importing the same folder video reuses the lesson and fills in a later subtitle.
        val reimported = importInFolder("02", subtitle = true)
        assertEquals(second, reimported)
        val refreshed = lessons.getLessonSummary(second)!!
        assertEquals(LessonStatus.READY, refreshed.status)
        assertEquals(2, lessons.observeSummaries().first().size)
    }

    @Test
    fun unlockLessonMakesANewlyImportedLessonAvailableImmediately() = runBlocking {
        import("Episode 1")
        val second = import("Episode 2")
        assertFalse(lessons.getLessonDetail(second)!!.summary.unlocked)
        lessons.unlockLesson(second)
        val unlocked = lessons.getLessonDetail(second)!!
        assertTrue(unlocked.summary.unlocked)
        assertEquals(unlocked.segments.size, unlocked.unlockedSegmentCount)
    }

    @Test
    fun legacySequentialUnlockCountIsNormalizedToWholeLesson() = runBlocking {
        val id = import("Episode 1")
        val progress = db.lessonProgressDao.get(id)!!
        db.lessonProgressDao.upsert(progress.copy(unlockedSegmentCount = 1))

        val detail = lessons.getLessonDetail(id)!!
        assertEquals(2, detail.unlockedSegmentCount)
        assertEquals(2, db.lessonProgressDao.get(id)!!.unlockedSegmentCount)
    }

    @Test
    fun sessionTrackerRecordsFocusedTimeAcrossForegroundWindows() = runBlocking {
        val id = import("Episode 1")
        var elapsed = 1_000L
        val tracker = LearningSessionTracker(lessons) { elapsed }

        tracker.onActivityResumed(id)
        withTimeout(3_000) {
            while (db.learningSessionDao.getAll().none { it.endedAt == null }) delay(10)
        }
        elapsed = 6_000L
        tracker.onActivityPaused()
        withTimeout(3_000) {
            while (lessons.getReport().sessions == 0) delay(10)
        }

        val report = lessons.getReport()
        assertEquals(1, report.sessions)
        assertEquals(5_000L, report.totalActiveMillis)
        assertNotNull(lessons.getLessonDetail(id)!!.summary.lastOpenedAt)
    }

    @Test
    fun completingSegmentTwiceDoesNotDuplicateStars() = runBlocking {
        val id = import("Episode 1")
        val segment = lessons.getLessonDetail(id)!!.segments[0]
        assertTrue(lessons.completeSegment(id, segment.id, 2, 2))
        val starsAfterFirst = lessons.getReport().stars
        assertFalse(lessons.completeSegment(id, segment.id, 2, 2))
        assertEquals(starsAfterFirst, lessons.getReport().stars)
    }

    @Test
    fun sessionTimeShowsUpInReport() = runBlocking {
        val id = import("Episode 1")
        val session = lessons.startSession(id)
        now += 90_000
        lessons.endSession(session, 90_000)
        val report = lessons.getReport()
        assertEquals(90_000, report.totalActiveMillis)
        assertEquals(1, report.sessions)
        assertEquals(1, report.activeDays)
        assertEquals(1, report.streakDays)
    }

    @Test
    fun wordbookAddsReviewsAndSyncsSingleWord() = runBlocking {
        val entry = lexicon.lookup("cat")!!
        assertTrue(words.addWord(entry, "The cat is happy.", "猫很开心。", "lesson-1"))
        assertFalse(words.addWord(entry, null, null, null))
        var item = words.getWordbookItem("cat")!!
        assertEquals(0, item.mastery)
        assertEquals(WordLearningState.NEW, item.learningState)
        val reviewed = words.review("cat", correct = true)!!
        assertEquals(25, reviewed.mastery)
        assertEquals(1, reviewed.repetitions)
        assertEquals(WordLearningState.LEARNING, reviewed.learningState)
        assertTrue(reviewed.dueAt > now)
        val all = words.getAllItems()
        assertEquals(1, all.size)
        assertTrue(all.single().exampleSentence!!.contains("cat"))

        words.removeWord("cat")
        assertTrue(words.getAllItems().single().deletedAt != null)
        assertTrue(words.getWordbookItem("cat") == null)
    }

    @Test
    fun wordbookStoresLessonContextFrameAudioAndJumpTimestamp() = runBlocking {
        val entry = lexicon.lookup("apple")!!
        val context = com.android.musicplayer.learning.model.WordContext(
            lessonId = "lesson-42",
            lessonTitle = "Apple Garden",
            startMs = 12_000L,
            endMs = 15_500L,
            imagePath = "/tmp/frame.jpg",
            audioPath = "/tmp/clip.m4a"
        )
        assertTrue(
            words.addWord(
                entry,
                "I can pick an apple.",
                "我能摘一个苹果。",
                "lesson-42",
                context
            )
        )
        val item = words.getWordbookItem("apple")!!
        assertEquals("Apple Garden", item.sourceLessonTitle)
        assertEquals(12_000L, item.sourceStartMs)
        assertEquals(15_500L, item.sourceEndMs)
        assertEquals("/tmp/frame.jpg", item.contextImagePath)
        assertEquals("/tmp/clip.m4a", item.contextAudioPath)

        // Background media extraction attaches the clip after the word was already saved.
        words.updateWordContextMedia("apple", audioPath = "/tmp/later.m4a")
        val updated = words.getWordbookItem("apple")!!
        assertEquals("/tmp/frame.jpg", updated.contextImagePath)
        assertEquals("/tmp/later.m4a", updated.contextAudioPath)
    }

    @Test
    fun replaceSubtitleResetsProgress() = runBlocking {
        val id = import("Episode 1")
        val firstSegment = lessons.getLessonDetail(id)!!.segments[0]
        assertTrue(lessons.completeSegment(id, firstSegment.id, 2, 2))
        assertEquals(2, lessons.getLessonDetail(id)!!.unlockedSegmentCount)
        lessons.replaceSubtitle(
            id,
            listOf(
                SubtitleCue(0, 3_000, "The dog is happy."),
                SubtitleCue(7_000, 9_000, "The dog is big.")
            ),
            SubtitleSource.SRT
        )
        val detail = lessons.getLessonDetail(id)!!
        assertEquals(2, detail.segments.size)
        assertEquals(2, detail.unlockedSegmentCount)
        assertEquals(0, detail.summary.completedSegments)
        assertFalse(detail.summary.completed)
    }
}
