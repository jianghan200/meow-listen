package com.android.musicplayer.learning.domain

/**
 * Finds one high-value sentence pattern to point at while watching.
 *
 * This is a small curated list, not a grammar engine.  It is intentionally conservative:
 * a wrong "重点句型" is worse than none, so patterns only match when the words appear in
 * a clear order.
 */
object PhrasePatternExtractor {

    private data class Pattern(val label: String, val regex: Regex)

    private val patterns = listOf(
        Pattern("I don't want to…", Regex("""\bi\s+don['\u2019]?t\s+want\s+to\b""", RegexOption.IGNORE_CASE)),
        Pattern("I'm going to…", Regex("""\bi['\u2019]?m\s+going\s+to\b""", RegexOption.IGNORE_CASE)),
        Pattern("Would you like…?", Regex("""\bwould\s+you\s+like\b""", RegexOption.IGNORE_CASE)),
        Pattern("Do you like…?", Regex("""\bdo\s+you\s+like\b""", RegexOption.IGNORE_CASE)),
        Pattern("I don't like…", Regex("""\bi\s+don['\u2019]?t\s+like\b""", RegexOption.IGNORE_CASE)),
        Pattern("I want to…", Regex("""\bi\s+want\s+to\b""", RegexOption.IGNORE_CASE)),
        Pattern("Can I…?", Regex("""\bcan\s+i\b""", RegexOption.IGNORE_CASE)),
        Pattern("Can you…?", Regex("""\bcan\s+you\b""", RegexOption.IGNORE_CASE)),
        Pattern("Can't wait to…", Regex("""\bcan['\u2019]?t\s+wait\s+to\b""", RegexOption.IGNORE_CASE)),
        Pattern("Let's…", Regex("""\blet['\u2019]?s\b""", RegexOption.IGNORE_CASE)),
        Pattern("There is…", Regex("""\bthere\s+is\b""", RegexOption.IGNORE_CASE)),
        Pattern("There are…", Regex("""\bthere\s+are\b""", RegexOption.IGNORE_CASE)),
        Pattern("What's this?", Regex("""\bwhat['\u2019]?s\s+this\b""", RegexOption.IGNORE_CASE)),
        Pattern("Where is…?", Regex("""\bwhere\s+is\b""", RegexOption.IGNORE_CASE)),
        Pattern("How many…?", Regex("""\bhow\s+many\b""", RegexOption.IGNORE_CASE)),
        Pattern("How old…?", Regex("""\bhow\s+old\b""", RegexOption.IGNORE_CASE)),
        Pattern("I can…", Regex("""\bi\s+can\b""", RegexOption.IGNORE_CASE)),
        Pattern("I can't…", Regex("""\bi\s+can['\u2019]?t\b""", RegexOption.IGNORE_CASE)),
        Pattern("I have…", Regex("""\bi\s+have\b""", RegexOption.IGNORE_CASE)),
        Pattern("I like…", Regex("""\bi\s+like\b""", RegexOption.IGNORE_CASE)),
        Pattern("I'm…", Regex("""\bi['\u2019]?m\b""", RegexOption.IGNORE_CASE)),
        Pattern("This is…", Regex("""\bthis\s+is\b""", RegexOption.IGNORE_CASE)),
        Pattern("That is…", Regex("""\bthat\s+is\b""", RegexOption.IGNORE_CASE)),
        Pattern("It's…", Regex("""\bit['\u2019]?s\b""", RegexOption.IGNORE_CASE)),
        Pattern("He is…", Regex("""\bhe\s+is\b""", RegexOption.IGNORE_CASE)),
        Pattern("She is…", Regex("""\bshe\s+is\b""", RegexOption.IGNORE_CASE)),
        Pattern("Are you…?", Regex("""\bare\s+you\b""", RegexOption.IGNORE_CASE)),
        Pattern("Is it…?", Regex("""\bis\s+it\b""", RegexOption.IGNORE_CASE)),
        Pattern("Do you…?", Regex("""\bdo\s+you\b""", RegexOption.IGNORE_CASE))
    )

    fun extract(text: String): String? {
        var best: Pair<Int, String>? = null
        for (pattern in patterns) {
            val match = pattern.regex.find(text) ?: continue
            val candidate = match.range.first to pattern.label
            val current = best
            if (current == null ||
                candidate.first < current.first ||
                (candidate.first == current.first && candidate.second.length > current.second.length)
            ) {
                best = candidate
            }
        }
        return best?.second
    }
}
