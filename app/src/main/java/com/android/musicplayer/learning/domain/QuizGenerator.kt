package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestion
import com.android.musicplayer.learning.model.QuizQuestionType
import kotlin.random.Random

/**
 * Deterministic, offline quiz generation.
 *
 * Every question is built from a lexicon entry, so the correct answer and distractors
 * are reviewable content rather than an opaque model prediction.  The AI-powered path may
 * later generate richer questions, but the learning loop must remain useful without it.
 */
object QuizGenerator {

    fun forSegment(
        seedKey: String,
        text: String,
        translation: String?,
        keywords: List<LexiconEntry>,
        lexicon: Lexicon,
        maxQuestions: Int = 2,
        preferredType: QuizQuestionType? = null
    ): List<QuizQuestion> {
        if (keywords.isEmpty() || maxQuestions <= 0) return emptyList()
        val random = Random(seedKey.hashCode().toLong())
        val questions = ArrayList<QuizQuestion>()
        for ((index, entry) in keywords.withIndex()) {
            if (questions.size >= maxQuestions) break
            val type = when {
                questions.isEmpty() && preferredType != null -> preferredType
                index % 2 == 0 -> QuizQuestionType.SENTENCE_BLANK
                else -> QuizQuestionType.WORD_MEANING
            }
            val question = when (type) {
                QuizQuestionType.SENTENCE_BLANK ->
                    blankQuestion(seedKey, index, text, translation, entry, lexicon, random)
                QuizQuestionType.WORD_MEANING ->
                    meaningQuestion(seedKey, index, text, entry, lexicon, random)
                QuizQuestionType.MEANING_TO_WORD ->
                    meaningToWordQuestion(seedKey, index, entry, lexicon, random)
            } ?: if (type != QuizQuestionType.WORD_MEANING) {
                meaningQuestion(seedKey, index, text, entry, lexicon, random)
            } else if (type != QuizQuestionType.SENTENCE_BLANK) {
                blankQuestion(seedKey, index, text, translation, entry, lexicon, random)
            } else {
                null
            }
            if (question != null) questions.add(question)
        }
        return questions
    }

    fun forWords(
        seedKey: String,
        words: List<LexiconEntry>,
        lexicon: Lexicon,
        maxQuestions: Int = 5,
        mixedTypes: Boolean = false
    ): List<QuizQuestion> {
        if (words.isEmpty() || maxQuestions <= 0) return emptyList()
        val random = Random(seedKey.hashCode().toLong())
        val seen = HashSet<String>()
        val result = ArrayList<QuizQuestion>()
        for ((index, entry) in words.withIndex()) {
            if (result.size >= maxQuestions) break
            if (!seen.add(entry.word)) continue
            val question = if (mixedTypes && result.size % 2 == 1) {
                meaningToWordQuestion(seedKey, index, entry, lexicon, random)
                    ?: meaningQuestion(seedKey, index, null, entry, lexicon, random)
            } else {
                meaningQuestion(seedKey, index, null, entry, lexicon, random)
            } ?: continue
            result.add(question)
        }
        return result
    }

    const val LEGACY_BLANK_PREFIX = "选一选，把句子补充完整：\n"

    /**
     * Older builds prefixed every blank question with a long instruction line. The quiz UI
     * already labels the question type, so keep stored questions short and clean when read.
     */
    fun normalizeQuestion(question: QuizQuestion): QuizQuestion {
        if (question.type != QuizQuestionType.SENTENCE_BLANK) return question
        if (!question.prompt.startsWith(LEGACY_BLANK_PREFIX)) return question
        return question.copy(prompt = question.prompt.removePrefix(LEGACY_BLANK_PREFIX))
    }

