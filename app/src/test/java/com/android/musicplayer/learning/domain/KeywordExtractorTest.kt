package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LexiconEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordExtractorTest {

    private val lexicon = InMemoryLexicon(
        listOf(
            LexiconEntry("cat", "kæt", "猫", "🐱", 2, "n.", listOf("cats")),
            LexiconEntry("run", "rʌn", "跑", "🏃", 2, "v.", listOf("ran", "running", "runs")),
            LexiconEntry("apple", "æpl", "苹果", "🍎", 2, "n.", listOf("apples")),
            LexiconEntry("happy", "hæpi", "开心的", "😊", 2, "adj.", listOf("happier", "happiest")),
            LexiconEntry("the", "ðə", "这；那", null, 1, "art.")
        )
    )

    @Test
    fun picksContentWordsInOrderAndResolvesInflections() {
        val result = KeywordExtractor.extract(
            "The happy cat is running to the apples.",
            lexicon
        )
        val words = result.map { it.word }
        assertTrue("happy" in words)
        assertTrue("cat" in words)
        assertTrue("run" in words)
        assertTrue("apple" in words)
        assertTrue("the" !in words)
        assertEquals(words.sortedBy { w -> "The happy cat is running to the apples.".indexOf(w) }, words)
    }

    @Test
    fun respectsMaxKeywordsAndWordbookBonus() {
        val result = KeywordExtractor.extract(
            "The happy cat is running to the apples.",
            lexicon,
            knownWords = setOf("apple"),
            maxKeywords = 2
        )
        assertEquals(2, result.size)
        assertTrue(result.any { it.word == "apple" })
    }

    @Test
    fun returnsEmptyWhenNothingIsInLexicon() {
        val result = KeywordExtractor.extract("zzzzz qqqqq", lexicon)
        assertEquals(emptyList<LexiconEntry>(), result)
    }
}
