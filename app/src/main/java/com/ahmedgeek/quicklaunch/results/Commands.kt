package com.ahmedgeek.quicklaunch.results

import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.AppSearch
import com.ahmedgeek.quicklaunch.actions.CommandParser
import com.ahmedgeek.quicklaunch.actions.ContactsIndex
import com.ahmedgeek.quicklaunch.actions.FlowSpec
import com.ahmedgeek.quicklaunch.actions.FlowType
import com.ahmedgeek.quicklaunch.actions.Flows
import com.ahmedgeek.quicklaunch.actions.TimeParser
import com.ahmedgeek.quicklaunch.actions.Verb
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.search.Ranker
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import java.time.LocalDateTime

/** Typed instructions: "text mom running late", "timer 10 min", "claude what's new", "youtube cats". */
class Commands(private val app: QuickLaunchApp, private val rows: Rows) {

    fun rows(cmd: CommandParser.Command): List<Result> {
        val rest = cmd.rest
        val out = ArrayList<Result>(4)
        when (cmd.verb) {
            Verb.MESSAGE, Verb.CALL, Verb.EMAIL -> {
                val spec = Flows.forVerb(cmd.verb)!!
                if (rest.isEmpty()) out.add(rows.start(spec)) else toSomeone(spec, rest, out)
            }
            Verb.EVENT -> out.add(if (rest.isEmpty()) rows.start(Flows.event()) else rows.event(TimeParser.parseEvent(rest, LocalDateTime.now())))
            Verb.TIMER -> {
                val secs = TimeParser.parseDuration(rest)
                out.add(
                    when {
                        secs != null -> rows.timer(secs)
                        rest.isEmpty() -> rows.start(Flows.timer())
                        else -> rows.hint("timer", "Timer: type a length like 10 min or 1h 30m")
                    },
                )
            }
            Verb.ALARM -> {
                val a = TimeParser.parseAlarm(rest)
                out.add(
                    when {
                        a != null -> rows.alarm(a)
                        rest.isEmpty() -> rows.start(Flows.alarm())
                        else -> rows.hint("alarm", "Alarm: type a time like 6:30am")
                    },
                )
            }
            Verb.NOTE -> out.add(
                if (rest.isEmpty()) rows.start(Flows.note())
                else Result("note|run", "Save note", IconSpec.Glyph(R.drawable.ic_note), Target.Run { app.runner.note(rest) }, subtitle = rest),
            )
            Verb.NAVIGATE -> out.add(
                if (rest.isEmpty()) rows.start(Flows.navigate())
                else Result("nav|run", "Directions to $rest", IconSpec.Glyph(R.drawable.ic_navigate), Target.Run { app.runner.navigate(rest) }),
            )
            Verb.ASK -> {
                val named = prompts(rest)
                val all = app.assistants.list
                when {
                    named.isNotEmpty() -> out.addAll(named)
                    all.isEmpty() -> out.add(rows.hint("ask", "No AI apps found. Install Claude, ChatGPT or Gemini, or add yours in settings"))
                    rest.isEmpty() -> for (a in all) out.add(rows.ask(a))
                    else -> for (a in all) out.add(rows.ask(a, rest))
                }
            }
            Verb.SEARCH -> {} // the web part of the results covers it
        }
        return out
    }

