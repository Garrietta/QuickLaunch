package com.ahmedgeek.quicklaunch.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.View
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.Flows
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.Target

/** What a long press offers, for each kind of result. */
class RowMenus(
    private val app: QuickLaunchApp,
    private val menu: RowMenu,
    private val actions: Actions,
) {
    /** What the panel does when something in the menu is chosen. */
    interface Actions {
        val menuTop: Int
        fun activate(r: Result)
        fun run(t: Target)
        fun done(ok: Boolean)
        fun pin(e: AppEntry)
        fun appInfo(e: AppEntry)
        fun addToHome(e: AppEntry)
        fun forget(text: String, url: String?)
        fun openLink(url: String)
    }

    private val res = app.resources

    /** Returns false when there is nothing to offer. */
    fun show(r: Result, anchor: View): Boolean {
        val entry = r.entry
        if (entry != null) {
            forApp(entry, anchor)
            return true
        }
        val items = items(r)
        if (items.isEmpty()) return false
        val key = r.icon.key
        val glyph = r.icon.placeholder
        menu.show(anchor, actions.menuTop, r.title.toString(), key?.let { app.icons.peek(it) }, glyph, items, emptyList())
        return true
    }

    private fun item(glyph: Int, label: String, danger: Boolean = false, action: () -> Unit) = RowMenu.Item(glyph, label, null, danger, action)

    // ---- Apps ----------------------------------------------------------------------------------

    private fun forApp(e: AppEntry, anchor: View) {
        val tools = ArrayList<RowMenu.Item>(4)
        val pinned = e.pinOrder >= 0
        tools.add(item(if (pinned) R.drawable.ic_pin else R.drawable.ic_pin_outline, res.getString(if (pinned) R.string.unpin else R.string.pin)) { actions.pin(e) })
        tools.add(item(R.drawable.ic_info, res.getString(R.string.menu_app_info)) { actions.appInfo(e) })
        if (app.homeShortcuts.canAdd(e)) tools.add(item(R.drawable.ic_add_home, res.getString(R.string.menu_add_home)) { actions.addToHome(e) })
        if (removable(e)) tools.add(item(R.drawable.ic_delete, res.getString(R.string.menu_uninstall), danger = true) { actions.done(app.runner.uninstall(e.component.packageName)) })

        fun open() {
            val shortcuts = app.shortcuts.peek(e).orEmpty().map { s ->
                RowMenu.Item(R.drawable.ic_bolt, s.label, app.icons.peek(s.key)) { actions.run(Target.OpenShortcut(s)) }
            }
            menu.show(anchor, actions.menuTop, e.label, app.icons.peek(e.key), R.drawable.ic_apps, shortcuts, tools)
        }
        open()
        // Fill in what wasn't ready, as long as this menu is still the one showing.
        fun loadIcons() {
            for (s in app.shortcuts.peek(e).orEmpty()) {
                app.icons.request(IconSpec.Shortcut(s), s.key) { _, _ -> if (menu.isShowing && showing === e) open() }
            }
        }
        showing = e
        loadIcons()
        app.shortcuts.load(e) {
            if (menu.isShowing && showing === e) {
                open()
                loadIcons()
            }
        }
    }

    private var showing: AppEntry? = null

    private fun removable(e: AppEntry): Boolean {
        if (e.isWork) return false
        return try {
            val info = app.packageManager.getApplicationInfo(e.component.packageName, 0)
            info.flags and ApplicationInfo.FLAG_SYSTEM == 0 || info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        } catch (x: PackageManager.NameNotFoundException) {
            false
        }
    }

    // ---- Everything else -----------------------------------------------------------------------

    private fun items(r: Result): List<RowMenu.Item> {
        showing = null
        val out = ArrayList<RowMenu.Item>(5)
        when (val t = r.target) {
            is Target.OpenNotification -> {
                val n = t.record
                if (n.reply != null && !n.removed) out.add(item(R.drawable.ic_reply, "Reply") { actions.run(Target.Reply(n)) })
                out.add(item(R.drawable.ic_open, "Open") { actions.activate(r) })
                if (!n.removed) for (b in n.buttons) out.add(item(R.drawable.ic_done, b.title) { actions.done(app.notifications.press(b)) })
                out.add(item(R.drawable.ic_apps, "Open app") {
                    actions.done(app.runner.start(app.packageManager.getLaunchIntentForPackage(n.packageName) ?: Intent()))
                })
                if (!n.removed) out.add(item(R.drawable.ic_close, "Dismiss") { app.notifications.dismiss(n) })
            }
            is Target.WebSearch -> {
                out.add(item(R.drawable.ic_search, "Search ${app.prefs.engine.label}") { actions.activate(r) })
                for (a in app.assistants.list.take(2)) {
                    out.add(RowMenu.Item(R.drawable.ic_sparkle, "Ask ${a.label}", app.icons.peek("pkg|${a.packageName}")) { actions.run(Target.AskAssistant(a, t.query)) })
                }
                out.add(item(R.drawable.ic_fill, "Edit") { actions.run(Target.FillQuery(t.query + " ")) })
                out.add(item(R.drawable.ic_copy, "Copy") { actions.run(Target.CopyText(t.query)) })
                if (r.fromHistory) out.add(item(R.drawable.ic_delete, "Remove from history", danger = true) { actions.forget(t.query, null) })
            }
            is Target.OpenSite -> {
                out.add(item(R.drawable.ic_globe, "Open in browser") { actions.activate(r) })
                out.add(item(R.drawable.ic_open, "Open in its app") { actions.openLink(t.url) })
                out.add(item(R.drawable.ic_copy, "Copy link") { actions.run(Target.CopyText(t.url)) })
                if (r.fromHistory) out.add(item(R.drawable.ic_delete, "Remove from history", danger = true) { actions.forget(r.title.toString(), t.url) })
            }
            is Target.OpenLink -> {
                out.add(item(R.drawable.ic_open, "Open") { actions.activate(r) })
                out.add(item(R.drawable.ic_globe, "Open in browser") { actions.run(Target.OpenSite(t.url, null)) })
            }
            is Target.OpenContact -> {
                val c = t.contact
                for (p in c.phones.take(2)) {
                    out.add(item(R.drawable.ic_call, "Call ${p.label.lowercase()}") { actions.done(app.runner.call(p.number)) })
                }
                c.phones.firstOrNull()?.let { p ->
                    out.add(item(R.drawable.ic_message, "Message") { actions.run(Target.StartFlow(Flows.message(), c, value = p.number)) })
                }
                c.emails.firstOrNull()?.let { e ->
                    out.add(item(R.drawable.ic_email, "Email") { actions.run(Target.StartFlow(Flows.email(), c, value = e)) })
                }
                out.add(item(R.drawable.ic_person, "Open contact") { actions.activate(r) })
            }
            is Target.CopyText -> out.add(item(R.drawable.ic_copy, "Copy") { actions.activate(r) })
            is Target.AskAssistant -> {
                out.add(item(R.drawable.ic_sparkle, "Ask ${t.assistant.label}") { actions.activate(r) })
                out.add(item(R.drawable.ic_copy, "Copy prompt") { actions.run(Target.CopyText(t.prompt)) })
            }
            else -> {}
        }
        return out
    }
}
