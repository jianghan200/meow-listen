package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LearningReport
import com.android.musicplayer.learning.model.LessonSource
import com.android.musicplayer.learning.model.LessonDetail
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestion
import com.android.musicplayer.learning.model.RewardItem
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.WordContext
import com.android.musicplayer.learning.model.WordbookItem
import kotlinx.coroutines.flow.Flow

data class LessonImportInput(
    val title: String,
    val videoUri: String,
    val videoDisplayName: String?,
    val videoMimeType: String?,
    val videoDurationMs: Long,
    val thumbnailPath: String?,
    val subtitleSource: String,
    val cues: List<SubtitleCue>,
    val sourceType: String = LessonSource.LOCAL,
    val remoteFsId: Long? = null,
    val remotePath: String? = null,
    val folderKey: String? = null,
    val folderName: String? = null,
    /** Folder imports import every video as immediately watchable. */
    val unlockImmediately: Boolean = false
)

interface LessonRepository {
    fun observeSummaries(): Flow<List<LessonSummary>>
    suspend fun getLessonDetail(lessonId: String): LessonDetail?
    suspend fun getLessonSummary(lessonId: String): LessonSummary?
    suspend fun importLesson(input: LessonImportInput): String
    suspend fun unlockLesson(lessonId: String)
    /** Idempotently grants a local reward (used by time-based star rules and achievements). */
    suspend fun grantReward(
        id: String,
        type: String,
        title: String,
        detail: String?,
        stars: Int,
        lessonId: String? = null
    ): Boolean
    /** Spends stars for a redemption. Returns false when the balance is not enough. */
    suspend fun spendStars(amount: Int, title: String, detail: String?): Boolean
    /** Unlocks one lesson in exchange for stars. Returns false when locked/insufficient. */
    suspend fun unlockLessonWithStars(lessonId: String, cost: Int): Boolean
    suspend fun updateThumbnail(lessonId: String, thumbnailPath: String?)
    suspend fun replaceSubtitle(lessonId: String, cues: List<SubtitleCue>, source: String)
    suspend fun renameLesson(lessonId: String, title: String)
    suspend fun deleteLesson(lessonId: String)
    suspend fun setCurrentSegment(lessonId: String, index: Int)
    /** Persists the continuous playback position so reopening the episode can resume. */
    suspend fun savePlaybackPosition(lessonId: String, positionMs: Long)
    suspend fun getEpisodeQuiz(lessonId: String): List<QuizQuestion>
    suspend fun completeSegment(
        lessonId: String,
        segmentId: String,
        firstTryCorrect: Int,
        totalQuestions: Int
    ): Boolean
    suspend fun completeEpisode(lessonId: String, firstTryCorrect: Int, totalQuestions: Int): Boolean
    fun observeRewards(): Flow<List<RewardItem>>
    suspend fun getReport(): LearningReport
    suspend fun startSession(lessonId: String?): String
    suspend fun endSession(sessionId: String, activeMillis: Long)
    suspend fun touchOpened(lessonId: String)
    suspend fun saveRecording(segmentId: String, path: String?)
    suspend fun savePronunciation(segmentId: String, score: Int, stars: Int)
    suspend fun getNextLessonId(lessonId: String): String?

    /** All local rewards, including those not yet emitted to the game platform. */
    suspend fun getAllRewards(): List<RewardItem>
    suspend fun getUnsyncedRewards(): List<RewardItem>
    suspend fun markRewardsSynced(ids: List<String>)
    suspend fun mergeRewardsFromSync(items: List<RewardItem>)
}

interface WordbookRepository {
    fun observeWords(): Flow<List<WordbookItem>>
    fun observeDueCount(): Flow<Int>
    suspend fun getDueWords(now: Long = System.currentTimeMillis()): List<WordbookItem>
    suspend fun getWordbookItem(word: String): WordbookItem?
    suspend fun addWord(
        entry: LexiconEntry,
        exampleSentence: String?,
        exampleTranslation: String?,
        sourceLessonId: String?,
        context: WordContext? = null
    ): Boolean
    suspend fun removeWord(word: String)
    suspend fun updateWordContextMedia(
        word: String,
        imagePath: String? = null,
        audioPath: String? = null
    )
    suspend fun review(word: String, correct: Boolean): WordbookItem?
    suspend fun lookup(surface: String): LexiconEntry?
    suspend fun getAllItems(): List<WordbookItem>
    suspend fun mergeFromSync(items: List<WordbookItem>)
}
