package com.ahmedgeek.quicklaunch.settings

import android.content.Context
import android.content.SharedPreferences
import com.ahmedgeek.quicklaunch.web.SearchEngine

/** User settings. SharedPreferences caches in memory, so reads on the main thread are free. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var webSuggestions: Boolean
        get() = sp.getBoolean("web_suggestions", true)
        set(v) = sp.edit().putBoolean("web_suggestions", v).apply()

    var engine: SearchEngine
        get() = SearchEngine.byId(sp.getString("engine", null))
        set(v) = sp.edit().putString("engine", v.id).apply()

    var saveHistory: Boolean
        get() = sp.getBoolean("save_history", true)
        set(v) = sp.edit().putBoolean("save_history", v).apply()

    var searchNotifications: Boolean
        get() = sp.getBoolean("search_notifications", true)
        set(v) = sp.edit().putBoolean("search_notifications", v).apply()

    var searchContacts: Boolean
        get() = sp.getBoolean("search_contacts", true)
        set(v) = sp.edit().putBoolean("search_contacts", v).apply()

    var searchSettings: Boolean
        get() = sp.getBoolean("search_settings", true)
        set(v) = sp.edit().putBoolean("search_settings", v).apply()

    /** Send texts straight away as SMS instead of opening Google Messages with the text filled in. */
    var smsDirect: Boolean
        get() = sp.getBoolean("sms_direct", false)
        set(v) = sp.edit().putBoolean("sms_direct", v).apply()

    /** Also put prompts on the clipboard when handing them to an AI app. */
    var copyPrompts: Boolean
        get() = sp.getBoolean("copy_prompts", false)
        set(v) = sp.edit().putBoolean("copy_prompts", v).apply()

    /** One UI blur behind the panel (the card itself always uses One UI's dialog material when blur is available). */
    var backgroundBlur: com.ahmedgeek.quicklaunch.ui.OneUiBlur.Level
        get() = try {
            com.ahmedgeek.quicklaunch.ui.OneUiBlur.Level.valueOf(sp.getString("background_blur", null) ?: "MEDIUM")
        } catch (e: IllegalArgumentException) {
            com.ahmedgeek.quicklaunch.ui.OneUiBlur.Level.MEDIUM
        }
        set(v) = sp.edit().putString("background_blur", v.name).apply()

    /** How the search card's glass looks (see [Glass]). */
    var glass: Glass
        get() = try {
            Glass.valueOf(sp.getString("glass", null) ?: Glass.BALANCED.name)
        } catch (e: IllegalArgumentException) {
            Glass.BALANCED
        }
        set(v) = sp.edit().putString("glass", v.name).apply()

    /**
     * The card is a solid tinted shape over a blur of the screen, like One UI 9 Home renders a widget's
     * background. [radiusDp] is the blur; FROSTED is One UI's dialog material instead.
     */
    enum class Glass(val label: String, val radiusDp: Int) {
        CLEAR("Clear", 6),
        BALANCED("Balanced", 10),
        STRONG("Strong", 18),
        FROSTED("Frosted", 0),
    }

    /** Press Send in the AI app once the prompt is in its message box (needs the auto-send service). */
    var autoSendPrompts: Boolean
        get() = sp.getBoolean("auto_send_prompts", false)
        set(v) = sp.edit().putBoolean("auto_send_prompts", v).apply()

    /** Press Send in Google Messages once the text is in the box (needs the auto-send service). */
    var autoSendMessages: Boolean
        get() = sp.getBoolean("auto_send_messages", false)
        set(v) = sp.edit().putBoolean("auto_send_messages", v).apply()

    /** Open web searches in the Google app (signed in, personalized) instead of the browser. */
    var searchInGoogleApp: Boolean
        get() = sp.getBoolean("search_in_google_app", false)
        set(v) = sp.edit().putBoolean("search_in_google_app", v).apply()

    /** App names treated as AI assistants besides the well-known ones (the user's own agents). */
    var assistantNames: Set<String>
        get() = sp.getStringSet("assistant_names", null) ?: setOf("Muse", "Droid")
        set(v) = sp.edit().putStringSet("assistant_names", HashSet(v)).apply()

    var extraAssistantPackages: Set<String>
        get() = sp.getStringSet("assistant_packages", null) ?: emptySet()
        set(v) = sp.edit().putStringSet("assistant_packages", HashSet(v)).apply()

    var disabledAssistants: Set<String>
        get() = sp.getStringSet("assistant_disabled", null) ?: emptySet()
        set(v) = sp.edit().putStringSet("assistant_disabled", HashSet(v)).apply()
}
