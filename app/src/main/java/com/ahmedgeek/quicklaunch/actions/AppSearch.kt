package com.ahmedgeek.quicklaunch.actions

/**
 * "youtube cats" -> search YouTube for cats. A link template opened in the app itself (most apps
 * claim their own search URLs), or the app's ACTION_SEARCH activity when [template] is null.
 */
class AppSearch(val packageName: String, val label: String, val template: String?) {
    val key: String get() = "appsearch|$packageName"

    /** A browser's: the same web search the panel offers anyway. */
    val isWeb: Boolean get() = template != null && WEB.any { template.startsWith(it) }

    companion object {
        private val WEB = listOf("https://www.google.com/search", "https://search.brave.com/")

        /** Package -> search link with %s for the encoded query. */
        val TEMPLATES: Map<String, String> = mapOf(
            "com.google.android.youtube" to "https://www.youtube.com/results?search_query=%s",
            "com.google.android.apps.youtube.music" to "https://music.youtube.com/search?q=%s",
            "com.android.vending" to "market://search?q=%s&c=apps",
            "com.google.android.apps.maps" to "geo:0,0?q=%s",
            "com.spotify.music" to "spotify:search:%s",
            "com.amazon.mShop.android.shopping" to "https://www.amazon.com/s?k=%s",
            "com.reddit.frontpage" to "https://www.reddit.com/search/?q=%s",
            "com.twitter.android" to "https://x.com/search?q=%s",
            "org.wikipedia" to "https://en.wikipedia.org/wiki/Special:Search?search=%s",
            "com.github.android" to "https://github.com/search?q=%s",
            "com.netflix.mediaclient" to "https://www.netflix.com/search?q=%s",
            "tv.twitch.android.app" to "https://www.twitch.tv/search?term=%s",
            "com.ebay.mobile" to "https://www.ebay.com/sch/i.html?_nkw=%s",
            "com.pinterest" to "https://www.pinterest.com/search/pins/?q=%s",
            "com.android.chrome" to "https://www.google.com/search?q=%s",
            "com.sec.android.app.sbrowser" to "https://www.google.com/search?q=%s",
            "org.mozilla.firefox" to "https://www.google.com/search?q=%s",
            "com.brave.browser" to "https://search.brave.com/search?q=%s",
            "com.google.android.googlequicksearchbox" to "https://www.google.com/search?q=%s",
            "com.google.android.apps.photos" to "https://photos.google.com/search/%s",
            "com.google.android.apps.youtube.kids" to "https://www.youtubekids.com/search?q=%s",
        )
    }
}
