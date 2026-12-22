package com.android.musicplayer.learning.model

/**
 * Offline dictionary entry used by the free (non-AI) learning loop.
 *
 * [level] is a frequency band: 1 is the most common 500 words, higher bands are rarer.
 * The value is intentionally coarse: it is a reading aid, not a CEFR certificate.
 */
data class LexiconEntry(
    val word: String,
    val phonetic: String?,
    val meaningZh: String,
    val emoji: String?,
    val level: Int,
    val partOfSpeech: String? = null,
    val forms: List<String> = emptyList(),
    /** English-English definition from ECDICT (WordNet/Webster). */
    val definitionEn: String? = null
)

/** A word-like token located in a subtitle sentence. [normalized] is the lookup form. */
data class WordToken(
    val surface: String,
    val normalized: String,
    val start: Int,
    val end: Int
)
