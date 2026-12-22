package com.android.musicplayer.learning.model

/**
 * One subtitle cue. Timing is in milliseconds from the start of the video.
 *
 * Subtitles supplied by users are frequently bilingual: an English line followed by a
 * Chinese translation.  Those are split into [text] and [translation] so the learning UI
 * can decide when (or whether) to reveal the translation.
 */
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null
)

/** Optional quiz/reward unit: a deterministic group of consecutive subtitle cues. */
data class LessonSegmentDraft(
    val startMs: Long,
    val endMs: Long,
    val cues: List<SubtitleCue>,
    val text: String,
    val translation: String?
)

class SubtitleParseException(message: String) : Exception(message)
