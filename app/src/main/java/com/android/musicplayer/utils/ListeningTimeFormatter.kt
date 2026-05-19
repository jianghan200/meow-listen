package com.android.musicplayer.utils

object ListeningTimeFormatter {

    fun format(millis: Long): String {
        val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours}小时${minutes}分"
            hours > 0L -> "${hours}小时"
            minutes > 0L -> "${minutes}分钟"
            else -> "0分钟"
        }
    }

    fun levelFor(millis: Long): Int {
        val minutes = (millis / 60_000L).coerceAtLeast(0L)
        return (minutes / 60L + 1L).coerceAtMost(99L).toInt()
    }

    fun millisUntilNextLevel(millis: Long): Long {
        val levelMillis = 60L * 60_000L
        val remainder = millis % levelMillis
        return if (remainder == 0L && millis > 0L) levelMillis else levelMillis - remainder
    }
}
