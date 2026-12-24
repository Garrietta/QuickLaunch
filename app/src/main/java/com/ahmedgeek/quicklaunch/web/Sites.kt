package com.ahmedgeek.quicklaunch.web

/**
 * Website helpers. A small built-in map lets "youtube" offer youtube.com instantly, before (or without)
 * live suggestions; Google's navigation suggestions cover everything else. Pure Kotlin.
 */
object Sites {
    /** Normalized name -> host. Names are what people type, not necessarily the brand's spelling. */
    private val KNOWN: Map<String, String> = linkedMapOf(
        "youtube" to "youtube.com", "youtube music" to "music.youtube.com", "google" to "google.com",
        "gmail" to "mail.google.com", "google drive" to "drive.google.com", "drive" to "drive.google.com",
        "google docs" to "docs.google.com", "google sheets" to "sheets.google.com", "google photos" to "photos.google.com",
        "google maps" to "maps.google.com", "maps" to "maps.google.com", "google calendar" to "calendar.google.com",
        "calendar" to "calendar.google.com", "google keep" to "keep.google.com", "keep" to "keep.google.com",
        "gemini" to "gemini.google.com", "claude" to "claude.ai", "chatgpt" to "chatgpt.com", "openai" to "openai.com",
        "perplexity" to "perplexity.ai", "copilot" to "copilot.microsoft.com", "github" to "github.com",
        "reddit" to "reddit.com", "x" to "x.com", "twitter" to "x.com", "facebook" to "facebook.com",
        "instagram" to "instagram.com", "threads" to "threads.net", "bluesky" to "bsky.app", "tiktok" to "tiktok.com",
        "linkedin" to "linkedin.com", "pinterest" to "pinterest.com", "snapchat" to "snapchat.com",
        "whatsapp" to "web.whatsapp.com", "messenger" to "messenger.com", "discord" to "discord.com",
        "slack" to "slack.com", "telegram" to "web.telegram.org", "netflix" to "netflix.com", "hulu" to "hulu.com",
        "disney plus" to "disneyplus.com", "disney" to "disneyplus.com", "max" to "max.com", "hbo max" to "max.com",
        "prime video" to "primevideo.com", "spotify" to "open.spotify.com", "twitch" to "twitch.tv",
        "amazon" to "amazon.com", "ebay" to "ebay.com", "walmart" to "walmart.com", "target" to "target.com",
        "best buy" to "bestbuy.com", "etsy" to "etsy.com", "costco" to "costco.com", "home depot" to "homedepot.com",
        "wikipedia" to "wikipedia.org", "imdb" to "imdb.com", "espn" to "espn.com", "weather" to "weather.com",
        "cnn" to "cnn.com", "bbc" to "bbc.com", "nytimes" to "nytimes.com", "new york times" to "nytimes.com",
        "the verge" to "theverge.com", "verge" to "theverge.com", "android authority" to "androidauthority.com",
        "sammobile" to "sammobile.com", "9to5google" to "9to5google.com", "xda" to "xda-developers.com",
        "stack overflow" to "stackoverflow.com", "stackoverflow" to "stackoverflow.com", "paypal" to "paypal.com",
        "venmo" to "venmo.com", "cash app" to "cash.app", "chase" to "chase.com", "outlook" to "outlook.live.com",
        "microsoft" to "microsoft.com", "apple" to "apple.com", "samsung" to "samsung.com", "zillow" to "zillow.com",
        "uber" to "uber.com", "doordash" to "doordash.com", "airbnb" to "airbnb.com", "yelp" to "yelp.com",
        "duolingo" to "duolingo.com", "notion" to "notion.so", "figma" to "figma.com", "canva" to "canva.com",
        "dropbox" to "dropbox.com", "home assistant" to "home-assistant.io", "nabu casa" to "nabucasa.com",
        "plex" to "app.plex.tv", "steam" to "store.steampowered.com", "epic games" to "epicgames.com",
    )

    /** Host for a typed name or app label ("YouTube" -> youtube.com), or null. Takes a normalized string. */
    fun known(normalizedName: String): String? = KNOWN[normalizedName.trim()]

    /** Hosts whose names start with what was typed, for partial queries like "yout". At most [max]. */
    fun knownByPrefix(normalizedQuery: String, max: Int): List<Pair<String, String>> {
        val q = normalizedQuery.trim()
        if (q.length < 3) return emptyList()
        val out = ArrayList<Pair<String, String>>(max)
        for ((name, host) in KNOWN) {
            if (name.startsWith(q) && out.none { it.second == host }) out.add(name to host)
            if (out.size >= max) break
        }
        return out
    }

    /** "https://www.youtube.com/watch?v=1" -> "youtube.com". */
    fun host(url: String): String {
        var s = url
        val scheme = s.indexOf("://")
        if (scheme in 1..10) s = s.substring(scheme + 3)
        val end = s.indexOfAny(charArrayOf('/', '?', '#', ':'))
        if (end >= 0) s = s.substring(0, end)
        s = s.lowercase()
        return if (s.startsWith("www.")) s.substring(4) else s
    }

    /** The name in the address: "https://en.wikipedia.org/x" -> "wikipedia". */
    fun name(url: String): String {
        val labels = host(url).split('.')
        return if (labels.size < 2) labels[0] else labels[labels.size - 2]
    }

    /** What a website row shows: host plus path, no scheme, no "www.", no bare trailing slash. */
    fun display(url: String): String {
        var s = url
        val scheme = s.indexOf("://")
        if (scheme in 1..10) s = s.substring(scheme + 3)
        if (s.startsWith("www.", ignoreCase = true)) s = s.substring(4)
        if (s.endsWith("/") && s.indexOf('/') == s.length - 1) s = s.dropLast(1)
        return s
    }

    fun urlFor(host: String): String = "https://$host/"

    /**
     * Whether [host] plausibly belongs to an app called [normalizedLabel] ("youtube" ~ youtube.com,
     * m.youtube.com; "youtube music" ~ music.youtube.com). Used to pair a website with the top app.
     */
    fun belongsTo(host: String, normalizedLabel: String): Boolean {
        val squashed = normalizedLabel.replace(" ", "")
        if (squashed.length < 3) return false
        val labels = host.split('.')
        if (labels.size < 2) return false
        // The site's own name must be the app's name: chromecast.com is not Chrome's site.
        val registrable = labels[labels.size - 2]
        return registrable == squashed || known(normalizedLabel) == host
    }
}
