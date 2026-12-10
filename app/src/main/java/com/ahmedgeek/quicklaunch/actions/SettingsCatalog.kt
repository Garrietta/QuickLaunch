package com.ahmedgeek.quicklaunch.actions

import com.ahmedgeek.quicklaunch.search.Match

/** System settings pages findable by name, like Finder and Spotlight do. */
object SettingsCatalog {
    class Entry(val title: String, val action: String, vararg aliases: String) {
        val targets: Array<Match.Target> = (listOf(title) + aliases).map { Match.Target(it) }.toTypedArray()
        val key: String get() = "setting|$action"
    }

    val ENTRIES: List<Entry> = listOf(
        Entry("Wi-Fi", "android.settings.WIFI_SETTINGS", "wifi", "wireless", "internet", "network"),
        Entry("Internet panel", "android.settings.panel.action.INTERNET_CONNECTIVITY", "mobile data", "connectivity"),
        Entry("Bluetooth", "android.settings.BLUETOOTH_SETTINGS", "bt", "pair", "headphones"),
        Entry("Volume", "android.settings.panel.action.VOLUME", "sound level", "loudness"),
        Entry("Sounds and vibration", "android.settings.SOUND_SETTINGS", "sound", "ringtone", "vibration"),
        Entry("Display", "android.settings.DISPLAY_SETTINGS", "brightness", "screen", "dark mode", "font size"),
        Entry("Battery", "android.intent.action.POWER_USAGE_SUMMARY", "power", "battery usage"),
        Entry("Notifications", "android.settings.NOTIFICATION_SETTINGS", "notification settings"),
        Entry("Notification access", "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", "notification listener"),
        Entry("Do not disturb", "android.settings.ZEN_MODE_SETTINGS", "dnd", "modes", "silence"),
        Entry("Location", "android.settings.LOCATION_SOURCE_SETTINGS", "gps"),
        Entry("Apps", "android.settings.APPLICATION_SETTINGS", "applications", "app settings"),
        Entry("Default apps", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", "default browser", "digital assistant", "launcher"),
        Entry("Storage", "android.settings.INTERNAL_STORAGE_SETTINGS", "space", "disk"),
        Entry("Security and privacy", "android.settings.SECURITY_SETTINGS", "security", "privacy", "lock screen"),
        Entry("Accessibility", "android.settings.ACCESSIBILITY_SETTINGS", "a11y"),
        Entry("Developer options", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS", "developer", "usb debugging", "wireless debugging", "adb"),
        Entry("Date and time", "android.settings.DATE_SETTINGS", "clock", "time zone"),
        Entry("Language", "android.settings.LOCALE_SETTINGS", "locale"),
        Entry("Keyboard", "android.settings.INPUT_METHOD_SETTINGS", "input method", "ime"),
        Entry("Airplane mode", "android.settings.AIRPLANE_MODE_SETTINGS", "flight mode"),
        Entry("NFC", "android.settings.NFC_SETTINGS", "tap to pay", "contactless"),
        Entry("Hotspot and tethering", "android.settings.TETHER_SETTINGS", "hotspot", "tethering"),
        Entry("Data usage", "android.settings.DATA_USAGE_SETTINGS", "data saver", "mobile data usage"),
        Entry("Usage access", "android.settings.USAGE_ACCESS_SETTINGS"),
        Entry("Display over other apps", "android.settings.action.MANAGE_OVERLAY_PERMISSION", "overlay"),
        Entry("Accounts", "android.settings.SYNC_SETTINGS", "sync", "google account"),
        Entry("Wallpaper", "android.intent.action.SET_WALLPAPER", "background", "theme"),
        Entry("About phone", "android.settings.DEVICE_INFO_SETTINGS", "build number", "about", "software"),
        Entry("Settings", "android.settings.SETTINGS", "system settings"),
    )

    fun search(normalizedQuery: String, max: Int): List<Entry> {
        val q = normalizedQuery.trim()
        if (q.length < 2) return emptyList()
        return ENTRIES.mapNotNull { e ->
            val s = Match.best(e.targets, q)
            if (s == Match.NONE || s < Match.WORD_PREFIX - 200) null else s to e
        }.sortedByDescending { it.first }.take(max).map { it.second }
    }
}
