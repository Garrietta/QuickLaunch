package com.ahmedgeek.quicklaunch.results

import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.Calc
import com.ahmedgeek.quicklaunch.actions.CommandParser
import com.ahmedgeek.quicklaunch.actions.ContactsIndex
import com.ahmedgeek.quicklaunch.actions.Currency
import com.ahmedgeek.quicklaunch.actions.FlowSpec
import com.ahmedgeek.quicklaunch.actions.FlowState
import com.ahmedgeek.quicklaunch.actions.FlowType
import com.ahmedgeek.quicklaunch.actions.Flows
import com.ahmedgeek.quicklaunch.actions.SettingsCatalog
import com.ahmedgeek.quicklaunch.actions.StepKind
import com.ahmedgeek.quicklaunch.actions.TimeParser
import com.ahmedgeek.quicklaunch.actions.Units
import com.ahmedgeek.quicklaunch.actions.Verb
import com.ahmedgeek.quicklaunch.actions.WorldClock
import com.ahmedgeek.quicklaunch.clipboard.LinkDetector
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.search.Match
import com.ahmedgeek.quicklaunch.search.Ranker
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import com.ahmedgeek.quicklaunch.search.Typo
import com.ahmedgeek.quicklaunch.settings.SetupStep
import com.ahmedgeek.quicklaunch.web.Sites
import com.ahmedgeek.quicklaunch.web.Suggestion
import com.ahmedgeek.quicklaunch.web.Suggestions
import java.text.DateFormat
import java.time.LocalDateTime
import java.util.Date
import java.util.Locale

/**
 * Decides what the panel shows and in which order. Main thread; everything it reads is in memory.
 *
 * Typing the name of an app gives, top down: the app, what you can do with it, its latest notification,
 * its website, other apps, and then everything else. Typing anything else gives the web search first,
 * your assistants, then suggestions. Answers, typed instructions and people come before all of that.
 *
 * With the keyboard put away there is room for more (`roomy`). More always goes after what is there
 * already, so the list only gets longer and nothing in it moves.
 */
class Composer(private val app: QuickLaunchApp) {
    private val prefs = app.prefs
    val rows = Rows(app)
    private val commands = Commands(app, rows)

    /** What to ask the search engine for suggestions about after [typed], or null for nothing. */
    var suggestFor: String? = null
        private set

    // ---- Nothing typed -------------------------------------------------------------------------

    /** [apps]: pinned first, then the most used. */
    fun empty(link: String?, apps: List<AppEntry>, columns: Int, hardwareKeyboard: Boolean, roomy: Boolean): List<Section> {
        suggestFor = null
        val out = ArrayList<Section>(8)
        if (link != null) out.add(Section(listOf(rows.link(link))))
        if (app.screen.picture != null) out.add(Section(aboutScreen(), Layout.CHIPS, lead = "This screen"))
        out.add(Section(apps.take(columns * 2).map { rows.app(it) }, Layout.GRID, maxLines = 2))
        SetupStep.next(app, prefs, hardwareKeyboard)?.let { out.add(Section(listOf(rows.setup(it)))) }
        out.add(Section(quickActions(), Layout.CHIPS))
        val recent = if (prefs.saveHistory) app.history.recent(8) else emptyList()
        if (recent.isNotEmpty()) {
            val chips = recent.map { rows.history(it, "") }.map { r ->
                if (r.target is Target.WebSearch) r else Result(r.key, r.title, r.icon, r.target, fromHistory = true)
            }
            out.add(Section(chips + Result("history-clear", "Clear", IconSpec.Glyph(R.drawable.ic_close), Target.ClearHistory), Layout.CHIPS))
        }
        if (prefs.trending) {
            val seen = recent.map { it.text.lowercase(Locale.ROOT) }.toSet()
            val trends = app.trends.list.filter { it.query.lowercase(Locale.ROOT) !in seen }.take(12)
            out.add(Section(trends.map { Result("trend|${it.query}", it.query, IconSpec.Glyph(R.drawable.ic_trending), Target.WebSearch(it.query)) }, Layout.CHIPS))
        }
        if (roomy) out.add(Section(apps.drop(columns * 2).map { rows.app(it) }, Layout.GRID, title = "More apps", maxLines = MORE_APP_LINES))
        return out
    }

