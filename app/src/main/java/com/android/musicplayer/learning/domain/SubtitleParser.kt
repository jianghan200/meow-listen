package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.SubtitleParseException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Dependency-free SRT/VTT parser.
 *
 * Why not rely on Media3's caption decoder?  The app needs the raw cues for keyword
 * extraction and quiz generation, and Android's caption pipeline has historically been
 * inconsistent with real-world SRT encodings (UTF-16, GBK, bilingual files).
 */
object SubtitleParser {

    private val timingLine = Regex("""-->""")
    private val htmlTag = Regex("""<[^>]*>""")
    private val assOverrideTag = Regex("""\{\\[^}]*\}""")
    private val squareBracketNote = Regex("""\[[^\]]{1,80}]""")
    private val leadingDialogueDash = Regex("""^[-\u2013\u2014]\s*""")
    private val cjk = Regex("""[\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF]""")
    private val latin = Regex("""[A-Za-z]""")
    private val multiSpace = Regex("""[ \t\u00A0]+""")
    private val timestampWithHours = Regex("""^(\d{1,2}):(\d{2}):(\d{2})[.,](\d{1,3})$""")
    private val timestampWithoutHours = Regex("""^(\d{1,2}):(\d{2})[.,](\d{1,3})$""")

    fun parse(bytes: ByteArray, fileName: String? = null): List<SubtitleCue> {
        val decoded = decode(bytes)
        return parseText(decoded, fileName)
    }

    fun parseText(raw: String, fileName: String? = null): List<SubtitleCue> {
        if (raw.isBlank()) throw SubtitleParseException("字幕文件是空的")
        val normalized = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val blocks = normalized.split(Regex("""\n[ \t]*\n+"""))
        val cues = ArrayList<SubtitleCue>()
        for (block in blocks) {
            if (block.isBlank()) continue
            val trimmed = block.trim()
            val firstLine = trimmed.lineSequence().firstOrNull().orEmpty().trim()
            if (firstLine.startsWith("WEBVTT", ignoreCase = true)) continue
            if (firstLine.startsWith("NOTE", ignoreCase = true)) continue
            if (firstLine.startsWith("STYLE", ignoreCase = true)) continue
            if (firstLine.startsWith("REGION", ignoreCase = true)) continue

            val lines = trimmed.split('\n')
            val timingIndex = lines.indexOfFirst { timingLine.containsMatchIn(it) }
            if (timingIndex < 0) continue
            val timing = parseTimingLine(lines[timingIndex]) ?: continue
            val rawTextLines = lines.drop(timingIndex + 1)
            val cleanedLines = rawTextLines.map(::cleanLine).filter { it.isNotEmpty() }
            if (cleanedLines.isEmpty()) continue
            val split = splitBilingual(cleanedLines)
            if (split.text.isBlank()) continue
            cues.add(
                SubtitleCue(
                    startMs = timing.first,
                    endMs = timing.second,
                    text = split.text,
                    translation = split.translation
                )
            )
        }
        if (cues.isEmpty()) {
            throw SubtitleParseException("字幕里没有找到有效的时间轴（SRT/VTT）")
        }
        return cues.sortedWith(compareBy<SubtitleCue> { it.startMs }.thenBy { it.endMs })
    }

    private fun parseTimingLine(line: String): Pair<Long, Long>? {
        val parts = line.split("-->")
        if (parts.size < 2) return null
        val startPart = parts[0].trim().substringAfterLast('\n').trim()
        val endPart = parts[1].trim().split(Regex("""\s+""")).firstOrNull() ?: return null
        val start = parseTimestamp(startPart) ?: return null
        val end = parseTimestamp(endPart) ?: return null
        if (start < 0 || end <= start) return null
        return start to end
    }

    fun parseTimestamp(value: String): Long? {
        val trimmed = value.trim()
        timestampWithHours.matchEntire(trimmed)?.let { match ->
            val hours = match.groupValues[1].toLongOrNull() ?: return null
            val minutes = match.groupValues[2].toLongOrNull() ?: return null
            val seconds = match.groupValues[3].toLongOrNull() ?: return null
            val millis = millisOf(match.groupValues[4]) ?: return null
            if (minutes > 59 || seconds > 59) return null
            return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
        }
        timestampWithoutHours.matchEntire(trimmed)?.let { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: return null
            val seconds = match.groupValues[2].toLongOrNull() ?: return null
            val millis = millisOf(match.groupValues[3]) ?: return null
            if (seconds > 59) return null
            return (minutes * 60 + seconds) * 1000 + millis
        }
        return null
    }

