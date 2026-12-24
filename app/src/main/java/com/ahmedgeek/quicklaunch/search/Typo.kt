package com.ahmedgeek.quicklaunch.search

/**
 * One slip of the finger: a letter missing, doubled, swapped with its neighbour or simply wrong.
 * "calender" finds Calendar, "spotfy" finds Spotify. Pure Kotlin.
 */
object Typo {
    /** Shortest query worth forgiving; under this almost anything is one letter from something. */
    const val MIN_LENGTH = 4

    /** Whether typing [q] was probably an attempt at [word], or at its beginning. */
    fun matches(word: String, q: String): Boolean {
        if (q.length < MIN_LENGTH || word.length < MIN_LENGTH - 1) return false
        // The first letter is almost never the wrong one, and requiring it avoids most accidents.
        if (word[0] != q[0]) return false
        for (len in q.length - 1..q.length + 1) {
            if (len < MIN_LENGTH - 1 || len > word.length) continue
            if (oneEdit(word, len, q)) return true
        }
        return false
    }

    /** Whether [q] is all of [name] with one slip in it: not the start of something longer, but this very name. */
    fun isWhole(name: String, q: String): Boolean =
        q.length > MIN_LENGTH && name.isNotEmpty() && name[0] == q[0] && oneEdit(name, name.length, q)

    /** True when the first [n] letters of [a] become [b] with at most one insert, delete, change or swap. */
    private fun oneEdit(a: String, n: Int, b: String): Boolean {
        val m = b.length
        if (Math.abs(n - m) > 1) return false
        var i = 0
        while (i < n && i < m && a[i] == b[i]) i++
        if (i == n && i == m) return true
        return when {
            n == m -> rest(a, i + 1, n, b, i + 1, m) ||
                (i + 1 < n && a[i] == b[i + 1] && a[i + 1] == b[i] && rest(a, i + 2, n, b, i + 2, m))
            n > m -> rest(a, i + 1, n, b, i, m)
            else -> rest(a, i, n, b, i + 1, m)
        }
    }

    private fun rest(a: String, ai: Int, an: Int, b: String, bi: Int, bm: Int): Boolean =
        an - ai == bm - bi && a.regionMatches(ai, b, bi, bm - bi)
}
