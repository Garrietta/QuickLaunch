package com.ahmedgeek.quicklaunch.results

import android.Manifest
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.AppSearch
import com.ahmedgeek.quicklaunch.actions.Assistant
import com.ahmedgeek.quicklaunch.actions.Calc
import com.ahmedgeek.quicklaunch.actions.CommandParser
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.actions.ContactsIndex
import com.ahmedgeek.quicklaunch.actions.FlowSpec
import com.ahmedgeek.quicklaunch.actions.FlowState
import com.ahmedgeek.quicklaunch.actions.FlowType
import com.ahmedgeek.quicklaunch.actions.Flows
import com.ahmedgeek.quicklaunch.actions.SettingsCatalog
import com.ahmedgeek.quicklaunch.actions.StepKind
import com.ahmedgeek.quicklaunch.actions.TimeParser
import com.ahmedgeek.quicklaunch.actions.Verb
import com.ahmedgeek.quicklaunch.clipboard.LinkDetector
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.notify.NotifRecord
import com.ahmedgeek.quicklaunch.search.Match
import com.ahmedgeek.quicklaunch.search.Ranker
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import com.ahmedgeek.quicklaunch.web.SearchHistory
import com.ahmedgeek.quicklaunch.web.Sites
import com.ahmedgeek.quicklaunch.web.Suggestion
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Builds the result list, Finder/Spotlight style: the best app first with what belongs to it (its latest
 * notification or a suggested action, then its website), then other apps, actions, people, settings,
 * notifications and the web. Main thread; everything it reads is already in memory.
 */
class Composer(private val app: QuickLaunchApp) {
    private val prefs = app.prefs
    private val engineLabel: String get() = prefs.engine.label

    /**
     * True when the last typed query is a message, prompt or other action text rather than a search:
     * it is then never sent to the search engine for suggestions.
     */
    var privateQuery = false
        private set

    // ---- Empty query ---------------------------------------------------------------------------

    fun empty(link: String?, apps: List<AppEntry>): List<Section> {
        val out = ArrayList<Section>(4)
        if (link != null) out.add(Section(null, listOf(linkRow(link))))
        var pinned = 0
        while (pinned < apps.size && apps[pinned].pinOrder >= 0) pinned++
        if (pinned > 0) out.add(Section("Pinned", apps.subList(0, pinned).map(::appRow)))
        val rest = apps.subList(pinned, apps.size)
        val recents = if (prefs.saveHistory) app.history.recent(3) else emptyList()
        val shownApps = if (recents.isNotEmpty()) rest.take(6) else rest
        if (shownApps.isNotEmpty()) out.add(Section(if (pinned > 0) "Suggestions" else null, shownApps.map(::appRow)))
        if (recents.isNotEmpty()) out.add(Section("Recent searches", recents.map(::historyRow)))
        return out
    }

    // ---- Typed query -------------------------------------------------------------------------

