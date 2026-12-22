package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.SegmentContent
import com.android.musicplayer.learning.model.SubtitleCue

/**
 * One actual subtitle cue on the lesson's continuous playback timeline.
 *
 * Lesson segments (grouped subtitle blocks) remain the unit for optional quizzes
 * and stars. Playback and sentence controls use this flat cue timeline so the
 * video never pauses at a group boundary and every SRT cue can be selected.
 */
data class LessonCueItem(
    val index: Int,
    val segmentIndex: Int,
    val segmentId: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String?,
    val source: SubtitleCue
)

class LessonCueTimeline(val cues: List<LessonCueItem>) {

    val size: Int get() = cues.size

    fun get(index: Int): LessonCueItem? = cues.getOrNull(index)

    /**
     * Last cue whose start time is at or before [positionMs]; before the first
     * cue this is cue 0, and in a silent gap the previous cue stays active.
     * Clamping at [positionMs] > Long.MAX_VALUE is not needed for media time.
     */
    fun indexAt(positionMs: Long): Int {
        if (cues.isEmpty()) return 0
        var low = 0
        var high = cues.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    fun previousIndex(index: Int): Int? = (index - 1).takeIf { it in cues.indices }

    fun nextIndex(index: Int): Int? = (index + 1).takeIf { it in cues.indices }

    companion object {
        val EMPTY = LessonCueTimeline(emptyList())

        fun fromSegments(segments: List<SegmentContent>): LessonCueTimeline {
            data class Raw(
                val segmentIndex: Int,
                val segment: SegmentContent,
                val cue: SubtitleCue,
                val order: Int
            )

            val raw = ArrayList<Raw>()
            segments.forEachIndexed { segmentIndex, segment ->
                val cues = segment.cues.filter { it.text.isNotBlank() }
                if (cues.isNotEmpty()) {
                    cues.forEachIndexed { cueIndex, cue ->
                        raw.add(Raw(segmentIndex, segment, cue, cueIndex))
                    }
                } else if (segment.text.isNotBlank()) {
                    raw.add(
                        Raw(
                            segmentIndex = segmentIndex,
                            segment = segment,
                            cue = SubtitleCue(
                                startMs = segment.startMs,
                                endMs = segment.endMs,
                                text = segment.text,
                                translation = segment.translation
                            ),
                            order = 0
                        )
                    )
                }
            }
            val sorted = raw.sortedWith(
                compareBy<Raw> { it.cue.startMs }
                    .thenBy { it.cue.endMs }
                    .thenBy { it.segmentIndex }
                    .thenBy { it.order }
            )
            return LessonCueTimeline(
                sorted.mapIndexed { index, item ->
                    LessonCueItem(
                        index = index,
                        segmentIndex = item.segmentIndex,
                        segmentId = item.segment.id,
                        startMs = item.cue.startMs,
                        endMs = item.cue.endMs,
                        text = item.cue.text.trim(),
                        translation = item.cue.translation?.trim()?.takeIf { it.isNotEmpty() },
                        source = item.cue
                    )
                }
            )
        }
    }
}