    private fun millisOf(fraction: String): Long? {
        if (fraction.isEmpty() || fraction.length > 3) return null
        val padded = fraction.padEnd(3, '0')
        return padded.toLongOrNull()
    }

    private fun cleanLine(input: String): String {
        var line = input.trim()
        if (line.isEmpty()) return ""
        line = line.replace("\\N", " ").replace("\\n", " ")
        line = htmlTag.replace(line, "")
        line = assOverrideTag.replace(line, "")
        line = line.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        line = squareBracketNote.replace(line, "")
        line = leadingDialogueDash.replace(line, "")
        line = multiSpace.replace(line, " ")
        return line.trim()
    }

    private data class BilingualText(val text: String, val translation: String?)

    private fun splitBilingual(lines: List<String>): BilingualText {
        val cjkOnly = lines.filter { cjk.containsMatchIn(it) && !latin.containsMatchIn(it) }
        val other = lines.filterNot { cjk.containsMatchIn(it) && !latin.containsMatchIn(it) }
        return if (cjkOnly.isNotEmpty() && other.isNotEmpty()) {
            BilingualText(
                text = other.joinToString(" ").trim(),
                translation = cjkOnly.joinToString(" ").trim().ifBlank { null }
            )
        } else {
            BilingualText(text = lines.joinToString(" ").trim(), translation = null)
        }
    }

    /**
     * Decode real-world subtitle files.  BOM wins; otherwise try strict UTF-8 and fall
     * back to GB18030 (very common for Chinese subtitle downloads), then UTF-16 without
     * BOM, then Windows-1252 as a last resort.
     */
    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (startsWith(bytes, 0xEF, 0xBB, 0xBF)) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (startsWith(bytes, 0xFF, 0xFE)) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (startsWith(bytes, 0xFE, 0xFF)) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (looksLikeUtf16(bytes)) {
            val charset = if (isLikelyUtf16Le(bytes)) Charsets.UTF_16LE else Charsets.UTF_16BE
            val decoded = String(bytes, charset)
            if (!decoded.contains('\uFFFD')) return decoded.removePrefix("\uFEFF")
        }
        val candidates = listOf(
            Charset.forName("UTF-8"),
            Charset.forName("GB18030"),
            Charset.forName("UTF-16LE"),
            Charset.forName("UTF-16BE"),
            Charset.forName("windows-1252")
        )
        for (charset in candidates) {
            try {
                val decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                val text = decoder.decode(ByteBuffer.wrap(bytes)).toString()
                if (!text.contains('\uFFFD')) return text.removePrefix("\uFEFF")
            } catch (_: CharacterCodingException) {
                // Try the next charset.
            }
        }
        return String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun startsWith(bytes: ByteArray, vararg prefix: Int): Boolean {
        if (bytes.size < prefix.size) return false
        return prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }
    }

    private fun looksLikeUtf16(bytes: ByteArray): Boolean {
        val sample = minOf(bytes.size, 4096)
        if (sample < 8) return false
        var zeroEven = 0
        var zeroOdd = 0
        for (i in 0 until sample step 2) {
            if (bytes[i].toInt() == 0) zeroEven++
            if (i + 1 < sample && bytes[i + 1].toInt() == 0) zeroOdd++
        }
        val pairs = sample / 2
        return (zeroEven > pairs / 4 && zeroOdd < pairs / 8) ||
            (zeroOdd > pairs / 4 && zeroEven < pairs / 8)
    }

    private fun isLikelyUtf16Le(bytes: ByteArray): Boolean {
        // ASCII text stored as UTF-16LE has the zero byte after each ASCII byte.
        val sample = minOf(bytes.size, 4096)
        var zeroOdd = 0
        var zeroEven = 0
        for (i in 0 until sample step 2) {
            if (i + 1 < sample && bytes[i + 1].toInt() == 0) zeroOdd++
            if (bytes[i].toInt() == 0) zeroEven++
        }
        return zeroOdd >= zeroEven
    }
}
