package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LexiconEntry

/**
 * Read-only dictionary contract.  Implementations are expected to be thread-safe because
 * the first access loads assets from disk.
 */
interface Lexicon {
    fun lookup(surface: String): LexiconEntry?
    fun entries(): List<LexiconEntry>
}

/**
 * Function words are poor vocabulary targets.  Keep the list deliberately small: content
 * words that also act as grammar words (e.g. "like", "have") remain available because they
 * are useful for children.
 */
object StopWords {
    private val words = setOf(
        "a", "an", "the", "and", "or", "but", "so", "because",
        "to", "of", "in", "on", "at", "for", "with", "without", "from", "by", "about",
        "into", "onto", "over", "under", "up", "down", "out", "off", "through", "during",
        "before", "after", "between", "among", "against", "around", "near", "far",
        "i", "me", "my", "mine", "you", "your", "yours", "he", "him", "his",
        "she", "her", "hers", "it", "its", "we", "us", "our", "ours",
        "they", "them", "their", "theirs", "this", "that", "these", "those",
        "is", "am", "are", "was", "were", "be", "been", "being",
        "do", "does", "did", "done", "have", "has", "had", "will", "would",
        "can", "could", "shall", "should", "may", "might", "must",
        "not", "no", "yes", "ok", "okay", "oh", "ah", "um", "uh", "hmm",
        "there", "here", "where", "when", "what", "which", "who", "whom", "whose", "why", "how",
        "all", "some", "any", "each", "every", "both", "few", "more", "most", "other", "another",
        "such", "only", "own", "same", "too", "very", "just", "also", "still", "ever", "never",
        "then", "than", "now", "once", "again", "already", "yet", "else", "even",
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "don't", "doesn't", "didn't", "can't", "couldn't", "won't", "wouldn't",
        "isn't", "aren't", "wasn't", "weren't", "haven't", "hasn't", "hadn't",
        "i'm", "i'll", "i've", "i'd", "it's", "that's", "what's", "let's",
        "we'll", "they'll", "you'll", "we've", "they've", "you'd", "he'd",
        "she'd", "we'd", "they'd", "there's", "here's"
    )

    fun contains(word: String): Boolean = words.contains(word)
}
