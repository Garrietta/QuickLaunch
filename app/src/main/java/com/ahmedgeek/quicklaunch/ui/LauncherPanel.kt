package com.ahmedgeek.quicklaunch.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.SystemClock
import android.os.Trace
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.DragEvent
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.ActionRunner
import com.ahmedgeek.quicklaunch.actions.Flows
import com.ahmedgeek.quicklaunch.actions.StepKind
import com.ahmedgeek.quicklaunch.actions.isWriting
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.launch.LaunchResult
import com.ahmedgeek.quicklaunch.results.Composer
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.Section
import com.ahmedgeek.quicklaunch.results.Target
import com.ahmedgeek.quicklaunch.search.Ranker
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import com.ahmedgeek.quicklaunch.settings.SettingsActivity
import com.ahmedgeek.quicklaunch.web.Browser

/**
 * The search UI, independent of how it is hosted: [com.ahmedgeek.quicklaunch.overlay.OverlayController]
 * puts it in a system overlay window, [com.ahmedgeek.quicklaunch.LaunchActivity] in an activity.
 *
 * Every keystroke goes the same way: rank the apps, let [Composer] decide what to show, bind it. Live
 * results (suggestions, contacts, notifications, shortcuts) run it again when they arrive. While an
 * action is being filled in, [FlowController] knows where it is and the box belongs to that step.
 */
