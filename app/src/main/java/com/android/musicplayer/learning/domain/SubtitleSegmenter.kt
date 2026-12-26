package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LessonSegmentDraft
import com.android.musicplayer.learning.model.SubtitleCue

/**
 * Groups subtitle cues into optional learning units used for quizzes and stars.
 *
 * These groups never bound playback: the lesson player runs the whole video continuously
 * and navigates by the flat SRT cue timeline in [LessonCueTimeline]. Grouping is kept
 * deterministic for reproducible offline quiz/keyword generation: a pause longer than
 * 2.5 seconds, more than 6 cues, 30 seconds, or 280 characters starts a new unit.
 */
object SubtitleSegmenter {

    /**
     * Some auto-generated SRT files repeat the same line in back-to-back cues that are only
     * a few milliseconds apart. Left alone, those duplicates pile up in sentence cards and
     * quiz prompts ("Bat flew up in the sky. Bat flew up in the sky. ...").
     */
    private const val DUPLICATE_MERGE_GAP_MS = 800L
    private const val DUPLICATE_MIN_KEY_LENGTH = 6
    private val duplicatePunctuation = Regex("""[^\p{L}\p{N}]+""")
    private val multiSpace = Regex("""\s+""")

    data class Config(
        val pauseMs: Long = 2_500L,
        val maxDurationMs: Long = 30_000L,
        val maxCues: Int = 6,
        val maxChars: Int = 280
    )

    /**
     * Collapses consecutive identical cues (ignoring case/punctuation) that are contiguous
     * or nearly contiguous. Short interjections such as "No!" are kept so genuine repetition
     * in dialogue is not swallowed.
     */
    fun normalizeCues(cues: List<SubtitleCue>): List<SubtitleCue> {
        if (cues.size <= 1) return cues
        val sorted = cues.sortedWith(compareBy<SubtitleCue> { it.startMs }.thenBy { it.endMs })
        val merged = ArrayList<SubtitleCue>(sorted.size)
        for (cue in sorted) {
            val previous = merged.lastOrNull()
            if (previous != null && isRepeatedContinuation(previous, cue)) {
                merged[merged.lastIndex] = previous.copy(
                    endMs = maxOf(previous.endMs, cue.endMs),
                    translation = previous.translation?.takeIf { it.isNotBlank() }
                        ?: cue.translation?.takeIf { it.isNotBlank() }
                )
            } else {
                merged.add(cue)
            }
        }
        return merged
    }

    fun composeText(cues: List<SubtitleCue>): String =
        cues.joinToString(" ") { it.text }.replace(multiSpace, " ").trim()

    fun composeTranslation(cues: List<SubtitleCue>): String? =
        cues.mapNotNull { it.translation?.takeIf { t -> t.isNotBlank() } }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" ")

    fun group(cues: List<SubtitleCue>, config: Config = Config()): List<LessonSegmentDraft> {
        if (cues.isEmpty()) return emptyList()
        val normalized = normalizeCues(cues)
        val result = ArrayList<LessonSegmentDraft>()
        var current = ArrayList<SubtitleCue>()

        fun flush() {
            if (current.isEmpty()) return
            result.add(buildDraft(current))
            current = ArrayList()
        }

        for (cue in normalized) {
            if (current.isEmpty()) {
                current.add(cue)
                continue
            }
            val first = current.first()
            val last = current.last()
            val gap = cue.startMs - last.endMs
            val prospectiveEnd = maxOf(last.endMs, cue.endMs)
            val prospectiveDuration = prospectiveEnd - first.startMs
            val prospectiveChars = current.sumOf { it.text.length } + cue.text.length
            val shouldBreak =
                gap > config.pauseMs ||
                    current.size >= config.maxCues ||
                    prospectiveDuration > config.maxDurationMs ||
                    prospectiveChars > config.maxChars
            if (shouldBreak) {
                flush()
                current.add(cue)
            } else {
                current.add(cue)
            }
        }
        flush()
        return result
    }

    private fun isRepeatedContinuation(previous: SubtitleCue, next: SubtitleCue): Boolean {
        val key = duplicateKey(previous.text)
        if (key.length < DUPLICATE_MIN_KEY_LENGTH) return false
        if (key != duplicateKey(next.text)) return false
        return next.startMs - previous.endMs <= DUPLICATE_MERGE_GAP_MS
    }

    private fun duplicateKey(text: String): String =
        duplicatePunctuation.replace(text.lowercase(), "")

    private fun buildDraft(cues: List<SubtitleCue>): LessonSegmentDraft {
        val startMs = cues.first().startMs
        val endMs = cues.maxOf { it.endMs }
        return LessonSegmentDraft(
            startMs = startMs,
            endMs = endMs,
            cues = cues.toList(),
            text = composeText(cues),
            translation = composeTranslation(cues)
        )
    }
}