    private fun aboutScreen(): List<Result> {
        val out = ArrayList<Result>(5)
        app.assistants.forScreen().take(5).forEach { out.add(rows.screenChip(it)) }
        app.runner.lens()?.let { out.add(Result("screen|lens", "Google Lens", IconSpec.Glyph(R.drawable.ic_image_search), Target.ShareScreen(it))) }
        return out
    }

    private fun quickActions(): List<Result> {
        val chips = ArrayList<Result>(12)
        fun add(title: String, spec: FlowSpec) = chips.add(rows.start(spec, title))
        add("Message", Flows.message())
        add("Call", Flows.call())
        add("Directions", Flows.navigate())
        add("Timer", Flows.timer())
        add("Event", Flows.event())
        add("Note", Flows.note())
        add("Email", Flows.email())
        add("Alarm", Flows.alarm())
        app.device.search("flashlight").firstOrNull()?.let { chips.add(rows.device(it.second)) }
        // The ones used most come first; the assistant asked last leads.
        chips.sortByDescending { app.picks.strength(QUICK, it.key) }
        app.assistants.list.firstOrNull()?.let { chips.add(0, rows.ask(it)) }
        return chips
    }

    // ---- Something typed -----------------------------------------------------------------------

    /** [apps] and [scores] as [Ranker] left them, best first. */
    fun typed(raw: String, apps: List<AppEntry>, scores: IntArray, columns: Int, roomy: Boolean): List<Section> {
        val cmd = CommandParser.parse(raw)
        val searching = cmd?.verb == Verb.SEARCH && cmd.rest.isNotEmpty() // "google fold 8 cases"
        val typed = if (searching) cmd!!.rest.trim() else raw.trim()
        val qt = TextNormalizer.normalizeQuery(raw).trim()
        val lower = typed.lowercase(Locale.ROOT)
        val words = typed.split(' ').count { it.isNotEmpty() }
        val engine = prefs.engine.label
        val used = HashSet<String>()
        fun MutableList<Result>.put(r: Result) {
            if (used.add(r.key)) add(r)
        }

        val prompts = commands.prompts(raw)
        // A message, a prompt or other action text is nobody else's business: it never goes out for suggestions.
        val private = prompts.isNotEmpty() || (cmd != null && !searching && cmd.rest.isNotEmpty())
        suggestFor = if (prefs.webSuggestions && !private) typed else null
        val live: Suggestions = suggestFor?.let { app.suggest.current(it) } ?: Suggestions.NONE

        // Links, answers and instructions: whatever was typed literally asks for this.
        val top = ArrayList<Result>()
        LinkDetector.detect(raw)?.let { top.put(rows.site(it, null, "Open ${Sites.host(it)}")) }
        if (!private) answer(typed, live.answer)?.let { top.put(it) }
        val strong = apps.indices.takeWhile { scores[it] >= Ranker.STRONG }.map { apps[it] }
        // "phone" and "email" are instructions, but also what an app may be called: then the app goes first.
        val verb = if (cmd != null && !searching) commands.rows(cmd) else emptyList()
        val alsoAnApp = cmd?.rest?.isEmpty() == true && strong.firstOrNull()?.let { it.normLabel == qt || app.picks.favorite(qt) == it.key } == true
        if (!alsoAnApp) verb.forEach { top.put(it) }
        prompts.forEach { top.put(it) }
        commands.inApp(raw)?.let { top.put(it) }
        app.device.volumeAsk(raw)?.let { v ->
            top.put(Result("volume|$v", "Set volume to $v%", IconSpec.Glyph(R.drawable.ic_volume), Target.Run { app.device.setVolume(v) }))
        }

        // Letters in the middle of a name, or one typo away: worth offering once there are a few of them.
        val likely = if (qt.length < 3) emptyList() else apps.indices.filter { scores[it] in Ranker.LIKELY until Ranker.STRONG }.map { apps[it] }
        val weak = apps.indices.filter { scores[it] < (if (qt.length < 3) Ranker.STRONG else Ranker.LIKELY) }.map { apps[it] }
        val out = ArrayList<Section>(12)
        if (top.isNotEmpty()) out.add(Section(top))

        // Apps. With one clear winner it gets the full treatment; while several still fit ("m"), they
        // share a line of icons with the likeliest first.
        val winner = strong.firstOrNull()?.takeIf { strong.size == 1 || qt.length >= 3 || it.normLabel == qt }
            ?: likely.firstOrNull { strong.isEmpty() && cmd == null && Typo.isWhole(it.normLabel, qt) } // "calender"
        if (winner != null) {
            out.add(Section(listOf(rows.app(winner, Look.TOP).also { used.add(it.key) })))
            val doing = appChips(winner, used)
            if (doing.isNotEmpty()) out.add(Section(doing, Layout.CHIPS))
            val related = ArrayList<Result>(3)
            if (alsoAnApp) verb.forEach { related.put(it) }
            related(winner, live.items).forEach { related.put(it) }
            out.add(Section(related))
        }
        val others = if (winner != null) strong.drop(1) else strong
        out.add(Section(others.take(columns).map { rows.app(it) }, Layout.GRID))

        // Things on the phone that go by this name.
        val named = ArrayList<Pair<Int, Result>>()
        if (cmd == null && qt.length >= 2) {
            for (e in Flows.CATALOG) named.add(Match.best(e.targets, qt) to rows.start(e.make()))
            for ((s, e) in app.device.search(qt)) named.add(s to rows.device(e))
            for (a in app.assistants.list) {
                val byAsk = "ask".startsWith(qt) || qt.startsWith("ask")
                named.add(maxOf(Match.score(a.match, qt), if (byAsk) Match.WORD_PREFIX else Match.NONE) to rows.ask(a))
            }
            if (prefs.searchSettings) for (s in SettingsCatalog.search(qt, 3)) named.add(Match.best(s.targets, qt) to rows.setting(s))
        }
        val people = if (cmd == null && prefs.searchContacts && app.contacts.permitted() && qt.length >= 2) {
            app.contacts.search(qt, ContactsIndex.Need.ANY, 3).map { c -> Match.score(c.match, qt) to rows.contact(c) }
        } else {
            emptyList()
        }
        val local = (people + named).filter { it.first >= Match.WORD_PREFIX - 200 }.sortedByDescending { it.first }
        // Without an app of that name, a person, setting or action that starts with it is the best match.
        val best = if (winner == null && strong.isEmpty()) local.firstOrNull { it.first >= Match.PREFIX - 200 && qt.length >= 3 }?.second else null
        val alsoLocal = ArrayList<Result>()
        local.filter { it.second !== best }.take(4).forEach { alsoLocal.put(it.second) }
        if (best != null) out.add(Section(listOf(best.with(if (best.look == Look.ROW) Look.TOP else best.look).also { used.add(it.key) })))

        val notes = ArrayList<Result>()
        if (prefs.searchNotifications) {
            val shown = used.filter { it.startsWith("notif|") }.map { it.removePrefix("notif|") }.toSet()
            app.notifications.search(qt, 3, shown).forEach { notes.put(rows.notification(it)) }
        }

        // The web. Its first line is the search itself, so Enter always has somewhere to go.
        val search = rows.search(typed, engine)
        val web = ArrayList<Result>()
        if (used.add(search.key)) web.add(search)
        val ask = if (prefs.askChips && !private && (cmd == null || searching) && (winner == null || words > 2) && (words > 1 || typed.length >= 8)) {
            app.assistants.list.map { rows.askChip(it, typed) }
        } else {
            emptyList()
        }
        val more = ArrayList<Result>()
        if (prefs.saveHistory) app.history.search(typed, 2).forEach { more.put(rows.history(it, typed)) }
        // Websites of that name come before the searches, ones that are merely about it after the first few.
        val sites = live.items.filter { it.navigation }.take(2)
        val squashed = qt.replace(" ", "")
        val (its, about) = sites.partition { s -> Sites.name(s.text).startsWith(squashed) }
        for (s in its) more.put(rows.site(s.text, s.description))
        if (sites.isEmpty() && winner == null) for ((_, host) in Sites.knownByPrefix(qt, 1)) more.put(rows.site(Sites.urlFor(host), null))
        var searches = 0
        val later = ArrayList<Suggestion>()
        for (s in live.items) {
            if (s.navigation) continue
            if (searches >= 7) {
                later.add(s)
                continue
            }
            if (searches == 3) for (a in about) more.put(rows.site(a.text, a.description))
            if (s.text.lowercase(Locale.ROOT) == lower) {
                // Nothing new to search for, but it may say what this is ("American singer-songwriter").
                if (winner == null && s.image != null && s.description != null) more.put(rows.suggestion(s, typed))
                continue
            }
            val r = rows.suggestion(s, typed)
            if (r.key in used) continue
            more.put(r)
            searches++
        }
        if (searches < 3) for (a in about) more.put(rows.site(a.text, a.description))

        if (winner != null) {
            out.add(Section(alsoLocal))
            out.add(Section(notes))
            out.add(Section(web))
            out.add(Section(ask, Layout.CHIPS, lead = "Ask"))
            out.add(Section(more))
        } else {
            if (strong.isNotEmpty()) out.add(Section(alsoLocal)) // "m": people and settings right after the apps
            out.add(Section(web))
            out.add(Section(ask, Layout.CHIPS, lead = "Ask"))
            out.add(Section(likely.take(2).map { rows.app(it) }))
            if (strong.isEmpty()) out.add(Section(alsoLocal))
            out.add(Section(notes))
            out.add(Section(more))
        }
        if (winner == null && strong.isEmpty() && likely.isEmpty()) out.add(Section(weak.take(columns).map { rows.app(it) }, Layout.GRID))
        val list = usualFirst(out, app.picks.favorite(qt))
        if (!roomy || private) return list
        for (s in list) for (r in s.results) used.add(r.key)
        return list + more(typed, qt, strong + likely, later, used)
    }

