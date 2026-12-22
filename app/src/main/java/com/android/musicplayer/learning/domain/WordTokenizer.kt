package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.WordToken

/**
 * Lightweight English tokenizer.  It only locates word runs; it deliberately does not
 * try to be a full NLP tokenizer.  Positions point into the original string so the
 * subtitle TextView can attach clickable spans without re-tokenizing.
 */
object WordTokenizer {
    private val wordRegex = Regex("""[A-Za-z]+(?:['\u2019\-][A-Za-z]+)*""")

    fun tokenize(text: String): List<WordToken> = wordRegex.findAll(text).map { match ->
        WordToken(
            surface = match.value,
            normalized = normalize(match.value),
            start = match.range.first,
            end = match.range.last + 1
        )
    }.toList()

    fun normalize(surface: String): String =
        surface.lowercase()
            .replace('\u2019', '\'')
            .trim('\'', '-')
}
