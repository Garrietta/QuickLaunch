package com.ahmedgeek.quicklaunch.web

import java.net.URLEncoder
import java.util.Locale

/** Where typed web searches go and where live suggestions come from. */
enum class SearchEngine(
    val id: String,
    val label: String,
    private val searchUrl: String,
    private val suggestUrl: String,
    /** Second, richer source with names, descriptions and pictures. Google only. */
    private val richUrl: String? = null,
) {
    GOOGLE(
        "google", "Google", "https://www.google.com/search?q=%s",
        "https://www.google.com/complete/search?client=chrome-omni&gs_ri=chrome-ext-ansg&xssi=t&oit=1&q=%s",
        "https://www.google.com/complete/search?client=gws-wiz&xssi=t&hl=%l&gl=%c&q=%s",
    ),
    DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?type=list&q=%s"),
    BING("bing", "Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s"),
    BRAVE("brave", "Brave", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s"),
    ;

    fun searchUrl(query: String): String = searchUrl.replace("%s", encode(query))

    fun suggestUrl(query: String): String = suggestUrl.replace("%s", encode(query))

    fun richUrl(query: String, locale: Locale = Locale.getDefault()): String? = richUrl
        ?.replace("%l", locale.language.ifEmpty { "en" })
        ?.replace("%c", locale.country.ifEmpty { "US" })
        ?.replace("%s", encode(query))

    /** Something tiny on the same server, to open the connection before the first keystroke. */
    val warmUrl: String get() = if (this == GOOGLE) "https://www.google.com/generate_204" else suggestUrl("a")

    companion object {
        fun byId(id: String?): SearchEngine = entries.firstOrNull { it.id == id } ?: GOOGLE

        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}
