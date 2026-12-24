package com.ahmedgeek.quicklaunch.web

import android.os.SystemClock
import android.util.LruCache
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.settings.Prefs
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Live search suggestions as you type. A short pause between keystrokes sends a request; answers are
 * cached per query so backspacing is instant, and a request that is still waiting for a thread when the
 * next one comes is dropped. Until fresh results arrive, those for the previous letters stay up as long
 * as they still fit, so the list doesn't flicker.
 *
 * Google is asked twice at once: one service knows websites and answers, the other has the better list of
 * searches, with names and pictures. Whichever comes first is shown right away.
 */
class SuggestClient(private val prefs: Prefs) {
    private val queue = LinkedBlockingQueue<Runnable>()
    private val net = ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, queue) { r ->
        Thread(r, "ql-suggest").apply { isDaemon = true }
    }
    private val cache = LruCache<String, Suggestions>(160)

    /** The request being made (or about to be), so asking again for the same query changes nothing. */
    private var active: String? = null
    private var pending: Runnable? = null
    private var seq = 0

    /** The newest results, possibly only the half that has arrived, and the query they are for. */
    private var latest = Suggestions.NONE
    private var latestQuery = ""

    /** A query that got no answer (offline, say) isn't asked again right away. */
    private var failedKey: String? = null
    private var failedAt = 0L
    private var warmedAt = 0L

    private fun norm(q: String) = q.trim().lowercase(Locale.ROOT)
    private fun key(engine: SearchEngine, q: String) = engine.id + (if (prefs.richSuggestions) "+|" else "|") + norm(q)

    /** Main thread. Results for [query], or the previous ones that still fit what is typed. */
    fun current(query: String): Suggestions {
        cache.get(key(prefs.engine, query))?.let { return it }
        val q = norm(query)
        if (latestQuery.isEmpty() || !q.startsWith(latestQuery)) return Suggestions.NONE
        if (q == latestQuery) return latest
        // A website stays for a letter or two more; searches as long as they begin with what is typed.
        return Suggestions(latest.items.filter { if (it.navigation) q.length - latestQuery.length <= 2 else norm(it.text).startsWith(q) })
    }

    /** Nothing more is on its way for [query]. */
    fun settled(query: String): Boolean {
        if (!prefs.webSuggestions || query.isBlank() || query.length > MAX_LENGTH) return true
        val key = key(prefs.engine, query)
        return cache.get(key) != null || hasFailed(key)
    }

    private fun hasFailed(key: String) = key == failedKey && SystemClock.elapsedRealtime() - failedAt < RETRY_MS

    /** The panel just opened: get the TLS handshake out of the way before the first letter. */
    fun warmUp() {
        val now = SystemClock.elapsedRealtime()
        if (!prefs.webSuggestions || now - warmedAt < WARM_MS) return
        warmedAt = now
        val url = prefs.engine.warmUrl
        val connections = if (prefs.richSuggestions && prefs.engine.richUrl("a") != null) 2 else 1
        repeat(connections) { net.execute { Net.warm(url) } }
    }

    /** Main thread. [onResult] runs on main for each part that arrives while this is still what's typed. */
    fun request(query: String, onResult: () -> Unit) {
        val q = query.trim()
        if (q.isEmpty() || q.length > MAX_LENGTH || !prefs.webSuggestions) {
            cancel()
            return
        }
        val engine = prefs.engine
        val key = key(engine, q)
        if (key == active) return
        cancel()
        cache.get(key)?.let {
            latest = it
            latestQuery = norm(q)
            return
        }
        if (hasFailed(key)) return
        active = key
        val mySeq = seq
        val r = Runnable { send(engine, q, key, mySeq, onResult) }
        pending = r
        Bg.main.postDelayed(r, DEBOUNCE_MS)
    }

    private fun send(engine: SearchEngine, q: String, key: String, mySeq: Int, onResult: () -> Unit) {
        queue.clear() // older letters still waiting for a thread
        val richUrl = if (prefs.richSuggestions) engine.richUrl(q) else null
        var rich: Suggestions? = null
        var basic: Suggestions? = null
        var open = if (richUrl != null) 2 else 1

        fun arrived() {
            open--
            val merged = SuggestParser.merge(rich, basic)
            val complete = open == 0
            // Without the main half the answer is only good for now, not for keeping.
            if (complete && basic != null) cache.put(key, merged)
            if (mySeq != seq) return
            if (complete) {
                active = null
                if (basic == null) {
                    failedKey = key
                    failedAt = SystemClock.elapsedRealtime()
                }
            }
            if (merged.items.isNotEmpty() || merged.answer != null || (complete && basic != null)) {
                latest = merged
                latestQuery = norm(q)
            }
            onResult()
        }
        net.execute {
            val s = Net.text(engine.suggestUrl(q), TIMEOUT_MS)?.let { SuggestParser.parse(it) }
            Bg.main.post {
                basic = s
                arrived()
            }
        }
        if (richUrl != null) {
            net.execute {
                val s = Net.text(richUrl, TIMEOUT_MS)?.let { SuggestParser.parseRich(it) }
                Bg.main.post {
                    rich = s
                    arrived()
                }
            }
        }
    }

    // ---- Further searches ----------------------------------------------------------------------

    /** The last query whose further searches were asked for, answered or not. */
    private var furtherKey: String? = null

    /** Searches that go on from [query] with another word ("fold 8" -> "fold 8 case"); none until they are here. */
    fun following(query: String): List<Suggestion> = cache.get(key(prefs.engine, query) + " ")?.items ?: emptyList()

    /** Main thread. Asks for those, once per query; [onResult] runs on main when there are any. */
    fun requestFollowing(query: String, onResult: () -> Unit) {
        val q = query.trim()
        val engine = prefs.engine
        val key = key(engine, q) + " "
        if (!prefs.webSuggestions || q.isEmpty() || q.length > MAX_LENGTH || key == furtherKey || cache.get(key) != null) return
        furtherKey = key
        val rich = if (prefs.richSuggestions) engine.richUrl("$q ") else null
        net.execute {
            val body = Net.text(rich ?: engine.suggestUrl("$q "), TIMEOUT_MS)
            val found = body?.let { if (rich != null) SuggestParser.parseRich(it) else SuggestParser.parse(it) }
            if (found != null) {
                Bg.main.post {
                    cache.put(key, found)
                    onResult()
                }
            }
        }
    }

    /** Main thread. What was asked for is no longer wanted. */
    fun cancel() {
        pending?.let { Bg.main.removeCallbacks(it) }
        pending = null
        active = null
        seq++
    }

    private companion object {
        const val DEBOUNCE_MS = 55L
        const val TIMEOUT_MS = 3000
        const val MAX_LENGTH = 120
        const val RETRY_MS = 5_000L
        const val WARM_MS = 60_000L
    }
}
