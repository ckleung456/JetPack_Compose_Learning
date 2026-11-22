package com.example.shared.lib.text

import kotlin.math.max
import kotlin.math.min

object EditDistance {
    /**
     * Damerau-Levenshtein distance (optimal string alignment): the number of single-character insertions,
     * deletions, substitutions and adjacent swaps needed to turn [a] into [b]. "opne" -> "open" is 1.
     */
    fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = min(min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = min(d[i][j], d[i - 2][j - 2] + 1)
                }
            }
        }
        return d[a.length][b.length]
    }

    /** 1.0 for equal strings down to 0.0 for completely different ones. */
    fun similarity(a: String, b: String): Double {
        val longest = max(a.length, b.length)
        if (longest == 0) return 1.0
        return 1.0 - damerauLevenshtein(a, b).toDouble() / longest
    }
}