class LauncherPanel(
    private val app: QuickLaunchApp,
    private val windowRoot: View,
    private val host: Host,
) {
    interface Host {
        /** Close the panel immediately, no animation. */
        fun dismiss()

        /** A system drag started from a row: make the window pass-through so drop zones underneath get the drop. */
        fun onDragStarted()

        /** The drag ended without a drop: restore the window. */
        fun onDragCancelled()

        /** Darken the screen behind the panel by [dim], 0..1, and blur it by [blurRadius] where that is Android's job. */
        fun setBehind(dim: Float, blurRadius: Int)
    }

    private val res = windowRoot.resources
    private val stage: FrameLayout = windowRoot.findViewById(R.id.stage)
    private val card: GlassCard = windowRoot.findViewById(R.id.card)
    private val content: LinearLayout = windowRoot.findViewById(R.id.content)
    val input: SearchInput = windowRoot.findViewById(R.id.input)
    private val chip: TextView = windowRoot.findViewById(R.id.chip)
    private val glyph: View = windowRoot.findViewById(R.id.search_glyph)
    private val barButton: ImageView = windowRoot.findViewById(R.id.bar_button)
    private val sendButton: View = windowRoot.findViewById(R.id.send_button)
    private val results: ResultsView = windowRoot.findViewById(R.id.results)
    private val scroll: ResultsScroll = windowRoot.findViewById(R.id.results_scroll)
    private val keysHint: View = windowRoot.findViewById(R.id.keys_hint)

    private val searchBar: View = windowRoot.findViewById(R.id.search_bar)
    private val backdrop: View = windowRoot.findViewById(R.id.backdrop)

    private val glass = PanelGlass(app.prefs, card, backdrop)
    private val frame = PanelFrame(windowRoot, stage, card, content, searchBar, scroll, keysHint, app.prefs.sp)
    private val entrance: PanelEntrance = PanelEntrance(card, scroll, backdrop) { showBehind() }
    private val rowMenu = RowMenu(stage, content)

    private val apps = ArrayList<AppEntry>(Ranker.MAX_RESULTS)
    private val scores = IntArray(Ranker.MAX_RESULTS)

    /** URL on the clipboard when the panel opened, offered first while nothing is typed. */
    private var link: String? = null
    private var linkChecked = false

    /** What is typed, as typed. */
    private var raw = ""

    /** What Enter opens; -1 for nothing. */
    private var selected = -1

    /** The arrow keys were used, so new results must not move the selection back to the top. */
    private var movedByKeys = false

    /** Something was opened from here, so the panel is on its way out. */
    var launched = false
        private set
    private var active = false
    private var shownAt = 0L
    private var dragging = false

    /** Something changed while a finger was on the results; applied when it lifts. */
    private var stale = false
    private var systemBlur = false

    /** The back gesture arrives here rather than as a key on current Android versions. */
    private val back = BackGesture { goBack() }

    private val hardwareKeyboard: Boolean get() = KeyboardUtil.hasHardwareKeyboard(res.configuration)

    /** The keyboard has been put away: the results have the whole screen, so there can be more of them. */
    private val roomy: Boolean get() = frame.roomy && !hardwareKeyboard

    private val iconCallback: (String, Bitmap) -> Unit = { key, bitmap ->
        results.onIconLoaded(key, bitmap)
        if (key == flow.state?.spec?.iconPackage?.let { "pkg|$it" }) showChip()
    }

    private val flow: FlowController = FlowController(app, object : FlowController.View {
        override val typed: String get() = input.text.toString().trim()
        override fun onStep(text: String) = enterStep(text)
        override fun onDone(ok: Boolean) = done(ok)
    })

    private val menus = RowMenus(app, rowMenu, object : RowMenus.Actions {
        override val menuTop: Int get() = frame.top
        override fun activate(r: Result) = this@LauncherPanel.activate(r)
        override fun run(t: Target) = this@LauncherPanel.run(t)
        override fun done(ok: Boolean) = this@LauncherPanel.done(ok)
        override fun pin(e: AppEntry) = togglePin(e, input)
        override fun appInfo(e: AppEntry) = showAppInfo(e)
        override fun addToHome(e: AppEntry) = this@LauncherPanel.addToHome(e)
        override fun openLink(url: String) = this@LauncherPanel.openLink(url)
        override fun forget(text: String, url: String?) {
            app.history.forget(text, url)
            refresh()
        }
    })

    init {
        results.iconLoader = app.icons
        results.onClick = { activate(it) }
        results.onTarget = { t, v -> press(t, v) }
        results.onLongPress = { r, v -> if (!launched && !dragging) menus.show(r, v) }
        results.onDrag = { r, v -> r.entry?.let { startDrag(it, v) } ?: false }
        scroll.onTouchEnd = { if (stale) refresh() }
        scroll.onUserScroll = { if (!hardwareKeyboard && !rowMenu.isShowing) frame.hideKeyboard(input) }
        frame.onColumnsChanged = {
            results.columns = frame.columns
            if (active) refresh()
        }
        frame.onKeyboardLate = { if (active && !launched) KeyboardUtil.showIme(input) }
        // Even under a finger: the list only gets longer at its end.
        frame.onRoomChanged = { if (active && !launched && roomy && !rowMenu.isShowing) compose() }
        rowMenu.onHide = { if (stale) refresh() }
        results.columns = frame.columns

        windowRoot.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is AppEntry
                DragEvent.ACTION_DRAG_ENDED -> {
                    endDrag(dropped = event.result)
                    true
                }
                else -> false
            }
        }
        // Whoever taps twice to open it doesn't want to close it.
        windowRoot.findViewById<View>(R.id.root).setOnClickListener { if (!entrance.isRunning && SystemClock.uptimeMillis() - shownAt > 400) host.dismiss() }
        card.setOnClickListener { /* consume: taps on the card never dismiss */ }
        chip.setOnClickListener { flow.cancel() }
        sendButton.setOnClickListener { activateFirst() }
        barButton.setOnClickListener {
            if (input.text.isEmpty()) {
                openSettings(null)
            } else {
                input.setText("")
                showKeyboard()
            }
        }
        input.onBack = { goBack() }
        input.setOnClickListener { showKeyboard() }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = onTyped(s?.toString().orEmpty())
        })
        input.setOnEditorActionListener { _, actionId, event ->
            val enterKey = actionId == EditorInfo.IME_NULL && event != null && event.action == KeyEvent.ACTION_DOWN
            if (enterKey || actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_SEARCH
            ) {
                activateSelected()
            }
            true
        }
        windowRoot.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                applyGlass(systemBlur) // One UI installs its blur on a view that is in a window
                back.register(v)
                entrance.begin(v)
            }

            override fun onViewDetachedFromWindow(v: View) = back.unregister(v)
        })
        card.foldedTo = searchBar
        entrance.freezeAt = app.testInt("test_open", -1)
        entrance.prepare(up = app.prefs.barAtBottom)
        if (!hardwareKeyboard) frame.expectKeyboard()
    }

    /** [systemBlur]: Android's own blur behind windows is on. Call again when that changes. */
    fun applyGlass(systemBlur: Boolean) {
        this.systemBlur = systemBlur
        glass.apply(systemBlur)
        entrance.refresh()
    }

    /** In steps: each of them is a message to the window manager, which has its hands full while the panel opens. */
    private fun showBehind() {
        val steps = if (glass.usesOneUi) 6 else 16 // only darker, or blurred as well
        val behind = Math.round(entrance.behind * steps) / steps.toFloat()
        host.setBehind(glass.dim * behind, (glass.systemBlurRadius * behind).toInt())
    }

    // ---- Lifecycle -----------------------------------------------------------------------------

    /**
     * Called every time the panel becomes visible. Everything already known is on the first frame.
     * [initialQuery] prefills the box (shared text, a search intent, a gesture app's deep link).
     */
    fun onShown(initialQuery: String? = null) {
        active = true
        shownAt = SystemClock.uptimeMillis()
        launched = false
        stale = false
        link = null
        linkChecked = false
        rowMenu.hide()
        flow.reset()
        frame.setBarAtBottom(app.prefs.barAtBottom)
        configureInput()

        app.refresh = { if (active) refresh() }
        app.index.listener = { refresh() }
        app.contacts.listener = { refresh() }
        app.notifications.onChanged = { if (raw.isNotEmpty() || flow.isActive) refresh() }
        app.screen.onChanged = { if (raw.isEmpty() && !flow.isActive) refresh() }
        app.contacts.ensureLoaded()
        app.suggest.warmUp()
        app.assistants.refresh { refresh() }
        app.trends.refresh { if (raw.isEmpty()) refresh() }

        val text = initialQuery.orEmpty()
        if (input.text.toString() != text) {
            input.setText(text)
            input.setSelection(input.text.length)
        } else {
            onTyped(text)
        }
        refreshLink()
        input.requestFocus()
        windowRoot.postDelayed({ // not while the panel is unfolding
            if (active) {
                app.index.revalidate(force = false)
                prewarm()
            }
        }, 400)
    }

    /** Icons and shortcuts of the apps most likely to come up, ready before the first letter. */
    private fun prewarm() {
        val top = ArrayList<AppEntry>(Ranker.MAX_RESULTS)
        Ranker.rank(app.index.snapshot, "", System.currentTimeMillis(), top, minuteOfDay = minuteOfDay())
        app.icons.prewarm(top, iconCallback)
        for (e in top) app.shortcuts.load(e) {}
    }

    fun onHidden() {
        active = false
        entrance.finish()
        frame.onHidden()
        rowMenu.hide()
        dragging = false
        windowRoot.removeCallbacks(dragWatchdog)
        windowRoot.removeCallbacks(releaseFloor)
        app.refresh = null
        app.index.listener = null
        app.contacts.listener = null
        app.notifications.onChanged = null
        app.screen.onChanged = null
        app.suggest.cancel()
        app.shortcuts.expire()
        app.screen.clear()
    }

    /** Opened again while open. Whatever did that takes the keyboard away for a moment, sooner or later. */
    fun onShownAgain(initialQuery: String?) {
        if (hardwareKeyboard) return onShown(initialQuery)
        frame.expectKeyboard(unsettled = true)
        onShown(initialQuery)
        KeyboardUtil.showImeInstantly(input)
    }

    /** Android 10+ releases the clipboard only to the focused window; hosts call this when focus arrives. */
    fun onWindowFocusGained() {
        frame.onFocus()
        if (active && !linkChecked) refreshLink()
    }

    private fun showKeyboard() {
        if (active && !launched && !hardwareKeyboard && !frame.keyboardVisible) KeyboardUtil.showIme(input)
    }

    /** What is about to happen behind the panel may take the keyboard away for a moment. The card doesn't move for that. */
    fun holdKeyboard() {
        if (hardwareKeyboard || frame.roomy) return
        frame.expectKeyboard(unsettled = true)
        windowRoot.postDelayed({ if (!frame.roomy) showKeyboard() }, 700)
    }

    /**
     * Reads the clipboard once per show, which Android 10 and later allow only the window that has the focus: so this
     * is called again when it gets it. It can take Android a while to answer, and just then the panel is unfolding.
     */
    private fun refreshLink() {
        if (linkChecked || !windowRoot.hasWindowFocus()) return
        linkChecked = true
        Bg.icons.execute {
            val found = app.clipboardLinks.currentLink()
            Bg.main.post {
                if (!active || found == link) return@post
                link = found
                if (raw.isEmpty() && !flow.isActive) refresh()
            }
        }
    }

    // ---- Search --------------------------------------------------------------------------------

    private val releaseFloor = Runnable { scroll.floor = 0 }

    private fun onTyped(text: String) {
        rowMenu.hide()
        raw = text
        movedByKeys = false
        val empty = text.isEmpty()
        // The first button clears what's typed; with nothing typed it leads to the settings.
        barButton.setImageResource(if (empty) R.drawable.ic_settings else R.drawable.ic_close)
        barButton.contentDescription = res.getString(if (empty) R.string.settings_title else R.string.clear)
        barButton.visibility = if (empty && flow.isActive) View.GONE else View.VISIBLE
        scroll.floor = if (empty || flow.isActive) 0 else scroll.height
        windowRoot.removeCallbacks(releaseFloor)
        scroll.scrollTo(0, 0)
        compose()
        if (scroll.floor > 0) windowRoot.postDelayed(releaseFloor, FLOOR_MS)
    }

    /** Something other than typing changed what there is to show. */
    private fun refresh() {
        if (!active) return
        if (scroll.touching || rowMenu.isShowing) {
            stale = true
            return
        }
        compose()
    }

    private fun compose() {
        stale = false
        val began = System.nanoTime()
        Trace.beginSection("ql.compose")
        val state = flow.state
        val roomy = roomy
        val sections: List<Section> = if (state != null) {
            app.composer.flow(state, raw, roomy)
        } else {
            val entries = app.index.awaitSnapshot()
            val q = TextNormalizer.normalizeQuery(raw)
            val favorite = if (q.isBlank()) null else app.picks.favorite(q)
            // Only symbols typed ("?!", an emoji): nothing an app could be called.
            if (q.isBlank() && raw.isNotBlank()) apps.clear()
            else if (q.isBlank() && roomy) Ranker.rank(entries, q, System.currentTimeMillis(), apps, minuteOfDay = minuteOfDay(), limit = frame.columns * (2 + Composer.MORE_APP_LINES))
            else Ranker.rank(entries, q, System.currentTimeMillis(), apps, scores, favorite, minuteOfDay())
            if (raw.isBlank()) app.composer.empty(link, apps, frame.columns, hardwareKeyboard, roomy)
            else app.composer.typed(raw, apps, scores, frame.columns, roomy)
        }
        Trace.endSection()

        val composed = System.nanoTime()
        Trace.beginSection("ql.bind")
        val keepKey = if (movedByKeys) results.resultAt(selected)?.key else null
        if (roomy) frame.easeHeight()
        results.bind(sections, iconCallback)
        selected = when {
            keepKey != null -> (0 until results.count).firstOrNull { results.resultAt(it)?.key == keepKey } ?: firstEnabled()
            // With a touch keyboard and nothing typed there is nothing for Enter to open.
            state == null && raw.isBlank() && !hardwareKeyboard -> -1
            else -> firstEnabled()
        }
        results.setSelected(selected, reveal = false)
        sendButton.isEnabled = results.resultAt(firstEnabled())?.enabled == true && raw.isNotBlank() || state?.spec?.withScreen == true
        val hint = if (hardwareKeyboard && !app.prefs.barAtBottom) View.VISIBLE else View.GONE
        if (keysHint.visibility != hint) keysHint.visibility = hint
        Trace.endSection()
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) {
            Log.d(QuickLaunchApp.TAG, "composed '$raw' in ${(composed - began) / 1000} us, bound in ${(System.nanoTime() - composed) / 1000} us")
            PanelLog.write(app, raw, state, sections)
        }

        val ask = app.composer.suggestFor
        if (state == null && ask != null) {
            app.suggest.request(ask) { refresh() }
            if (app.suggest.settled(ask)) {
                scroll.floor = 0
                if (roomy) app.suggest.requestFollowing(ask) { refresh() }
            }
            // The winner's shortcuts, if this is the first time it comes up.
            sections.firstOrNull { it.results.isNotEmpty() }?.results?.first()?.entry?.let { e -> app.shortcuts.load(e) { refresh() } }
        } else {
            app.suggest.cancel()
            scroll.floor = 0
        }
    }

    private fun minuteOfDay(): Int = java.time.LocalTime.now().let { it.hour * 60 + it.minute }

    private fun firstEnabled(): Int = (0 until results.count).firstOrNull { results.resultAt(it)?.enabled == true } ?: -1

    // ---- Opening things ------------------------------------------------------------------------

    private fun activateSelected() {
        results.resultAt(selected)?.let { if (it.enabled) activate(it) }
    }

    private fun activateFirst() {
        results.resultAt(firstEnabled())?.let { activate(it) }
    }

    private fun activate(r: Result) {
        if (launched || !r.enabled) return
        remember(r)
        run(r.target)
    }

    /** Learn what was meant by what was typed, and which quick actions get used. */
    private fun remember(r: Result) {
        if (flow.isActive) return
        if (raw.isBlank()) {
            if (r.target is Target.StartFlow || r.target is Target.Run) app.picks.record(Composer.QUICK, r.key)
            return
        }
        when (r.target) {
            is Target.LaunchApp, is Target.OpenSite, is Target.OpenContact, is Target.OpenSetting, is Target.StartFlow -> {
                app.picks.record(TextNormalizer.normalizeQuery(raw), r.key)
            }
            is Target.Run -> if (r.key.startsWith("device|")) app.picks.record(TextNormalizer.normalizeQuery(raw), r.key)
            else -> {}
        }
    }

    /** A row's own button, or a header's action. */
    private fun press(t: Target, v: View) {
        if (launched) return
        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        run(t)
    }

    private fun run(t: Target) {
        if (launched) return
        when (t) {
            is Target.LaunchApp -> launch(t.entry)
            is Target.OpenShortcut -> done(app.shortcuts.start(t.shortcut))
            is Target.OpenLink -> openLink(t.url)
            is Target.OpenSite -> {
                if (app.prefs.saveHistory) app.history.recordSite(t.url, t.title)
                done(Browser.open(app, t.url))
            }
            is Target.WebSearch -> webSearch(t.query)
            is Target.OpenNotification -> done(app.notifications.open(t.record))
            is Target.Reply -> flow.start(Target.StartFlow(Flows.reply(t.record)))
            is Target.StartFlow -> flow.start(t)
            is Target.FlowNext -> flow.next()
            is Target.FlowSwitchAssistant -> flow.switchTo(t.assistant)
            is Target.PickContact -> flow.pick(t.contact, t.value)
            is Target.PickAddress -> flow.pick(null, t.value)
            is Target.AskAssistant -> done(app.assistants.ask(t.assistant, t.prompt))
            is Target.SendToApp -> done(app.assistants.sendText(t.packageName, t.text))
            is Target.ShareScreen -> {
                launched = true // one tap is enough while the picture is being written
                app.screen.share { uri -> done(uri != null && app.runner.sharePicture(uri, t.component)) }
            }
            is Target.OpenContact -> done(app.runner.openContact(t.contact))
            is Target.OpenSetting -> done(app.runner.openSetting(t.setting))
            is Target.CopyText -> {
                app.runner.copy(t.text)
                finished()
            }
            is Target.FillQuery -> fill(t.text)
            is Target.OpenSettings -> openSettings(t.section)
            is Target.RequestPermission -> openSettings(t.permission)
            is Target.Setup -> if (t.step.open(app)) finished() else openSettings(com.ahmedgeek.quicklaunch.settings.SetupStep.READ_CONTACTS)
            is Target.DismissSetup -> {
                app.prefs.dismissedSetup = app.prefs.dismissedSetup + t.id
                refresh()
            }
            is Target.ClearHistory -> {
                app.history.clear()
                refresh()
            }
            is Target.Run -> done(t.launch())
            is Target.None -> {}
        }
    }

    private fun webSearch(q: String) {
        if (q.isBlank()) return
        if (app.prefs.saveHistory) app.history.record(q)
        if (app.prefs.searchInGoogleApp && app.runner.installed(ActionRunner.GOOGLE_APP)) {
            // The Google app searches signed in, so results (and its suggestions) are personalized.
            val i = Intent(Intent.ACTION_WEB_SEARCH).setPackage(ActionRunner.GOOGLE_APP).putExtra(android.app.SearchManager.QUERY, q)
            if (app.runner.start(i)) {
                finished()
                return
            }
        }
        done(Browser.open(app, app.prefs.engine.searchUrl(q)))
    }

    private fun openLink(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            app.startActivity(intent)
            finished()
        } catch (e: ActivityNotFoundException) {
            toast(R.string.error_no_browser)
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "open link failed", e)
            toast(R.string.error_no_browser)
        }
    }

    private fun launch(entry: AppEntry) {
        when (app.launcher.launch(entry, null)) {
            LaunchResult.OK -> {
                app.index.recordLaunch(entry)
                finished()
            }
            LaunchResult.PAUSED -> toast(R.string.error_work_paused)
            LaunchResult.NOT_AVAILABLE -> {
                toast(R.string.error_not_available)
                app.index.removeEntry(entry)
            }
        }
    }

    /** The action opened something: close. Otherwise say so and stay. */
    private fun done(ok: Boolean) {
        if (ok) {
            finished()
        } else {
            launched = false
            toast(R.string.error_nothing_opened)
        }
    }

    private fun finished() {
        launched = true
        host.dismiss()
    }

    private fun toast(message: Int) = Toast.makeText(app, message, Toast.LENGTH_SHORT).show()

    private fun fill(text: String) {
        input.setText(text)
        input.setSelection(input.text.length)
        showKeyboard()
    }

    private fun openSettings(section: String?) {
        try {
            val i = Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (section != null) i.putExtra(SettingsActivity.EXTRA_REQUEST, section)
            app.startActivity(i)
            finished()
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "settings start failed", e)
        }
    }

    // ---- The box, while an action is being filled in -------------------------------------------

    /** Show the flow's current step, or go back to searching when it was cancelled. */
    private fun enterStep(text: String) {
        configureInput()
        if (input.text.toString() == text) onTyped(text) else {
            input.setText(text)
            input.setSelection(input.text.length)
        }
        showKeyboard()
    }

    /** Keyboard, hint and buttons for what the box is being used for right now. */
    private fun configureInput() {
        val st = flow.state
        val kind = st?.current?.kind
        val writing = kind?.isWriting == true
        val base = InputType.TYPE_CLASS_TEXT
        val type = when {
            writing || kind == StepKind.SUBJECT -> base or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            kind == StepKind.EVENT || kind == StepKind.PLACE -> base or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            kind == StepKind.CONTACT_PHONE || kind == StepKind.CONTACT_EMAIL -> base or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            else -> base or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val action = when {
            writing && st?.isLast == true -> EditorInfo.IME_ACTION_SEND
            st != null && !st.isLast -> EditorInfo.IME_ACTION_NEXT
            else -> EditorInfo.IME_ACTION_GO
        }
        val ime = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (input.inputType != type || input.imeOptions != ime) {
            input.imeOptions = ime
            input.inputType = type
        }
        // Long prompts wrap instead of running off to the side, and Enter still sends.
        input.setHorizontallyScrolling(!writing)
        input.maxLines = if (writing) 6 else 1
        input.hint = st?.current?.hint ?: res.getString(R.string.search_hint)
        glyph.visibility = if (st == null) View.VISIBLE else View.GONE
        sendButton.visibility = if (st != null && st.isLast && kind != StepKind.CONTACT_PHONE && kind != StepKind.CONTACT_EMAIL) View.VISIBLE else View.GONE
        showChip()
    }

    /** What is being filled in and for whom, with the app's own icon when it belongs to one. */
    private fun showChip() {
        val st = flow.state
        if (st == null) {
            chip.visibility = View.GONE
            return
        }
        chip.text = st.chipText()
        chip.visibility = View.VISIBLE
        val density = res.displayMetrics.density
        val size = (20 * density).toInt()
        val pkg = st.spec.iconPackage
        val bitmap = pkg?.let { p ->
            app.icons.peek("pkg|$p") ?: run {
                app.icons.request(IconSpec.Package(p, st.spec.glyph), "pkg|$p", iconCallback)
                null
            }
        }
        val start: Drawable? = if (bitmap != null) BitmapDrawable(res, bitmap) else chip.context.getDrawable(st.spec.glyph)?.mutate()?.apply { setTint(chip.currentTextColor) }
        start?.setBounds(0, 0, size, size)
        val close = chip.context.getDrawable(R.drawable.ic_close_small)?.mutate()?.apply {
            setTint(chip.context.getColor(R.color.text_secondary))
            setBounds(0, 0, intrinsicWidth, intrinsicHeight)
        } ?: return
        chip.setCompoundDrawablesRelative(start, null, close, null)
    }

    // ---- Keys ----------------------------------------------------------------------------------

    private fun select(index: Int) {
        if (index < 0 || index == selected) return
        selected = index
        movedByKeys = true
        results.setSelected(index, reveal = true)
    }

    private fun step(delta: Int) = select((selected + delta).coerceIn(0, maxOf(0, results.count - 1)))

    /** Returns true when the key was consumed. Call from the host's dispatchKeyEvent before super. */
    @SuppressLint("GestureBackNavigation")
    fun handleKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val first = down && event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (first) activateSelected()
                return true
            }
            KeyEvent.KEYCODE_DEL -> if (flow.isActive && input.text.isEmpty()) {
                if (first) flow.back()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) select(results.vertical(selected, +1))
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (down) select(results.vertical(selected, -1))
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (input.text.isEmpty() || movedByKeys) {
                val next = results.sideways(selected, if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) +1 else -1)
                if (next != selected || input.text.isEmpty()) {
                    if (down) select(next)
                    return true
                }
            }
            KeyEvent.KEYCODE_TAB -> {
                if (down) step(if (event.isShiftPressed) -1 else +1)
                return true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                if (first) leave()
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (first) goBack()
                return true
            }
            KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_J -> if (event.isCtrlPressed) {
                if (down) step(+1)
                return true
            }
            KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_K -> if (event.isCtrlPressed) {
                if (down) step(-1)
                return true
            }
            KeyEvent.KEYCODE_D -> if (event.isCtrlPressed) {
                if (first) results.resultAt(selected)?.entry?.let { togglePin(it, null) }
                return true
            }
            KeyEvent.KEYCODE_COMMA -> if (event.isCtrlPressed) {
                if (first) openSettings(null)
                return true
            }
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> if (event.isCtrlPressed) {
                if (first) results.resultAt(event.keyCode - KeyEvent.KEYCODE_1)?.let { activate(it) }
                return true
            }
        }
        return false
    }

    /** The back gesture. Halfway through an action it first only puts the keyboard away, to make room to read. */
    private fun goBack() {
        if (flow.isActive && frame.keyboardVisible && !rowMenu.isShowing) frame.hideKeyboard(input) else leave()
    }

    /** One step out: the menu, the action, the panel. */
    private fun leave() {
        when {
            rowMenu.isShowing -> rowMenu.hide()
            flow.isActive -> flow.cancel()
            else -> host.dismiss()
        }
    }

    // ---- Menu actions --------------------------------------------------------------------------

    /** Pin or unpin and rank again, so the app moves where it now belongs. */
    private fun togglePin(entry: AppEntry, feedback: View?) {
        if (launched) return
        val pinned = app.index.togglePin(entry)
        feedback?.performHapticFeedback(if (pinned) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK)
        refresh()
    }

    private fun showAppInfo(entry: AppEntry) {
        if (launched) return
        val bounds = Rect().takeIf { card.getGlobalVisibleRect(it) }
        if (app.launcher.showDetails(entry, bounds)) finished() else toast(R.string.error_not_available)
    }

    /** Ask the home app to pin a shortcut to the app. It shows its own confirmation, so the panel closes first. */
    private fun addToHome(entry: AppEntry) {
        if (launched) return
        app.homeShortcuts.add(entry) { ok -> if (!ok) toast(R.string.menu_add_home_failed) }
        finished()
    }

    // ---- Drag to split screen ------------------------------------------------------------------

    private val dragWatchdog = Runnable { endDrag(dropped = false) }

    private fun startDrag(entry: AppEntry, row: View): Boolean {
        if (dragging || !AppDrag.canDrag(entry)) return false
        rowMenu.hide() // the finger slid on from the long press: the drag replaces the menu
        frame.hideKeyboard(input)
        if (!AppDrag.start(row, entry)) {
            Log.w(QuickLaunchApp.TAG, "startDragAndDrop refused for ${entry.key}")
            return false
        }
        dragging = true
        glass.clear()
        host.onDragStarted()
        // Safety net: if the system never reports the end of the drag, never leave an invisible window behind.
        windowRoot.postDelayed(dragWatchdog, 15_000L)
        return true
    }

    private fun endDrag(dropped: Boolean) {
        if (!dragging) return
        dragging = false
        windowRoot.removeCallbacks(dragWatchdog)
        if (dropped) {
            host.dismiss()
        } else {
            host.onDragCancelled()
            applyGlass(systemBlur)
        }
    }

    private companion object {
        /** How long the card keeps its height after a keystroke while live results are on their way. */
        const val FLOOR_MS = 450L
    }
}
