package com.ahmedgeek.quicklaunch.results

import com.ahmedgeek.quicklaunch.actions.Assistant
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.actions.FlowSpec
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.notify.NotifRecord

/** What a row shows as its icon. Bitmaps are resolved off the main thread by IconLoader. */
sealed class IconSpec {
    class App(val entry: AppEntry) : IconSpec()
    class Package(val packageName: String, val fallback: Int) : IconSpec()
    class Glyph(val res: Int) : IconSpec()
    class LinkHandler(val url: String) : IconSpec()
    class Favicon(val host: String) : IconSpec()
    class Person(val contact: Contact) : IconSpec()
}

/** The small button at the end of a row. */
enum class Trailing { NONE, PIN, FILL }

/** What tapping a row (or pressing Enter on it) does. */
sealed class Target {
    class LaunchApp(val entry: AppEntry) : Target()

    /** Clipboard link or typed URL: the system decides which app opens it. */
    class OpenLink(val url: String) : Target()

    /** A website, forced into the default browser so app links don't hijack it. */
    class OpenSite(val url: String, val title: String?) : Target()

    class WebSearch(val query: String) : Target()
    class OpenNotification(val record: NotifRecord) : Target()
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

    /** Run a one-shot action immediately (timer, alarm, call...); returns true when something opened. */
    class Run(val launch: () -> Boolean) : Target()

    /** Rows that only inform (a hint about what to type). */
    object None : Target()
}

class Result(
    val key: String,
    val title: CharSequence,
    val icon: IconSpec,
    val target: Target,
    val subtitle: CharSequence? = null,
    val badge: CharSequence? = null,
    val trailing: Trailing = Trailing.NONE,
    /** Present on app rows: pins, long-press menu and drag to split screen. */
    val entry: AppEntry? = null,
) {
    val enabled: Boolean get() = target !== Target.None
}

/** A titled group of rows. A null title means no header (the top hits). */
class Section(val title: CharSequence?, val results: List<Result>)