    /** Whatever else there is for [typed] that isn't in the list yet, going by [used]. */
    private fun more(typed: String, qt: String, apps: List<AppEntry>, later: List<Suggestion>, used: MutableSet<String>): List<Section> {
        fun fresh(results: List<Result>) = results.filter { used.add(it.key) }
        val out = ArrayList<Section>(5)
        if (typed.length >= 3) {
            if (prefs.askChips) out.add(Section(fresh(app.assistants.list.map { rows.askChip(it, typed) }), Layout.CHIPS, lead = "Ask"))
            if (used.none { it.startsWith("answer|") }) {
                out.add(Section(fresh(commands.searches(8).filter { it.key !in used }.map { rows.searchIn(it, typed) }), Layout.CHIPS, lead = "Search in"))
            }
        }
        val local = ArrayList<Result>()
        if (qt.length >= 2) {
            if (prefs.searchContacts && app.contacts.permitted()) app.contacts.search(qt, ContactsIndex.Need.ANY, 10).forEach { local.add(rows.contact(it)) }
            if (prefs.searchNotifications) app.notifications.search(qt, 8, emptySet()).forEach { local.add(rows.notification(it)) }
            if (prefs.searchSettings) SettingsCatalog.search(qt, 8).forEach { local.add(rows.setting(it)) }
        }
        out.add(Section(fresh(local)))
        out.add(Section(fresh(apps.map { rows.app(it) }), Layout.GRID, maxLines = 2))
        // The rest of the searches, then those that go on with another word.
        val lower = typed.lowercase(Locale.ROOT)
        val further = (later + app.suggest.following(typed)).filter { !it.navigation && it.text.lowercase(Locale.ROOT) != lower }
        out.add(Section(fresh(further.map { rows.suggestion(it, typed) })))
        return out
    }

