package com.ahmedgeek.quicklaunch.settings

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.finder.FinderButton
import com.ahmedgeek.quicklaunch.finder.FinderService
import com.ahmedgeek.quicklaunch.notify.NotificationListener
import com.ahmedgeek.quicklaunch.shortcut.AutoSendService
import com.ahmedgeek.quicklaunch.shortcut.KeyboardShortcutService
import com.ahmedgeek.quicklaunch.shortcut.ShortcutDisclosureActivity

/**
 * OFF: something else is the digital assistant. BASIC: the button opens Quick Launch, set up under an
 * earlier version. FULL: Quick Launch's own assistant service is the one running.
 */
enum class AssistantState { OFF, BASIC, FULL }

/**
 * Something Android only lets the user turn on by hand. The settings screen lists them all with their
 * state; the empty panel suggests the most useful one still missing, until it's done or waved away.
 */
enum class SetupStep(
    val id: String,
    val title: String,
    val why: String,
    val icon: Int,
    /** Suggested in the panel, in this order. */
    val suggest: Boolean = true,
) {
    OVERLAY("overlay", "Open instantly", "Display over other apps lets it appear at once, over anything", R.drawable.ic_bolt),
    NOTIFICATIONS("notifications", "Search notifications", "Find and answer them from here", R.drawable.ic_notification),
    CONTACTS("contacts", "Find people by name", "To message, call and email from here", R.drawable.ic_person),
    USAGE("usage", "Put your most used apps first", "Reads how often you open each app", R.drawable.ic_insights),
    FINDER("finder", "Open with Samsung’s Finder button", "The one on your Home screen", R.drawable.ic_search),
    ASSISTANT("assistant", "Open with the side button", "Make it your digital assistant", R.drawable.ic_assistant),
    AUTO_SEND("autosend", "Send prompts right away", "Presses Send in the AI app for you", R.drawable.ic_send, suggest = false),
    KEYBOARD("keyboard", "Open with Ctrl+Space", "From any app, on a physical keyboard", R.drawable.ic_keyboard, suggest = false),
    ;

    /** Whether this phone has what it is about. */
    fun isOffered(context: Context): Boolean = this != FINDER || FinderButton.isOffered(context)

    fun isDone(context: Context): Boolean = when (this) {
        OVERLAY -> Settings.canDrawOverlays(context)
        NOTIFICATIONS -> QuickLaunchApp.get(context).notifications.permitted()
        CONTACTS -> QuickLaunchApp.get(context).contacts.permitted()
        USAGE -> QuickLaunchApp.get(context).index.usagePermitted()
        FINDER -> FinderService.isEnabled(context)
        ASSISTANT -> assistantState(context) != AssistantState.OFF
        AUTO_SEND -> AutoSendService.isEnabled(context)
        KEYBOARD -> KeyboardShortcutService.isEnabled(context)
    }

    /** Opens the system screen for it. False when it has to be asked for from an activity (contacts). */
    fun open(context: Context): Boolean {
        val pkg = Uri.parse("package:" + context.packageName)
        return when (this) {
            OVERLAY -> start(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
            NOTIFICATIONS -> openNotificationAccess(context)
            CONTACTS -> false
            USAGE -> start(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg)) || start(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            ASSISTANT -> start(context, Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) || start(context, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            AUTO_SEND -> start(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            FINDER -> start(context, ShortcutDisclosureActivity.intent(context, forFinder = true))
            KEYBOARD -> start(context, ShortcutDisclosureActivity.intent(context, forFinder = false))
        }
    }

    private fun openNotificationAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val me = ComponentName(context, NotificationListener::class.java)
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())
            if (start(context, i)) return true
        }
        return start(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    companion object {
        fun assistantState(context: Context): AssistantState {
            val chosen = Settings.Secure.getString(context.contentResolver, "voice_interaction_service")
            if (chosen != null && ComponentName.unflattenFromString(chosen)?.packageName == context.packageName) return AssistantState.FULL
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return AssistantState.OFF
            val held = try {
                context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
            } catch (e: RuntimeException) {
                false
            }
            return if (held) AssistantState.BASIC else AssistantState.OFF
        }

        /** The next thing worth suggesting in the panel, or null. */
        fun next(context: Context, prefs: Prefs, hardwareKeyboard: Boolean): SetupStep? {
            val dismissed = prefs.dismissedSetup
            if (hardwareKeyboard && KEYBOARD.id !in dismissed && !KEYBOARD.isDone(context)) return KEYBOARD
            return entries.firstOrNull { it.suggest && it.id !in dismissed && !it.isDone(context) && it.isOffered(context) }
        }

        const val READ_CONTACTS = Manifest.permission.READ_CONTACTS

        private fun start(context: Context, i: Intent): Boolean = try {
            context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: RuntimeException) {
            false
        }
    }
}
