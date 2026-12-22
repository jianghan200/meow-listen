package com.android.musicplayer.learning.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhrasePatternExtractorTest {

    @Test
    fun prefersSpecificPatternOverContainedGenericPattern() {
        assertEquals("I don't want to…", PhrasePatternExtractor.extract("I don't want to go."))
        assertEquals("I want to…", PhrasePatternExtractor.extract("I want to go."))
        assertEquals("Can I…?", PhrasePatternExtractor.extract("Can I have one?"))
    }

    @Test
    fun returnsEarliestPatternWhenSeveralExist() {
        assertEquals("Let's…", PhrasePatternExtractor.extract("Let's see. Can I help?"))
    }

    @Test
    fun returnsNullForNoKnownPattern() {
        assertNull(PhrasePatternExtractor.extract("The cat sat on the mat."))
    }
}