    /**
     * What was picked the last times this was typed goes first, wherever it would have been. Apps are
     * handled by the ranking already.
     */
    private fun usualFirst(sections: ArrayList<Section>, key: String?): List<Section> {
        if (key == null) return sections
        val at = sections.indexOfFirst { s -> s.layout == Layout.ROWS && s.results.any { it.key == key } }
        if (at < 0) return sections
        val r = sections[at].results.first { it.key == key }
        val lead = sections.firstOrNull { it.results.isNotEmpty() }?.results?.first()
        if (r.entry != null || lead === r || !r.enabled || lead?.look == Look.ANSWER) return sections
        val s = sections[at]
        sections[at] = Section(s.results.filter { it !== r }, s.layout, s.title, s.lead, s.action, s.maxLines)
        sections.add(0, Section(listOf(r.with(if (r.look == Look.ROW) Look.TOP else r.look))))
        return sections
    }

    // ---- Answers -------------------------------------------------------------------------------

    /** Worked out on the phone when possible; [engine] is what the search engine's calculator said. */
    private fun answer(typed: String, engine: String?): Result? {
        Calc.evaluate(typed)?.let { return rows.answer("calc", it, "$typed =", R.drawable.ic_calc) }
        Units.convert(typed)?.let { return rows.answer("units", it.result, it.question, R.drawable.ic_units) }
        val home = try {
            java.util.Currency.getInstance(Locale.getDefault())?.currencyCode
        } catch (e: IllegalArgumentException) {
            null
        } ?: "USD"
        Currency.parse(typed, home)?.let { ask ->
            val v = app.rates.convert(ask.amount, ask.from, ask.to)
            app.rates.refresh { app.refresh?.invoke() }
            if (v != null) {
                val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(app.rates.publishedAt))
                return rows.answer(
                    "money", Currency.format(v, ask.to), "${Currency.format(ask.amount, ask.from)} · Exchange Rate API, $date", R.drawable.ic_currency,
                    value = Currency.format(v, ask.to).substringBefore(' '),
                )
            }
        }
        WorldClock.answer(typed)?.let { a ->
            val time = app.runner.formatTime(a.there.toLocalTime())
            val day = when (a.dayShift) {
                0 -> ""
                1 -> "Tomorrow · "
                -1 -> "Yesterday · "
                else -> rows.day(a.there.toLocalDate()) + " · "
            }
            return rows.answer("clock", time, "${a.place} · $day${WorldClock.offsetText(a.offsetMinutes)}", R.drawable.ic_clock)
        }
        if (engine != null && engine.any { it.isDigit() }) return rows.answer("engine", engine, "$typed · ${prefs.engine.label}", R.drawable.ic_calc)
        return null
    }

    // ---- What belongs to the top app -----------------------------------------------------------

    /** Its own action ("Search YouTube", "Ask Claude"), then its shortcuts. */
    private fun appChips(e: AppEntry, used: MutableSet<String>): List<Result> {
        val out = ArrayList<Result>(6)
        val pkg = e.component.packageName
        val own = app.assistants.byPackage(pkg)?.let { rows.ask(it) }
            ?: APP_FLOWS[pkg]?.let { rows.start(it()) }
            ?: commands.searchOf(e)?.let { Result(it.key, "Search ${e.label}", IconSpec.Glyph(R.drawable.ic_search), Target.StartFlow(Flows.appSearch(it))) }
        if (own != null && used.add(own.key)) out.add(own)
        val searches = own?.key?.startsWith("appsearch|") == true
        app.shortcuts.peek(e)?.forEach { s ->
            if (own != null && own.title.toString().equals(s.label, ignoreCase = true)) return@forEach
            if (searches && s.label.equals("Search", ignoreCase = true)) return@forEach // the one before it, without the typing
            out.add(rows.shortcut(s))
        }
        return out
    }

    /** Its newest notification and its website. */
    private fun related(e: AppEntry, live: List<Suggestion>): List<Result> {
        val out = ArrayList<Result>(2)
        if (prefs.searchNotifications && !e.isWork) {
            app.notifications.forPackage(e.component.packageName, 1).firstOrNull()?.let { out.add(rows.notification(it)) }
        }
        val host = Sites.known(e.normLabel)
            ?: live.firstOrNull { it.navigation && Sites.belongsTo(Sites.host(it.text), e.normLabel) }?.let { Sites.host(it.text) }
        if (host != null) {
            val nav = live.firstOrNull { it.navigation && Sites.host(it.text) == host }
            out.add(rows.site(nav?.text ?: Sites.urlFor(host), nav?.description, "Open in your browser".takeIf { nav == null }))
        }
        return out
    }

    // ---- Filling in an action ------------------------------------------------------------------

    fun flow(state: FlowState, raw: String, roomy: Boolean): List<Section> {
        val text = raw.trim()
        val spec = state.spec
        val list = ArrayList<Result>()
        when (state.current.kind) {
            StepKind.CONTACT_PHONE, StepKind.CONTACT_EMAIL -> people(state, text, if (roomy) 30 else 8, list)
            StepKind.SUBJECT -> list.add(
                Result("next", "Next: write the message", IconSpec.Glyph(R.drawable.ic_email), Target.FlowNext, subtitle = text.ifEmpty { "No subject" }),
            )
            StepKind.TEXT -> list.add(finish(state, text))
            StepKind.PROMPT -> {
                val a = spec.assistant!!
                if (!spec.withScreen) {
                    list.add(Result("ask|${a.id}", "Ask ${a.label}", IconSpec.Package(a.packageName, R.drawable.ic_sparkle), Target.FlowNext, subtitle = text.ifEmpty { "Type your prompt" }))
                    val others = app.assistants.list.filter { it.id != a.id }
                    val chips = others.map { Result("ask|${it.id}", it.label, IconSpec.Package(it.packageName, R.drawable.ic_sparkle), Target.FlowSwitchAssistant(it)) }
                    return listOf(Section(list), Section(chips, Layout.CHIPS, lead = if (text.isEmpty()) "Or" else "Or ask"))
                }
                list.add(
                    Result(
                        "ask|${a.id}", "Send the screen to ${a.label}", IconSpec.Glyph(R.drawable.ic_screen), Target.FlowNext,
                        subtitle = text.ifEmpty { "With your question, or on its own" },
                    ),
                )
            }
            StepKind.APP_QUERY -> {
                val s = spec.appSearch!!
                list.add(
                    if (text.isEmpty()) rows.hint("hint", "Type what to look for in ${s.label}")
                    else Result("q|${s.key}", "Search ${s.label}", IconSpec.Package(s.packageName, R.drawable.ic_search), Target.FlowNext, subtitle = text),
                )
            }
            StepKind.PLACE -> list.add(
                if (text.isEmpty()) rows.hint("hint", "Type a place or address")
                else Result("nav", "Directions to $text", IconSpec.Glyph(R.drawable.ic_navigate), Target.FlowNext),
            )
            StepKind.EVENT -> list.add(
                if (text.isEmpty()) rows.hint("hint", "Like: Lunch with Sam tomorrow 1pm")
                else rows.event(TimeParser.parseEvent(text, LocalDateTime.now()), Target.FlowNext),
            )
            StepKind.TIMER -> {
                val secs = TimeParser.parseDuration(text)
                if (secs != null) list.add(rows.timer(secs, Target.FlowNext)) else {
                    list.add(rows.hint("hint", "Like: 10 min, 90s or 1h 30m"))
                    if (text.isEmpty()) {
                        val quick = listOf(60, 180, 300, 600, 900, 1800).map { s ->
                            Result("quick|$s", TimeParser.formatDuration(s), IconSpec.Glyph(R.drawable.ic_timer), Target.Run { app.runner.timer(s, null) })
                        }
                        return listOf(Section(quick, Layout.CHIPS), Section(list))
                    }
                }
            }
            StepKind.ALARM -> {
                val a = TimeParser.parseAlarm(text)
                list.add(if (a != null) rows.alarm(a, Target.FlowNext) else rows.hint("hint", "Like: 6:30am, or 18:45"))
            }
        }
        return listOf(Section(list))
    }

    private fun people(state: FlowState, text: String, max: Int, list: MutableList<Result>) {
        val email = state.current.kind == StepKind.CONTACT_EMAIL
        if (text.isNotEmpty() && (if (email) ContactsIndex.looksLikeEmail(text) else ContactsIndex.looksLikePhone(text))) {
            list.add(Result("addr|$text", "Use $text", IconSpec.Glyph(state.spec.glyph), Target.PickAddress(text)))
        }
        if (!app.contacts.permitted()) {
            list.add(rows.allowContacts())
            return
        }
        app.contacts.ensureLoaded()
        val found = app.contacts.search(TextNormalizer.normalize(text), if (email) ContactsIndex.Need.EMAIL else ContactsIndex.Need.PHONE, max)
        for (c in found) {
            if (email) {
                for (a in c.emails.take(2)) list.add(Result("pick|${c.id}|$a", c.name, IconSpec.Person(c), Target.PickContact(c, a), subtitle = a))
            } else {
                for (p in c.phones.take(2)) {
                    list.add(Result("pick|${c.id}|${p.number}", c.name, IconSpec.Person(c), Target.PickContact(c, p.number), subtitle = "${p.number} · ${p.label}"))
                }
            }
        }
        if (list.isEmpty()) list.add(rows.hint("hint", if (text.isEmpty()) "Type a name, number or address" else "No contact named “$text”"))
    }

    /** The last row of a message, email, note or reply: what Enter does, and to whom. */
    private fun finish(state: FlowState, text: String): Result {
        val spec = state.spec
        val who = state.contact?.name ?: state.address ?: ""
        val nothingYet = "Type your message"
        return when (spec.type) {
            FlowType.MESSAGE -> {
                val direct = prefs.smsDirect && app.runner.has(android.Manifest.permission.SEND_SMS)
                val how = when {
                    text.isEmpty() -> nothingYet
                    direct -> "Sends right away as SMS"
                    prefs.autoSendMessages && SetupStep.AUTO_SEND.isDone(app) -> "Sends through Messages"
                    else -> "Opens in Messages, ready to send"
                }
                Result("send", "Send to $who", IconSpec.Glyph(R.drawable.ic_message), if (text.isEmpty()) Target.None else Target.FlowNext, subtitle = how)
            }
            FlowType.EMAIL -> Result("send", "Draft email to $who", IconSpec.Glyph(R.drawable.ic_email), Target.FlowNext, subtitle = text.ifEmpty { nothingYet })
            FlowType.REPLY -> {
                val r = spec.record!!
                Result(
                    "send", "Send reply", IconSpec.Package(r.packageName, R.drawable.ic_reply), if (text.isEmpty()) Target.None else Target.FlowNext,
                    subtitle = "“${r.text.ifEmpty { r.title }}”",
                )
            }
            FlowType.NOTE -> if (text.isEmpty()) rows.hint("hint", "Type your note") else Result("note", "Save note", IconSpec.Glyph(R.drawable.ic_note), Target.FlowNext, subtitle = text)
            else -> Result("send", "Send to ${spec.appLabel ?: who}", IconSpec.Glyph(R.drawable.ic_send), Target.FlowNext, subtitle = text.ifEmpty { "Type your text" })
        }
    }

    companion object {
        /** Stands in for a query when remembering which quick actions get used. */
        const val QUICK = "·quick"

        /** Lines of further app icons when there is room; more than fit, to scroll through. */
        const val MORE_APP_LINES = 8

        /** Apps whose own job is one of the built-in actions: their suggested action. */
        private val APP_FLOWS: Map<String, () -> FlowSpec> = mapOf(
            "com.google.android.apps.messaging" to Flows::message,
            "com.samsung.android.messaging" to Flows::message,
            "com.google.android.dialer" to Flows::call,
            "com.samsung.android.dialer" to Flows::call,
            "com.google.android.contacts" to Flows::call,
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
