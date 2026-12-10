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
