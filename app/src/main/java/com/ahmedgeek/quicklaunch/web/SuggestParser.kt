package com.ahmedgeek.quicklaunch.web

/** One live suggestion: a query to search for, or (Google only) a website to open. */
class Suggestion(
    val text: String,
    /** True when [text] is a URL to open rather than a query to search. */
    val navigation: Boolean,
    /** Page title for navigation suggestions, when the engine sends one. */
    val description: String?,
)

/**
 * Parses OpenSearch suggestion payloads: `["query", ["s1", "s2"], ["d1", "d2"], [], {"google:suggesttype": [...]}]`.
 * Google's chrome client adds the descriptions and the type list (QUERY / NAVIGATION / ENTITY ...);
 * DuckDuckGo, Bing and Brave send only the first two elements. Pure Kotlin for unit tests.
 */
object SuggestParser {
    fun parse(body: String): List<Suggestion> {
        val start = body.indexOf('[')
        if (start < 0) return emptyList()
        val root = try {
            MiniJson.parse(body.substring(start))
        } catch (e: MiniJson.ParseException) {
            return emptyList()
        } as? List<*> ?: return emptyList()

        val texts = root.getOrNull(1) as? List<*> ?: return emptyList()
        val descriptions = root.getOrNull(2) as? List<*>
        val meta = root.getOrNull(4) as? Map<*, *>
        val types = meta?.get("google:suggesttype") as? List<*>

        val out = ArrayList<Suggestion>(texts.size)
        val seen = HashSet<String>()
        for (i in texts.indices) {
            val text = (texts[i] as? String)?.trim() ?: continue
            if (text.isEmpty()) continue
            val type = types?.getOrNull(i) as? String
            // Calculator answers ("= 84") and other non-search types duplicate our own rows.
            if (type != null && type !in SEARCHABLE_TYPES) continue
            if (text.startsWith("= ")) continue
            val nav = type == "NAVIGATION" || (type == null && looksLikeUrl(text))
            val key = text.lowercase()
            if (!seen.add(key)) continue
            val desc = (descriptions?.getOrNull(i) as? String)?.takeIf { it.isNotBlank() }
            out.add(Suggestion(text, nav, desc))
        }
        return out
    }

    private val SEARCHABLE_TYPES = setOf("QUERY", "NAVIGATION", "ENTITY", "PERSONALIZED_QUERY", "PERSONALIZED_NAVIGATION")

    private fun looksLikeUrl(s: String): Boolean = s.startsWith("http://") || s.startsWith("https://")
}
