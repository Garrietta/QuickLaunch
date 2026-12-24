package com.ahmedgeek.quicklaunch.web

/** One live suggestion: a query to search for, or (Google only) a website to open. */
class Suggestion(
    val text: String,
    /** True when [text] is a URL to open rather than a query to search. */
    val navigation: Boolean = false,
    /** Page title for websites; for people, films, places and so on, what it is ("American singer"). */
    val description: String? = null,
    /** Proper name when it differs from the query ("Taylor Swift"). */
    val title: String? = null,
    val image: String? = null,
)

/** What came back for one query. */
class Suggestions(
    val items: List<Suggestion>,
    /** The search engine's own calculator or converter answer, without the leading "=". */
    val answer: String? = null,
) {
    companion object {
        val NONE = Suggestions(emptyList())
    }
}

/** Reads what the suggestion services send. Pure Kotlin for unit tests. */
object SuggestParser {
    /**
     * OpenSearch: `["query", ["s1", "s2"], ["d1", "d2"], [], {"google:suggesttype": [...]}]`. Google adds
     * the descriptions and the type list (QUERY / NAVIGATION / CALCULATOR ...); DuckDuckGo, Bing and Brave
     * send only the first two elements.
     */
    fun parse(body: String): Suggestions {
        val root = json(body) as? List<*> ?: return Suggestions.NONE
        val texts = root.getOrNull(1) as? List<*> ?: return Suggestions.NONE
        val descriptions = root.getOrNull(2) as? List<*>
        val meta = root.getOrNull(4) as? Map<*, *>
        val types = meta?.get("google:suggesttype") as? List<*>

        val out = ArrayList<Suggestion>(texts.size)
        val seen = HashSet<String>()
        var answer: String? = null
        for (i in texts.indices) {
            val text = (texts[i] as? String)?.trim() ?: continue
            if (text.isEmpty()) continue
            val type = types?.getOrNull(i) as? String
            if (type == "CALCULATOR" || text.startsWith("= ")) {
                if (answer == null) answer = text.removePrefix("=").trim().takeIf { it.isNotEmpty() }
                continue
            }
            if (type != null && type !in SEARCHABLE_TYPES) continue
            val nav = type == "NAVIGATION" || type == "PERSONALIZED_NAVIGATION" || (type == null && looksLikeUrl(text))
            if (!seen.add(text.lowercase())) continue
            val desc = (descriptions?.getOrNull(i) as? String)?.takeIf { it.isNotBlank() }
            out.add(Suggestion(text, nav, if (nav) desc else null))
        }
        return Suggestions(out, answer)
    }

    /**
     * What Google's own search box uses: `[[["taylor <b>swift</b>", 46, [...], {"zh": "Taylor Swift",
     * "zi": "American singer-songwriter", "zs": "https://...image"}], ...], ...]`. The bold marks what was
     * not typed; the last part is there for people, films, places and other known things.
     */
    fun parseRich(body: String): Suggestions {
        val root = json(body) as? List<*> ?: return Suggestions.NONE
        val rows = root.getOrNull(0) as? List<*> ?: return Suggestions.NONE
        val out = ArrayList<Suggestion>(rows.size)
        val seen = HashSet<String>()
        for (row in rows) {
            val r = row as? List<*> ?: continue
            val text = plain(r.getOrNull(0) as? String ?: continue)
            if (text.isEmpty() || text.startsWith("= ") || !seen.add(text.lowercase())) continue
            val about = r.getOrNull(3) as? Map<*, *>
            val what = (about?.get("zi") as? String)?.let(::plain)?.takeIf { it.isNotEmpty() }
            val image = (about?.get("zs") as? String)?.takeIf { it.startsWith("https://") }
            out.add(
                Suggestion(
                    text,
                    description = what,
                    title = if (what != null) (about?.get("zh") as? String)?.let(::plain)?.takeIf { it.isNotEmpty() } else null,
                    image = if (what != null) image else null,
                ),
            )
        }
        return Suggestions(out)
    }

    /** [rich] has the better list of searches; [basic] is the only one with websites and answers. */
    fun merge(rich: Suggestions?, basic: Suggestions?): Suggestions {
        if (rich == null || rich.items.isEmpty()) return basic ?: rich ?: Suggestions.NONE
        if (basic == null) return rich
        return Suggestions(rich.items + basic.items.filter { it.navigation }, basic.answer)
    }

    private fun json(body: String): Any? {
        val start = body.indexOf('[')
        if (start < 0) return null
        return try {
            MiniJson.parse(body.substring(start))
        } catch (e: MiniJson.ParseException) {
            null
        }
    }

    /** Text of a small HTML fragment. */
    internal fun plain(html: String): String {
        val sb = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val c = html[i]
            if (c == '<') {
                val end = html.indexOf('>', i)
                if (end < 0) break
                i = end + 1
                continue
            }
            if (c == '&') {
                val end = html.indexOf(';', i)
                if (end in i + 2..i + 9) {
                    val name = html.substring(i + 1, end)
                    val ch = when {
                        name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.toChar()
                        name.startsWith("#") -> name.substring(1).toIntOrNull()?.toChar()
                        else -> ENTITIES[name]
                    }
                    if (ch != null) {
                        sb.append(ch)
                        i = end + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString().trim()
    }

    private val ENTITIES = mapOf("amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'', "nbsp" to ' ')
    private val SEARCHABLE_TYPES = setOf("QUERY", "NAVIGATION", "ENTITY", "PERSONALIZED_QUERY", "PERSONALIZED_NAVIGATION")

    private fun looksLikeUrl(s: String): Boolean = s.startsWith("http://") || s.startsWith("https://")
}

/** A search many people are making right now. */
class Trend(val query: String, val traffic: String?)

/** Google Trends' daily feed (RSS). Only titles and traffic are read. Pure Kotlin. */
object TrendsParser {
    fun parse(xml: String): List<Trend> {
        val out = ArrayList<Trend>()
        var at = xml.indexOf("<item>")
        while (at >= 0) {
            val end = xml.indexOf("</item>", at).let { if (it < 0) xml.length else it }
            val item = xml.substring(at, end)
            val title = between(item, "<title>", "</title>")
            if (!title.isNullOrBlank()) {
                out.add(Trend(SuggestParser.plain(title.removePrefix("<![CDATA[").removeSuffix("]]>")), between(item, "<ht:approx_traffic>", "</ht:approx_traffic>")?.trim()))
            }
            at = xml.indexOf("<item>", end)
        }
        return out
    }

    private fun between(s: String, open: String, close: String): String? {
        val a = s.indexOf(open)
        if (a < 0) return null
        val b = s.indexOf(close, a)
        return if (b < 0) null else s.substring(a + open.length, b)
    }
}
