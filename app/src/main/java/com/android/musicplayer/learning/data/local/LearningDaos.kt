package com.android.musicplayer.learning.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface LessonDao {
    @Query("SELECT * FROM learning_lessons ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<LessonEntity>>

    @Query("SELECT * FROM learning_lessons ORDER BY createdAt ASC")
    suspend fun getAll(): List<LessonEntity>

    @Query("SELECT * FROM learning_lessons WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LessonEntity?

    @Query("SELECT * FROM learning_lessons WHERE videoUri = :videoUri ORDER BY createdAt ASC LIMIT 1")
    suspend fun getByVideoUri(videoUri: String): LessonEntity?

    @Query("SELECT * FROM learning_lessons WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<LessonEntity?>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(lesson: LessonEntity)

    @Update
    suspend fun update(lesson: LessonEntity)

    @Delete
    suspend fun delete(lesson: LessonEntity)

    @Query("DELETE FROM learning_lessons WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM learning_lessons")
    suspend fun count(): Int

    @Query("SELECT * FROM learning_lessons ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatest(): LessonEntity?

}

data class LessonCount(val lessonId: String, val total: Int)

@Dao
interface SegmentDao {
    @Query("SELECT lessonId, COUNT(*) AS total FROM learning_segments GROUP BY lessonId")
    fun observeCounts(): Flow<List<LessonCount>>

    @Query("SELECT * FROM learning_segments WHERE lessonId = :lessonId ORDER BY position ASC")
    suspend fun getForLesson(lessonId: String): List<SegmentEntity>

    @Query("SELECT * FROM learning_segments WHERE lessonId = :lessonId ORDER BY position ASC")
    fun observeForLesson(lessonId: String): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM learning_segments ORDER BY lessonId ASC, position ASC")
    fun observeAll(): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM learning_segments WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SegmentEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(segments: List<SegmentEntity>)

    @Query("DELETE FROM learning_segments WHERE lessonId = :lessonId")
    suspend fun deleteForLesson(lessonId: String)

    @Update
    suspend fun update(segment: SegmentEntity)

    @Query("UPDATE learning_segments SET quizJson = :quizJson, updatedAt = :now WHERE id = :segmentId")
    suspend fun updateQuiz(segmentId: String, quizJson: String, now: Long)
}

@Dao
interface LessonProgressDao {
    @Query("SELECT * FROM learning_lesson_progress WHERE lessonId = :lessonId LIMIT 1")
    suspend fun get(lessonId: String): LessonProgressEntity?

    @Query("SELECT * FROM learning_lesson_progress WHERE lessonId = :lessonId LIMIT 1")
    fun observe(lessonId: String): Flow<LessonProgressEntity?>

    @Query("SELECT * FROM learning_lesson_progress")
    fun observeAll(): Flow<List<LessonProgressEntity>>

    @Query("SELECT * FROM learning_lesson_progress WHERE lessonId IN (:lessonIds)")
    suspend fun getForLessons(lessonIds: List<String>): List<LessonProgressEntity>

    @Query("SELECT * FROM learning_lesson_progress")
    suspend fun getAll(): List<LessonProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: LessonProgressEntity)

    @Query("UPDATE learning_lesson_progress SET currentSegmentIndex = :index, updatedAt = :now WHERE lessonId = :lessonId")
    suspend fun updateCurrentSegment(lessonId: String, index: Int, now: Long)

    @Query("UPDATE learning_lesson_progress SET lastPositionMs = :positionMs, updatedAt = :now WHERE lessonId = :lessonId")
    suspend fun updateLastPosition(lessonId: String, positionMs: Long, now: Long)

    @Query("UPDATE learning_lesson_progress SET lastOpenedAt = :now, updatedAt = :now WHERE lessonId = :lessonId")
    suspend fun touchOpened(lessonId: String, now: Long)
}

@Dao
interface SegmentProgressDao {
    @Query("SELECT lessonId, COUNT(*) AS total FROM learning_segment_progress WHERE completed = 1 GROUP BY lessonId")
    fun observeCompletedCounts(): Flow<List<LessonCount>>

    @Query("SELECT * FROM learning_segment_progress WHERE segmentId = :segmentId LIMIT 1")
    suspend fun get(segmentId: String): SegmentProgressEntity?

    @Query("SELECT * FROM learning_segment_progress WHERE lessonId = :lessonId")
    suspend fun getForLesson(lessonId: String): List<SegmentProgressEntity>

    @Query("SELECT * FROM learning_segment_progress WHERE lessonId = :lessonId")
    fun observeForLesson(lessonId: String): Flow<List<SegmentProgressEntity>>

    @Query("SELECT * FROM learning_segment_progress")
    fun observeAll(): Flow<List<SegmentProgressEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: SegmentProgressEntity)

    @Query("SELECT COUNT(*) FROM learning_segment_progress WHERE lessonId = :lessonId AND completed = 1")
    suspend fun completedCount(lessonId: String): Int

    @Query("SELECT COUNT(*) FROM learning_segment_progress WHERE completed = 1")
    suspend fun countCompletedAll(): Int
}

@Dao
interface WordDao {
    @Query("SELECT * FROM learning_words WHERE deletedAt IS NULL ORDER BY addedAt DESC")
    fun observeActive(): Flow<List<WordStateEntity>>

    @Query("SELECT * FROM learning_words WHERE deletedAt IS NULL ORDER BY addedAt DESC")
    suspend fun getActive(): List<WordStateEntity>

    @Query("SELECT * FROM learning_words WHERE deletedAt IS NULL AND dueAt <= :now ORDER BY dueAt ASC, addedAt ASC")
    suspend fun getDue(now: Long): List<WordStateEntity>

    @Query("SELECT COUNT(*) FROM learning_words WHERE deletedAt IS NULL AND dueAt <= :now")
    fun observeDueCount(now: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM learning_words WHERE deletedAt IS NULL")
    fun observeActiveCount(): Flow<Int>

    @Query("SELECT * FROM learning_words WHERE word = :word LIMIT 1")
    suspend fun get(word: String): WordStateEntity?

    @Query("SELECT COUNT(*) FROM learning_words WHERE deletedAt IS NULL AND mastery >= 90")
    suspend fun countMastered(): Int

    @Query("SELECT * FROM learning_words ORDER BY updatedAt ASC")
    suspend fun getAllForSync(): List<WordStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(word: WordStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(words: List<WordStateEntity>)

    @Query("UPDATE learning_words SET deletedAt = :now, updatedAt = :now WHERE word = :word")
    suspend fun markDeleted(word: String, now: Long)
}

@Dao
interface RewardDao {
    @Query("SELECT * FROM learning_rewards ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RewardEntity>>

    @Query("SELECT * FROM learning_rewards ORDER BY createdAt DESC")
    suspend fun getAll(): List<RewardEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rewards: List<RewardEntity>): List<Long>

    @Query("SELECT COALESCE(SUM(stars), 0) FROM learning_rewards")
    suspend fun totalStars(): Int

    @Query("SELECT COALESCE(SUM(stars), 0) FROM learning_rewards WHERE stars > 0")
    suspend fun earnedStars(): Int

    @Query("SELECT COALESCE(SUM(stars), 0) FROM learning_rewards")
    fun observeTotalStars(): Flow<Int>

    @Query("SELECT COUNT(*) FROM learning_rewards WHERE type = 'BADGE'")
    suspend fun badgeCount(): Int

    @Query("UPDATE learning_rewards SET synced = 1 WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>)

    @Query("SELECT * FROM learning_rewards WHERE synced = 0")
    suspend fun getUnsynced(): List<RewardEntity>

    @Query("SELECT * FROM learning_rewards WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): RewardEntity?

    @Query("SELECT COUNT(*) FROM learning_rewards WHERE type = 'BADGE' AND badgeId = :badgeId")
    suspend fun badgeCountOf(badgeId: String): Int

    @Query("DELETE FROM learning_rewards WHERE lessonId = :lessonId")
    suspend fun deleteForLesson(lessonId: String)
}

@Dao
interface LearningSessionDao {
    @Query("SELECT * FROM learning_sessions ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<LearningSessionEntity>>

    @Query("SELECT * FROM learning_sessions ORDER BY startedAt DESC")
    suspend fun getAll(): List<LearningSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: LearningSessionEntity)

    @Query("SELECT * FROM learning_sessions WHERE id = :id LIMIT 1")
    suspend fun get(id: String): LearningSessionEntity?

    @Query("SELECT * FROM learning_sessions WHERE startedAt >= :from ORDER BY startedAt ASC")
    suspend fun getSince(from: Long): List<LearningSessionEntity>

    @Query("DELETE FROM learning_sessions WHERE startedAt < :before")
    suspend fun deleteOlderThan(before: Long)
}
