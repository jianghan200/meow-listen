package com.android.musicplayer.learning.data.repository

import androidx.room.withTransaction
import com.android.musicplayer.learning.data.local.LearningDatabase
import com.android.musicplayer.learning.data.local.LearningSessionDao
import com.android.musicplayer.learning.data.local.LearningSessionEntity
import com.android.musicplayer.learning.data.local.LessonDao
import com.android.musicplayer.learning.data.local.LessonEntity
import com.android.musicplayer.learning.data.local.LessonProgressDao
import com.android.musicplayer.learning.data.local.LessonProgressEntity
import com.android.musicplayer.learning.data.local.RewardDao
import com.android.musicplayer.learning.data.local.RewardEntity
import com.android.musicplayer.learning.data.local.SegmentDao
import com.android.musicplayer.learning.data.local.SegmentEntity
import com.android.musicplayer.learning.data.local.SegmentProgressDao
import com.android.musicplayer.learning.data.local.SegmentProgressEntity
import com.android.musicplayer.learning.data.local.WordDao
import com.android.musicplayer.learning.domain.KeywordExtractor
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.Lexicon
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.PhrasePatternExtractor
import com.android.musicplayer.learning.domain.QuizGenerator
import com.android.musicplayer.learning.domain.StarRules
import com.android.musicplayer.learning.domain.SubtitleSegmenter
import com.android.musicplayer.learning.model.LearningReport
import com.android.musicplayer.learning.model.LessonDetail
import com.android.musicplayer.learning.model.LessonSource
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestion
import com.android.musicplayer.learning.model.RewardItem
import com.android.musicplayer.learning.model.SegmentContent
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleSource
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max

