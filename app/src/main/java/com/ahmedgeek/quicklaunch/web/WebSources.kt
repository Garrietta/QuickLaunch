package com.ahmedgeek.quicklaunch.web

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.search.Match
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import com.ahmedgeek.quicklaunch.settings.Prefs
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Live search suggestions as you type. Requests are debounced, run one at a time on their own thread,
 * and cached per query so backspacing is instant. Results for an older prefix are shown (filtered)
 * until the fresh ones arrive, so the list does not flicker.
 */
class SuggestClient(private val prefs: Prefs) {
    private val net = Executors.newSingleThreadExecutor { r -> Thread(r, "ql-suggest").apply { isDaemon = true } }
    private val cache = LruCache<String, List<Suggestion>>(96)
    private var pending: Runnable? = null
    private var seq = 0
    private var lastQuery: String? = null
    private var lastResults: List<Suggestion> = emptyList()

    private fun key(q: String) = prefs.engine.id + "|" + q.trim().lowercase(Locale.ROOT)

    /** Main thread. Exact cached results, or the previous results still consistent with [query]. */
    fun current(query: String): List<Suggestion> {
        cache.get(key(query))?.let { return it }
        val prev = lastQuery ?: return emptyList()
        val q = query.trim().lowercase(Locale.ROOT)
        if (!q.startsWith(prev.trim().lowercase(Locale.ROOT))) return emptyList()
        return lastResults.filter { it.navigation || it.text.lowercase(Locale.ROOT).startsWith(q) }
    }

    /** Main thread. [onResult] runs on main only if this is still the latest request. */
    fun request(query: String, onResult: () -> Unit) {
        pending?.let { Bg.main.removeCallbacks(it) }
        pending = null
        val q = query.trim()
        if (q.isEmpty() || !prefs.webSuggestions) return
        val hit = cache.get(key(q))
        if (hit != null) {
            lastQuery = q
            lastResults = hit
            return
        }
        val mySeq = ++seq
        val engine = prefs.engine
        val r = Runnable {
            net.execute {
                val results = fetch(engine, q)
                Bg.main.post {
                    if (results != null) cache.put(engine.id + "|" + q.lowercase(Locale.ROOT), results)
                    if (mySeq == seq) {
                        if (results != null) {
                            lastQuery = q
                            lastResults = results
                        }
                        onResult()
                    }
                }
            }
        }
        pending = r
        Bg.main.postDelayed(r, DEBOUNCE_MS)
    }

    fun cancel() {
        pending?.let { Bg.main.removeCallbacks(it) }
        pending = null
        seq++
    }

    private fun fetch(engine: SearchEngine, q: String): List<Suggestion>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(engine.suggestUrl(q)).openConnection() as HttpURLConnection
            conn.connectTimeout = 2500
            conn.readTimeout = 3000
            conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) QuickLaunch")
            if (conn.responseCode != 200) return null
            val cs = conn.contentType?.substringAfter("charset=", "")?.trim()?.trim('"')?.takeIf { it.isNotEmpty() } ?: "UTF-8"
            val body = String(conn.inputStream.use { it.readBytes() }, java.nio.charset.Charset.forName(cs))
            SuggestParser.parse(body).take(MAX)
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            Log.w("QL", "suggest failed", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 90L
        const val MAX = 8
    }
}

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

    fun remove(e: Entry) {
        entries.remove(e)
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

    /** Most recent searches (not sites), for the empty query. */
    fun recent(max: Int): List<Entry> = entries.filter { !it.isSite }.sortedByDescending { it.last }.take(max)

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

/** Opens web pages in the default browser, so a website never gets swallowed by its own app via app links. */
object Browser {
    @Volatile
    private var cached: String? = null

    fun defaultBrowser(context: Context): String? {
        cached?.let { return it.ifEmpty { null } }
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val pkg = try {
            context.packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        } catch (e: RuntimeException) {
            null
        }
        // "android" is the chooser: several browsers and none set as default.
        val result = if (pkg == null || pkg == "android") "" else pkg
        cached = result
        return result.ifEmpty { null }
    }

    /** Call when the default browser may have changed (package events). */
    fun invalidate() {
        cached = null
    }

    fun open(context: Context, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        defaultBrowser(context)?.let { intent.setPackage(it) }
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            try {
                context.startActivity(intent.setPackage(null))
                true
            } catch (e2: RuntimeException) {
                false
            }
        } catch (e: RuntimeException) {
            Log.w("QL", "open in browser failed", e)
            false
        }
    }
}
