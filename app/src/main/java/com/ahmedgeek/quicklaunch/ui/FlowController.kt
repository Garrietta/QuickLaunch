package com.ahmedgeek.quicklaunch.ui

import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.actions.Assistant
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.actions.FlowState
import com.ahmedgeek.quicklaunch.actions.FlowType
import com.ahmedgeek.quicklaunch.actions.StepKind
import com.ahmedgeek.quicklaunch.actions.TimeParser
import com.ahmedgeek.quicklaunch.results.Target
import java.time.LocalDateTime

/**
 * Action mode: a message, event, prompt and so on being filled in one step at a time. Holds where it is
 * and carries it out at the end; the panel shows it.
 */
class FlowController(private val app: QuickLaunchApp, private val view: View) {
    interface View {
        val typed: String

        /** Show the current step with [text] in the box, or ordinary search when there is no action. */
        fun onStep(text: String)

        /** Carried out: [ok] is false when nothing could be opened or sent. */
        fun onDone(ok: Boolean)
    }

    var state: FlowState? = null
        private set

    val isActive: Boolean get() = state != null

    /** The picture is being written; Enter again must not send it twice. */
    private var sending = false

    fun start(t: Target.StartFlow) {
        val st = FlowState(t.spec)
        val first = st.current.kind
        if (isContact(first) && (t.contact != null || t.address != null)) {
            st.contact = t.contact
            st.address = t.address ?: t.value ?: t.contact?.let { address(it, first) }
            st.step = 1
        }
        state = st
        if (st.step >= st.spec.steps.size) finish() else view.onStep(t.text.orEmpty())
    }

    private fun isContact(k: StepKind) = k == StepKind.CONTACT_PHONE || k == StepKind.CONTACT_EMAIL

    private fun address(c: Contact, kind: StepKind): String? =
        if (kind == StepKind.CONTACT_EMAIL) c.emails.firstOrNull() else c.phones.firstOrNull()?.number

    fun pick(c: Contact?, value: String) {
        val st = state ?: return
        st.contact = c
        st.address = value
        advance()
    }

    /** Enter on the current step: keep what was typed and go on, or carry it out. */
    fun next() {
        val st = state ?: return
        if (isContact(st.current.kind)) return // picked from the list instead
        st.texts[st.current.kind] = view.typed
        advance()
    }

    private fun advance() {
        val st = state ?: return
        if (st.isLast) {
            finish()
            return
        }
        st.step++
        view.onStep(st.texts[st.current.kind].orEmpty())
    }

    /** Backspace on an empty box: back one step, or out of the action from its first. */
    fun back() {
        val st = state ?: return
        if (st.step == 0) {
            cancel()
            return
        }
        st.step--
        if (isContact(st.current.kind)) {
            val name = st.contact?.name ?: st.address.orEmpty()
            st.contact = null
            st.address = null
            view.onStep(name)
        } else {
            view.onStep(st.texts[st.current.kind].orEmpty())
        }
    }

    fun cancel() {
        if (state == null) return
        state = null
        view.onStep("")
    }

    /** The panel is starting over; nothing to show. */
    fun reset() {
        state = null
    }

    /** Send what is typed to another assistant than the one this was started for. */
    fun switchTo(a: Assistant) = view.onDone(app.assistants.ask(a, view.typed))

    private fun finish() {
        val st = state ?: return
        val run = app.runner
        val t = st.texts
        val to = st.address
        val ok = when (st.spec.type) {
            FlowType.MESSAGE -> to != null && run.message(to, t[StepKind.TEXT].orEmpty())
            FlowType.CALL -> to != null && run.call(to)
            FlowType.EMAIL -> to != null && run.email(to, t[StepKind.SUBJECT].orEmpty(), t[StepKind.TEXT].orEmpty())
            FlowType.EVENT -> run.event(TimeParser.parseEvent(t[StepKind.EVENT].orEmpty(), LocalDateTime.now()))
            FlowType.TIMER -> TimeParser.parseDuration(t[StepKind.TIMER].orEmpty())?.let { run.timer(it, null) } ?: false
            FlowType.ALARM -> TimeParser.parseAlarm(t[StepKind.ALARM].orEmpty())?.let { run.alarm(it) } ?: false
            FlowType.NOTE -> run.note(t[StepKind.TEXT].orEmpty())
            FlowType.NAVIGATE -> run.navigate(t[StepKind.PLACE].orEmpty())
            FlowType.APP_SEARCH -> run.appSearch(st.spec.appSearch!!, t[StepKind.APP_QUERY].orEmpty())
            FlowType.SEND_TO_APP -> app.assistants.sendText(st.spec.packageName!!, t[StepKind.TEXT].orEmpty())
            FlowType.REPLY -> app.notifications.reply(st.spec.record!!, t[StepKind.TEXT].orEmpty()).also { if (it) run.said("Reply sent") }
            FlowType.ASK -> {
                val a = st.spec.assistant!!
                val prompt = t[StepKind.PROMPT].orEmpty()
                if (st.spec.withScreen) {
                    if (sending) return
                    sending = true
                    app.screen.share { uri ->
                        sending = false
                        view.onDone(uri != null && app.assistants.ask(a, prompt, uri))
                    }
                    return
                }
                app.assistants.ask(a, prompt)
            }
        }
        view.onDone(ok)
    }
}
