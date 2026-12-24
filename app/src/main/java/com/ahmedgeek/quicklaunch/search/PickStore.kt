package com.ahmedgeek.quicklaunch.search

import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import java.io.File
import java.io.IOException

/**
 * What the user picks for what they type. After choosing Messages for "m" a couple of times, "m" puts
 * Messages first, whatever else starts with an M. Kept on the phone only. Main thread, file I/O on Bg.bg.
 */
class PickStore(dir: File) {
    private class Pick(val query: String, val key: String, var score: Float, var last: Long)

    private val file = File(dir, "picks.tsv")
    private val byQuery = HashMap<String, ArrayList<Pick>>()
    private var loaded = false

    /** Background: read the file. */
    fun load() {
        val list = ArrayList<Pick>()
        try {
            if (file.isFile) file.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 4) list.add(Pick(p[0], p[1], p[2].toFloatOrNull() ?: 0f, p[3].toLongOrNull() ?: 0L))
            }
        } catch (e: IOException) {
            Log.w("QL", "picks read failed", e)
        }
        Bg.main.post {
            if (!loaded) {
                loaded = true
                for (p in list) byQuery.getOrPut(p.query) { ArrayList(2) }.add(p)
            }
        }
    }

    fun record(normalizedQuery: String, key: String) {
        val q = normalizedQuery.trim()
        if (q.isEmpty() || q.length > 40 || key.indexOf('\t') >= 0) return
        val now = System.currentTimeMillis()
        val picks = byQuery.getOrPut(q) { ArrayList(2) }
        val existing = picks.firstOrNull { it.key == key }
        if (existing != null) {
            existing.score = strength(existing, now) + 1f
            existing.last = now
        } else {
            picks.add(Pick(q, key, 1f, now))
        }
        // Choosing something else is also a vote against the previous favourite.
        for (p in picks) if (p.key != key) p.score = strength(p, now) * 0.6f
        persist(now)
    }

    /** The usual choice for [normalizedQuery], once it has been made at least twice lately. */
    fun favorite(normalizedQuery: String): String? {
        val picks = byQuery[normalizedQuery.trim()] ?: return null
        val now = System.currentTimeMillis()
        val best = picks.maxByOrNull { strength(it, now) } ?: return null
        return if (strength(best, now) >= 1.5f) best.key else null
    }

    /** How often [key] was picked for [normalizedQuery] lately; 0 when never. */
    fun strength(normalizedQuery: String, key: String): Float =
        byQuery[normalizedQuery.trim()]?.firstOrNull { it.key == key }?.let { strength(it, System.currentTimeMillis()) } ?: 0f

    fun clear() {
        byQuery.clear()
        persist(System.currentTimeMillis())
    }

    private fun strength(p: Pick, now: Long): Float = Frecency.decay(p.score, p.last, now, HALF_LIFE_MS)

    private fun persist(now: Long) {
        if (byQuery.size > MAX_QUERIES) {
            val weakest = byQuery.entries.sortedBy { e -> e.value.maxOf { strength(it, now) } }.take(byQuery.size - MAX_QUERIES)
            for (e in weakest) byQuery.remove(e.key)
        }
        val lines = byQuery.values.flatten().filter { strength(it, now) > 0.1f }.map { "${it.query}\t${it.key}\t${it.score}\t${it.last}" }
        Bg.bg.post {
            try {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(lines.joinToString("\n"))
                if (!tmp.renameTo(file)) tmp.delete()
            } catch (e: IOException) {
                Log.w("QL", "picks write failed", e)
            }
        }
    }

    private companion object {
        const val MAX_QUERIES = 400
        const val HALF_LIFE_MS = 30.0 * 24 * 60 * 60 * 1000
    }
}
