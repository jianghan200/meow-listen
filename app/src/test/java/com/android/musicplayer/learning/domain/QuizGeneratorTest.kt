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
