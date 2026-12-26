package com.android.musicplayer.learning.model

import kotlin.jvm.Transient

object LessonStatus {
    const val READY = "READY"
    const val NEEDS_SUBTITLE = "NEEDS_SUBTITLE"
}

object SubtitleSource {
    const val NONE = "NONE"
    const val SRT = "SRT"
    const val VTT = "VTT"
    const val AI = "AI"
}

object LessonSource {
    const val LOCAL = "LOCAL"
    const val BAIDU = "BAIDU"
}

data class LessonSummary(
    val id: String,
    val title: String,
    val videoUri: String,
    val thumbnailPath: String?,
    val status: String,
    val subtitleSource: String,
    val segmentCount: Int,
    val unlocked: Boolean,
    val unlockedSegmentCount: Int,
    val completed: Boolean,
    val stars: Int,
    val completedSegments: Int,
    val currentSegmentIndex: Int,
    val videoDurationMs: Long,
    val createdAt: Long,
    val lastOpenedAt: Long?,
    val sourceType: String = LessonSource.LOCAL,
    val folderKey: String? = null,
    val folderName: String? = null,
    /** Saved continuous playback position (ms) for resume. */
    val lastPositionMs: Long = 0L
) {
    val isCloud: Boolean get() = sourceType == LessonSource.BAIDU
}

data class SegmentContent(
    val id: String,
    val position: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String?,
    val cues: List<SubtitleCue>,
    val keywords: List<LexiconEntry>,
    val phrase: String?,
    val quiz: List<QuizQuestion>,
    val completed: Boolean,
    val quizPassed: Boolean,
    val lastPositionMs: Long,
    val recordingPath: String?,
    val pronunciationScore: Int?,
    val pronunciationStars: Int?,
    val firstTryCorrect: Int,
    val totalQuestions: Int
)

/**
 * Snapshot captured when a word is added from a lesson: local frame/audio files and
 * the source lesson/timestamp so the wordbook can later jump back to the scene.
 */
data class WordContext(
    val lessonId: String? = null,
    val lessonTitle: String? = null,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val imagePath: String? = null,
    val audioPath: String? = null
)

data class LessonDetail(
    val summary: LessonSummary,
    val segments: List<SegmentContent>,
    val unlockedSegmentCount: Int,
    val episodeQuizPassed: Boolean,
    val bestEpisodeScore: Int
)

data class WordbookItem(
    val word: String,
    val meaningZh: String,
    val phonetic: String?,
    val emoji: String?,
    val partOfSpeech: String?,
    val level: Int,
    val exampleSentence: String?,
    val exampleTranslation: String?,
    val addedAt: Long,
    val dueAt: Long,
    val mastery: Int,
    val learningState: WordLearningState,
    val correctCount: Int,
    val wrongCount: Int,
    val sourceLessonId: String?,
    val sourceLessonTitle: String? = null,
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
    /** Local snapshot frame; intentionally excluded from cloud sync. */
    @Transient val contextImagePath: String? = null,
    /** Local sentence audio clip; intentionally excluded from cloud sync. */
    @Transient val contextAudioPath: String? = null,
    val lastReviewedAt: Long?,
    val intervalDays: Int,
    val repetitions: Int,
    val easeFactor: Double,
    val updatedAt: Long,
    val deletedAt: Long?
) {
    val due: Boolean get() = dueAt <= System.currentTimeMillis()
}

data class RewardItem(
    val id: String,
    val type: String,
    val badgeId: String?,
    val title: String,
    val detail: String?,
    val stars: Int,
    val lessonId: String?,
    val createdAt: Long
)

data class LearningReport(
    val totalActiveMillis: Long,
    val sessions: Int,
    val segmentsCompleted: Int,
    val stars: Int,
    val wordsAdded: Int,
    val wordsMastered: Int,
    val activeDays: Int,
    val dueWords: Int,
    val streakDays: Int
)
