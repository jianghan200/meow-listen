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
    version = 1,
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
