package com.ahmedgeek.quicklaunch.results

import android.Manifest
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.AppSearch
import com.ahmedgeek.quicklaunch.actions.Assistant
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.actions.DeviceActions
import com.ahmedgeek.quicklaunch.actions.FlowSpec
import com.ahmedgeek.quicklaunch.actions.FlowType
import com.ahmedgeek.quicklaunch.actions.Flows
import com.ahmedgeek.quicklaunch.actions.SettingsCatalog
import com.ahmedgeek.quicklaunch.actions.TimeParser
import com.ahmedgeek.quicklaunch.clipboard.LinkDetector
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.launch.AppShortcut
import com.ahmedgeek.quicklaunch.notify.NotifRecord
import com.ahmedgeek.quicklaunch.settings.SetupStep
import com.ahmedgeek.quicklaunch.web.SearchHistory
import com.ahmedgeek.quicklaunch.web.Sites
import com.ahmedgeek.quicklaunch.web.Suggestion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Makes one [Result] out of one thing. No decisions here about what to show or in which order. */
class Rows(private val app: QuickLaunchApp) {

    // ---- Apps ----------------------------------------------------------------------------------

    fun app(e: AppEntry, look: Look = Look.ROW): Result = Result(
        e.key, e.label, IconSpec.App(e), Target.LaunchApp(e),
        badge = if (e.isWork) (if (e.paused) "Work · paused" else "Work") else null, look = look, entry = e,
    )

    fun shortcut(s: AppShortcut): Result = Result(s.key, s.label, IconSpec.Shortcut(s), Target.OpenShortcut(s))

    fun searchIn(s: AppSearch, query: String): Result =
        Result("searchin|${s.packageName}", s.label, IconSpec.Package(s.packageName, R.drawable.ic_search), Target.Run { app.runner.appSearch(s, query) })

    // ---- Web -----------------------------------------------------------------------------------

    fun link(url: String) = Result(
        "link|$url", LinkDetector.display(url), IconSpec.LinkHandler(url), Target.OpenLink(url), subtitle = "Open the link you copied",
    )

    fun siteKey(url: String) = "site|" + Sites.display(url).lowercase(Locale.ROOT).trimEnd('/')

    fun site(url: String, title: String?, subtitle: String? = null): Result {
        val display = Sites.display(url)
        val name = title?.takeIf { it.isNotBlank() }
        return Result(
            siteKey(url), name ?: display, IconSpec.Favicon(Sites.host(url)), Target.OpenSite(url, title),
            subtitle = subtitle ?: if (name == null) "Open website" else display,
        )
    }

    fun search(query: String, engine: String) = Result(
        "search|$query", query, IconSpec.Glyph(R.drawable.ic_search), Target.WebSearch(query), badge = "Search $engine", look = Look.COMPACT,
    )

    private fun edit(text: String) = listOf(RowButton(R.drawable.ic_fill, "Edit in search box", Target.FillQuery("$text "), filled = false))

    fun suggestion(s: Suggestion, typed: String): Result {
        val key = "history|" + s.text.lowercase(Locale.ROOT)
        if (s.description != null && s.image != null) {
            return Result(key, s.title ?: s.text, IconSpec.Picture(s.image), Target.WebSearch(s.text), subtitle = s.description, buttons = edit(s.text))
        }
        return Result(key, completion(s.text, typed), IconSpec.Glyph(R.drawable.ic_search), Target.WebSearch(s.text), look = Look.COMPACT, buttons = edit(s.text))
    }

    fun history(h: SearchHistory.Entry, typed: String): Result = if (h.url != null) {
        Result(siteKey(h.url), h.text, IconSpec.Favicon(Sites.host(h.url)), Target.OpenSite(h.url, h.text), subtitle = Sites.display(h.url), fromHistory = true)
    } else {
        Result(
            "history|" + h.text.lowercase(Locale.ROOT), completion(h.text, typed), IconSpec.Glyph(R.drawable.ic_history), Target.WebSearch(h.text),
            look = Look.COMPACT, buttons = edit(h.text), fromHistory = true,
        )
    }