    private fun meaningQuestion(
        seedKey: String,
        index: Int,
        example: String?,
        entry: LexiconEntry,
        lexicon: Lexicon,
        random: Random
    ): QuizQuestion? {
        val options = optionPool(
            correct = entry.meaningZh,
            pool = lexicon.entries()
                .asSequence()
                .filter { it.word != entry.word && it.meaningZh != entry.meaningZh }
                .let { sequence ->
                    val sameBand = sequence.filter { kotlin.math.abs(it.level - entry.level) <= 1 }.toList()
                    if (sameBand.size >= 6) sameBand.asSequence() else sequence
                }
                .toList()
                .map { it.meaningZh },
            random = random
        ) ?: return null
        return QuizQuestion(
            id = "$seedKey:m$index",
            type = QuizQuestionType.WORD_MEANING,
            prompt = "“${entry.word}” 是什么意思？",
            options = options.options,
            answerIndex = options.answerIndex,
            explanation = "“${entry.word}” 是“${entry.meaningZh}”。",
            word = entry.word,
            exampleSentence = example,
            exampleTranslation = null
        )
    }

    private fun meaningToWordQuestion(
        seedKey: String,
        index: Int,
        entry: LexiconEntry,
        lexicon: Lexicon,
        random: Random
    ): QuizQuestion? {
        val options = optionPool(
            correct = entry.word,
            pool = lexicon.entries()
                .asSequence()
                .filter { it.word != entry.word && it.meaningZh != entry.meaningZh }
                .let { sequence ->
                    val sameBand = sequence.filter { kotlin.math.abs(it.level - entry.level) <= 1 }.toList()
                    if (sameBand.size >= 6) sameBand.asSequence() else sequence
                }
                .toList()
                .map { it.word },
            random = random
        ) ?: return null
        return QuizQuestion(
            id = "$seedKey:w$index",
            type = QuizQuestionType.MEANING_TO_WORD,
            prompt = "“${entry.meaningZh}”用英语怎么说？",
            options = options.options,
            answerIndex = options.answerIndex,
            explanation = "“${entry.meaningZh}”的英语是 ${entry.word}。",
            word = entry.word,
            exampleSentence = null,
            exampleTranslation = null
        )
    }

    private fun blankQuestion(
        seedKey: String,
        index: Int,
        text: String,
        translation: String?,
        entry: LexiconEntry,
        lexicon: Lexicon,
        random: Random
    ): QuizQuestion? {
        val tokens = WordTokenizer.tokenize(text)
        val token = tokens.firstOrNull { token ->
            WordTokenizer.normalize(token.surface) == entry.word ||
                lexicon.lookup(token.surface)?.word == entry.word
        } ?: return null
        val surface = token.surface.lowercase()
        if (surface.isBlank()) return null
        val blanked = text.substring(0, token.start) + "____" + text.substring(token.end)
        val options = optionPool(
            correct = surface,
            pool = lexicon.entries()
                .asSequence()
                .filter { it.word != entry.word && it.level in (entry.level - 1)..(entry.level + 1) }
                .map { it.word }
                .toList(),
            random = random
        ) ?: return null
        val translationHint = translation?.takeIf { it.isNotBlank() }?.let { "\n（$it）" }.orEmpty()
        return QuizQuestion(
            id = "$seedKey:b$index",
            type = QuizQuestionType.SENTENCE_BLANK,
            prompt = "$blanked$translationHint",
            options = options.options,
            answerIndex = options.answerIndex,
            explanation = "原句是：$text" + (translation?.let { "\n意思是：$it" } ?: ""),
            word = entry.word,
            exampleSentence = text,
            exampleTranslation = translation
        )
    }

    private data class Options(val options: List<String>, val answerIndex: Int)

    private fun optionPool(correct: String, pool: List<String>, random: Random): Options? {
        val unique = LinkedHashSet<String>()
        unique.add(correct)
        val candidates = pool.asSequence()
            .filter { it.isNotBlank() && it != correct }
            .distinct()
            .toList()
            .shuffled(random)
        for (candidate in candidates) {
            if (unique.size >= 4) break
            unique.add(candidate)
        }
        if (unique.size < 2) return null
        val shuffled = unique.toList().shuffled(random)
        return Options(shuffled, shuffled.indexOf(correct).coerceAtLeast(0))
    }
}
