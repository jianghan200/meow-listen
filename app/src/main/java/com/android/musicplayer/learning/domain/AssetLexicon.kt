package com.android.musicplayer.learning.domain

import android.content.Context
import android.content.res.AssetManager
import com.android.musicplayer.learning.model.LexiconEntry
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Loads the bundled TSV lexicon (derived from ECDICT, MIT licence).
 *
 * Format: word \t phonetic \t meaningZh \t emoji \t level \t pos \t forms \t definitionEn
 * The file is parsed once, lazily, on a background-capable thread.
 */
class AssetLexicon(
    private val assets: AssetManager,
    private val assetPath: String = "lexicon/kid_lexicon.tsv"
) : Lexicon {

    private val lock = Any()
    @Volatile
    private var index: Index? = null

    private data class Index(
        val entries: List<LexiconEntry>,
        val byWord: Map<String, LexiconEntry>,
        val byForm: Map<String, LexiconEntry>
    )

    override fun lookup(surface: String): LexiconEntry? {
        val normalized = WordTokenizer.normalize(surface)
        if (normalized.isEmpty()) return null
        val idx = index()
        idx.byWord[normalized]?.let { return it }
        idx.byForm[normalized]?.let { return it }

        // Possessives: "cat's" -> "cat".
        if (normalized.endsWith("'s") && normalized.length > 2) {
            val base = normalized.dropLast(2)
            idx.byWord[base]?.let { return it }
            idx.byForm[base]?.let { return it }
        }

        // Fallback morphology for forms that ECDICT's exchange data omitted.
        for (candidate in Morphology.candidates(normalized)) {
            idx.byWord[candidate]?.let { return it }
            idx.byForm[candidate]?.let { return it }
        }
        return null
    }

    override fun entries(): List<LexiconEntry> = index().entries

    private fun index(): Index {
        index?.let { return it }
        synchronized(lock) {
            index?.let { return it }
            val built = load()
            index = built
            return built
        }
    }

    private fun load(): Index {
        val entries = ArrayList<LexiconEntry>()
        val byWord = HashMap<String, LexiconEntry>()
        val byForm = HashMap<String, LexiconEntry>()
        assets.open(assetPath).use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                var lineNumber = 0
                while (line != null) {
                    lineNumber++
                    if (line.isNotEmpty() && !line.startsWith("#")) {
                        val parts = line.split('\t')
                        if (parts.size >= 5) {
                            val word = parts[0].trim().lowercase()
                            if (word.isNotEmpty()) {
                                val forms = if (parts.size >= 7 && parts[6].isNotBlank()) {
                                    parts[6].split(',').mapNotNull { it.trim().lowercase().takeIf { f -> f.isNotEmpty() } }
                                } else emptyList()
                                val entry = LexiconEntry(
                                    word = word,
                                    phonetic = parts[1].trim().takeIf { it.isNotEmpty() },
                                    meaningZh = parts[2].trim(),
                                    emoji = parts[3].trim().takeIf { it.isNotEmpty() },
                                    level = parts[4].trim().toIntOrNull()?.coerceIn(1, 6) ?: 3,
                                    partOfSpeech = parts.getOrNull(5)?.trim()?.takeIf { it.isNotEmpty() },
                                    forms = forms,
                                    definitionEn = parts.getOrNull(7)?.trim()?.takeIf { it.isNotEmpty() }
                                )
                                entries.add(entry)
                                if (!byWord.containsKey(word)) {
                                    byWord[word] = entry
                                }
                                for (form in forms) {
                                    if (!byWord.containsKey(form) && !byForm.containsKey(form)) {
                                        byForm[form] = entry
                                    }
                                }
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        return Index(entries, byWord, byForm)
    }
}

/** Simple fallback morphology.  The ECDICT exchange table is the primary source. */
internal object Morphology {
    private val vowel = setOf('a', 'e', 'i', 'o', 'u')

    fun candidates(word: String): List<String> {
        val result = LinkedHashSet<String>()
        if (word.length > 3) {
            if (word.endsWith("ies")) result.add(word.dropLast(3) + "y")
            if (word.endsWith("ves")) {
                result.add(word.dropLast(3) + "f")
                result.add(word.dropLast(3) + "fe")
            }
            if (word.endsWith("es")) result.add(word.dropLast(2))
            if (word.endsWith("s") && !word.endsWith("ss")) result.add(word.dropLast(1))
            if (word.endsWith("ied")) result.add(word.dropLast(3) + "y")
            if (word.endsWith("ed")) {
                val base = word.dropLast(2)
                result.add(base)
                result.add(base + "e")
                if (base.length >= 2 && base.last() == base[base.length - 2]) {
                    result.add(base.dropLast(1))
                }
            }
            if (word.endsWith("ing")) {
                val base = word.dropLast(3)
                result.add(base)
                result.add(base + "e")
                if (base.length >= 2 && base.last() == base[base.length - 2] && base.last() !in vowel) {
                    result.add(base.dropLast(1))
                }
            }
            if (word.endsWith("er")) {
                result.add(word.dropLast(2))
                result.add(word.dropLast(1))
            }
            if (word.endsWith("est")) {
                result.add(word.dropLast(3))
                result.add(word.dropLast(2))
            }
            if (word.endsWith("ly")) result.add(word.dropLast(2))
        }
        return result.filter { it.length >= 2 }
    }
}

/** Test-friendly in-memory lexicon. */
class InMemoryLexicon(entries: List<LexiconEntry>) : Lexicon {
    private val byWord = entries.associateBy { it.word.lowercase() }
    private val byForm = HashMap<String, LexiconEntry>()

    init {
        for (entry in entries) {
            for (form in entry.forms) {
                val key = form.lowercase()
                if (!byForm.containsKey(key)) byForm[key] = entry
            }
        }
    }

    override fun lookup(surface: String): LexiconEntry? {
        val normalized = WordTokenizer.normalize(surface)
        byWord[normalized]?.let { return it }
        byForm[normalized]?.let { return it }
        if (normalized.endsWith("'s")) {
            val base = normalized.dropLast(2)
            byWord[base]?.let { return it }
            byForm[base]?.let { return it }
        }
        for (candidate in Morphology.candidates(normalized)) {
            byWord[candidate]?.let { return it }
            byForm[candidate]?.let { return it }
        }
        return null
    }

    override fun entries(): List<LexiconEntry> = byWord.values.toList()
}
