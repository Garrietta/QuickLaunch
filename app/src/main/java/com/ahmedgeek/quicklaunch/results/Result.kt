package com.ahmedgeek.quicklaunch.results

import com.ahmedgeek.quicklaunch.actions.Assistant
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.actions.FlowSpec
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.launch.AppShortcut
import com.ahmedgeek.quicklaunch.notify.NotifRecord

/** What a row shows as its icon. Bitmaps are resolved off the main thread by IconLoader. */
sealed class IconSpec {
    class App(val entry: AppEntry) : IconSpec()
    class Package(val packageName: String, val fallback: Int) : IconSpec()
    class Glyph(val res: Int) : IconSpec()
    class LinkHandler(val url: String) : IconSpec()
    class Favicon(val host: String) : IconSpec()
    class Person(val contact: Contact) : IconSpec()
    /** A picture from the web: the person, film or place a suggestion is about. */
    class Picture(val url: String) : IconSpec()
    class Shortcut(val shortcut: AppShortcut) : IconSpec()

    /** Cache key, or null for glyphs, which need no loading. */
    val key: String?
        get() = when (this) {
            is App -> entry.key
            is Package -> "pkg|$packageName"
            is Favicon -> "fav|$host"
            is Person -> contact.key
            is LinkHandler -> "link|$url"
            is Picture -> "pic|$url"
            is Shortcut -> shortcut.key
            is Glyph -> null
        }

    /** Shown until the picture arrives, or for good when there is none. Zero means an empty tile. */
    val placeholder: Int
        get() = when (this) {
            is App -> 0
            is Glyph -> res
            is Package -> fallback
            is Favicon -> com.ahmedgeek.quicklaunch.R.drawable.ic_globe
            is Person -> com.ahmedgeek.quicklaunch.R.drawable.ic_person
            is LinkHandler -> com.ahmedgeek.quicklaunch.R.drawable.ic_link
            is Picture -> com.ahmedgeek.quicklaunch.R.drawable.ic_search
            is Shortcut -> com.ahmedgeek.quicklaunch.R.drawable.ic_bolt
        }
}

/** How a row is drawn. */
enum class Look {
    /** The best match: larger icon and text. */
    TOP,
    ROW,

    /** One line with a small glyph: searches and suggestions. */
    COMPACT,

    /** A calculated answer, in large type. */
    ANSWER,
}

/** What tapping a row (or pressing Enter on it) does. */
sealed class Target {
    class LaunchApp(val entry: AppEntry) : Target()
    class OpenShortcut(val shortcut: AppShortcut) : Target()

    /** Clipboard link or typed URL: the system decides which app opens it. */
    class OpenLink(val url: String) : Target()

    /** A website, forced into the default browser so app links don't hijack it. */
    class OpenSite(val url: String, val title: String?) : Target()

    class WebSearch(val query: String) : Target()
    class OpenNotification(val record: NotifRecord) : Target()

    /** Answer a message from its notification, without opening the app. */
    class Reply(val record: NotifRecord) : Target()

    /** Start an action; [contact] or [address] fill its first step, [text] the step after. */
    class StartFlow(
        val spec: FlowSpec,
        val contact: Contact? = null,
        val text: String? = null,
        val address: String? = null,
        val value: String? = null,
    ) : Target()

    /** Advance the active flow, or finish it on its last step. */
    object FlowNext : Target()

    /** Finish the active flow with a different assistant than it was started for. */
    class FlowSwitchAssistant(val assistant: Assistant) : Target()

    class PickContact(val contact: Contact, val value: String) : Target()

    /** A typed phone number or email address used in place of a contact. */
    class PickAddress(val value: String) : Target()
    class AskAssistant(val assistant: Assistant, val prompt: String) : Target()
    class SendToApp(val packageName: String, val label: String, val text: String) : Target()
    class OpenContact(val contact: Contact) : Target()
    class OpenSetting(val setting: com.ahmedgeek.quicklaunch.actions.SettingsCatalog.Entry) : Target()
    class CopyText(val text: String) : Target()
    class FillQuery(val text: String) : Target()
    class OpenSettings(val section: String? = null) : Target()
    class RequestPermission(val permission: String) : Target()

    /** A setup suggestion: open what it needs, or hide it for good. */
    class Setup(val step: com.ahmedgeek.quicklaunch.settings.SetupStep) : Target()
    class DismissSetup(val id: String) : Target()
    object ClearHistory : Target()

    /** Hand the picture of the screen to this activity (Google Lens). */
    class ShareScreen(val component: android.content.ComponentName) : Target()

    /** Run a one-shot action immediately (timer, alarm, call...); returns true when it worked. */
    class Run(val launch: () -> Boolean) : Target()

    /** Rows that only inform (a hint about what to type). */
    object None : Target()
}

/** A small button at the end of a row, with its own action. */
class RowButton(val glyph: Int, val description: String, val target: Target, val filled: Boolean = true)

class Result(
    val key: String,
    val title: CharSequence,
    val icon: IconSpec,
    val target: Target,
    val subtitle: CharSequence? = null,
    val badge: CharSequence? = null,
    val look: Look = Look.ROW,
    val buttons: List<RowButton> = emptyList(),
    /** Present on app rows: long-press menu with the app's shortcuts, and drag to split screen. */
    val entry: AppEntry? = null,
    /** From the user's own history, so it can be removed there. */
    val fromHistory: Boolean = false,
) {
    val enabled: Boolean get() = target !== Target.None

    fun with(look: Look): Result =
        if (look == this.look) this
        else Result(key, title, icon, target, subtitle, badge, look, buttons, entry, fromHistory)
}

/** How a group of results is laid out. */
enum class Layout {
    ROWS,

    /** App icons side by side. */
    GRID,

    /** One line of chips that scrolls sideways. */
    CHIPS,
}

/**
 * A group of results. [title] is shown above it when present, with [action] on its right. [lead] is a
 * word in front of a line of chips ("Ask"). [maxLines] limits a grid.
 */
class Section(
    val results: List<Result>,
    val layout: Layout = Layout.ROWS,
    val title: CharSequence? = null,
    val lead: CharSequence? = null,
    val action: Pair<String, Target>? = null,
    val maxLines: Int = 1,
)
