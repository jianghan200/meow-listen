package com.android.musicplayer.learning.model

/**
 * Netdisk HLS transcode presets exposed by the Baidu streaming endpoint.
 * The endpoint returns one media playlist per quality; the app performs its own
 * bandwidth-based switching because Baidu does not expose an ABR master playlist.
 */
enum class VideoQuality(
    val transcodeType: String,
    val label: String,
    /** Conservative estimate used for manual/auto selection, in bits per second. */
    val requiredBandwidthBps: Long
) {
    P144("M3U8_AUTO_144", "144P", 250_000L),
    P480("M3U8_AUTO_480", "480P", 800_000L),
    P720("M3U8_AUTO_720", "720P", 1_800_000L),
    P1080("M3U8_AUTO_1080", "1080P", 4_000_000L);

    fun next(): VideoQuality? = entries.getOrNull(ordinal + 1)
    fun previous(): VideoQuality? = entries.getOrNull(ordinal - 1)
}
