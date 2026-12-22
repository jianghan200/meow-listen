package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LexiconEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LexiconLookupTest {

    private val lexicon = InMemoryLexicon(
        listOf(
            LexiconEntry("run", "rʌn", "跑", "🏃", 2, "v.", listOf("ran", "running", "runs")),
            LexiconEntry("apple", "æpl", "苹果", "🍎", 2, "n.", listOf("apples")),
            LexiconEntry("catty", "ˈkæti", "狡猾的", null, 4, "adj.")
        )
    )

    @Test
    fun resolvesExchangeFormsToLemma() {
        assertEquals("run", lexicon.lookup("running")?.word)
        assertEquals("run", lexicon.lookup("ran")?.word)
        assertEquals("apple", lexicon.lookup("apples")?.word)
    }

    @Test
    fun resolvesPossessive() {
        assertEquals("apple", lexicon.lookup("apple's")?.word)
    }

    @Test
    fun tokenizesContractionsAndHyphenatedWords() {
        val tokens = WordTokenizer.tokenize("I don't like ice-cream. It's yum!")
        assertEquals(listOf("I", "don't", "like", "ice-cream", "It's", "yum"), tokens.map { it.surface })
        assertEquals(listOf("i", "don't", "like", "ice-cream", "it's", "yum"), tokens.map { it.normalized })
    }

    @Test
    fun unknownWordReturnsNull() {
        assertNull(lexicon.lookup("zzzz"))
    }

    @Test
    fun morphologyHandlesDoubleConsonantAndSilentE() {
        assertEquals(true, "run" in Morphology.candidates("running"))
        assertEquals(true, "make" in Morphology.candidates("making"))
        assertEquals(true, "city" in Morphology.candidates("cities"))
    }
}
