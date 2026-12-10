package com.ahmedgeek.quicklaunch.web

import java.net.URLEncoder

/** Where typed web searches go and where live suggestions come from. */
enum class SearchEngine(
    val id: String,
    val label: String,
    private val searchUrl: String,
    private val suggestUrl: String,
) {
    GOOGLE("google", "Google", "https://www.google.com/search?q=%s", "https://www.google.com/complete/search?client=chrome&q=%s"),
    DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?type=list&q=%s"),
    BING("bing", "Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s"),
    BRAVE("brave", "Brave", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s"),
    ;

    fun searchUrl(query: String): String = searchUrl.replace("%s", encode(query))

    fun suggestUrl(query: String): String = suggestUrl.replace("%s", encode(query))

    /** Only Google's chrome client returns website (navigation) suggestions. */
    val hasSiteSuggestions: Boolean get() = this == GOOGLE

    companion object {
        fun byId(id: String?): SearchEngine = entries.firstOrNull { it.id == id } ?: GOOGLE

        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}
