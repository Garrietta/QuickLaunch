package com.ahmedgeek.quicklaunch.settings

import android.content.Context
import android.content.SharedPreferences
import com.ahmedgeek.quicklaunch.web.SearchEngine
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** User settings. SharedPreferences caches in memory, so reads on the main thread are free. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun flag(key: String, default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = sp.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) = sp.edit().putBoolean(key, value).apply()
    }

    private fun number(key: String, default: Int) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = sp.getInt(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) = sp.edit().putInt(key, value).apply()
    }

    private fun names(key: String, default: Set<String>) = object : ReadWriteProperty<Prefs, Set<String>> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): Set<String> = sp.getStringSet(key, null) ?: default
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Set<String>) = sp.edit().putStringSet(key, HashSet(value)).apply()
    }

    // ---- Look ----------------------------------------------------------------------------------

    /** Ready-made glass. Moving a slider makes it none of these. */
    enum class Glass(val label: String, val blurDp: Int, val tint: Int) {
        CLEAR("Clear", 6, 32),
        BALANCED("Balanced", 10, 48),
        STRONG("Strong", 18, 64),
        FROSTED("Frosted", 0, 0),
    }

    /** What the rest of the screen looks like while the panel is open. */
    enum class Backdrop(val label: String) {
        CLEAR("Clear"),
        SOFT("Soft blur"),
        ONE_UI("One UI blur"),
        STRONG("Strong blur"),
    }

    /** Blur behind the search box, in dp, and how strong the solid color over it is, in percent. */
    var glassBlurDp by number("glass_blur", Glass.BALANCED.blurDp)
    var glassTint by number("glass_tint", Glass.BALANCED.tint)

    /** One UI's own dialog material instead of the two above. */
    var glassFrosted by flag("glass_frosted", false)

    /** How dark the screen behind gets, in percent; -1 picks what suits the glass. */
    var dimPercent by number("dim", -1)

    var glass: Glass?
        get() = when {
            glassFrosted -> Glass.FROSTED
            else -> Glass.entries.firstOrNull { it != Glass.FROSTED && it.blurDp == glassBlurDp && it.tint == glassTint }
        }
        set(v) {
            if (v == null) return
            glassFrosted = v == Glass.FROSTED
            if (v != Glass.FROSTED) {
                glassBlurDp = v.blurDp
                glassTint = v.tint
            }
        }

    var backdrop: Backdrop
        get() {
            sp.getString("backdrop", null)?.let { name -> Backdrop.entries.firstOrNull { it.name == name }?.let { return it } }
            // Chosen in an earlier version, under other names.
            return when (sp.getString("background_blur", null)) {
                "OFF" -> Backdrop.CLEAR
                "LOW" -> Backdrop.SOFT
                "HIGH" -> Backdrop.STRONG
                else -> Backdrop.ONE_UI
            }
        }
        set(v) = sp.edit().putString("backdrop", v.name).apply()

    /** Search box just above the keyboard, results above it. */
    var barAtBottom by flag("bar_bottom", false)

    // ---- Search --------------------------------------------------------------------------------

    var webSuggestions by flag("web_suggestions", true)

    /** Names, descriptions and pictures in Google's suggestions. */
    var richSuggestions by flag("rich_suggestions", true)

    /** What others are searching for, while nothing is typed. */
    var trending by flag("trending", true)

    var engine: SearchEngine
        get() = SearchEngine.byId(sp.getString("engine", null))
        set(v) = sp.edit().putString("engine", v.id).apply()

    var saveHistory by flag("save_history", true)
    var searchNotifications by flag("search_notifications", true)
    var searchContacts by flag("search_contacts", true)
    var searchSettings by flag("search_settings", true)

    /** Open web searches in the Google app (signed in, personalized) instead of the browser. */
    var searchInGoogleApp by flag("search_in_google_app", false)

    // ---- Actions and assistants ----------------------------------------------------------------

    /** Send texts straight away as SMS instead of opening Google Messages with the text filled in. */
    var smsDirect by flag("sms_direct", false)

    /** Press Send in Google Messages once the text is in the box (needs the auto-send service). */
    var autoSendMessages by flag("auto_send_messages", false)

    /** Press Send in the AI app once the prompt is in its message box (needs the auto-send service). */
    var autoSendPrompts by flag("auto_send_prompts", false)

    /** Also put prompts on the clipboard when handing them to an AI app. */
    var copyPrompts by flag("copy_prompts", false)

    /** Offer the assistants under anything typed, without having to name one. */
    var askChips by flag("ask_chips", true)

    /** App names treated as AI assistants besides the well-known ones (the user's own agents). */
    var assistantNames by names("assistant_names", setOf("Muse", "Droid"))
    var extraAssistantPackages by names("assistant_packages", emptySet())
    var disabledAssistants by names("assistant_disabled", emptySet())

    /** Assistant ids, last asked first. */
    var recentAssistants: List<String>
        get() = sp.getString("assistant_recent", null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        set(v) = sp.edit().putString("assistant_recent", v.joinToString(",")).apply()

    /** Setup suggestions the user waved away. */
    var dismissedSetup by names("setup_dismissed", emptySet())

    /** Not a choice made here: the last time it opened as the assistant, Android said not to share the screen with it. */
    var screenWithheld by flag("screen_withheld", false)
}
