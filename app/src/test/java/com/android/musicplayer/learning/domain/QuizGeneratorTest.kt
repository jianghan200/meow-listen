package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizGeneratorTest {

    private val entries = listOf(
        LexiconEntry("cat", "kæt", "猫", "🐱", 2, "n.", listOf("cats")),
        LexiconEntry("dog", "dɒg", "狗", "🐶", 2, "n.", listOf("dogs")),
        LexiconEntry("apple", "æpl", "苹果", "🍎", 2, "n.", listOf("apples")),
        LexiconEntry("banana", "bəˈnɑːnə", "香蕉", "🍌", 2, "n.", listOf("bananas")),
        LexiconEntry("happy", "hæpi", "开心的", "😊", 2, "adj."),
        LexiconEntry("run", "rʌn", "跑", "🏃", 2, "v.", listOf("running", "ran")),
        LexiconEntry("big", "bɪg", "大的", "🐘", 2, "adj.")
    )
    private val lexicon = InMemoryLexicon(entries)

    @Test
    fun generatesAnswerableMeaningQuestionWithFourOptions() {
        val question = QuizGenerator.forWords("episode", listOf(entries[0]), lexicon).single()
        assertEquals(QuizQuestionType.WORD_MEANING, question.type)
        assertTrue(question.options.size in 2..4)
        assertTrue(question.answerIndex in question.options.indices)
        assertEquals("猫", question.options[question.answerIndex])
        assertEquals(question.options.distinct().size, question.options.size)
    }

    @Test
    fun generatesBlankQuestionForWordInSentence() {
        val keyword = entries[0]
        val questions = QuizGenerator.forSegment(
            seedKey = "seg-1",
            text = "The cat is sleeping.",
            translation = "猫在睡觉。",
            keywords = listOf(keyword),
            lexicon = lexicon
        )
        val blank = questions.firstOrNull { it.type == QuizQuestionType.SENTENCE_BLANK }
        assertTrue(blank != null)
        assertTrue(blank!!.prompt.contains("____"))
        assertTrue(blank.options.size in 2..4)
        assertEquals("cat", blank.options[blank.answerIndex])
    }

    @Test
    fun deterministicForSameSeed() {
        val keyword = entries[0]
        val first = QuizGenerator.forSegment("same", "The cat.", null, listOf(keyword), lexicon)
        val second = QuizGenerator.forSegment("same", "The cat.", null, listOf(keyword), lexicon)
        assertEquals(first, second)
    }

    @Test
    fun noKeywordsProducesNoQuiz() {
        assertEquals(emptyList<Any>(), QuizGenerator.forSegment("x", "Hello.", null, emptyList(), lexicon))
    }

    @Test
    fun preferredMeaningToWordQuestionUsesEnglishOptions() {
        val question = QuizGenerator.forSegment(
            seedKey = "pref-m2w",
            text = "The cat is sleeping.",
            translation = null,
            keywords = listOf(entries[0]),
            lexicon = lexicon,
            maxQuestions = 1,
            preferredType = QuizQuestionType.MEANING_TO_WORD
        ).single()
        assertEquals(QuizQuestionType.MEANING_TO_WORD, question.type)
        assertEquals("cat", question.options[question.answerIndex])
        assertTrue(question.options.all { option -> option.all { it.code < 128 } })
        assertEquals("cat", question.word)
    }

    @Test
    fun episodeQuizMixesQuestionDirections() {
        val questions = QuizGenerator.forWords(
            seedKey = "mixed",
            words = entries,
            lexicon = lexicon,
            maxQuestions = 4,
            mixedTypes = true
        )
        assertEquals(4, questions.size)
        assertEquals(2, questions.count { it.type == QuizQuestionType.WORD_MEANING })
        assertEquals(2, questions.count { it.type == QuizQuestionType.MEANING_TO_WORD })
        assertEquals(4, questions.map { it.word }.distinct().size)
    }

    @Test
    fun starRules_rewardSinglePracticeStarsAndScaleEpisodeChallenge() {
        assertEquals(0, StarRules.starsFor(0, 0))
        assertEquals(1, StarRules.starsFor(1, 1))
        assertEquals(0, StarRules.starsFor(0, 1))
        assertEquals(3, StarRules.starsFor(5, 5))
        assertEquals(2, StarRules.starsFor(4, 5))
        assertEquals(1, StarRules.starsFor(2, 5))
    }

    @Test
    fun episodeQuizDeduplicatesWords() {
        val questions = QuizGenerator.forWords(
            "episode-1",
            listOf(entries[0], entries[0], entries[1]),
            lexicon,
            maxQuestions = 5
        )
        assertEquals(2, questions.size)
        assertEquals(2, questions.map { it.word }.distinct().size)
    }
}