    fun typed(raw: String, apps: List<AppEntry>, scores: IntArray): List<Section> {
        val q = TextNormalizer.normalizeQuery(raw)
        val qt = q.trim()
        val used = HashSet<String>()
        val top = ArrayList<Result>()
        val more = ArrayList<Result>()
        val actions = ArrayList<Result>()
        val people = ArrayList<Result>()
        val settings = ArrayList<Result>()
        val notifs = ArrayList<Result>()
        val web = ArrayList<Result>()
        fun add(list: MutableList<Result>, r: Result) {
            if (used.add(r.key)) list.add(r)
        }

        val cmd = CommandParser.parse(raw)
        val promptRows = assistantPromptRows(raw)
        privateQuery = promptRows.isNotEmpty() || (cmd != null && cmd.verb != Verb.SEARCH && cmd.rest.isNotEmpty())
        val suggestions: List<Suggestion> = if (prefs.webSuggestions && !privateQuery) app.suggest.current(raw) else emptyList()

        // Typed URL, inline math, explicit commands, "<assistant> <prompt>", "<app> <query>".
        LinkDetector.detect(raw)?.let { add(top, siteRow(it, null, "Open")) }
        Calc.evaluate(raw)?.let { v ->
            add(top, Result("calc|$v", "= $v", IconSpec.Glyph(R.drawable.ic_calc), Target.CopyText(v), subtitle = raw.trim(), badge = "Copy"))
        }
        if (cmd != null) commandRows(cmd, raw).forEach { add(top, it) }
        promptRows.forEach { add(top, it) }
        appQueryRows(raw, apps, scores).forEach { add(top, it) }

        // Apps: a strong first match becomes the top hit, followed by what belongs to it.
        val strong = apps.isNotEmpty() && scores[0] >= Ranker.STRONG
        if (strong) {
            val first = apps[0]
            add(top, appRow(first))
            relatedRows(first, qt, suggestions).forEach { add(top, it) }
        }
        for (i in (if (strong) 1 else 0) until apps.size) {
            add(more, appRow(apps[i]))
            if (more.size >= 5) break
        }

        // Actions found by name ("mess" -> Send message), and assistants by name ("cla" -> Ask Claude).
        if (cmd == null && qt.length >= 2) {
            val scored = ArrayList<Pair<Int, Result>>()
            for (e in Flows.CATALOG) {
                val s = Match.best(e.targets, qt)
                if (s >= Match.WORD_PREFIX - 200) {
                    val spec = e.make()
                    scored.add(s to Result("action|${spec.type}", e.title, IconSpec.Glyph(spec.glyph), Target.StartFlow(spec), badge = "Action"))
                }
            }
            for (a in app.assistants.list) {
                val s = maxOf(Match.score(a.match, qt), if ("ask".startsWith(qt) || qt.startsWith("ask")) Match.WORD_PREFIX else Match.NONE)
                if (s >= Match.WORD_PREFIX - 200) scored.add(s to assistantRow(a, ""))
            }
            scored.sortByDescending { it.first }
            scored.take(4).forEach { add(actions, it.second) }
        }

        // Without a strong app, an exact or prefix hit on a contact, settings page or action is the top hit.
        val promote = ArrayList<Result>(2)
        if (prefs.searchContacts && app.contacts.permitted() && qt.length >= 2 && cmd == null) {
            app.contacts.search(qt, ContactsIndex.Need.ANY, 2).forEach { c ->
                val r = contactRow(c)
                if (!strong && promote.isEmpty() && Match.score(c.match, qt) >= Match.PREFIX - 200) promote.add(r) else add(people, r)
            }
        }
        if (prefs.searchSettings && cmd == null) {
            SettingsCatalog.search(qt, 2).forEach { s ->
                val r = Result(s.key, s.title, IconSpec.Glyph(R.drawable.ic_settings), Target.OpenSetting(s), badge = "Settings")
                if (!strong && promote.isEmpty() && Match.best(s.targets, qt) >= Match.PREFIX - 200) promote.add(r) else add(settings, r)
            }
        }
        if (!strong && promote.isEmpty() && actions.isNotEmpty() && qt.length >= 3) {
            val first = actions[0]
            val title = TextNormalizer.normalize(first.title.toString())
            if (title.startsWith(qt) || title.split(' ').any { it.startsWith(qt) && it.length - qt.length <= 3 }) {
                actions.removeAt(0)
                promote.add(first)
            }
        }
        for (r in promote) if (used.add(r.key)) top.add(r)
        if (prefs.searchNotifications) {
            val exclude = used.filter { it.startsWith("notif|") }.map { it.removePrefix("notif|") }.toSet()
            app.notifications.search(qt, 3, exclude).forEach { add(notifs, notificationRow(it)) }
        }

        // Web: the search itself, then history, websites and live suggestions.
        val searchRow = Result("search|$raw", raw.trim(), IconSpec.Glyph(R.drawable.ic_search), Target.WebSearch(raw.trim()), subtitle = "Search $engineLabel")
        used.add(searchRow.key)
        if (prefs.saveHistory) app.history.search(raw, 2).forEach { add(web, historyRow(it)) }
        var sites = 0
        for (s in suggestions) {
            if (!s.navigation || sites >= 2) continue
            if (used.contains(siteKey(s.text))) continue
            add(web, siteRow(s.text, s.description, null))
            sites++
        }
        if (sites == 0 && !strong) {
            for ((_, host) in Sites.knownByPrefix(qt, 1)) add(web, siteRow(Sites.urlFor(host), null, null))
        }
        val lowerRaw = raw.trim().lowercase(Locale.ROOT)
        var queries = 0
        for (s in suggestions) {
            if (s.navigation || queries >= 5) continue
            if (s.text.lowercase(Locale.ROOT) == lowerRaw) continue
            if (used.contains("history|" + s.text.lowercase(Locale.ROOT))) continue
            add(web, suggestionRow(s.text))
            queries++
        }

        // Order. With a strong app: top hit block, apps, local results, then the web.
        // Without one: top block (or the web search itself, so Enter searches), local results, the
        // rest of the web, and only then loosely matching apps.
        val out = ArrayList<Section>(8)
        fun local() {
            if (actions.isNotEmpty()) out.add(Section("Actions", actions))
            if (people.isNotEmpty()) out.add(Section("Contacts", people))
            if (settings.isNotEmpty()) out.add(Section("Settings", settings))
            if (notifs.isNotEmpty()) out.add(Section("Notifications", notifs))
        }
        if (strong) {
            out.add(Section(null, top))
            if (more.isNotEmpty()) out.add(Section("Apps", more))
            local()
            out.add(Section("Web", listOf(searchRow) + web))
        } else {
            val hasLocal = actions.isNotEmpty() || people.isNotEmpty() || settings.isNotEmpty() || notifs.isNotEmpty()
            if (!hasLocal) {
                out.add(Section(null, top + searchRow + web))
            } else {
                out.add(Section(null, top + searchRow))
                local()
                if (web.isNotEmpty()) out.add(Section("Web", web))
            }
            if (more.isNotEmpty()) out.add(Section("Apps", more))
        }
        return out
    }

