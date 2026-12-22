package com.android.musicplayer.learning.data.repository

import com.android.musicplayer.learning.data.local.WordDao
import com.android.musicplayer.learning.data.local.WordStateEntity
import com.android.musicplayer.learning.domain.Lexicon
import com.android.musicplayer.learning.domain.SrsScheduler
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.WordContext
import com.android.musicplayer.learning.model.WordLearningState
import com.android.musicplayer.learning.model.WordbookItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class WordbookRepositoryImpl(
    private val wordDao: WordDao,
    private val lexicon: Lexicon,
    private val clock: () -> Long = System::currentTimeMillis
) : WordbookRepository {

    override fun observeWords(): Flow<List<WordbookItem>> =
        wordDao.observeActive().map { list -> list.map { it.toItem() } }

    override fun observeDueCount(): Flow<Int> =
        wordDao.observeActive().map { list ->
            val now = clock()
            list.count { it.dueAt <= now }
        }

    override suspend fun getDueWords(now: Long): List<WordbookItem> =
        withContext(Dispatchers.IO) {
            wordDao.getDue(now).map { it.toItem() }
        }

    override suspend fun getWordbookItem(word: String): WordbookItem? =
        withContext(Dispatchers.IO) {
            wordDao.get(word)?.toItem()?.takeIf { it.deletedAt == null }
        }

    override suspend fun addWord(
        entry: LexiconEntry,
        exampleSentence: String?,
        exampleTranslation: String?,
        sourceLessonId: String?,
        context: WordContext?
    ): Boolean = withContext(Dispatchers.IO) {
        val now = clock()
        val existing = wordDao.get(entry.word)
        if (existing != null && existing.deletedAt == null) {
            return@withContext false
        }
        val initial = SrsScheduler.initial(now)
        val entity = WordStateEntity(
            word = entry.word,
            phonetic = entry.phonetic,
            meaningZh = entry.meaningZh,
            emoji = entry.emoji,
            partOfSpeech = entry.partOfSpeech,
            level = entry.level,
            exampleSentence = exampleSentence ?: existing?.exampleSentence,
            exampleTranslation = exampleTranslation ?: existing?.exampleTranslation,
            sourceLessonId = context?.lessonId ?: sourceLessonId ?: existing?.sourceLessonId,
            sourceLessonTitle = context?.lessonTitle ?: existing?.sourceLessonTitle,
            sourceStartMs = context?.startMs ?: existing?.sourceStartMs,
            sourceEndMs = context?.endMs ?: existing?.sourceEndMs,
            contextImagePath = context?.imagePath ?: existing?.contextImagePath,
            contextAudioPath = context?.audioPath ?: existing?.contextAudioPath,
            addedAt = existing?.addedAt ?: now,
            lastReviewedAt = null,
            dueAt = initial.dueAt,
            intervalDays = initial.state.intervalDays,
            repetitions = initial.state.repetitions,
            easeFactor = initial.state.easeFactor,
            mastery = initial.state.mastery,
            learningState = initial.state.state.name,
            correctCount = 0,
            wrongCount = 0,
            deletedAt = null,
            updatedAt = now
        )
        wordDao.upsert(entity)
        true
    }

    override suspend fun removeWord(word: String) = withContext(Dispatchers.IO) {
        wordDao.markDeleted(word, clock())
    }

    override suspend fun updateWordContextMedia(
        word: String,
        imagePath: String?,
        audioPath: String?
    ) = withContext(Dispatchers.IO) {
        if (imagePath == null && audioPath == null) return@withContext
        val current = wordDao.get(word) ?: return@withContext
        if (current.deletedAt != null) return@withContext
        wordDao.upsert(
            current.copy(
                contextImagePath = imagePath ?: current.contextImagePath,
                contextAudioPath = audioPath ?: current.contextAudioPath
            )
        )
    }

    override suspend fun review(word: String, correct: Boolean): WordbookItem? =
        withContext(Dispatchers.IO) {
            val current = wordDao.get(word) ?: return@withContext null
            if (current.deletedAt != null) return@withContext null
            val now = clock()
            val result = SrsScheduler.review(
                com.android.musicplayer.learning.model.SrsState(
                    repetitions = current.repetitions,
                    intervalDays = current.intervalDays,
                    easeFactor = current.easeFactor,
                    mastery = current.mastery,
                    state = runCatching { WordLearningState.valueOf(current.learningState) }
                        .getOrDefault(WordLearningState.NEW)
                ),
                correct = correct,
                now = now
            )
            val updated = current.copy(
                repetitions = result.state.repetitions,
                intervalDays = result.state.intervalDays,
                easeFactor = result.state.easeFactor,
                mastery = result.state.mastery,
                learningState = result.state.state.name,
                lastReviewedAt = now,
                dueAt = result.dueAt,
                correctCount = current.correctCount + if (correct) 1 else 0,
                wrongCount = current.wrongCount + if (correct) 0 else 1,
                updatedAt = now
            )
            wordDao.upsert(updated)
            updated.toItem()
        }

    override suspend fun lookup(surface: String): LexiconEntry? = withContext(Dispatchers.IO) {
        lexicon.lookup(surface)
    }

    override suspend fun getAllItems(): List<WordbookItem> = withContext(Dispatchers.IO) {
        wordDao.getAllForSync().map { it.toItem() }
    }

    override suspend fun mergeFromSync(items: List<WordbookItem>) = withContext(Dispatchers.IO) {
        for (item in items) {
            val existing = wordDao.get(item.word)
            if (existing != null && existing.updatedAt >= item.updatedAt) continue
            val merged = item.toEntity()
            // Local media snapshots never travel through cloud sync; keep existing local
            // files when merging a remote word update.
            wordDao.upsert(
                if (existing != null) {
                    merged.copy(
                        contextImagePath = merged.contextImagePath ?: existing.contextImagePath,
                        contextAudioPath = merged.contextAudioPath ?: existing.contextAudioPath
                    )
                } else {
                    merged
                }
            )
        }
    }

    private fun WordStateEntity.toItem(): WordbookItem = WordbookItem(
        word = word,
        meaningZh = meaningZh,
        phonetic = phonetic,
        emoji = emoji,
        partOfSpeech = partOfSpeech,
        level = level,
        exampleSentence = exampleSentence,
        exampleTranslation = exampleTranslation,
        addedAt = addedAt,
        dueAt = dueAt,
        mastery = mastery,
        learningState = runCatching { WordLearningState.valueOf(learningState) }
            .getOrDefault(WordLearningState.NEW),
        correctCount = correctCount,
        wrongCount = wrongCount,
        sourceLessonId = sourceLessonId,
        sourceLessonTitle = sourceLessonTitle,
        sourceStartMs = sourceStartMs,
        sourceEndMs = sourceEndMs,
        contextImagePath = contextImagePath,
        contextAudioPath = contextAudioPath,
        lastReviewedAt = lastReviewedAt,
        intervalDays = intervalDays,
        repetitions = repetitions,
        easeFactor = easeFactor,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun WordbookItem.toEntity(): WordStateEntity = WordStateEntity(
        word = word,
        phonetic = phonetic,
        meaningZh = meaningZh,
        emoji = emoji,
        partOfSpeech = partOfSpeech,
        level = level,
        exampleSentence = exampleSentence,
        exampleTranslation = exampleTranslation,
        sourceLessonId = sourceLessonId,
        sourceLessonTitle = sourceLessonTitle,
        sourceStartMs = sourceStartMs,
        sourceEndMs = sourceEndMs,
        contextImagePath = contextImagePath,
        contextAudioPath = contextAudioPath,
        addedAt = addedAt,
        lastReviewedAt = lastReviewedAt,
        dueAt = dueAt,
        intervalDays = intervalDays,
        repetitions = repetitions,
        easeFactor = easeFactor,
        mastery = mastery,
        learningState = learningState.name,
        correctCount = correctCount,
        wrongCount = wrongCount,
        deletedAt = deletedAt,
        updatedAt = updatedAt
    )
}
