package com.ahmedgeek.quicklaunch.actions

import com.ahmedgeek.quicklaunch.R

/** One input the user types (or picks) during an action, e.g. "To" then "Message". */
class Step(val kind: StepKind, val hint: String)

enum class StepKind { CONTACT_PHONE, CONTACT_EMAIL, TEXT, SUBJECT, PROMPT, EVENT, TIMER, ALARM, PLACE, APP_QUERY }

enum class FlowType { MESSAGE, CALL, EMAIL, EVENT, TIMER, ALARM, NOTE, NAVIGATE, ASK, APP_SEARCH, SEND_TO_APP }

/** A typed action: shows as a chip in the search bar while its steps are filled in. */
class FlowSpec(
    val type: FlowType,
    val title: String,
    val glyph: Int,
    val steps: List<Step>,
    val assistant: Assistant? = null,
    val appSearch: AppSearch? = null,
    /** For SEND_TO_APP: the app receiving the text, and its label. */
    val packageName: String? = null,
    val appLabel: String? = null,
) {
    /** Package whose icon the chip and rows show, when the action belongs to one app. */
    val iconPackage: String? get() = assistant?.packageName ?: appSearch?.packageName ?: packageName
}

/** Mutable progress through a [FlowSpec]. */
class FlowState(val spec: FlowSpec) {
    var step = 0
    var contact: Contact? = null
    /** Phone number or email address picked or typed for the contact step. */
    var address: String? = null
    val texts = HashMap<StepKind, String>()

    val current: Step get() = spec.steps[step]
    val isLast: Boolean get() = step == spec.steps.size - 1

    /** Chip text: the action, then what has been picked so far ("Message · Mom"). */
    fun chipText(): String {
        val who = contact?.name ?: address
        return if (who != null && step > 0) "${spec.title} · $who" else spec.title
    }
}

/** Built-in action definitions. Titles double as what the action is found by when typed. */
object Flows {
    fun message() = FlowSpec(
        FlowType.MESSAGE, "Message", R.drawable.ic_message,
        listOf(Step(StepKind.CONTACT_PHONE, "To: name or number"), Step(StepKind.TEXT, "Message")),
    )

    fun call() = FlowSpec(FlowType.CALL, "Call", R.drawable.ic_call, listOf(Step(StepKind.CONTACT_PHONE, "Who to call")))

    fun email() = FlowSpec(
        FlowType.EMAIL, "Email", R.drawable.ic_email,
        listOf(
            Step(StepKind.CONTACT_EMAIL, "To: name or address"),
            Step(StepKind.SUBJECT, "Subject"),
            Step(StepKind.TEXT, "Message"),
        ),
    )

    fun event() = FlowSpec(
        FlowType.EVENT, "New event", R.drawable.ic_event,
        listOf(Step(StepKind.EVENT, "Lunch with Sam tomorrow at 1pm")),
    )

    fun timer() = FlowSpec(FlowType.TIMER, "Timer", R.drawable.ic_timer, listOf(Step(StepKind.TIMER, "How long? 10 min, 1h 30m")))

    fun alarm() = FlowSpec(FlowType.ALARM, "Alarm", R.drawable.ic_alarm, listOf(Step(StepKind.ALARM, "When? 6:30am")))

    fun note() = FlowSpec(FlowType.NOTE, "Note", R.drawable.ic_note, listOf(Step(StepKind.TEXT, "Write a note")))

    fun navigate() = FlowSpec(FlowType.NAVIGATE, "Directions", R.drawable.ic_navigate, listOf(Step(StepKind.PLACE, "Where to?")))

    fun ask(a: Assistant) = FlowSpec(
        FlowType.ASK, "Ask ${a.label}", R.drawable.ic_sparkle, listOf(Step(StepKind.PROMPT, "Message ${a.label}")), assistant = a,
    )

    fun appSearch(s: AppSearch) = FlowSpec(
        FlowType.APP_SEARCH, s.label, R.drawable.ic_search, listOf(Step(StepKind.APP_QUERY, "Search ${s.label}")), appSearch = s,
    )

    fun sendTo(packageName: String, label: String) = FlowSpec(
        FlowType.SEND_TO_APP, label, R.drawable.ic_send, listOf(Step(StepKind.TEXT, "Text to send to $label")),
        packageName = packageName, appLabel = label,
    )

    /** Spec for a parsed verb, or null for verbs that are not flows (search, ask). */
    fun forVerb(v: Verb): FlowSpec? = when (v) {
        Verb.MESSAGE -> message()
        Verb.CALL -> call()
        Verb.EMAIL -> email()
        Verb.EVENT -> event()
        Verb.TIMER -> timer()
        Verb.ALARM -> alarm()
        Verb.NOTE -> note()
        Verb.NAVIGATE -> navigate()
        Verb.ASK, Verb.SEARCH -> null
    }

    /** Catalog of actions findable by name: "mess" finds Send message. Titles, aliases, factory. */
    class CatalogEntry(val title: String, val aliases: Array<String>, val make: () -> FlowSpec) {
        val targets = (arrayOf(title) + aliases).map { com.ahmedgeek.quicklaunch.search.Match.Target(it) }.toTypedArray()
    }

    val CATALOG: List<CatalogEntry> = listOf(
        CatalogEntry("Send message", arrayOf("text", "sms", "message"), { message() }),
        CatalogEntry("Call", arrayOf("phone", "dial"), { call() }),
        CatalogEntry("Send email", arrayOf("email", "compose email", "mail"), { email() }),
        CatalogEntry("Create event", arrayOf("new event", "calendar event", "schedule", "meeting"), { event() }),
        CatalogEntry("Set timer", arrayOf("timer", "countdown"), { timer() }),
        CatalogEntry("Set alarm", arrayOf("alarm", "wake me up"), { alarm() }),
        CatalogEntry("Take a note", arrayOf("note", "new note"), { note() }),
        CatalogEntry("Get directions", arrayOf("directions", "navigate"), { navigate() }),
    )
}
