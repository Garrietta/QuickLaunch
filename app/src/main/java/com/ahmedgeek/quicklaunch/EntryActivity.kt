package com.ahmedgeek.quicklaunch

import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * The entry point for everything that opens Quick Launch: the launcher icon, gesture apps, the
 * digital-assistant role (side key hold, corner swipe), the home screen widget, the Quick Settings tile,
 * "Share" and text-selection "Quick Launch", and quicklaunch:// links. Theme.NoDisplay: it never draws
 * and finishes inside onCreate, so WM has nothing to animate or wait for.
 *
 * With the overlay permission it shows the instant overlay window; otherwise, or if the foreground app
 * hides non-system overlays (Settings, secure screens), the activity host is opened instead.
 */
class EntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, "entry.onCreate ${intent?.action}")
        val app = QuickLaunchApp.get(this)
        if (intent?.data?.scheme == "quicklaunch" && intent?.data?.host == "settings") {
            app.overlay.hide() // or they would open underneath it
            startActivity(Intent(this, com.ahmedgeek.quicklaunch.settings.SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        app.screen.clear() // whatever the assistant saw last belongs to another time
        val query = queryFrom(intent)
        if (app.overlay.canShow()) {
            app.overlay.show(query) { shown -> if (!shown) openActivityHost(app, query) }
        } else {
            openActivityHost(this, query)
        }
        finish()
    }

    companion object {
        /** Prefill for the search box; any intent may carry it. */
        const val EXTRA_QUERY = "com.ahmedgeek.quicklaunch.QUERY"

        /**
         * Text to start with, from whichever way Quick Launch was opened:
         * quicklaunch://search?q=..., quicklaunch://ask?to=claude&q=..., shared or selected text,
         * a SEARCH / WEB_SEARCH intent, or [EXTRA_QUERY].
         */
        fun queryFrom(intent: Intent?): String? {
            if (intent == null) return null
            intent.getStringExtra(EXTRA_QUERY)?.let { return it }
            when (intent.action) {
                Intent.ACTION_SEND -> return intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
                Intent.ACTION_PROCESS_TEXT -> return intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()
                Intent.ACTION_SEARCH, Intent.ACTION_WEB_SEARCH -> return intent.getStringExtra(SearchManager.QUERY)
                Intent.ACTION_VIEW -> {
                    val uri = intent.data ?: return null
                    if (uri.scheme != "quicklaunch") return null
                    val q = uri.getQueryParameter("q").orEmpty()
                    return when (uri.host) {
                        "ask" -> {
                            val to = uri.getQueryParameter("to").orEmpty()
                            listOf(to, q).filter { it.isNotBlank() }.joinToString(" ").ifEmpty { "ask " }
                        }
                        "action" -> listOf(uri.lastPathSegment.orEmpty(), q).filter { it.isNotBlank() }.joinToString(" ")
                        else -> q
                    }
                }
            }
            return null
        }

        /** Works from the app context too: our overlay surface still counts as a visible window for the launch check. */
        fun openActivityHost(context: Context, query: String? = null) {
            try {
                val i = Intent(context, LaunchActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (query != null) i.putExtra(EXTRA_QUERY, query)
                context.startActivity(i)
            } catch (e: RuntimeException) {
                Log.w(QuickLaunchApp.TAG, "activity host start failed", e)
            }
        }
    }
}
