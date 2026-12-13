package com.android.musicplayer.utils

import java.math.BigInteger

object NaturalNameComparator {
    private const val MAX_PREFIX_DIGITS = 6

    val comparator: Comparator<String> = Comparator { left, right ->
        compare(left, right)
    }

    fun compare(left: String, right: String): Int {
        val leftKey = SortKey.from(left)
        val rightKey = SortKey.from(right)

        if (leftKey.number != null && rightKey.number != null) {
            val numberCompare = leftKey.number.compareTo(rightKey.number)
            if (numberCompare != 0) return numberCompare
            // Equal track numbers such as 02 and 2 are ordered by their titles.
            val titleCompare = left.drop(leftKey.prefixLength)
                .compareTo(right.drop(rightKey.prefixLength), ignoreCase = true)
            if (titleCompare != 0) return titleCompare
        } else if (leftKey.number != null) {
            return -1
        } else if (rightKey.number != null) {
            return 1
        }

        return left.compareTo(right, ignoreCase = true).takeIf { it != 0 }
            ?: left.compareTo(right)
    }

    private data class SortKey(val number: BigInteger?, val prefixLength: Int) {
        companion object {
            fun from(value: String): SortKey {
                val digits = value.take(MAX_PREFIX_DIGITS).takeWhile { it.isDigit() }
                return SortKey(digits.takeIf { it.isNotEmpty() }?.let(::BigInteger), digits.length)
            }
        }
    }
}
