package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.WordToken

/**
 * Picks a small number of target words for a subtitle segment.
 *
 * The first version is deliberately explainable: content words from the offline lexicon,
 * scored by how common they are, how long they are (short words are usually grammar
 * words), and whether the child has already added them to their wordbook.  AI-driven
 * enrichment can replace this later without changing the persisted format.
 */
object KeywordExtractor {

    data class Candidate(
        val entry: LexiconEntry,
        val token: WordToken,
        val score: Int
    )

    fun extract(
        text: String,
        lexicon: Lexicon,
        knownWords: Set<String> = emptySet(),
        maxKeywords: Int = 4
    ): List<LexiconEntry> {
        if (maxKeywords <= 0) return emptyList()
        val best = LinkedHashMap<String, Candidate>()
        for (token in WordTokenizer.tokenize(text)) {
            if (StopWords.contains(token.surface.lowercase()) || StopWords.contains(token.normalized)) {
                continue
            }
            if (token.surface.length < 2) continue
            val entry = lexicon.lookup(token.surface) ?: continue
            if (StopWords.contains(entry.word)) continue
            if (entry.meaningZh.isBlank()) continue
            val known = knownWords.contains(entry.word)
            // Lower level = more frequent.  Prefer content words, but give book words a
            // nudge so the hints connect back to what the child is currently practising.
            val score = (5 - entry.level.coerceIn(1, 5)) * 10 +
                minOf(entry.word.length, 10) +
                if (known) 6 else 0
            val existing = best[entry.word]
            if (existing == null || score > existing.score) {
                best[entry.word] = Candidate(entry, token, score)
            }
        }
        return best.values
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.token.start })
            .take(maxKeywords)
            .sortedBy { it.token.start }
            .map { it.entry }
    }
}
