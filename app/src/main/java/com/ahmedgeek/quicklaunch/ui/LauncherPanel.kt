package com.ahmedgeek.quicklaunch.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.os.Trace
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.actions.FlowState
import com.ahmedgeek.quicklaunch.actions.FlowType
import com.ahmedgeek.quicklaunch.actions.StepKind
import com.ahmedgeek.quicklaunch.actions.TimeParser
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.launch.LaunchResult
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.Section
import com.ahmedgeek.quicklaunch.results.Target
import com.ahmedgeek.quicklaunch.search.Ranker
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import com.ahmedgeek.quicklaunch.settings.SettingsActivity
import com.ahmedgeek.quicklaunch.web.Browser
import java.time.LocalDateTime

/**
 * The search UI, independent of how it is hosted. [com.ahmedgeek.quicklaunch.LaunchActivity] hosts it in an
 * activity window (fallback); [com.ahmedgeek.quicklaunch.overlay.OverlayController] in a system overlay window.
 *
 * Two modes: search (apps first, then actions, people, settings, notifications and the web, composed by
 * [com.ahmedgeek.quicklaunch.results.Composer]) and action mode, where a chip in the bar shows the action
 * being filled in ("Message · Mom") and each Enter moves to its next step.
 */
class LauncherPanel(
    private val app: QuickLaunchApp,
    /** The view that receives window insets and whose padding tracks the IME. */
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

        /**
         * One UI's blur now draws the background behind the panel: the host should drop its own dim
         * (the blur preset carries its own tint, light or dark).
         */
        fun onOneUiBlur(applied: Boolean) {}
    }

    private var imeWasVisible = false

    private val index = app.index
    private val icons = app.icons
    private val launcher = app.launcher
    private val clipboard = app.clipboardLinks
    private val composer = app.composer
    private val res = windowRoot.resources

    private val scrim: View = windowRoot.findViewById(R.id.root)
    private val rowMenu = RowMenu(windowRoot.findViewById<FrameLayout>(R.id.root))
    private val card: View = windowRoot.findViewById(R.id.card)
    val input: EditText = windowRoot.findViewById(R.id.input)
    private val chip: TextView = windowRoot.findViewById(R.id.chip)
    private val barButton: ImageView = windowRoot.findViewById(R.id.bar_button)
    private val resultsView: ResultsView = windowRoot.findViewById(R.id.results)
    private val resultsScroll: ResultsScroll = windowRoot.findViewById(R.id.results_scroll)
    private val emptyView: TextView = windowRoot.findViewById(R.id.empty)
    private val footer: View = windowRoot.findViewById(R.id.footer)
    private val footerMessage: TextView = windowRoot.findViewById(R.id.hint_bar)
    private val footerAction: TextView = windowRoot.findViewById(R.id.footer_action)
    private val footerKeys: ViewGroup = windowRoot.findViewById(R.id.footer_keys)
    private val footerPin: View = windowRoot.findViewById(R.id.footer_pin)
    /** Natural width of the pin hint, measured once while it is still GONE. */
    private var footerPinWidth = 0
    /** Width the other hints occupy when the pin hint is hidden; they always fit by design. */
    private var footerOthersWidth = 0
    private var footerMessageSet = false
    private val setupHeader: View = windowRoot.findViewById(R.id.setup_header)
    private val usageHint = SetupRow(
        windowRoot.findViewById(R.id.usage_hint),
        R.drawable.ic_star, R.string.setup_usage_title, R.string.setup_usage_subtitle,
    )
    private val shortcutHint = SetupRow(
        windowRoot.findViewById(R.id.shortcut_hint),
        R.drawable.ic_keyboard, R.string.setup_shortcut_title, R.string.setup_shortcut_subtitle,
    )
    private val prefs = app.getSharedPreferences("ql", android.content.Context.MODE_PRIVATE)

    private val apps = ArrayList<AppEntry>(Ranker.MAX_RESULTS)
    private val scores = IntArray(Ranker.MAX_RESULTS)
    /** URL on the clipboard when the panel opened, offered as the first row while the query is empty. */
    private var link: String? = null
    private var linkChecked = false
    /** What is typed, as typed. */
    private var raw = ""
    /** [raw] normalized for app matching. */
    private var query = ""
    private var flow: FlowState? = null
    /** Index over the rows (headers excluded). */
    private var selected = 0
    private var launched = false
    private var active = false
    private var dragging = false

    private val iconCallback: (String, Bitmap) -> Unit = { key, bitmap -> resultsView.onIconLoaded(key, bitmap) }

    init {
        resultsView.iconLoader = icons
        resultsView.onRowClick = { r -> activate(r) }
        resultsView.onRowLongPress = { r, row -> if (!launched && !dragging) showMenu(r, row) }
        resultsView.onRowDrag = { r, row -> r.entry?.let { startDrag(it, row) } ?: false }
        resultsView.onTrailingClick = { r, button -> onTrailing(r, button) }
        windowRoot.setOnDragListener { _, event ->
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> event.localState is AppEntry
                android.view.DragEvent.ACTION_DRAG_ENDED -> {
                    endDrag(dropped = event.result)
                    true
                }
                else -> false
            }
        }
        scrim.setOnClickListener { host.dismiss() }
        card.setOnClickListener { /* consume: taps on the card never dismiss */ }
        chip.setOnClickListener { cancelFlow() }
        barButton.setOnClickListener {
            when {
                input.text.isNotEmpty() -> input.setText("")
                flow != null -> cancelFlow()
                else -> openSettings(null)
            }
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = onQueryChanged(s?.toString() ?: "")
        })
        input.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = actionId == EditorInfo.IME_NULL && event != null && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_SEND || isEnterKey
            ) {
                activateSelected()
            }
            true
        }
        // Tapping a setup row opens the setting; the row stays until the feature is on or the user dismisses it.
        usageHint.onDismiss = {
            prefs.edit().putBoolean(PREF_USAGE_HINT_DISMISSED, true).apply()
            updateUsageHint()
        }
        usageHint.onClick = {
            try {
                app.startActivity(
                    Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: RuntimeException) {
                Log.w(QuickLaunchApp.TAG, "usage access settings unavailable", e)
            }
            host.dismiss()
        }
        shortcutHint.onDismiss = {
            prefs.edit().putBoolean(PREF_SHORTCUT_HINT_DISMISSED, true).apply()
            updateUsageHint()
        }
        // Play policy: the accessibility disclosure is shown in-app and consented to before the Settings hand-off.
        shortcutHint.onClick = {
            try {
                app.startActivity(
                    Intent(app, com.ahmedgeek.quicklaunch.shortcut.ShortcutDisclosureActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: RuntimeException) {
                Log.w(QuickLaunchApp.TAG, "disclosure activity start failed", e)
            }
            host.dismiss()
        }
        installInsetsHandling()
        applyBlur()
        windowRoot.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = applyBlur()
            override fun onViewDetachedFromWindow(v: View) {}
        })
        rowMenu.blur = { menu -> OneUiBlur.apply(menu, OneUiBlur.Level.MEDIUM, res.getDimension(R.dimen.menu_radius)) }
        footerKeys.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) fitFooterKeys() }
    }

    /**
     * One UI's own blur. The card is glass the way One UI 9 Home draws a widget: the screen behind it
     * blurred but still recognizable, under a solid shape tinted from the wallpaper palette (light or
     * dark). "Frosted" uses One UI's dialog material instead. The screen behind the card gets the level
     * chosen in settings. Where Samsung's blur is unavailable nothing changes and the host keeps
     * Android's cross-window blur or a plain dim.
     */
    private fun applyBlur() {
        val radius = res.getDimension(R.dimen.card_radius)
        val glass = app.prefs.glass
        val cardBlur = when {
            glass != com.ahmedgeek.quicklaunch.settings.Prefs.Glass.FROSTED &&
                OneUiBlur.applyRadius(card, (glass.radiusDp * res.displayMetrics.density).toInt(), radius) -> {
                card.setBackgroundResource(R.drawable.bg_card_glass)
                true
            }
            OneUiBlur.apply(card, OneUiBlur.Level.HIGH, radius) -> {
                card.setBackgroundResource(R.drawable.bg_card_blur)
                true
            }
            else -> {
                card.setBackgroundResource(R.drawable.bg_card)
                false
            }
        }
        // The whole window, keyboard area included, so no unblurred strip shows above the keyboard.
        val level = app.prefs.backgroundBlur
        val behind = cardBlur && level != OneUiBlur.Level.OFF && OneUiBlur.apply(windowRoot, level)
        if (cardBlur && !behind) OneUiBlur.clear(windowRoot)
        host.onOneUiBlur(behind)
    }

    /**
     * The Ctrl+D hint is optional: on phone-width cards the mandatory hints already fill the footer,
     * so it appears only where the whole row fits (tablets, landscape, DeX, unfolded foldables).
     */
    private fun fitFooterKeys() {
        val available = footerKeys.width - footerKeys.paddingLeft - footerKeys.paddingRight
        if (available <= 0) return
        if (footerPinWidth == 0) {
            val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            footerPin.measure(spec, spec)
            footerPinWidth = footerPin.measuredWidth
        }
        if (footerPin.visibility == View.GONE) {
            var used = 0
            for (i in 0 until footerKeys.childCount) {
                val c = footerKeys.getChildAt(i)
                if (c.visibility == View.GONE) continue
                val lp = c.layoutParams as ViewGroup.MarginLayoutParams
                used += c.width + lp.leftMargin + lp.rightMargin
            }
            footerOthersWidth = used
        }
        val fits = footerOthersWidth + footerPinWidth <= available
        val visibility = if (fits) View.VISIBLE else View.GONE
        if (footerPin.visibility != visibility) footerPin.visibility = visibility
    }

    private fun updateUsageHint() {
        val idle = query.isEmpty() && flow == null
        val show = idle && !prefs.getBoolean(PREF_USAGE_HINT_DISMISSED, false) && !index.usagePermitted()
        val visibility = if (show) View.VISIBLE else View.GONE
        val showShortcut = idle &&
            !prefs.getBoolean(PREF_SHORTCUT_HINT_DISMISSED, false) &&
            !com.ahmedgeek.quicklaunch.shortcut.KeyboardShortcutService.isEnabled(app)
        val shortcutVisibility = if (showShortcut) View.VISIBLE else View.GONE
        val headerVisibility = if (show || showShortcut) View.VISIBLE else View.GONE
        if (usageHint.view.visibility != visibility || shortcutHint.view.visibility != shortcutVisibility) {
            usageHint.view.visibility = visibility
            shortcutHint.view.visibility = shortcutVisibility
            setupHeader.visibility = headerVisibility
            ViewCompat.requestApplyInsets(windowRoot)
        }
    }

    /** Footer keycap hints are only useful with a physical keyboard; the footer hides when it has nothing to say. */
    private fun updateFooter() {
        val keys = !footerMessageSet && KeyboardUtil.hasHardwareKeyboard(res.configuration)
        footerKeys.visibility = if (keys) View.VISIBLE else View.GONE
        val visibility = if (keys || footerMessageSet) View.VISIBLE else View.GONE
        if (footer.visibility != visibility) {
            footer.visibility = visibility
            ViewCompat.requestApplyInsets(windowRoot) // the row budget depends on it
        }
    }

    /** Replace the key hints with a message and an action chip (the fallback activity offers instant mode here). */
    fun showFooterAction(message: CharSequence, action: CharSequence, iconRes: Int, onClick: () -> Unit) {
        footerMessageSet = true
        footerMessage.text = message
        footerMessage.setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
        footerMessage.compoundDrawableTintList = footerMessage.textColors
        footerMessage.visibility = View.VISIBLE
        footerAction.text = action
        footerAction.visibility = View.VISIBLE
        footer.setOnClickListener { onClick() }
        footerAction.setOnClickListener { onClick() }
        updateFooter()
    }

    /** View holder over row_setup.xml. */
    private class SetupRow(val view: View, iconRes: Int, titleRes: Int, subtitleRes: Int) {
        var onClick: (() -> Unit)? = null
        var onDismiss: (() -> Unit)? = null

        init {
            view.findViewById<ImageView>(R.id.setup_icon).setImageResource(iconRes)
            view.findViewById<TextView>(R.id.setup_title).setText(titleRes)
            view.findViewById<TextView>(R.id.setup_subtitle).setText(subtitleRes)
            view.setOnClickListener { onClick?.invoke() }
            view.findViewById<View>(R.id.setup_dismiss).setOnClickListener { onDismiss?.invoke() }
        }
    }

    // ---- Lifecycle -----------------------------------------------------------------------------

    /**
     * Called every time the panel becomes visible. Renders cached results synchronously.
     * [initialQuery] prefills the box (shared text, a search intent, a gesture app's deep link).
     */
    fun onShown(initialQuery: String? = null) {
        active = true
        launched = false
        imeWasVisible = false
        link = null
        linkChecked = false
        flow = null
        updateChip()
        index.listener = { recompose(keep = true) }
        app.contacts.listener = { if (active) recompose(keep = true) }
        app.notifications.onChanged = { if (active && (raw.isNotEmpty() || flow != null)) recompose(keep = true) }
        app.contacts.ensureLoaded()
        app.assistants.refresh { if (active) recompose(keep = true) }
        updateFooter()
        val text = initialQuery.orEmpty()
        if (input.text.toString() != text) {
            input.setText(text)
            input.setSelection(input.text.length)
        } else {
            onQueryChanged(text)
        }
        // Succeeds only if the window already has focus (a re-show); otherwise onWindowFocusGained retries.
        refreshLink()
        input.requestFocus()
        // After the first frame is committed: revalidate the index and warm the icon cache.
        windowRoot.post {
            if (!active) return@post
            index.revalidate(force = false)
            icons.prewarm(index.snapshot, iconCallback)
        }
    }

    fun onHidden() {
        active = false
        rowMenu.hide()
        dragging = false
        windowRoot.removeCallbacks(dragWatchdog)
        index.listener = null
        app.contacts.listener = null
        app.notifications.onChanged = null
        app.suggest.cancel()
    }

    /** Android 10+ releases the clipboard only to the focused window; hosts call this when focus arrives. */
    fun onWindowFocusGained() {
        if (!active || linkChecked) return
        refreshLink()
    }

    // ---- Clipboard link -----------------------------------------------------------------------

    /** Reads the clipboard once per show. A dropped drag or a refocus never re-reads. */
    private fun refreshLink() {
        val found = clipboard.currentLink()
        if (found == null && !windowRoot.hasWindowFocus()) return // not yet allowed to read; try again on focus
        linkChecked = true
        if (found == link) return
        link = found
        if (raw.isEmpty() && flow == null) recompose(keep = false)
    }

    private fun openLink(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            app.startActivity(intent)
            finished()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(app, R.string.error_no_browser, Toast.LENGTH_SHORT).show()
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "open link failed", e)
            Toast.makeText(app, R.string.error_no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Insets --------------------------------------------------------------------------------

    private fun installInsetsHandling() {
        val topGap = res.getDimensionPixelSize(R.dimen.card_top_gap)
        val sideMargin = res.getDimensionPixelSize(R.dimen.card_margin_h)
        val maxWidth = res.getDimensionPixelSize(R.dimen.card_max_width)
        val rowHeight = res.getDimensionPixelSize(R.dimen.row_height)
        val headerHeight = res.getDimensionPixelSize(R.dimen.section_header_height)
        val fixedChrome = res.getDimensionPixelSize(R.dimen.input_height) + res.getDimensionPixelSize(R.dimen.card_padding) * 2
        val footerHeight = (rowHeight * 0.85f).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { v, insets ->
            val bars: Insets = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime: Insets = insets.getInsets(WindowInsetsCompat.Type.ime())
            // Back with the keyboard up hides the keyboard first; treat that as "cancel" like Esc.
            val imeVisible = ime.bottom > 0
            if (active && !dragging && imeWasVisible && !imeVisible) {
                imeWasVisible = false
                host.dismiss()
                return@setOnApplyWindowInsetsListener insets
            }
            imeWasVisible = imeVisible

            val screenWidth = if (v.width > 0) v.width else res.displayMetrics.widthPixels
            val screenHeight = if (v.height > 0) v.height else res.displayMetrics.heightPixels
            val bottom = maxOf(bars.bottom, ime.bottom) + sideMargin
            v.setPadding(bars.left, 0, bars.right, bottom)

            // Phones: full width minus margins. Tablets, foldables, DeX, landscape: a centered card.
            val availableWidth = screenWidth - bars.left - bars.right - sideMargin * 2
            val cardWidth = minOf(availableWidth, maxWidth)
            // Just under the status bar, so as many rows as possible fit above the keyboard.
            val topMargin = bars.top + topGap

            val lp = card.layoutParams as ViewGroup.MarginLayoutParams
            if (lp.width != cardWidth || lp.topMargin != topMargin) {
                lp.width = cardWidth
                lp.topMargin = topMargin
                card.layoutParams = lp
            }

            val hintRows = (if (usageHint.view.visibility == View.VISIBLE) 1 else 0) + (if (shortcutHint.view.visibility == View.VISIBLE) 1 else 0)
            val hintRow = hintRows * rowHeight + (if (hintRows > 0) headerHeight else 0)
            val footerSpace = if (footer.visibility == View.VISIBLE) footerHeight else 0
            val available = screenHeight - topMargin - bottom - fixedChrome - footerSpace - hintRow
            // Everything scrolls within the space left; a half-visible last row shows there is more.
            resultsScroll.maxHeight = maxOf(rowHeight, available)
            insets
        }
        // Fold/unfold, rotation and DeX resize change the root size without new insets: recompute then.
        windowRoot.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
            if (r - l != or_ - ol || b - t != ob - ot) ViewCompat.requestApplyInsets(v)
        }
    }

    // ---- Search --------------------------------------------------------------------------------

    private fun onQueryChanged(text: String) {
        rowMenu.hide()
        raw = text
        query = TextNormalizer.normalizeQuery(text)
        barButton.setImageResource(if (text.isEmpty() && flow == null) R.drawable.ic_settings else R.drawable.ic_close)
        recompose(keep = false)
    }

    /**
     * Rank apps, compose every section, bind. [keep] holds the selection on the same row (by key) when
     * async results (suggestions, contacts, notifications) arrive; otherwise the first usable row is selected.
     */
    private fun recompose(keep: Boolean) {
        val keepKey = if (keep) resultsView.resultAt(selected)?.key else null
        Trace.beginSection("ql.rank")
        val f = flow
        val sections: List<Section> = if (f != null) {
            composer.flow(f, raw)
        } else {
            val entries = index.awaitSnapshot()
            Ranker.rank(entries, query, System.currentTimeMillis(), apps, scores)
            if (query.isEmpty()) composer.empty(link, apps) else composer.typed(raw, apps, scores)
        }
        Trace.endSection()

        Trace.beginSection("ql.bind")
        resultsView.bind(sections, -1, iconCallback)
        val count = resultsView.rowCount
        var sel = -1
        if (keepKey != null) {
            for (i in 0 until count) if (resultsView.resultAt(i)?.key == keepKey) { sel = i; break }
        }
        if (sel < 0) sel = firstEnabled()
        selected = sel.coerceAtLeast(0)
        resultsView.setSelected(selected)
        emptyView.visibility = if (count == 0 && query.isNotEmpty()) View.VISIBLE else View.GONE
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) logRows(sections)
        updateUsageHint()
        Trace.endSection()

        if (f == null && raw.isNotBlank() && !composer.privateQuery) {
            app.suggest.request(raw) { if (active && flow == null) recompose(keep = true) }
        } else {
            app.suggest.cancel()
        }
    }

    /** Debug only (adb shell setprop log.tag.QL DEBUG): the composed list, for checking results without a screen. */
    private fun logRows(sections: List<Section>) {
        val sb = StringBuilder("rows for '").append(raw).append("'")
        flow?.let { sb.append(" in ").append(it.chipText()) }
        for (sec in sections) {
            if (sec.results.isEmpty()) continue
            sb.append("\n  [").append(sec.title ?: "top").append(']')
            for (r in sec.results) {
                sb.append("\n    ").append(r.title)
                r.subtitle?.let { sb.append(" — ").append(it) }
                r.badge?.let { sb.append(" (").append(it).append(')') }
                if (!r.enabled) sb.append(" [hint]")
            }
        }
        Log.d(QuickLaunchApp.TAG, sb.toString())
        try {
            java.io.File(app.cacheDir, "rows.txt").writeText(sb.toString())
        } catch (e: java.io.IOException) {
            // debug aid only
        }
    }

    private fun firstEnabled(): Int {
        for (i in 0 until resultsView.rowCount) if (resultsView.resultAt(i)?.enabled == true) return i
        return 0
    }

    private fun moveSelection(delta: Int) {
        val rows = resultsView.rowCount
        if (rows == 0) return
        val next = (selected + delta).coerceIn(0, rows - 1)
        if (next == selected) return
        selected = next
        resultsView.setSelected(selected)
    }

    // ---- Activation ----------------------------------------------------------------------------

    private fun activateSelected() {
        resultsView.resultAt(selected)?.let { if (it.enabled) activate(it) }
    }

    private fun activate(r: Result) {
        if (launched) return
        when (val t = r.target) {
            is Target.LaunchApp -> launch(t.entry)
            is Target.OpenLink -> openLink(t.url)
            is Target.OpenSite -> {
                if (app.prefs.saveHistory) app.history.recordSite(t.url, t.title)
                done(Browser.open(app, t.url))
            }
            is Target.WebSearch -> webSearch(t.query)
            is Target.OpenNotification -> done(app.notifications.open(t.record))
            is Target.StartFlow -> startFlow(t)
            is Target.FlowNext -> flowNext()
            is Target.FlowSwitchAssistant -> done(app.assistants.ask(t.assistant, input.text.toString().trim()))
            is Target.PickContact -> pick(t.contact, t.value)
            is Target.PickAddress -> pick(null, t.value)
            is Target.AskAssistant -> done(app.assistants.ask(t.assistant, t.prompt))
            is Target.SendToApp -> done(app.assistants.sendText(t.packageName, t.text))
            is Target.OpenContact -> done(app.runner.openContact(t.contact))
            is Target.OpenSetting -> done(app.runner.openSetting(t.setting))
            is Target.CopyText -> {
                app.runner.copy(t.text)
                finished()
            }
            is Target.FillQuery -> fill(t.text)
            is Target.OpenSettings -> openSettings(t.section)
            is Target.RequestPermission -> openSettings(t.permission)
            is Target.Run -> done(t.launch())
            is Target.None -> {}
        }
    }

    private fun webSearch(q: String) {
        if (q.isBlank()) return
        if (app.prefs.saveHistory) app.history.record(q)
        if (app.prefs.searchInGoogleApp && app.runner.installed(GOOGLE_APP)) {
            // The Google app searches signed in, so results (and its suggestions) are personalized.
            val i = Intent(Intent.ACTION_WEB_SEARCH).setPackage(GOOGLE_APP).putExtra(android.app.SearchManager.QUERY, q)
            if (app.runner.start(i)) {
                finished()
                return
            }
        }
        done(Browser.open(app, app.prefs.engine.searchUrl(q)))
    }

    /** The action opened something: close. Otherwise say so and stay. */
    private fun done(ok: Boolean) {
        if (ok) finished() else Toast.makeText(app, R.string.error_nothing_opened, Toast.LENGTH_SHORT).show()
    }

    private fun finished() {
        launched = true
        host.dismiss()
    }

    private fun fill(text: String) {
        input.setText(text)
        input.setSelection(input.text.length)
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

    private fun onTrailing(r: Result, button: View) {
        when (r.trailing) {
            com.ahmedgeek.quicklaunch.results.Trailing.PIN -> r.entry?.let { togglePin(it, button) }
            com.ahmedgeek.quicklaunch.results.Trailing.FILL -> fill(r.title.toString() + " ")
            else -> {}
        }
    }

    // ---- Action mode ---------------------------------------------------------------------------

    private fun startFlow(t: Target.StartFlow) {
        val st = FlowState(t.spec)
        val firstIsContact = st.current.kind == StepKind.CONTACT_PHONE || st.current.kind == StepKind.CONTACT_EMAIL
        if (firstIsContact && (t.contact != null || t.address != null)) {
            st.contact = t.contact
            st.address = t.address ?: t.value ?: t.contact?.let { firstAddress(it, st.current.kind) }
            st.step = 1
        }
        flow = st
        if (st.step >= st.spec.steps.size) {
            finishFlow()
            return
        }
        enterStep(t.text.orEmpty())
    }

    private fun firstAddress(c: Contact, kind: StepKind): String? =
        if (kind == StepKind.CONTACT_EMAIL) c.emails.firstOrNull() else c.phones.firstOrNull()?.number

    /** Show the current step: chip, hint, and the text typed for it before (when coming back). */
    private fun enterStep(text: String) {
        val st = flow ?: return
        updateChip()
        input.hint = st.current.hint
        if (input.text.toString() == text) onQueryChanged(text) else {
            input.setText(text)
            input.setSelection(input.text.length)
        }
    }

    private fun updateChip() {
        val st = flow
        if (st == null) {
            chip.visibility = View.GONE
            input.setHint(R.string.search_hint)
            return
        }
        chip.text = st.chipText()
        chip.visibility = View.VISIBLE
    }

    private fun pick(c: Contact?, value: String) {
        val st = flow ?: return
        st.contact = c
        st.address = value
        advance()
    }

    private fun flowNext() {
        val st = flow ?: return
        when (st.current.kind) {
            StepKind.CONTACT_PHONE, StepKind.CONTACT_EMAIL -> return // picked from the list instead
            else -> st.texts[st.current.kind] = input.text.toString().trim()
        }
        advance()
    }

    private fun advance() {
        val st = flow ?: return
        if (st.isLast) {
            finishFlow()
            return
        }
        st.step++
        enterStep(st.texts[st.current.kind].orEmpty())
    }

    /** Backspace on an empty box: back one step, or out of the action from its first step. */
    private fun flowBack() {
        val st = flow ?: return
        if (st.step == 0) {
            cancelFlow()
            return
        }
        st.step--
        val kind = st.current.kind
        if (kind == StepKind.CONTACT_PHONE || kind == StepKind.CONTACT_EMAIL) {
            val name = st.contact?.name ?: st.address.orEmpty()
            st.contact = null
            st.address = null
            enterStep(name)
        } else {
            enterStep(st.texts[kind].orEmpty())
        }
    }

    private fun cancelFlow() {
        if (flow == null) return
        flow = null
        updateChip()
        if (input.text.isNotEmpty()) input.setText("") else onQueryChanged("")
    }

    private fun finishFlow() {
        val st = flow ?: return
        val runner = app.runner
        val t = st.texts
        val ok = when (st.spec.type) {
            FlowType.MESSAGE -> st.address?.let { runner.message(it, t[StepKind.TEXT].orEmpty()) } ?: false
            FlowType.CALL -> st.address?.let { runner.call(it) } ?: false
            FlowType.EMAIL -> st.address?.let { runner.email(it, t[StepKind.SUBJECT].orEmpty(), t[StepKind.TEXT].orEmpty()) } ?: false
            FlowType.EVENT -> runner.event(TimeParser.parseEvent(t[StepKind.EVENT].orEmpty(), LocalDateTime.now()))
            FlowType.TIMER -> TimeParser.parseDuration(t[StepKind.TIMER].orEmpty())?.let { runner.timer(it, null) } ?: false
            FlowType.ALARM -> TimeParser.parseAlarm(t[StepKind.ALARM].orEmpty())?.let { runner.alarm(it) } ?: false
            FlowType.NOTE -> runner.note(t[StepKind.TEXT].orEmpty())
            FlowType.NAVIGATE -> runner.navigate(t[StepKind.PLACE].orEmpty())
            FlowType.ASK -> app.assistants.ask(st.spec.assistant!!, t[StepKind.PROMPT].orEmpty())
            FlowType.APP_SEARCH -> runner.appSearch(st.spec.appSearch!!, t[StepKind.APP_QUERY].orEmpty())
            FlowType.SEND_TO_APP -> app.assistants.sendText(st.spec.packageName!!, t[StepKind.TEXT].orEmpty())
        }
        if (ok) finished() else Toast.makeText(app, R.string.error_nothing_opened, Toast.LENGTH_SHORT).show()
    }

    // ---- Pins ----------------------------------------------------------------------------------

    /** Pin or unpin and re-rank so the row moves where it now belongs, keeping the selection on it. */
    private fun togglePin(entry: AppEntry, feedback: View?) {
        if (launched) return
        val pinned = index.togglePin(entry)
        feedback?.performHapticFeedback(
            if (pinned) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK,
        )
        recompose(keep = true)
    }

    // ---- Keys ----------------------------------------------------------------------------------

    /** Returns true when the key was consumed. Call from the host's dispatchKeyEvent before super. */
    fun handleKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (down && event.repeatCount == 0) activateSelected()
                return true
            }
            KeyEvent.KEYCODE_DEL -> if (flow != null && input.text.isEmpty()) {
                if (down && event.repeatCount == 0) flowBack()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) moveSelection(+1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (down) moveSelection(-1)
                return true
            }
            KeyEvent.KEYCODE_TAB -> {
                if (down) moveSelection(if (event.isShiftPressed) -1 else +1)
                return true
            }
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK -> {
                if (down) {
                    when {
                        rowMenu.isShowing -> rowMenu.hide()
                        flow != null -> cancelFlow()
                        else -> host.dismiss()
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_J -> if (event.isCtrlPressed) {
                if (down) moveSelection(+1)
                return true
            }
            KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_K -> if (event.isCtrlPressed) {
                if (down) moveSelection(-1)
                return true
            }
            KeyEvent.KEYCODE_D -> if (event.isCtrlPressed) {
                if (down && event.repeatCount == 0) resultsView.resultAt(selected)?.entry?.let { togglePin(it, null) }
                return true
            }
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> if (event.isCtrlPressed) {
                if (down && event.repeatCount == 0) {
                    resultsView.resultAt(event.keyCode - KeyEvent.KEYCODE_1)?.let { if (it.enabled) activate(it) }
                }
                return true
            }
        }
        return false
    }

    // ---- Long-press menu -----------------------------------------------------------------------

    private fun showMenu(r: Result, row: View) {
        val items = ArrayList<RowMenu.Item>(4)
        val t = r.target
        val entry = r.entry
        when {
            entry != null -> {
                items.add(RowMenu.Item(R.drawable.ic_info, res.getString(R.string.menu_app_info)) { showAppInfo(entry) })
                if (app.homeShortcuts.canAdd(entry)) {
                    items.add(RowMenu.Item(R.drawable.ic_add_home, res.getString(R.string.menu_add_home)) { addToHome(entry) })
                }
                val pinned = entry.pinOrder >= 0
                items.add(RowMenu.Item(if (pinned) R.drawable.ic_pin else R.drawable.ic_pin_outline, res.getString(if (pinned) R.string.unpin else R.string.pin)) {
                    togglePin(entry, null)
                })
            }
            t is Target.OpenNotification -> {
                items.add(RowMenu.Item(R.drawable.ic_open, "Open") { activate(r) })
                items.add(RowMenu.Item(R.drawable.ic_apps, "Open app") {
                    done(app.runner.start(app.packageManager.getLaunchIntentForPackage(t.record.packageName) ?: Intent()))
                })
                if (!t.record.removed) {
                    items.add(RowMenu.Item(R.drawable.ic_delete, "Dismiss notification") {
                        app.notifications.dismiss(t.record)
                    })
                }
            }
            t is Target.WebSearch -> {
                val isHistory = (r.icon as? IconSpec.Glyph)?.res == R.drawable.ic_history
                items.add(RowMenu.Item(R.drawable.ic_search, "Search ${app.prefs.engine.label}") { activate(r) })
                items.add(RowMenu.Item(R.drawable.ic_fill, "Edit in search box") { fill(t.query + " ") })
                if (isHistory) items.add(RowMenu.Item(R.drawable.ic_delete, "Remove from history") {
                    app.history.forget(t.query, null)
                    recompose(keep = false)
                })
            }
            t is Target.OpenSite -> {
                items.add(RowMenu.Item(R.drawable.ic_globe, "Open in browser") { activate(r) })
                items.add(RowMenu.Item(R.drawable.ic_open, "Open in app") { openLink(t.url) })
                items.add(RowMenu.Item(R.drawable.ic_copy, "Copy link") { app.runner.copy(t.url) })
                if ((r.icon as? IconSpec.Glyph)?.res == R.drawable.ic_history) {
                    items.add(RowMenu.Item(R.drawable.ic_delete, "Remove from history") {
                        app.history.forget(r.title.toString(), t.url)
                        recompose(keep = false)
                    })
                }
            }
            t is Target.OpenContact -> {
                val c = t.contact
                c.phones.firstOrNull()?.let { p ->
                    items.add(RowMenu.Item(R.drawable.ic_call, "Call ${p.label.lowercase()}") { done(app.runner.call(p.number)) })
                    items.add(RowMenu.Item(R.drawable.ic_message, "Message") {
                        startFlow(Target.StartFlow(com.ahmedgeek.quicklaunch.actions.Flows.message(), c, value = p.number))
                    })
                }
                c.emails.firstOrNull()?.let { e ->
                    items.add(RowMenu.Item(R.drawable.ic_email, "Email") {
                        startFlow(Target.StartFlow(com.ahmedgeek.quicklaunch.actions.Flows.email(), c, value = e))
                    })
                }
                items.add(RowMenu.Item(R.drawable.ic_person, "Open contact") { activate(r) })
            }
            t is Target.CopyText -> items.add(RowMenu.Item(R.drawable.ic_copy, "Copy") { activate(r) })
        }
        if (items.isNotEmpty()) rowMenu.show(r.title, items, row)
    }

    /** The system App info screen for the app, then close the panel. */
    private fun showAppInfo(entry: AppEntry) {
        if (launched) return
        val bounds = Rect().takeIf { card.getGlobalVisibleRect(it) }
        if (!launcher.showDetails(entry, bounds)) {
            Toast.makeText(app, R.string.error_not_available, Toast.LENGTH_SHORT).show()
            return
        }
        finished()
    }

    /** Ask the home app to pin a shortcut to the app. It shows its own confirmation, so the panel closes first. */
    private fun addToHome(entry: AppEntry) {
        if (launched) return
        app.homeShortcuts.add(entry) { ok ->
            if (!ok) Toast.makeText(app, R.string.menu_add_home_failed, Toast.LENGTH_SHORT).show()
        }
        finished()
    }

    // ---- Drag to split screen ------------------------------------------------------------------

    private companion object {
        // Stored under the old "tapped" names so users who acted on the previous hints are not asked again.
        const val PREF_USAGE_HINT_DISMISSED = "usage_hint_tapped"
        const val PREF_SHORTCUT_HINT_DISMISSED = "shortcut_hint_tapped"
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
    }

    private val dragWatchdog = Runnable { endDrag(dropped = false) }

    private fun startDrag(entry: AppEntry, row: View): Boolean {
        if (dragging || !AppDrag.canDrag(entry)) return false
        rowMenu.hide() // the finger slid on from the long press: the drag replaces the menu
        // Hiding the keyboard here must not be read as "user pressed Back" by the insets listener.
        imeWasVisible = false
        KeyboardUtil.hideIme(input)
        if (!AppDrag.start(row, entry)) {
            Log.w(QuickLaunchApp.TAG, "startDragAndDrop refused for ${entry.key}")
            return false
        }
        dragging = true
        host.onDragStarted()
        // Safety net: if the system never reports the end of the drag, never leave an invisible window behind.
        windowRoot.postDelayed(dragWatchdog, 15_000L)
        return true
    }

    private fun endDrag(dropped: Boolean) {
        if (!dragging) return
        dragging = false
        windowRoot.removeCallbacks(dragWatchdog)
        if (dropped) host.dismiss() else host.onDragCancelled()
    }

    // ---- Launch --------------------------------------------------------------------------------

    private fun launch(entry: AppEntry) {
        if (launched) return
        launched = true
        val t0 = SystemClock.elapsedRealtimeNanos()
        when (launcher.launch(entry, null)) {
            LaunchResult.OK -> {
                index.recordLaunch(entry)
                if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) {
                    Log.d(QuickLaunchApp.TAG, "launch ${entry.component.flattenToShortString()} in ${(SystemClock.elapsedRealtimeNanos() - t0) / 1000} us")
                }
                host.dismiss()
            }
            LaunchResult.PAUSED -> {
                launched = false
                Toast.makeText(app, R.string.error_work_paused, Toast.LENGTH_SHORT).show()
            }
            LaunchResult.NOT_AVAILABLE -> {
                launched = false
                Toast.makeText(app, R.string.error_not_available, Toast.LENGTH_SHORT).show()
                index.removeEntry(entry)
            }
        }
    }
}