class LessonRepositoryImpl(
    private val db: LearningDatabase,
    private val lessonDao: LessonDao,
    private val segmentDao: SegmentDao,
    private val lessonProgressDao: LessonProgressDao,
    private val segmentProgressDao: SegmentProgressDao,
    private val rewardDao: RewardDao,
    private val sessionDao: LearningSessionDao,
    private val wordDao: WordDao,
    private val lexicon: Lexicon,
    private val gson: Gson = Gson(),
    private val clock: () -> Long = System::currentTimeMillis
) : LessonRepository {

    private val cueListType = object : TypeToken<List<SubtitleCue>>() {}.type
    private val stringListType = object : TypeToken<List<String>>() {}.type
    private val quizListType = object : TypeToken<List<QuizQuestion>>() {}.type

    override fun observeSummaries(): Flow<List<LessonSummary>> = combine(
        lessonDao.observeAll(),
        lessonProgressDao.observeAll(),
        // A library row needs counts only. Never materialize subtitle/quiz JSON for the shelf.
        segmentDao.observeCounts(),
        segmentProgressDao.observeCompletedCounts()
    ) { lessons, progresses, segments, segmentProgress ->
        val progressById = progresses.associateBy { it.lessonId }
        val segmentCounts = segments.associate { it.lessonId to it.total }
        val completedCounts = segmentProgress.associate { it.lessonId to it.total }
        lessons.map { lesson ->
            buildSummary(
                lesson = lesson,
                progress = progressById[lesson.id],
                segmentCount = segmentCounts[lesson.id] ?: 0,
                completedSegments = completedCounts[lesson.id] ?: 0
            )
        }
    }

    override suspend fun getLessonDetail(lessonId: String): LessonDetail? = withContext(Dispatchers.IO) {
        val lesson = lessonDao.getById(lessonId) ?: return@withContext null
        var progress = lessonProgressDao.get(lessonId)
        val segments = segmentDao.getForLesson(lessonId)
        // Playback is now one continuous video timeline, so every segment of an
        // unlocked lesson is available for optional quizzes. Normalize older
        // rows that still carried the sequential segment unlock count.
        if (progress != null && progress.unlocked && segments.isNotEmpty() &&
            progress.unlockedSegmentCount != segments.size
        ) {
            val normalized = progress.copy(unlockedSegmentCount = segments.size, updatedAt = clock())
            lessonProgressDao.upsert(normalized)
            progress = normalized
        }
        val segmentProgress = segmentProgressDao.getForLesson(lessonId).associateBy { it.segmentId }
        val segmentUpdates = ArrayList<SegmentEntity>()
        val contents = segments.map { stored ->
            val rawCues = parseCues(stored.cuesJson)
            val cleanCues = SubtitleSegmenter.normalizeCues(rawCues)
            val cuesRepaired = cleanCues != rawCues
            val cleanText = if (cuesRepaired) SubtitleSegmenter.composeText(cleanCues) else stored.text
            val cleanTranslation =
                if (cuesRepaired) SubtitleSegmenter.composeTranslation(cleanCues) else stored.translation
            var updatedEntity: SegmentEntity? = if (cuesRepaired) {
                // Repair legacy rows imported before duplicate ASR cues were collapsed.
                // The stale quiz was built from the repeated text, so drop it and rebuild.
                stored.copy(
                    text = cleanText,
                    translation = cleanTranslation,
                    cuesJson = gson.toJson(cleanCues),
                    quizJson = null,
                    updatedAt = clock()
                )
            } else {
                null
            }
            val entity = updatedEntity ?: stored
            val keywords = parseKeywords(entity.keywordsJson)
            var quiz = parseQuiz(entity.quizJson)
            if (quiz.isEmpty() && keywords.isNotEmpty()) {
                val preferred = when (entity.position % 3) {
                    0 -> com.android.musicplayer.learning.model.QuizQuestionType.SENTENCE_BLANK
                    1 -> com.android.musicplayer.learning.model.QuizQuestionType.WORD_MEANING
                    else -> com.android.musicplayer.learning.model.QuizQuestionType.MEANING_TO_WORD
                }
                quiz = QuizGenerator.forSegment(
                    seedKey = "$lessonId:${entity.position}",
                    text = entity.text,
                    translation = entity.translation,
                    keywords = keywords,
                    lexicon = lexicon,
                    maxQuestions = 1,
                    preferredType = preferred
                )
                if (quiz.isNotEmpty()) {
                    updatedEntity = entity.copy(
                        quizJson = gson.toJson(quiz),
                        updatedAt = clock()
                    )
                }
            }
            updatedEntity?.let(segmentUpdates::add)
            val sp = segmentProgress[entity.id]
            SegmentContent(
                id = entity.id,
                position = entity.position,
                startMs = entity.startMs,
                endMs = entity.endMs,
                text = entity.text,
                translation = entity.translation,
                cues = cleanCues,
                keywords = keywords,
                phrase = entity.phrase,
                quiz = quiz,
                completed = sp?.completed ?: false,
                quizPassed = sp?.completed ?: false,
                lastPositionMs = sp?.lastPositionMs ?: 0L,
                recordingPath = sp?.recordingPath,
                pronunciationScore = sp?.pronunciationScore,
                pronunciationStars = sp?.pronunciationStars,
                firstTryCorrect = sp?.firstTryCorrect ?: 0,
                totalQuestions = sp?.totalQuestions ?: 0
            )
        }
        for (updated in segmentUpdates) {
            segmentDao.update(updated)
        }
        val summary = buildSummary(
            lesson = lesson,
            progress = progress,
            segmentCount = segments.size,
            completedSegments = segmentProgress.values.count { it.completed }
        )
        LessonDetail(
            summary = summary,
            segments = contents,
            unlockedSegmentCount = progress?.unlockedSegmentCount ?: 0,
            episodeQuizPassed = progress?.episodeQuizPassed ?: false,
            bestEpisodeScore = progress?.bestEpisodeScore ?: 0
        )
    }

    override suspend fun getLessonSummary(lessonId: String): LessonSummary? = withContext(Dispatchers.IO) {
        val lesson = lessonDao.getById(lessonId) ?: return@withContext null
        val progress = lessonProgressDao.get(lessonId)
        val segments = segmentDao.getForLesson(lessonId)
        val completed = segmentProgressDao.getForLesson(lessonId).count { it.completed }
        buildSummary(
            lesson = lesson,
            progress = progress,
            segmentCount = segments.size,
            completedSegments = completed
        )
    }

    override suspend fun updateThumbnail(lessonId: String, thumbnailPath: String?) =
        withContext(Dispatchers.IO) {
            val lesson = lessonDao.getById(lessonId) ?: return@withContext
            if (lesson.thumbnailPath == thumbnailPath) return@withContext
            lessonDao.update(lesson.copy(thumbnailPath = thumbnailPath, updatedAt = clock()))
        }

    override suspend fun importLesson(input: LessonImportInput): String = withContext(Dispatchers.IO) {
        val now = clock()
        lessonDao.getByVideoUri(input.videoUri)?.let { existing ->
            // Re-importing the same video (for example importing an updated folder)
            // reuses the lesson so progress and stars are preserved.
            val updated = existing.copy(
                folderKey = input.folderKey ?: existing.folderKey,
                folderName = input.folderName ?: existing.folderName,
                updatedAt = now
            )
            if (updated != existing) lessonDao.update(updated)
            if (input.unlockImmediately) {
                val progress = lessonProgressDao.get(existing.id)
                if (progress != null && !progress.unlocked) {
                    val segmentCount = segmentDao.getForLesson(existing.id).size
                    lessonProgressDao.upsert(
                        progress.copy(
                            unlocked = true,
                            unlockedSegmentCount = maxOf(progress.unlockedSegmentCount, segmentCount),
                            updatedAt = now
                        )
                    )
                }
            }
            if (existing.status != LessonStatus.READY && input.cues.isNotEmpty()) {
                replaceSubtitle(existing.id, input.cues, input.subtitleSource)
            }
            return@withContext existing.id
        }
        val id = UUID.randomUUID().toString()
        val title = input.title.trim().take(120).ifBlank { "未命名动画" }
        val hasCues = input.cues.isNotEmpty()
        val previous = lessonDao.getAll()
        val seriesKey = seriesKeyOf(input.sourceType, input.videoUri, input.remotePath)
        // 逐级解锁按“系列”生效：同一文件夹/网盘目录里的动画按导入顺序解锁；
        // 不同的本地文件夹或网盘目录互不阻塞，避免孩子的其他系列被一集没看完的课程卡住。
        // 用户主动导入整个视频文件夹时，文件夹里的视频都直接可看。
        val sameSeries = previous.filter {
            seriesKeyOf(it.sourceType, it.videoUri, it.remotePath) == seriesKey
        }
        val completedIds = if (sameSeries.isEmpty()) {
            emptySet()
        } else {
            lessonProgressDao.getForLessons(sameSeries.map { it.id })
                .filter { it.completed }
                .map { it.lessonId }
                .toSet()
        }
        val canUnlock = input.unlockImmediately || sameSeries.all { it.id in completedIds }
        val segments = if (hasCues) buildSegments(id, input.cues, now) else emptyList()
        val subtitleSource = if (hasCues) input.subtitleSource else SubtitleSource.NONE
        val lesson = LessonEntity(
            id = id,
            title = title,
            videoUri = input.videoUri,
            videoDisplayName = input.videoDisplayName,
            videoMimeType = input.videoMimeType,
            videoDurationMs = input.videoDurationMs,
            thumbnailPath = input.thumbnailPath,
            subtitleSource = subtitleSource,
            status = if (hasCues) LessonStatus.READY else LessonStatus.NEEDS_SUBTITLE,
            sourceType = input.sourceType,
            remoteFsId = input.remoteFsId,
            remotePath = input.remotePath,
            folderKey = input.folderKey,
            folderName = input.folderName,
            createdAt = now,
            updatedAt = now
        )
        val progress = LessonProgressEntity(
            lessonId = id,
            unlocked = canUnlock,
            unlockedSegmentCount = if (canUnlock && segments.isNotEmpty()) segments.size else 0,
            currentSegmentIndex = 0,
            updatedAt = now
        )
        db.withTransaction {
            lessonDao.insert(lesson)
            if (segments.isNotEmpty()) segmentDao.insertAll(segments)
            lessonProgressDao.upsert(progress)
        }
        id
    }

    override suspend fun unlockLesson(lessonId: String) = withContext(Dispatchers.IO) {
        val progress = lessonProgressDao.get(lessonId) ?: return@withContext
        val segmentCount = segmentDao.getForLesson(lessonId).size
        if (progress.unlocked && progress.unlockedSegmentCount == segmentCount) return@withContext
        lessonProgressDao.upsert(
            progress.copy(
                unlocked = true,
                unlockedSegmentCount = maxOf(progress.unlockedSegmentCount, segmentCount),
                updatedAt = clock()
            )
        )
    }

    override suspend fun grantReward(
        id: String,
        type: String,
        title: String,
        detail: String?,
        stars: Int,
        lessonId: String?
    ): Boolean = withContext(Dispatchers.IO) {
        if (stars <= 0) return@withContext false
        val inserted = rewardDao.insertAll(
            listOf(
                RewardEntity(
                    id = id,
                    type = type,
                    title = title,
                    detail = detail,
                    stars = stars,
                    lessonId = lessonId,
                    createdAt = clock(),
                    synced = false
                )
            )
        )
        inserted.any { it != -1L }
    }

    override suspend fun spendStars(amount: Int, title: String, detail: String?): Boolean =
        withContext(Dispatchers.IO) {
            if (amount <= 0) return@withContext false
            var spent = false
            db.withTransaction {
                val balance = rewardDao.totalStars()
                if (balance < amount) return@withTransaction
                val inserted = rewardDao.insertAll(
                    listOf(
                        RewardEntity(
                            id = "spend:${UUID.randomUUID()}",
                            type = "SPEND",
                            title = title,
                            detail = detail,
                            stars = -amount,
                            createdAt = clock(),
                            synced = true
                        )
                    )
                )
                spent = inserted.any { it != -1L }
            }
            spent
        }

    override suspend fun unlockLessonWithStars(lessonId: String, cost: Int): Boolean =
        withContext(Dispatchers.IO) {
            if (cost <= 0) return@withContext false
            var unlocked = false
            db.withTransaction {
                val lesson = lessonDao.getById(lessonId) ?: return@withTransaction
                val progress = lessonProgressDao.get(lessonId) ?: return@withTransaction
                if (progress.unlocked) return@withTransaction
                if (rewardDao.totalStars() < cost) return@withTransaction
                val segmentCount = segmentDao.getForLesson(lessonId).size
                val inserted = rewardDao.insertAll(
                    listOf(
                        RewardEntity(
                            id = "unlock:$lessonId",
                            type = "SPEND",
                            title = "提前解锁《${lesson.title}》",
                            detail = "用 $cost 颗小星星提前解锁了这一集",
                            stars = -cost,
                            lessonId = lessonId,
                            createdAt = clock(),
                            synced = true
                        )
                    )
                )
                if (inserted.none { it != -1L }) return@withTransaction
                lessonProgressDao.upsert(
                    progress.copy(
                        unlocked = true,
                        unlockedSegmentCount = maxOf(progress.unlockedSegmentCount, segmentCount),
                        updatedAt = clock()
                    )
                )
                unlocked = true
            }
            unlocked
        }

    private fun seriesKeyOf(sourceType: String, videoUri: String, remotePath: String?): String {
        if (sourceType == LessonSource.BAIDU) {
            val path = remotePath?.replace('\\', '/')?.trimEnd('/').orEmpty()
            val parent = if (path.contains('/')) path.substringBeforeLast('/') else path
            return "baidu:$parent"
        }
        val uri = videoUri.trimEnd('/')
        val parent = uri.substringBeforeLast('/', "")
        return "local:$parent"
    }

    override suspend fun replaceSubtitle(lessonId: String, cues: List<SubtitleCue>, source: String) =
        withContext(Dispatchers.IO) {
            val now = clock()
            val lesson = lessonDao.getById(lessonId) ?: return@withContext
            val hasCues = cues.isNotEmpty()
            val segments = if (hasCues) buildSegments(lessonId, cues, now) else emptyList()
            val allLessons = lessonDao.getAll()
            val index = allLessons.indexOfFirst { it.id == lessonId }
            val existing = lessonProgressDao.get(lessonId)
            val allPreviousCompleted = index <= 0 ||
                allLessons.take(index.coerceAtLeast(0)).all {
                    lessonProgressDao.get(it.id)?.completed == true
                }
            val unlocked = existing?.unlocked == true || allPreviousCompleted
            db.withTransaction {
                segmentDao.deleteForLesson(lessonId)
                rewardDao.deleteForLesson(lessonId)
                if (segments.isNotEmpty()) segmentDao.insertAll(segments)
                lessonDao.update(
                    lesson.copy(
                        status = if (hasCues) LessonStatus.READY else LessonStatus.NEEDS_SUBTITLE,
                        subtitleSource = if (hasCues) source else SubtitleSource.NONE,
                        updatedAt = now
                    )
                )
                lessonProgressDao.upsert(
                    LessonProgressEntity(
                        lessonId = lessonId,
                        unlocked = unlocked,
                        unlockedSegmentCount = if (unlocked && segments.isNotEmpty()) segments.size else 0,
                        currentSegmentIndex = 0,
                        episodeQuizPassed = false,
                        completed = false,
                        stars = 0,
                        bestEpisodeScore = 0,
                        lastOpenedAt = existing?.lastOpenedAt,
                        completedAt = null,
                        updatedAt = now
                    )
                )
            }
        }

    override suspend fun renameLesson(lessonId: String, title: String) = withContext(Dispatchers.IO) {
        val lesson = lessonDao.getById(lessonId) ?: return@withContext
        val trimmed = title.trim().take(120)
        if (trimmed.isBlank()) return@withContext
        lessonDao.update(lesson.copy(title = trimmed, updatedAt = clock()))
    }

    override suspend fun deleteLesson(lessonId: String) = withContext(Dispatchers.IO) {
        val now = clock()
        db.withTransaction {
            rewardDao.deleteForLesson(lessonId)
            lessonDao.deleteById(lessonId)
            val remaining = lessonDao.getAll()
            val first = remaining.firstOrNull() ?: return@withTransaction
            val progress = lessonProgressDao.get(first.id)
            val segmentCount = segmentDao.getForLesson(first.id).size
            val base = progress ?: LessonProgressEntity(
                lessonId = first.id,
                unlocked = true,
                unlockedSegmentCount = if (segmentCount > 0) segmentCount else 0,
                currentSegmentIndex = 0,
                updatedAt = now
            )
            if (!base.unlocked) {
                lessonProgressDao.upsert(
                    base.copy(
                        unlocked = true,
                        unlockedSegmentCount = maxOf(base.unlockedSegmentCount, if (segmentCount > 0) segmentCount else 0),
                        updatedAt = now
                    )
                )
            }
        }
    }

    override suspend fun setCurrentSegment(lessonId: String, index: Int) = withContext(Dispatchers.IO) {
        val progress = lessonProgressDao.get(lessonId) ?: return@withContext
        if (index < 0 || index >= progress.unlockedSegmentCount) return@withContext
        lessonProgressDao.updateCurrentSegment(lessonId, index, clock())
    }

    override suspend fun savePlaybackPosition(lessonId: String, positionMs: Long) =
        withContext(Dispatchers.IO) {
            val progress = lessonProgressDao.get(lessonId) ?: return@withContext
            val safe = positionMs.coerceAtLeast(0L)
            if (progress.lastPositionMs == safe) return@withContext
            lessonProgressDao.updateLastPosition(lessonId, safe, clock())
        }

    override suspend fun getEpisodeQuiz(lessonId: String): List<QuizQuestion> = withContext(Dispatchers.IO) {
        val segments = segmentDao.getForLesson(lessonId)
        if (segments.isEmpty()) return@withContext emptyList()
        val words = LinkedHashSet<String>()
        segments.forEach { segment ->
            words.addAll(parseKeywordStrings(segment.keywordsJson))
        }
        var entries = words.mapNotNull { lexicon.lookup(it) }
        if (entries.isEmpty()) {
            val known = wordDao.getActive().map { it.word }.toSet()
            entries = KeywordExtractor.extract(
                segments.joinToString(" ") { it.text },
                lexicon,
                known,
                maxKeywords = 8
            )
        }
        QuizGenerator.forWords(
            "episode:$lessonId",
            entries,
            lexicon,
            maxQuestions = 5,
            mixedTypes = true
        )
    }

    override suspend fun completeSegment(
        lessonId: String,
        segmentId: String,
        firstTryCorrect: Int,
        totalQuestions: Int
    ): Boolean = withContext(Dispatchers.IO) {
        val now = clock()
        var newlyCompleted = false
        db.withTransaction {
            val segment = segmentDao.getById(segmentId) ?: return@withTransaction
            if (segment.lessonId != lessonId) return@withTransaction
            val segments = segmentDao.getForLesson(lessonId)
            val progress = lessonProgressDao.get(lessonId) ?: return@withTransaction
            if (segment.position >= progress.unlockedSegmentCount) return@withTransaction
            val previous = segmentProgressDao.get(segmentId)
            val alreadyCompleted = previous?.completed == true
            val correctFirstTry = firstTryCorrect.coerceIn(0, totalQuestions.coerceAtLeast(0))
            val safeTotal = totalQuestions.coerceAtLeast(0)
            val updatedSegmentProgress = SegmentProgressEntity(
                segmentId = segmentId,
                lessonId = lessonId,
                completed = true,
                quizAttempts = (previous?.quizAttempts ?: 0) + 1,
                firstTryCorrect = if (alreadyCompleted) previous?.firstTryCorrect ?: correctFirstTry else correctFirstTry,
                totalQuestions = if (alreadyCompleted) previous?.totalQuestions ?: safeTotal else safeTotal,
                lastPositionMs = previous?.lastPositionMs ?: 0L,
                recordingPath = previous?.recordingPath,
                pronunciationScore = previous?.pronunciationScore,
                pronunciationStars = previous?.pronunciationStars,
                completedAt = previous?.completedAt ?: now,
                updatedAt = now
            )
            segmentProgressDao.upsert(updatedSegmentProgress)
            if (!alreadyCompleted) {
                newlyCompleted = true
                val stars = StarRules.starsFor(correctFirstTry, safeTotal)
                val unlockedSegments = segments.size
                val nextIndex = if (segment.position + 1 < unlockedSegments) segment.position + 1 else segment.position
                lessonProgressDao.upsert(
                    progress.copy(
                        unlockedSegmentCount = unlockedSegments,
                        currentSegmentIndex = nextIndex,
                        stars = progress.stars + stars,
                        updatedAt = now
                    )
                )
                if (stars > 0) {
                    rewardDao.insertAll(
                        listOf(
                            RewardEntity(
                                id = "seg:$segmentId",
                                type = "STAR",
                                title = "完成第 ${segment.position + 1} 段",
                                detail = "答对 $correctFirstTry / $safeTotal",
                                stars = stars,
                                lessonId = lessonId,
                                createdAt = now
                            )
                        )
                    )
                }
            }
        }
        newlyCompleted
    }

    override suspend fun completeEpisode(
        lessonId: String,
        firstTryCorrect: Int,
        totalQuestions: Int
    ): Boolean = withContext(Dispatchers.IO) {
        val now = clock()
        var completed = false
        db.withTransaction {
            val lesson = lessonDao.getById(lessonId) ?: return@withTransaction
            val segments = segmentDao.getForLesson(lessonId)
            val progress = lessonProgressDao.get(lessonId) ?: return@withTransaction
            if (segments.isEmpty()) return@withTransaction
            if (segmentProgressDao.completedCount(lessonId) < segments.size) return@withTransaction
            if (progress.episodeQuizPassed) return@withTransaction
            val correct = firstTryCorrect.coerceIn(0, totalQuestions.coerceAtLeast(0))
            val total = totalQuestions.coerceAtLeast(0)
            val stars = StarRules.starsFor(correct, total)
            val newProgress = progress.copy(
                episodeQuizPassed = true,
                completed = true,
                lastPositionMs = 0L,
                completedAt = progress.completedAt ?: now,
                stars = progress.stars + stars,
                bestEpisodeScore = max(progress.bestEpisodeScore, correct),
                updatedAt = now
            )
            lessonProgressDao.upsert(newProgress)
            if (stars > 0) {
                rewardDao.insertAll(
                    listOf(
                        RewardEntity(
                            id = "episode:$lessonId",
                            type = "STAR",
                            title = "完成整集",
                            detail = lesson.title,
                            stars = stars,
                            lessonId = lessonId,
                            createdAt = now
                        )
                    )
                )
            }
            if (rewardDao.badgeCountOf(FIRST_EPISODE_BADGE) == 0) {
                rewardDao.insertAll(
                    listOf(
                        RewardEntity(
                            id = "badge:$FIRST_EPISODE_BADGE",
                            type = "BADGE",
                            badgeId = FIRST_EPISODE_BADGE,
                            title = "一集看完啦",
                            detail = "完成第一集动画学习",
                            stars = 0,
                            lessonId = lessonId,
                            createdAt = now
                        )
                    )
                )
            }
            // Unlock the next lesson in import order.
            val lessons = lessonDao.getAll()
            val index = lessons.indexOfFirst { it.id == lessonId }
            if (index >= 0 && index + 1 < lessons.size) {
                val next = lessons[index + 1]
                val nextProgress = lessonProgressDao.get(next.id)
                val nextSegmentCount = segmentDao.getForLesson(next.id).size
                if (nextProgress == null) {
                    lessonProgressDao.upsert(
                        LessonProgressEntity(
                            lessonId = next.id,
                            unlocked = true,
                            unlockedSegmentCount = if (nextSegmentCount > 0) nextSegmentCount else 0,
                            currentSegmentIndex = 0,
                            updatedAt = now
                        )
                    )
                } else if (!nextProgress.unlocked) {
                    lessonProgressDao.upsert(
                        nextProgress.copy(
                            unlocked = true,
                            unlockedSegmentCount = maxOf(
                                nextProgress.unlockedSegmentCount,
                                if (nextSegmentCount > 0) nextSegmentCount else 0
                            ),
                            updatedAt = now
                        )
                    )
                }
            }
            completed = true
        }
        completed
    }

    override fun observeRewards(): Flow<List<RewardItem>> =
        rewardDao.observeAll().map { rewards -> rewards.map { it.toRewardItem() } }

    override suspend fun getReport(): LearningReport = withContext(Dispatchers.IO) {
        val now = clock()
        val sessions = sessionDao.getAll().filter { it.activeMillis > 0 }
        val totalMillis = sessions.sumOf { it.activeMillis }
        val dayKeys = sessions.map { dayKey(it.startedAt) }.toSet()
        val activeWords = wordDao.getActive()
        LearningReport(
            totalActiveMillis = totalMillis,
            sessions = sessions.size,
            segmentsCompleted = segmentProgressDao.countCompletedAll(),
            stars = rewardDao.earnedStars(),
            wordsAdded = activeWords.size,
            wordsMastered = wordDao.countMastered(),
            activeDays = dayKeys.size,
            dueWords = activeWords.count { it.dueAt <= now },
            streakDays = streak(dayKeys, now)
        )
    }

    override suspend fun startSession(lessonId: String?): String = withContext(Dispatchers.IO) {
        val now = clock()
        val id = UUID.randomUUID().toString()
        sessionDao.upsert(
            LearningSessionEntity(
                id = id,
                lessonId = lessonId,
                startedAt = now,
                endedAt = null,
                activeMillis = 0L
            )
        )
        if (lessonId != null) lessonProgressDao.touchOpened(lessonId, now)
        id
    }

    override suspend fun endSession(sessionId: String, activeMillis: Long) =
        withContext(Dispatchers.IO) {
            val now = clock()
            val session = sessionDao.get(sessionId) ?: return@withContext
            sessionDao.upsert(
                session.copy(
                    endedAt = now,
                    activeMillis = activeMillis.coerceAtLeast(0L)
                )
            )
        }

    override suspend fun touchOpened(lessonId: String) = withContext(Dispatchers.IO) {
        lessonProgressDao.touchOpened(lessonId, clock())
    }

    override suspend fun saveRecording(segmentId: String, path: String?) = withContext(Dispatchers.IO) {
        val now = clock()
        val segment = segmentDao.getById(segmentId) ?: return@withContext
        val existing = segmentProgressDao.get(segmentId)
        segmentProgressDao.upsert(
            existing?.copy(recordingPath = path, updatedAt = now) ?: SegmentProgressEntity(
                segmentId = segmentId,
                lessonId = segment.lessonId,
                recordingPath = path,
                updatedAt = now
            )
        )
    }

    override suspend fun savePronunciation(segmentId: String, score: Int, stars: Int) =
        withContext(Dispatchers.IO) {
            val now = clock()
            val segment = segmentDao.getById(segmentId) ?: return@withContext
            val safeScore = score.coerceIn(0, 100)
            val safeStars = stars.coerceIn(0, 3)
            val existing = segmentProgressDao.get(segmentId)
            segmentProgressDao.upsert(
                existing?.copy(
                    pronunciationScore = safeScore,
                    pronunciationStars = safeStars,
                    updatedAt = now
                ) ?: SegmentProgressEntity(
                    segmentId = segmentId,
                    lessonId = segment.lessonId,
                    pronunciationScore = safeScore,
                    pronunciationStars = safeStars,
                    updatedAt = now
                )
            )
        }

    override suspend fun getAllRewards(): List<RewardItem> = withContext(Dispatchers.IO) {
        rewardDao.getAll().map { it.toRewardItem() }
    }

    override suspend fun getUnsyncedRewards(): List<RewardItem> = withContext(Dispatchers.IO) {
        rewardDao.getUnsynced().map { it.toRewardItem() }
    }

    override suspend fun markRewardsSynced(ids: List<String>) = withContext(Dispatchers.IO) {
        if (ids.isNotEmpty()) rewardDao.markSynced(ids)
    }

    override suspend fun mergeRewardsFromSync(items: List<RewardItem>) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        rewardDao.insertAll(
            items.map { reward ->
                RewardEntity(
                    id = reward.id,
                    type = reward.type,
                    badgeId = reward.badgeId,
                    title = reward.title,
                    detail = reward.detail,
                    stars = reward.stars,
                    lessonId = reward.lessonId,
                    createdAt = reward.createdAt,
                    synced = true
                )
            }
        )
    }

    private fun RewardEntity.toRewardItem(): RewardItem = RewardItem(
        id = id,
        type = type,
        badgeId = badgeId,
        title = title,
        detail = detail,
        stars = stars,
        lessonId = lessonId,
        createdAt = createdAt
    )

    override suspend fun getNextLessonId(lessonId: String): String? = withContext(Dispatchers.IO) {
        val lessons = lessonDao.getAll()
        val index = lessons.indexOfFirst { it.id == lessonId }
        if (index < 0 || index + 1 >= lessons.size) null else lessons[index + 1].id
    }

    private suspend fun buildSegments(
        lessonId: String,
        cues: List<SubtitleCue>,
        now: Long
    ): List<SegmentEntity> {
        val known = wordDao.getActive().map { it.word }.toSet()
        val drafts = SubtitleSegmenter.group(cues)
        return drafts.mapIndexed { index, draft ->
            val keywords = KeywordExtractor.extract(draft.text, lexicon, known, maxKeywords = 4)
            SegmentEntity(
                id = UUID.randomUUID().toString(),
                lessonId = lessonId,
                position = index,
                startMs = draft.startMs,
                endMs = draft.endMs,
                text = draft.text,
                translation = draft.translation,
                cuesJson = gson.toJson(draft.cues),
                keywordsJson = gson.toJson(keywords.map { it.word }),
                phrase = PhrasePatternExtractor.extract(draft.text),
                // Quizzes are generated lazily on first lesson open so importing only
                // stores the address/subtitle and returns immediately.
                quizJson = null,
                createdAt = now,
                updatedAt = now
            )
        }
    }

    private fun buildSummary(
        lesson: LessonEntity,
        progress: LessonProgressEntity?,
        segmentCount: Int,
        completedSegments: Int
    ): LessonSummary = LessonSummary(
        id = lesson.id,
        title = lesson.title,
        videoUri = lesson.videoUri,
        thumbnailPath = lesson.thumbnailPath,
        status = lesson.status,
        subtitleSource = lesson.subtitleSource,
        segmentCount = segmentCount,
        unlocked = progress?.unlocked ?: false,
        unlockedSegmentCount = progress?.unlockedSegmentCount ?: 0,
        completed = progress?.completed ?: false,
        stars = progress?.stars ?: 0,
        completedSegments = completedSegments,
        currentSegmentIndex = progress?.currentSegmentIndex ?: 0,
        videoDurationMs = lesson.videoDurationMs,
        createdAt = lesson.createdAt,
        lastOpenedAt = progress?.lastOpenedAt,
        sourceType = lesson.sourceType,
        folderKey = lesson.folderKey,
        folderName = lesson.folderName,
        lastPositionMs = progress?.lastPositionMs ?: 0L
    )

    private fun parseCues(json: String?): List<SubtitleCue> =
        if (json.isNullOrBlank()) emptyList()
        else runCatching { gson.fromJson<List<SubtitleCue>>(json, cueListType) }.getOrNull().orEmpty()

    private fun parseKeywordStrings(json: String?): List<String> =
        if (json.isNullOrBlank()) emptyList()
        else runCatching { gson.fromJson<List<String>>(json, stringListType) }.getOrNull().orEmpty()

    private fun parseKeywords(json: String?): List<LexiconEntry> =
        parseKeywordStrings(json).mapNotNull { lexicon.lookup(it) }

    private fun parseQuiz(json: String?): List<QuizQuestion> =
        if (json.isNullOrBlank()) emptyList()
        else runCatching { gson.fromJson<List<QuizQuestion>>(json, quizListType) }
            .getOrNull()
            .orEmpty()
            .filter { it.options.isNotEmpty() && it.answerIndex in it.options.indices }
            .map(QuizGenerator::normalizeQuestion)

    private fun dayKey(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))

    private fun streak(days: Set<String>, now: Long): Int {
        if (days.isEmpty()) return 0
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!days.contains(dayKey(calendar.timeInMillis))) {
            calendar.add(Calendar.DAY_OF_YEAR, -1)
            if (!days.contains(dayKey(calendar.timeInMillis))) return 0
        }
        var count = 0
        while (days.contains(dayKey(calendar.timeInMillis))) {
            count++
            calendar.add(Calendar.DAY_OF_YEAR, -1)
        }
        return count
    }

    companion object {
        const val FIRST_EPISODE_BADGE = "first_episode"
    }
}
