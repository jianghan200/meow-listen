package com.android.musicplayer.utils

object NaturalNameComparator {
    val comparator: Comparator<String> = Comparator(::compare)

    /** Compare every numeric run (第 2 集, S2E10), including numbers too long for Long.
     * Defer differences in padding and case until after the rest of the title.
     */
    fun compare(left: String, right: String): Int {
        var a = 0
        var b = 0
        while (a < left.length && b < right.length) {
            val aDigit = left[a].isDigit()
            val bDigit = right[b].isDigit()
            if (aDigit != bDigit) return if (aDigit) -1 else 1
            if (!aDigit) {
                val order = left[a].lowercaseChar().compareTo(right[b].lowercaseChar())
                if (order != 0) return order
                a++
                b++
                continue
            }

            val leftEnd = left.numberEnd(a)
            val rightEnd = right.numberEnd(b)
            while (a < leftEnd && left[a].digitToInt() == 0) a++
            while (b < rightEnd && right[b].digitToInt() == 0) b++
            val lengthOrder = (leftEnd - a).compareTo(rightEnd - b)
            if (lengthOrder != 0) return lengthOrder
            while (a < leftEnd) {
                val order = left[a++].digitToInt() - right[b++].digitToInt()
                if (order != 0) return order
            }
        }
        return (left.length - a).compareTo(right.length - b).takeIf { it != 0 }
            ?: left.compareTo(right, ignoreCase = true).takeIf { it != 0 }
            ?: left.compareTo(right)
    }

    private fun String.numberEnd(start: Int): Int {
        var end = start
        while (end < length && this[end].isDigit()) end++
        return end
    }
}