    /** Rows that belong to the top app: its newest notification, a suggested action, its website. */
    private fun relatedRows(e: AppEntry, qt: String, suggestions: List<Suggestion>): List<Result> {
        val out = ArrayList<Result>(3)
        val pkg = e.component.packageName
        if (prefs.searchNotifications && !e.isWork) {
            app.notifications.forPackage(pkg, 1).firstOrNull()?.let { out.add(notificationRow(it)) }
        }
        suggestedAction(e)?.let { out.add(it) }
        val label = e.normLabel
        val host = Sites.known(label)
            ?: suggestions.firstOrNull { it.navigation && Sites.belongsTo(Sites.host(it.text), label) }?.let { Sites.host(it.text) }
        if (host != null) {
            val nav = suggestions.firstOrNull { it.navigation && Sites.host(it.text) == host }
            out.add(siteRow(nav?.text ?: Sites.urlFor(host), nav?.description, "Website"))
        }
        return out
    }

    /** "Ask Claude…", "Search YouTube…", "Send message" for the messaging app, and so on. */
    private fun suggestedAction(e: AppEntry): Result? {
        val pkg = e.component.packageName
        app.assistants.byPackage(pkg)?.let { return assistantRow(it, "") }
        APP_FLOWS[pkg]?.let { make ->
            val spec = make()
            return startRow(spec)
        }
        appSearchFor(e)?.let { s ->
            return Result(s.key, "Search ${e.label}", IconSpec.Package(pkg, R.drawable.ic_search), Target.StartFlow(Flows.appSearch(s)), badge = "Action")
        }
        return null
    }

    private fun appSearchFor(e: AppEntry): AppSearch? {
        if (e.isWork) return null
        val pkg = e.component.packageName
        AppSearch.TEMPLATES[pkg]?.let { return AppSearch(pkg, e.label, it) }
        return null
    }

    // ---- Commands --------------------------------------------------------------------------------

