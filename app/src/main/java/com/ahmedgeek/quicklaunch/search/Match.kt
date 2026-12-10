package com.ahmedgeek.quicklaunch.search

/**
 * Tiered text match for things that are not apps (actions, settings, contacts, notifications).
 * Same tiers as [Ranker] without frecency: exact > prefix > word prefix > initials > substring.
 * Pure Kotlin.
 */
object Match {
    const val NONE = Int.MIN_VALUE
    const val EXACT = 6000
    const val PREFIX = 5000
    const val WORD_PREFIX = 4000
    const val INITIALS = 3000
    const val SUBSTRING = 2000

    /** Precomputed form of a label, built once per item. */
    class Target(label: String) {
        val norm: String = TextNormalizer.normalize(label)
        val words: Array<String> = TextNormalizer.splitWords(label)
        val initials: String = TextNormalizer.initials(words)
    }

    /** [q] must already be normalized; a trailing space is ignored here. */
    fun score(t: Target, q: String): Int {
        val query = q.trimEnd()
        if (query.isEmpty() || t.norm.isEmpty()) return NONE
        val label = t.norm
        val penalty = label.length.coerceAtMost(200)
        if (label == query) return EXACT - penalty
        if (label.startsWith(query)) return PREFIX - penalty
        val wi = wordPrefix(t.words, query)
        if (wi >= 0) return WORD_PREFIX - wi * 4 - penalty
        if (query.length >= 2 && query.indexOf(' ') < 0 && t.initials.startsWith(query)) return INITIALS - penalty
        if (query.length >= 3) {
            val at = label.indexOf(query)
            if (at >= 0) return SUBSTRING - (at * 4).coerceAtMost(400) - penalty
        }
        return NONE
    }

    /** Best score over several aliases of the same thing. */
    fun best(targets: Array<Target>, q: String): Int {
        var best = NONE
        for (t in targets) {
            val s = score(t, q)
            if (s > best) best = s
        }
        return best
    }

    /** Index of the first word starting with q; for multi-word q, every token must prefix a later word in order. */
    private fun wordPrefix(words: Array<String>, q: String): Int {
        val space = q.indexOf(' ')
        if (space < 0) {
            for (i in words.indices) if (words[i].startsWith(q)) return i
            return -1
        }
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        var pos = 0
        var first = -1
        for (tok in tokens) {
            var found = -1
            for (i in pos until words.size) {
                if (words[i].startsWith(tok)) {
                    found = i
                    break
                }
            }
            if (found < 0) return -1
            if (first < 0) first = found
            pos = found + 1
        }
        return first
    }

    /** Every whitespace-separated token of [q] appears as a word prefix somewhere in [t], in any order. */
    fun allTokens(t: Target, q: String): Boolean {
        val tokens = q.trim().split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        for (tok in tokens) {
            if (t.words.none { it.startsWith(tok) }) return false
        }
        return true
    }
}
