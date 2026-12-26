package com.android.musicplayer.learning.domain

/**
 * 片中小考的触发频率。
 *
 * - [Time]：播放时间每经过指定秒数，在最近的句末轻停出题；
 * - [Lines]：每播放完指定数量的台词字幕句，在句末轻停出题；
 * - [Off]：不插入片中小考，只保留片尾结课挑战。
 */
sealed interface VideoQuizFrequency {
    data class Time(val seconds: Int) : VideoQuizFrequency
    data class Lines(val count: Int) : VideoQuizFrequency
    data object Off : VideoQuizFrequency

    companion object {
        const val DEFAULT_TIME_SECONDS = 180

        val DEFAULT: VideoQuizFrequency = Time(DEFAULT_TIME_SECONDS)

        val TIME_OPTIONS: List<VideoQuizFrequency> = listOf(15, 30, 60, 90, 120, 180, 300)
            .map(::Time)

        val LINE_OPTIONS: List<VideoQuizFrequency> = listOf(5, 10).map(::Lines)

        val ALL_OPTIONS: List<VideoQuizFrequency> = TIME_OPTIONS + LINE_OPTIONS + Off
    }
}
