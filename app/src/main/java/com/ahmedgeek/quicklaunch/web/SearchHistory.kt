package com.ahmedgeek.quicklaunch.web

import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.search.Match
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import java.io.File
import java.io.IOException

/**
 * Past web searches and opened websites, most recent and most repeated first. Kept on device only,
 * in a small tab-separated file. Mutated on the main thread, written on the background thread.
 */
class SearchHistory(dir: File) {
    class Entry(val text: String, val url: String?, var count: Int, var last: Long) {
        val isSite: Boolean get() = url != null
        val match = Match.Target(text)
    }

    private val file = File(dir, "history.tsv")
    private val entries = ArrayList<Entry>()
    @Volatile
    private var loaded = false

    fun load() {
        val list = ArrayList<Entry>()
        try {
            if (file.isFile) {
                file.forEachLine { line ->
                    val p = line.split('\t')
                    if (p.size >= 4) {
                        list.add(Entry(p[3], p.getOrNull(4)?.takeIf { it.isNotEmpty() }, p[1].toIntOrNull() ?: 1, p[2].toLongOrNull() ?: 0L))
                    }
                }
            }
        } catch (e: IOException) {
            Log.w("QL", "history read failed", e)
        }
        Bg.main.post {
            if (!loaded) {
                entries.clear()
                entries.addAll(list)
                loaded = true
            }
        }
    }

    fun record(query: String) = add(query.trim(), null)

    fun recordSite(url: String, title: String?) = add(title?.takeIf { it.isNotBlank() } ?: Sites.display(url), url)

    private fun add(text: String, url: String?) {
        if (text.isEmpty()) return
        val clean = text.replace('\t', ' ').replace('\n', ' ')
        val existing = entries.firstOrNull { it.url == url && it.text.equals(clean, ignoreCase = true) }
        val now = System.currentTimeMillis()
        if (existing != null) {
            existing.count++
            existing.last = now
        } else {
            entries.add(Entry(clean, url, 1, now))
            if (entries.size > MAX) entries.minByOrNull { score(it, now) }?.let { entries.remove(it) }
        }
        persist()
    }

    /** Remove the entry a row was built from (rows carry the text and URL, not the entry). */
    fun forget(text: String, url: String?) {
        val hit = entries.filter { it.url == url && it.text.equals(text, ignoreCase = true) }
        if (hit.isEmpty()) return
        entries.removeAll(hit.toSet())
        persist()
    }

    fun clear() {
        entries.clear()
        persist()
    }

    /** Most recent searches and websites, for the empty panel. */
    fun recent(max: Int): List<Entry> = entries.sortedByDescending { it.last }.take(max)

    /** Past searches and sites matching what is typed, best first. */
    fun search(raw: String, max: Int): List<Entry> {
        val q = TextNormalizer.normalize(raw)
        if (q.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return entries.mapNotNull { e ->
            val s = Match.score(e.match, q)
            val siteHit = e.url != null && Sites.host(e.url).startsWith(q.replace(" ", ""))
            if (s == Match.NONE && !siteHit) return@mapNotNull null
            if (s == Match.EXACT - e.match.norm.length && !e.isSite) return@mapNotNull null // the row "Search for <q>" covers it
            (maxOf(s, Match.WORD_PREFIX) + score(e, now)) to e
        }.sortedByDescending { it.first }.take(max).map { it.second }
    }

    private fun score(e: Entry, now: Long): Int {
        val ageDays = ((now - e.last) / 86_400_000L).toInt().coerceAtLeast(0)
        return (e.count.coerceAtMost(20) * 20) - ageDays.coerceAtMost(300)
    }

    private fun persist() {
        val snapshot = entries.map { "${if (it.isSite) "S" else "Q"}\t${it.count}\t${it.last}\t${it.text}\t${it.url.orEmpty()}" }
        Bg.bg.post {
            try {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(snapshot.joinToString("\n"))
                if (!tmp.renameTo(file)) tmp.delete()
            } catch (e: IOException) {
                Log.w("QL", "history write failed", e)
            }
        }
    }

    private companion object {
        const val MAX = 300
    }
}
