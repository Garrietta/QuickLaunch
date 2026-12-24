package com.ahmedgeek.quicklaunch.web

import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.settings.Prefs
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * What people are searching for right now, from Google Trends' public feed for this country. Shown under
 * your own recent searches while nothing is typed. Fetched at most once an hour, kept on disk in between.
 */
class Trends(cacheDir: File, private val prefs: Prefs) {
    private val file = File(cacheDir, "trends.tsv")

    @Volatile
    var list: List<Trend> = emptyList()
        private set
    private var loadedAt = 0L
    private var busy = false

    /** Main thread. [onChanged] runs on main if there is something new to show. */
    fun refresh(onChanged: () -> Unit) {
        val now = System.currentTimeMillis()
        if (!prefs.trending || busy || now - loadedAt < MAX_AGE_MS) return
        busy = true
        Bg.downloads.execute {
            var found: List<Trend>? = null
            var at = now
            if (list.isEmpty() && file.isFile) {
                found = read()
                at = file.lastModified()
            }
            if (found.isNullOrEmpty() || now - at > MAX_AGE_MS) {
                val country = Locale.getDefault().country.ifEmpty { "US" }
                val fresh = Net.text("https://trends.google.com/trending/rss?geo=$country", 6000)?.let { TrendsParser.parse(it) }.orEmpty()
                if (fresh.isNotEmpty()) {
                    found = fresh
                    at = now
                    write(fresh)
                } else {
                    at = now - MAX_AGE_MS + 5 * 60_000 // try again in five minutes
                }
            }
            val result = found
            Bg.main.post {
                busy = false
                loadedAt = at
                if (!result.isNullOrEmpty()) {
                    list = result
                    onChanged()
                }
            }
        }
    }

    private fun read(): List<Trend> = try {
        file.readLines().mapNotNull { l ->
            val p = l.split('\t')
            if (p[0].isBlank()) null else Trend(p[0], p.getOrNull(1)?.ifEmpty { null })
        }
    } catch (e: IOException) {
        emptyList()
    }

    private fun write(list: List<Trend>) {
        try {
            file.writeText(list.joinToString("\n") { it.query.replace('\t', ' ') + "\t" + it.traffic.orEmpty() })
        } catch (e: IOException) {
            Log.w("QL", "trends cache write failed", e)
        }
    }

    private companion object {
        const val MAX_AGE_MS = 60L * 60 * 1000
    }
}
