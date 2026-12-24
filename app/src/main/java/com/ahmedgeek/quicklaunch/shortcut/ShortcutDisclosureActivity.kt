package com.ahmedgeek.quicklaunch.shortcut

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.finder.FinderService

/**
 * Prominent disclosure for the AccessibilityService API (Play User Data policy), for the Ctrl+Space and the
 * Finder button service. Shown in the normal flow, before the user is sent to Settings: it states what the
 * service is used for, what it can and cannot see, and requires an affirmative tap to continue. Hosted in its
 * own activity so the panel can open it from both the overlay window and the fallback activity.
 */
class ShortcutDisclosureActivity : Activity() {
    private var forFinder = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply { dimAmount = 0.45f }
        setContentView(R.layout.activity_shortcut_disclosure)
        forFinder = intent.getBooleanExtra(EXTRA_FINDER, false)
        if (forFinder) {
            findViewById<ImageView>(R.id.disclosure_icon).setImageResource(R.drawable.ic_search)
            findViewById<TextView>(R.id.disclosure_title).setText(R.string.disclosure_finder_title)
            findViewById<TextView>(R.id.disclosure_why).setText(R.string.disclosure_finder_why)
            findViewById<TextView>(R.id.disclosure_data).setText(R.string.disclosure_finder_data)
            findViewById<TextView>(R.id.disclosure_next).setText(R.string.disclosure_finder_next)
        }
        findViewById<View>(R.id.root).setOnClickListener { finish() }
        findViewById<View>(R.id.card).setOnClickListener { /* consume */ }
        findViewById<View>(R.id.disclosure_decline).setOnClickListener { finish() }
        findViewById<View>(R.id.disclosure_accept).setOnClickListener { accept() }
    }

    /** The user agreed: open the system Accessibility settings where the service is enabled. */
    private fun accept() {
        if (sideloaded()) {
            // Sideloaded apps hit Android's "Restricted setting" block on the accessibility toggle.
            Toast.makeText(this, getString(R.string.shortcut_restricted_tip, getString(if (forFinder) R.string.finder_label else R.string.a11y_label)), Toast.LENGTH_LONG).show()
        }
        try {
            startActivity(settingsFor(if (forFinder) FinderService::class.java else KeyboardShortcutService::class.java))
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "accessibility settings unavailable", e)
        }
        finish()
    }

    /**
     * Android 13+ applies "Restricted setting" only to session installs from non-store apps (a browser, a
     * file manager). Play and adb installs are exempt, so the tip is noise for them.
     */
    private fun sideloaded(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val installer = try {
            packageManager.getInstallSourceInfo(packageName).installingPackageName
        } catch (e: Exception) {
            null
        }
        return installer != null && installer != PLAY_STORE
    }

    /** The list of accessibility services, with this one marked in it where the settings app plays along. */
    private fun settingsFor(service: Class<*>): Intent {
        val name = ComponentName(this, service).flattenToString()
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(ARG_KEY, name)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(ARG_KEY, name) })
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object {
        private const val PLAY_STORE = "com.android.vending"
        private const val ARG_KEY = ":settings:fragment_args_key"
        private const val EXTRA_FINDER = "finder"

        fun intent(context: Context, forFinder: Boolean): Intent =
            Intent(context, ShortcutDisclosureActivity::class.java).putExtra(EXTRA_FINDER, forFinder)
    }
}