    private fun commandRows(cmd: CommandParser.Command, raw: String): List<Result> {
        val rest = cmd.rest
        val out = ArrayList<Result>(4)
        when (cmd.verb) {
            Verb.MESSAGE, Verb.CALL, Verb.EMAIL -> {
                val spec = Flows.forVerb(cmd.verb)!!
                if (rest.isEmpty()) {
                    out.add(Result("action|${spec.type}", catalogTitle(spec), IconSpec.Glyph(spec.glyph), Target.StartFlow(spec), badge = "Action"))
                    return out
                }
                contactCommandRows(spec, rest, out)
            }
            Verb.EVENT -> {
                if (rest.isEmpty()) {
                    out.add(startRow(Flows.event()))
                } else {
                    val e = TimeParser.parseEvent(rest, LocalDateTime.now())
                    out.add(eventRow(e))
                }
            }
            Verb.TIMER -> {
                val secs = TimeParser.parseDuration(rest)
                out.add(
                    when {
                        secs != null -> timerRow(secs)
                        rest.isEmpty() -> startRow(Flows.timer())
                        else -> hintRow("timer", "Timer: type a length like 10 min or 1h 30m")
                    },
                )
            }
            Verb.ALARM -> {
                val a = TimeParser.parseAlarm(rest)
                out.add(
                    when {
                        a != null -> alarmRow(a)
                        rest.isEmpty() -> startRow(Flows.alarm())
                        else -> hintRow("alarm", "Alarm: type a time like 6:30am")
                    },
                )
            }
            Verb.NOTE -> out.add(
                if (rest.isEmpty()) startRow(Flows.note())
                else Result("note|run", "Save note", IconSpec.Glyph(R.drawable.ic_note), Target.Run { app.runner.note(rest) }, subtitle = rest, badge = "Note"),
            )
            Verb.NAVIGATE -> out.add(
                if (rest.isEmpty()) startRow(Flows.navigate())
                else Result("nav|run", "Directions to $rest", IconSpec.Glyph(R.drawable.ic_navigate), Target.Run { app.runner.navigate(rest) }, badge = "Maps"),
            )
            Verb.ASK -> {
                val named = assistantPromptRows(rest)
                if (named.isNotEmpty()) {
                    out.addAll(named)
                } else {
                    for (a in app.assistants.list) out.add(assistantRow(a, rest))
                    if (app.assistants.list.isEmpty()) out.add(hintRow("ask", "No AI apps found: install Claude, ChatGPT or Gemini, or add yours in settings"))
                }
            }
            Verb.SEARCH -> if (rest.isNotEmpty()) {
                out.add(Result("search|$rest", rest, IconSpec.Glyph(R.drawable.ic_search), Target.WebSearch(rest), subtitle = "Search $engineLabel"))
            }
        }
        return out
    }

