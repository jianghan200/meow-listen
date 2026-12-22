package com.android.musicplayer.learning.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        LessonEntity::class,
        SegmentEntity::class,
        SegmentProgressEntity::class,
        LessonProgressEntity::class,
        WordStateEntity::class,
        RewardEntity::class,
        LearningSessionEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class LearningDatabase : RoomDatabase() {
    abstract val lessonDao: LessonDao
    abstract val segmentDao: SegmentDao
    abstract val lessonProgressDao: LessonProgressDao
    abstract val segmentProgressDao: SegmentProgressDao
    abstract val wordDao: WordDao
    abstract val rewardDao: RewardDao
    abstract val learningSessionDao: LearningSessionDao

    companion object {
        const val DB_NAME = "VideoLearningApp.db"
    }
}

/**
 * Adds word-context snapshot columns while preserving existing lessons, words and rewards.
 * The v1 table already has all previous columns, so plain ALTER TABLE is sufficient.
 */
val LEARNING_MIGRATION_1_2 = androidx.room.migration.Migration(1, 2) { db ->
    db.execSQL("ALTER TABLE learning_words ADD COLUMN sourceLessonTitle TEXT")
    db.execSQL("ALTER TABLE learning_words ADD COLUMN sourceStartMs INTEGER")
    db.execSQL("ALTER TABLE learning_words ADD COLUMN sourceEndMs INTEGER")
    db.execSQL("ALTER TABLE learning_words ADD COLUMN contextImagePath TEXT")
    db.execSQL("ALTER TABLE learning_words ADD COLUMN contextAudioPath TEXT")
}