    /** "text mom running late" -> Message Mom, with "running late" ready to send. */
    private fun toSomeone(spec: FlowSpec, rest: String, out: MutableList<Result>) {
        val email = spec.type == FlowType.EMAIL
        val need = if (email) ContactsIndex.Need.EMAIL else ContactsIndex.Need.PHONE
        val verb = rows.actionVerb(spec)
        val typed = rest.trim()
        fun isAddress(s: String) = if (email) ContactsIndex.looksLikeEmail(s) else ContactsIndex.looksLikePhone(s)
        if (isAddress(typed)) {
            out.add(Result("addr|$typed", "$verb $typed", IconSpec.Glyph(spec.glyph), Target.StartFlow(spec, address = typed)))
            return
        }
        // "text 5551234567 running late": a typed number or address, then the message.
        val lead = CommandParser.splitWords(typed, 1)
        if (lead != null && lead.second.isNotEmpty() && isAddress(lead.first)) {
            val target: Target = if (spec.type == FlowType.CALL) Target.Run { app.runner.call(lead.first) }
            else Target.StartFlow(spec, text = lead.second, address = lead.first)
            out.add(Result("addr|${lead.first}", "$verb ${lead.first}", IconSpec.Glyph(spec.glyph), target, subtitle = lead.second))
            return
        }
        val contacts = app.contacts
        if (!contacts.permitted()) {
            out.add(rows.allowContacts())
            out.add(rows.start(spec))
            return
        }
        contacts.ensureLoaded()
        // Whole rest as a name first; otherwise the first one or two words are the name and the rest the message.
        var matched = contacts.search(TextNormalizer.normalize(typed), need, 3).map { it to "" }
        if (matched.isEmpty()) {
            for (n in 2 downTo 1) {
                val split = CommandParser.splitWords(typed, n) ?: continue
                if (split.second.isEmpty()) continue
                val found = contacts.search(TextNormalizer.normalize(split.first), need, 2)
                if (found.isNotEmpty()) {
                    matched = found.map { it to split.second }
                    break
                }
            }
        }
        for ((c, body) in matched) {
            val value = if (email) c.emails.first() else c.phones.first().number
            val detail = body.ifEmpty { if (email) value else "${c.phones.first().number} · ${c.phones.first().label}" }
            val target: Target = if (spec.type == FlowType.CALL) Target.Run { app.runner.call(value) }
            else Target.StartFlow(spec, c, body.ifEmpty { null }, value = value)
            out.add(Result("cmd|${spec.type}|${c.id}", "$verb ${c.name}", IconSpec.Person(c), target, subtitle = detail))
        }
        if (matched.isEmpty()) {
            out.add(Result("action|${spec.type}", rows.actionTitle(spec), IconSpec.Glyph(spec.glyph), Target.StartFlow(spec), subtitle = "No contact named “$typed”"))
        }
    }

    /** "claude what's new" -> Ask Claude, "claude code fix the build" -> Ask Claude Code. Longest name first. */
    fun prompts(raw: String): List<Result> {
        val out = ArrayList<Pair<Int, Result>>()
        for (a in app.assistants.list) {
            val norm = a.match.norm
            val words = norm.split(' ').size
            val split = CommandParser.splitWords(raw, words) ?: continue
            if (split.second.isEmpty() || TextNormalizer.normalize(split.first) != norm) continue
            out.add(words to rows.ask(a, split.second))
        }
        return out.sortedByDescending { it.first }.map { it.second }
    }

    /** "youtube cats" -> Search YouTube for cats; "keep buy milk" -> Send to Keep. */
    fun inApp(raw: String): Result? {
        for (k in 3 downTo 1) {
            val split = CommandParser.splitWords(raw, k) ?: continue
            val text = split.second
            if (text.isEmpty()) continue
            val e = byLabel()[TextNormalizer.normalize(split.first)] ?: continue
            val pkg = e.component.packageName
            if (app.assistants.byPackage(pkg) != null) return null // handled as a prompt
            val search = searchOf(e) ?: if (app.runner.hasSearchActivity(pkg)) AppSearch(pkg, e.label, null) else null
            return when {
                search != null -> Result(
                    search.key + "|q", "Search ${e.label}", IconSpec.Package(pkg, R.drawable.ic_search),
                    Target.Run { app.runner.appSearch(search, text) }, subtitle = text,
                )
                app.assistants.acceptsText(pkg) -> Result(
                    "send|$pkg", "Send to ${e.label}", IconSpec.Package(pkg, R.drawable.ic_send), Target.SendToApp(pkg, e.label, text), subtitle = text,
                )
                else -> null
            }
        }
        return null
    }

    /** How to search inside [e], for the apps known to take a search link. */
    fun searchOf(e: AppEntry): AppSearch? {
        if (e.isWork) return null
        val pkg = e.component.packageName
        return AppSearch.TEMPLATES[pkg]?.let { AppSearch(pkg, e.label, it) }
    }

    /** Apps with a search of their own, the most used first. */
    fun searches(max: Int): List<AppSearch> {
        val now = System.currentTimeMillis()
        return app.index.snapshot.mapNotNull { e -> searchOf(e)?.takeIf { !it.isWeb }?.let { e to it } }
            .sortedByDescending { Ranker.popularity(it.first, now) }
            .map { it.second }.distinctBy { it.packageName }.take(max)
    }

    private var labelSnapshot: List<AppEntry>? = null
    private var labels: Map<String, AppEntry> = emptyMap()

    private fun byLabel(): Map<String, AppEntry> {
        val snap = app.index.snapshot
        if (snap !== labelSnapshot) {
            val m = HashMap<String, AppEntry>(snap.size * 2)
            for (e in snap) if (!e.isWork) m.putIfAbsent(e.normLabel, e)
            labels = m
            labelSnapshot = snap
        }
        return labels
    }
}
