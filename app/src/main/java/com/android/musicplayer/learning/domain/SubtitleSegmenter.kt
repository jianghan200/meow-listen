package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.LessonSegmentDraft
import com.android.musicplayer.learning.model.SubtitleCue

/**
 * Groups subtitle cues into short, watchable learning segments.
 *
 * The grouping is intentionally deterministic: pauses end a segment, and hard caps keep
 * every segment short enough for a child to finish in one sitting.  No AI is required for
 * this step, which makes the offline parser path fully reproducible.
 */
object SubtitleSegmenter {

    data class Config(
        val pauseMs: Long = 2_500L,
        val maxDurationMs: Long = 30_000L,
        val maxCues: Int = 6,
        val maxChars: Int = 280
    )

    fun group(cues: List<SubtitleCue>, config: Config = Config()): List<LessonSegmentDraft> {
        if (cues.isEmpty()) return emptyList()
        val sorted = cues.sortedWith(compareBy<SubtitleCue> { it.startMs }.thenBy { it.endMs })
        val result = ArrayList<LessonSegmentDraft>()
        var current = ArrayList<SubtitleCue>()

        fun flush() {
            if (current.isEmpty()) return
            result.add(buildDraft(current))
            current = ArrayList()
        }

        for (cue in sorted) {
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

    private fun buildDraft(cues: List<SubtitleCue>): LessonSegmentDraft {
        val startMs = cues.first().startMs
        val endMs = cues.maxOf { it.endMs }
        val text = cues.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
        val translations = cues.mapNotNull { it.translation?.takeIf { t -> t.isNotBlank() } }
        return LessonSegmentDraft(
            startMs = startMs,
            endMs = endMs,
            cues = cues.toList(),
            text = text,
            translation = translations.takeIf { it.isNotEmpty() }?.joinToString(" ")
        )
    }
}
