package com.android.musicplayer.learning.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "learning_lessons",
    indices = [Index(value = ["createdAt"])]
)
data class LessonEntity(
    @PrimaryKey val id: String,
    val title: String,
    val videoUri: String,
    val videoDisplayName: String? = null,
    val videoMimeType: String? = null,
    val videoDurationMs: Long = 0L,
    val thumbnailPath: String? = null,
    /** NONE | SRT | VTT | AI */
    val subtitleSource: String,
    /** READY | NEEDS_SUBTITLE */
    val status: String,
    val sourceType: String = "LOCAL",
    val remoteFsId: Long? = null,
    val remotePath: String? = null,
    /** Non-null when the video came from an imported video folder. */
    val folderKey: String? = null,
    val folderName: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "learning_segments",
    foreignKeys = [
        ForeignKey(
            entity = LessonEntity::class,
            parentColumns = ["id"],
            childColumns = ["lessonId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["lessonId"]),
        Index(value = ["lessonId", "position"], unique = true)
    ]
)
data class SegmentEntity(
    @PrimaryKey val id: String,
    val lessonId: String,
    val position: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null,
    /** JSON array of SubtitleCue. */
    val cuesJson: String,
    /** JSON array of lemma strings. */
    val keywordsJson: String,
    val phrase: String? = null,
    /** JSON array of QuizQuestion; null means "generate lazily". */
    val quizJson: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "learning_segment_progress",
    foreignKeys = [
        ForeignKey(
            entity = SegmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["lessonId"])]
)
data class SegmentProgressEntity(
    @PrimaryKey val segmentId: String,
    val lessonId: String,
    val completed: Boolean = false,
    val quizAttempts: Int = 0,
    val firstTryCorrect: Int = 0,
    val totalQuestions: Int = 0,
    val lastPositionMs: Long = 0L,
    val recordingPath: String? = null,
    val pronunciationScore: Int? = null,
    val pronunciationStars: Int? = null,
    val completedAt: Long? = null,
    val updatedAt: Long
)

@Entity(
    tableName = "learning_lesson_progress",
    foreignKeys = [
        ForeignKey(
            entity = LessonEntity::class,
            parentColumns = ["id"],
            childColumns = ["lessonId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LessonProgressEntity(
    @PrimaryKey val lessonId: String,
    val unlocked: Boolean = false,
    val unlockedSegmentCount: Int = 0,
    val currentSegmentIndex: Int = 0,
    /** Last continuous playback position, used to resume an episode where the child left off. */
    val lastPositionMs: Long = 0L,
    val episodeQuizPassed: Boolean = false,
    val completed: Boolean = false,
    val stars: Int = 0,
    val bestEpisodeScore: Int = 0,
    val lastOpenedAt: Long? = null,
    val completedAt: Long? = null,
    val updatedAt: Long
)

@Entity(
    tableName = "learning_words",
    indices = [
        Index(value = ["dueAt"]),
        Index(value = ["updatedAt"]),
        Index(value = ["deletedAt"])
    ]
)
data class WordStateEntity(
    @PrimaryKey val word: String,
    val phonetic: String? = null,
    val meaningZh: String,
    val emoji: String? = null,
    val partOfSpeech: String? = null,
    val level: Int = 3,
    val exampleSentence: String? = null,
    val exampleTranslation: String? = null,
    val sourceLessonId: String? = null,
    val sourceLessonTitle: String? = null,
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
    /** Local frame captured at the moment the word was collected. */
    val contextImagePath: String? = null,
    /** Local audio clip of the sentence the word came from. */
    val contextAudioPath: String? = null,
    val addedAt: Long,
    val lastReviewedAt: Long? = null,
    val dueAt: Long,
    val intervalDays: Int = 0,
    val repetitions: Int = 0,
    val easeFactor: Double = 2.3,
    val mastery: Int = 0,
    /** NEW | LEARNING | REVIEW | MASTERED */
    val learningState: String = "NEW",
    val correctCount: Int = 0,
    val wrongCount: Int = 0,
    /** Non-null means removed from the active wordbook; retained for sync tombstones. */
    val deletedAt: Long? = null,
    val updatedAt: Long
)

@Entity(
    tableName = "learning_rewards",
    indices = [Index(value = ["createdAt"]), Index(value = ["synced"])]
)
data class RewardEntity(
    @PrimaryKey val id: String,
    /** STAR | BADGE */
    val type: String,
    val badgeId: String? = null,
    val title: String,
    val detail: String? = null,
    val stars: Int = 0,
    val lessonId: String? = null,
    val createdAt: Long,
    val synced: Boolean = false
)

@Entity(
    tableName = "learning_sessions",
    indices = [Index(value = ["startedAt"])]
)
data class LearningSessionEntity(
    @PrimaryKey val id: String,
    val lessonId: String? = null,
    val startedAt: Long,
    val endedAt: Long? = null,
    val activeMillis: Long = 0L,
    val segmentsCompleted: Int = 0,
    val wordsReviewed: Int = 0,
    val starsEarned: Int = 0
)