    /** "text mom running late" -> Message Mom (with "running late" ready to send). */
    private fun contactCommandRows(spec: FlowSpec, rest: String, out: MutableList<Result>) {
        val email = spec.type == FlowType.EMAIL
        val need = if (email) ContactsIndex.Need.EMAIL else ContactsIndex.Need.PHONE
        val restTrim = rest.trim()
        if (if (email) ContactsIndex.looksLikeEmail(restTrim) else ContactsIndex.looksLikePhone(restTrim)) {
            out.add(Result("addr|$restTrim", "${catalogVerb(spec)} $restTrim", IconSpec.Glyph(spec.glyph), Target.StartFlow(spec, address = restTrim), badge = "Action"))
            return
        }
        // "text 5551234567 running late": a typed number or address, then the message.
        val lead = CommandParser.splitWords(restTrim, 1)
        if (lead != null && lead.second.isNotEmpty() &&
            (if (email) ContactsIndex.looksLikeEmail(lead.first) else ContactsIndex.looksLikePhone(lead.first))
        ) {
            val title = if (spec.type == FlowType.MESSAGE) "Message ${lead.first}: ${lead.second}" else "${catalogVerb(spec)} ${lead.first}"
            val target: Target = if (spec.type == FlowType.CALL) Target.Run { app.runner.call(lead.first) }
            else Target.StartFlow(spec, text = lead.second, address = lead.first)
            out.add(Result("addr|${lead.first}", title, IconSpec.Glyph(spec.glyph), target, badge = catalogVerb(spec)))
            return
        }
        val contacts = app.contacts
        if (!contacts.permitted()) {
            out.add(permissionRow())
            out.add(Result("action|${spec.type}", catalogTitle(spec), IconSpec.Glyph(spec.glyph), Target.StartFlow(spec), badge = "Action"))
            return
        }
        contacts.ensureLoaded()
        // Whole rest as a name first; otherwise the first one or two words are the name and the rest the message.
        var matched = contacts.search(TextNormalizer.normalize(restTrim), need, 3).map { it to "" }
        if (matched.isEmpty()) {
            for (n in 2 downTo 1) {
                val split = CommandParser.splitWords(restTrim, n) ?: continue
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
            val detail = if (email) value else "${c.phones.first().number} · ${c.phones.first().label}"
            val title = if (body.isNotEmpty() && spec.type == FlowType.MESSAGE) "Message ${c.name}: $body" else "${catalogVerb(spec)} ${c.name}"
            val target: Target = if (spec.type == FlowType.CALL) Target.Run { app.runner.call(value) }
            else Target.StartFlow(spec, c, body.ifEmpty { null }, value = value)
            out.add(Result("cmd|${spec.type}|${c.id}", title, IconSpec.Person(c), target, subtitle = detail, badge = catalogVerb(spec)))
        }
        if (matched.isEmpty()) {
            out.add(Result("action|${spec.type}", catalogTitle(spec), IconSpec.Glyph(spec.glyph), Target.StartFlow(spec), subtitle = "No contact named “$restTrim”", badge = "Action"))
        }
    }

    /** "claude what's new" -> Ask Claude, "claude code fix the build" -> Ask Claude Code. Longest name first. */
    private fun assistantPromptRows(raw: String): List<Result> {
        val out = ArrayList<Pair<Int, Result>>()
        for (a in app.assistants.list) {
            val norm = a.match.norm
            val k = norm.split(' ').size
            val split = CommandParser.splitWords(raw, k) ?: continue
            if (split.second.isEmpty()) continue
            if (TextNormalizer.normalize(split.first) != norm) continue
            out.add(k to assistantRow(a, split.second))
        }
        return out.sortedByDescending { it.first }.map { it.second }
    }

    /** "youtube cats" -> Search YouTube for cats; "keep buy milk" -> Send to Keep. */
    private fun appQueryRows(raw: String, apps: List<AppEntry>, scores: IntArray): List<Result> {
        val out = ArrayList<Result>(1)
        val byLabel = labelMap()
        for (k in 3 downTo 1) {
            val split = CommandParser.splitWords(raw, k) ?: continue
            if (split.second.isEmpty()) continue
            val e = byLabel[TextNormalizer.normalize(split.first)] ?: continue
            if (app.assistants.byPackage(e.component.packageName) != null) return out // handled as a prompt
            val pkg = e.component.packageName
            val search = appSearchFor(e)
            if (search != null) {
                out.add(Result(search.key + "|q", "Search ${e.label} for “${split.second}”", IconSpec.Package(pkg, R.drawable.ic_search),
                    Target.Run { app.runner.appSearch(search, split.second) }, badge = e.label))
            } else if (app.runner.hasSearchActivity(pkg)) {
                val s = AppSearch(pkg, e.label, null)
                out.add(Result(s.key + "|q", "Search ${e.label} for “${split.second}”", IconSpec.Package(pkg, R.drawable.ic_search),
                    Target.Run { app.runner.appSearch(s, split.second) }, badge = e.label))
            } else if (app.assistants.acceptsText(pkg)) {
                out.add(Result("send|$pkg", "Send “${split.second}” to ${e.label}", IconSpec.Package(pkg, R.drawable.ic_send),
                    Target.SendToApp(pkg, e.label, split.second), badge = e.label))
            }
            return out
        }
        return out
    }

    private var labelSnapshot: List<AppEntry>? = null
    private var labelIndex: Map<String, AppEntry> = emptyMap()

    private fun labelMap(): Map<String, AppEntry> {
        val snap = app.index.snapshot
        if (snap !== labelSnapshot) {
            val m = HashMap<String, AppEntry>(snap.size * 2)
            for (e in snap) if (!e.isWork) m.putIfAbsent(e.normLabel, e)
            labelIndex = m
            labelSnapshot = snap
        }
        return labelIndex
    }

    // ---- Flow (action mode) ------------------------------------------------------------------

    fun flow(state: FlowState, raw: String): List<Section> {
        val text = raw.trim()
        val spec = state.spec
        val rows = ArrayList<Result>()
        when (state.current.kind) {
            StepKind.CONTACT_PHONE, StepKind.CONTACT_EMAIL -> {
                val email = state.current.kind == StepKind.CONTACT_EMAIL
                if (text.isNotEmpty() && (if (email) ContactsIndex.looksLikeEmail(text) else ContactsIndex.looksLikePhone(text))) {
                    rows.add(Result("addr|$text", "Use $text", IconSpec.Glyph(spec.glyph), Target.PickAddress(text)))
                }
                if (!app.contacts.permitted()) {
                    rows.add(permissionRow())
                } else {
                    app.contacts.ensureLoaded()
                    val found = app.contacts.search(TextNormalizer.normalize(text), if (email) ContactsIndex.Need.EMAIL else ContactsIndex.Need.PHONE, 8)
                    for (c in found) {
                        if (email) {
                            for (addr in c.emails.take(2)) rows.add(Result("pick|${c.id}|$addr", c.name, IconSpec.Person(c), Target.PickContact(c, addr), subtitle = addr))
                        } else {
                            for (p in c.phones.take(2)) rows.add(Result("pick|${c.id}|${p.number}", c.name, IconSpec.Person(c), Target.PickContact(c, p.number), subtitle = "${p.number} · ${p.label}"))
                        }
                    }
                    if (found.isEmpty() && text.isEmpty()) rows.add(hintRow("hint", "Type a name, number or address"))
                    if (found.isEmpty() && text.isNotEmpty() && rows.isEmpty()) rows.add(hintRow("hint", "No contact named “$text”"))
                }
            }
            StepKind.SUBJECT -> rows.add(Result("next", "Next: message", IconSpec.Glyph(R.drawable.ic_email), Target.FlowNext, subtitle = text.ifEmpty { "No subject" }))
            StepKind.TEXT -> rows.add(finishTextRow(state, text))
            StepKind.PROMPT -> {
                val a = spec.assistant!!
                rows.add(Result("ask|${a.id}", "Ask ${a.label}", IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.FlowNext,
                    subtitle = text.ifEmpty { "Type your prompt" }, badge = "Enter"))
                for (other in app.assistants.list) {
                    if (other.id == a.id) continue
                    rows.add(Result("ask|${other.id}", "Ask ${other.label} instead", IconSpec.Package(other.packageName, R.drawable.ic_sparkle),
                        Target.FlowSwitchAssistant(other)))
                }
            }
            StepKind.APP_QUERY -> {
                val s = spec.appSearch!!
                rows.add(
                    if (text.isEmpty()) hintRow("hint", "Type what to search for in ${s.label}")
                    else Result("q|${s.key}", "Search ${s.label} for “$text”", IconSpec.Package(s.packageName, R.drawable.ic_search), Target.FlowNext),
                )
            }
            StepKind.PLACE -> rows.add(
                if (text.isEmpty()) hintRow("hint", "Type a place or address")
                else Result("nav", "Directions to $text", IconSpec.Glyph(R.drawable.ic_navigate), Target.FlowNext),
            )
            StepKind.EVENT -> rows.add(
                if (text.isEmpty()) hintRow("hint", "Type a title and time, like: Lunch with Sam tomorrow 1pm")
                else eventRow(TimeParser.parseEvent(text, LocalDateTime.now()), Target.FlowNext),
            )
            StepKind.TIMER -> {
                val secs = TimeParser.parseDuration(text)
                rows.add(if (secs != null) timerRow(secs, Target.FlowNext) else hintRow("hint", "Type a length like 10 min, 90s or 1h 30m"))
            }
            StepKind.ALARM -> {
                val a = TimeParser.parseAlarm(text)
                rows.add(if (a != null) alarmRow(a, Target.FlowNext) else hintRow("hint", "Type a time like 6:30am or 18:45"))
            }
        }
        return listOf(Section(null, rows))
    }

    private fun finishTextRow(state: FlowState, text: String): Result {
        val spec = state.spec
        val who = state.contact?.name ?: state.address ?: ""
        return when (spec.type) {
            FlowType.MESSAGE -> Result("send", "Send to $who", IconSpec.Glyph(R.drawable.ic_send), Target.FlowNext,
                subtitle = text.ifEmpty { "Type your message" },
                badge = if (prefs.smsDirect && app.runner.has(Manifest.permission.SEND_SMS)) "SMS" else "Messages")
            FlowType.EMAIL -> Result("send", "Draft email to $who", IconSpec.Glyph(R.drawable.ic_email), Target.FlowNext,
                subtitle = text.ifEmpty { "Type your message" })
            FlowType.NOTE -> if (text.isEmpty()) hintRow("hint", "Type your note") else
                Result("note", "Save note", IconSpec.Glyph(R.drawable.ic_note), Target.FlowNext, subtitle = text)
            FlowType.SEND_TO_APP -> if (text.isEmpty()) hintRow("hint", "Type the text to send") else
                Result("sendto", "Send to ${spec.appLabel}", IconSpec.Package(spec.packageName!!, R.drawable.ic_send), Target.FlowNext, subtitle = text)
            else -> Result("next", "Continue", IconSpec.Glyph(spec.glyph), Target.FlowNext, subtitle = text)
        }
    }

    // ---- Row builders --------------------------------------------------------------------------

    fun appRow(e: AppEntry): Result = Result(
        e.key, e.label, IconSpec.App(e), Target.LaunchApp(e),
        badge = if (e.isWork) (if (e.paused) "work · paused" else "work") else null,
        trailing = Trailing.PIN, entry = e,
    )

    private fun linkRow(url: String) = Result(
        "link|$url", LinkDetector.display(url), IconSpec.LinkHandler(url), Target.OpenLink(url), badge = "Open link",
    )

    private fun siteKey(url: String) = "site|" + Sites.display(url).lowercase(Locale.ROOT).trimEnd('/')

    private fun siteRow(url: String, title: String?, badge: String?): Result {
        val display = Sites.display(url)
        return Result(
            siteKey(url), title?.takeIf { it.isNotBlank() } ?: display, IconSpec.Favicon(Sites.host(url)),
            Target.OpenSite(url, title), subtitle = if (title.isNullOrBlank()) "Open in browser" else display, badge = badge ?: "Website",
        )
    }

    private fun suggestionRow(text: String) = Result(
        "history|" + text.lowercase(Locale.ROOT), text, IconSpec.Glyph(R.drawable.ic_search), Target.WebSearch(text), trailing = Trailing.FILL,
    )

    fun historyRow(h: SearchHistory.Entry): Result = if (h.url != null) {
        Result(siteKey(h.url), h.text, IconSpec.Glyph(R.drawable.ic_history), Target.OpenSite(h.url, h.text), subtitle = Sites.display(h.url))
    } else {
        Result("history|" + h.text.lowercase(Locale.ROOT), h.text, IconSpec.Glyph(R.drawable.ic_history), Target.WebSearch(h.text), trailing = Trailing.FILL)
    }

    private fun notificationRow(r: NotifRecord): Result {
        val label = app.index.snapshot.firstOrNull { it.component.packageName == r.packageName }?.label ?: r.packageName
        val title = r.title.ifEmpty { label }
        val sub = if (r.text.isEmpty()) label else "${label} · ${r.text}"
        return Result("notif|${r.key}", title, IconSpec.Package(r.packageName, R.drawable.ic_notification), Target.OpenNotification(r),
            subtitle = sub, badge = relativeTime(r.time))
    }

    private fun contactRow(c: Contact): Result {
        val detail = c.phones.firstOrNull()?.let { "${it.number} · ${it.label}" } ?: c.emails.firstOrNull()
        return Result(c.key, c.name, IconSpec.Person(c), Target.OpenContact(c), subtitle = detail, badge = "Contact")
    }

    private fun assistantRow(a: Assistant, prompt: String): Result = if (prompt.isEmpty()) {
        Result(a.key, "Ask ${a.label}", IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.StartFlow(Flows.ask(a)), badge = "AI")
    } else {
        Result(a.key + "|p", "Ask ${a.label}", IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.AskAssistant(a, prompt), subtitle = prompt, badge = "AI")
    }

    private fun startRow(spec: FlowSpec) =
        Result("action|${spec.type}", catalogTitle(spec), IconSpec.Glyph(spec.glyph), Target.StartFlow(spec), badge = "Action")

    private fun hintRow(key: String, text: String) =
        Result("hint|$key|$text", text, IconSpec.Glyph(R.drawable.ic_info), Target.None)

    private fun permissionRow() = Result(
        "perm|contacts", "Allow contacts", IconSpec.Glyph(R.drawable.ic_person),
        Target.RequestPermission(Manifest.permission.READ_CONTACTS), subtitle = "To find people by name",
    )

    private fun eventRow(e: TimeParser.Event, target: Target? = null): Result {
        val title = e.title.ifEmpty { "New event" }
        val start = e.start(LocalDate.now())
        val whenText = when {
            start == null -> "Pick a time in Calendar"
            e.allDay -> dayLabel(start.toLocalDate()) + " · all day"
            else -> dayLabel(start.toLocalDate()) + " · " + app.runner.formatTime(start.toLocalTime()) +
                (e.durationMinutes?.let { " · ${TimeParser.formatDuration(it * 60)}" } ?: "")
        }
        return Result("event|run", "Create “$title”", IconSpec.Glyph(R.drawable.ic_event), target ?: Target.Run { app.runner.event(e) },
            subtitle = whenText, badge = "Calendar")
    }

    private fun timerRow(secs: Int, target: Target? = null) = Result(
        "timer|run", "Start ${TimeParser.formatDuration(secs)} timer", IconSpec.Glyph(R.drawable.ic_timer),
        target ?: Target.Run { app.runner.timer(secs, null) }, badge = "Clock",
    )

    private fun alarmRow(a: TimeParser.Alarm, target: Target? = null) = Result(
        "alarm|run", "Set alarm for ${app.runner.formatTime(a.time)}", IconSpec.Glyph(R.drawable.ic_alarm),
        target ?: Target.Run { app.runner.alarm(a) }, subtitle = a.label.ifEmpty { null }, badge = "Clock",
    )

    private fun dayLabel(d: LocalDate): String {
        val today = LocalDate.now()
        return when (d) {
            today -> "Today"
            today.plusDays(1) -> "Tomorrow"
            else -> d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE, MMM d" else "EEE, MMM d, yyyy", Locale.getDefault()))
        }
    }

    private fun relativeTime(t: Long): String {
        val mins = ((System.currentTimeMillis() - t) / 60_000L).coerceAtLeast(0)
        return when {
            mins < 1 -> "now"
            mins < 60 -> "${mins}m"
            mins < 24 * 60 -> "${mins / 60}h"
            else -> "${mins / (24 * 60)}d"
        }
    }

    private fun catalogTitle(spec: FlowSpec): String = when (spec.type) {
        FlowType.MESSAGE -> "Send message"
        FlowType.CALL -> "Call someone"
        FlowType.EMAIL -> "Send email"
        FlowType.EVENT -> "Create event"
        FlowType.TIMER -> "Set timer"
        FlowType.ALARM -> "Set alarm"
        FlowType.NOTE -> "Take a note"
        FlowType.NAVIGATE -> "Get directions"
        else -> spec.title
    }

    private fun catalogVerb(spec: FlowSpec): String = when (spec.type) {
        FlowType.MESSAGE -> "Message"
        FlowType.CALL -> "Call"
        FlowType.EMAIL -> "Email"
        else -> spec.title
    }

    private companion object {
        /** Apps whose own job is one of the built-in actions: their suggested action row. */
        val APP_FLOWS: Map<String, () -> FlowSpec> = mapOf(
            "com.google.android.apps.messaging" to Flows::message,
            "com.samsung.android.messaging" to Flows::message,
            "com.google.android.dialer" to Flows::call,
            "com.samsung.android.dialer" to Flows::call,
            "com.google.android.gm" to Flows::email,
            "com.samsung.android.email.provider" to Flows::email,
            "com.google.android.calendar" to Flows::event,
            "com.samsung.android.calendar" to Flows::event,
            "com.google.android.deskclock" to Flows::timer,
            "com.sec.android.app.clockpackage" to Flows::timer,
            "com.google.android.keep" to Flows::note,
            "com.samsung.android.app.notes" to Flows::note,
            "com.google.android.apps.maps" to Flows::navigate,
        )
    }
}