    /** What the user has not typed yet stands out, as in Google's own search box. */
    private fun completion(text: String, typed: String): CharSequence {
        val t = typed.trim()
        if (t.isEmpty() || t.length >= text.length || !text.startsWith(t, ignoreCase = true)) return text
        return SpannableString(text).apply { setSpan(StyleSpan(Typeface.BOLD), t.length, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    // ---- People and notifications --------------------------------------------------------------

    fun contact(c: Contact, look: Look = Look.ROW): Result {
        val phone = c.phones.firstOrNull()
        val buttons = ArrayList<RowButton>(2)
        if (phone != null) {
            buttons.add(RowButton(R.drawable.ic_message, "Message", Target.StartFlow(Flows.message(), c, value = phone.number)))
            buttons.add(RowButton(R.drawable.ic_call, "Call", Target.Run { app.runner.call(phone.number) }))
        } else if (c.emails.isNotEmpty()) {
            buttons.add(RowButton(R.drawable.ic_email, "Email", Target.StartFlow(Flows.email(), c, value = c.emails.first())))
        }
        val detail = phone?.let { "${it.number} · ${it.label}" } ?: c.emails.firstOrNull()
        return Result(c.key, c.name, IconSpec.Person(c), Target.OpenContact(c), subtitle = detail, look = look, buttons = buttons)
    }

    fun notification(r: NotifRecord): Result {
        val label = app.index.snapshot.firstOrNull { it.component.packageName == r.packageName }?.label ?: r.packageName
        val title = r.title.ifEmpty { label }
        val reply = if (r.reply != null && !r.removed) listOf(RowButton(R.drawable.ic_reply, "Reply", Target.Reply(r))) else emptyList()
        return Result(
            "notif|${r.key}", title, IconSpec.Package(r.packageName, R.drawable.ic_notification), Target.OpenNotification(r),
            subtitle = r.text.ifEmpty { label }, badge = ago(r.time), buttons = reply,
        )
    }

    // ---- Assistants ----------------------------------------------------------------------------

    fun ask(a: Assistant): Result =
        Result(a.key, "Ask ${a.label}", IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.StartFlow(Flows.ask(a)))

    fun ask(a: Assistant, prompt: String, look: Look = Look.ROW): Result =
        Result(a.key + "|p", "Ask ${a.label}", IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.AskAssistant(a, prompt), subtitle = prompt, look = look)

    fun askChip(a: Assistant, prompt: String): Result =
        Result("askchip|${a.id}", a.label, IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.AskAssistant(a, prompt))

    fun screenChip(a: Assistant): Result =
        Result("screen|${a.id}", a.label, IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.StartFlow(Flows.ask(a, withScreen = true)))

    // ---- Actions -------------------------------------------------------------------------------

    fun start(spec: FlowSpec, title: String = actionTitle(spec)) =
        Result("action|${spec.type}", title, IconSpec.Glyph(spec.glyph), Target.StartFlow(spec))

    fun device(e: DeviceActions.Entry) =
        Result("device|${e.id}", e.title, IconSpec.Glyph(e.glyph), Target.Run(e.run), subtitle = e.detail())

    fun setting(s: SettingsCatalog.Entry, look: Look = Look.ROW) =
        Result(s.key, s.title, IconSpec.Glyph(R.drawable.ic_settings), Target.OpenSetting(s), subtitle = "Phone settings", look = look)

    fun hint(key: String, text: String) =
        Result("hint|$key|$text", text, IconSpec.Glyph(R.drawable.ic_info), Target.None, look = Look.COMPACT)

    fun allowContacts() = Result(
        "perm|contacts", "Allow contacts", IconSpec.Glyph(R.drawable.ic_person),
        Target.RequestPermission(Manifest.permission.READ_CONTACTS), subtitle = "To find people by name",
    )

    fun setup(s: SetupStep) = Result(
        "setup|${s.id}", s.title, IconSpec.Glyph(s.icon), Target.Setup(s), subtitle = s.why,
        buttons = listOf(RowButton(R.drawable.ic_close, "Don't suggest this", Target.DismissSetup(s.id), filled = false)),
    )

    /** [value] is what a tap copies. */
    fun answer(key: String, text: String, detail: String, glyph: Int, value: String = text) = Result(
        "answer|$key", text, IconSpec.Glyph(glyph), Target.CopyText(value), subtitle = detail, look = Look.ANSWER,
        buttons = listOf(RowButton(R.drawable.ic_copy, "Copy", Target.CopyText(value), filled = false)),
    )

    fun event(e: TimeParser.Event, target: Target? = null): Result {
        val title = e.title.ifEmpty { "New event" }
        val start = e.start(LocalDate.now())
        val whenText = when {
            start == null -> "Pick a time in Calendar"
            e.allDay -> day(start.toLocalDate()) + " · all day"
            else -> day(start.toLocalDate()) + " · " + app.runner.formatTime(start.toLocalTime()) +
                (e.durationMinutes?.let { " · ${TimeParser.formatDuration(it * 60)}" } ?: "")
        }
        return Result("event|run", "Create “$title”", IconSpec.Glyph(R.drawable.ic_event), target ?: Target.Run { app.runner.event(e) }, subtitle = whenText)
    }

    fun timer(secs: Int, target: Target? = null) = Result(
        "timer|run", "Start a ${TimeParser.formatDuration(secs)} timer", IconSpec.Glyph(R.drawable.ic_timer),
        target ?: Target.Run { app.runner.timer(secs, null) },
    )

    fun alarm(a: TimeParser.Alarm, target: Target? = null) = Result(
        "alarm|run", "Set an alarm for ${app.runner.formatTime(a.time)}", IconSpec.Glyph(R.drawable.ic_alarm),
        target ?: Target.Run { app.runner.alarm(a) }, subtitle = a.label.ifEmpty { null },
    )

    // ---- Words ---------------------------------------------------------------------------------

    fun day(d: LocalDate): String {
        val today = LocalDate.now()
        return when (d) {
            today -> "Today"
            today.plusDays(1) -> "Tomorrow"
            else -> d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE, MMM d" else "EEE, MMM d, yyyy", Locale.getDefault()))
        }
    }

    private fun ago(t: Long): String {
        val mins = ((System.currentTimeMillis() - t) / 60_000L).coerceAtLeast(0)
        return when {
            mins < 1 -> "now"
            mins < 60 -> "${mins}m"
            mins < 24 * 60 -> "${mins / 60}h"
            else -> "${mins / (24 * 60)}d"
        }
    }

    fun actionTitle(spec: FlowSpec): String = when (spec.type) {
        FlowType.MESSAGE -> "Send a message"
        FlowType.CALL -> "Call someone"
        FlowType.EMAIL -> "Write an email"
        FlowType.EVENT -> "Create an event"
        FlowType.TIMER -> "Set a timer"
        FlowType.ALARM -> "Set an alarm"
        FlowType.NOTE -> "Take a note"
        FlowType.NAVIGATE -> "Get directions"
        else -> spec.title
    }

    fun actionVerb(spec: FlowSpec): String = when (spec.type) {
        FlowType.MESSAGE -> "Message"
        FlowType.CALL -> "Call"
        FlowType.EMAIL -> "Email"
        else -> spec.title
    }
}
