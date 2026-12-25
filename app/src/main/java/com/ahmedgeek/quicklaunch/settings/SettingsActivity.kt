package com.ahmedgeek.quicklaunch.settings

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Outline
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.ahmedgeek.quicklaunch.EntryActivity
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.Assistants
import com.ahmedgeek.quicklaunch.finder.FinderService
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.results.Layout
import com.ahmedgeek.quicklaunch.results.Section
import com.ahmedgeek.quicklaunch.search.Ranker
import com.ahmedgeek.quicklaunch.shortcut.AutoSendService
import com.ahmedgeek.quicklaunch.shortcut.SearchTileService
import com.ahmedgeek.quicklaunch.ui.GlassCard
import com.ahmedgeek.quicklaunch.ui.OneUiBlur
import com.ahmedgeek.quicklaunch.ui.PanelGlass
import com.ahmedgeek.quicklaunch.ui.ResultsView
import com.ahmedgeek.quicklaunch.web.Browser
import com.ahmedgeek.quicklaunch.web.SearchEngine
import com.ahmedgeek.quicklaunch.widget.SearchBarWidget

/**
 * Setup and settings, under a live preview of the search box on the real wallpaper. Plain views built in
 * code and rebuilt on every resume, so what Android's own settings changed is always current.
 */
class SettingsActivity : Activity() {
    private lateinit var app: QuickLaunchApp
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var card: GlassCard
    private lateinit var dim: View
    private lateinit var results: ResultsView
    private lateinit var glass: PanelGlass
    private lateinit var ui: SettingsViews
    private lateinit var updates: Updates
    private var pendingRequest: String? = null
    private var showAllSteps = false
    private var update: Updates.Release? = null
    private var updateText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = QuickLaunchApp.get(this)
        prefs = app.prefs
        updates = Updates(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_settings)
        list = findViewById(R.id.settings_list)
        scroll = findViewById(R.id.settings_scroll)
        card = findViewById(R.id.preview_card)
        dim = findViewById(R.id.preview_dim)
        results = findViewById(R.id.preview_results)
        glass = PanelGlass(prefs, card, findViewById(R.id.preview_backdrop))
        findViewById<View>(R.id.settings_page).setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, 0)
            @Suppress("DEPRECATION")
            scroll.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
            insets
        }
        // Rounded at the top only: the outline runs on past the bottom edge.
        findViewById<View>(R.id.settings_sheet).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val r = 30 * resources.displayMetrics.density
                    outline.setRoundRect(0, 0, view.width, view.height + r.toInt() + 1, r)
                }
            }
            clipToOutline = true
        }
        // Sideways on a phone there is no room for a preview.
        if (resources.configuration.screenHeightDp < 520) card.visibility = View.GONE
        card.setOnClickListener { startActivity(Intent(this, EntryActivity::class.java)) }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = preview()
            override fun onViewDetachedFromWindow(v: View) {}
        })
        fillPreview()
        pendingRequest = intent?.getStringExtra(EXTRA_REQUEST)
        updateText = "Version ${updates.installed}"
        updates.check { release, failed ->
            update = release
            updateText = when {
                release != null -> "Version ${release.version} is ready, you have ${updates.installed}"
                failed -> "Version ${updates.installed}"
                else -> "Version ${updates.installed}, the latest"
            }
            if (!isDestroyed) build()
        }
    }

    override fun onResume() {
        super.onResume()
        build()
        preview()
        pendingRequest?.let { req ->
            pendingRequest = null
            if (req.startsWith("android.permission.")) requestPermissions(arrayOf(req), REQ_PERMISSION)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (permissions.contains(Manifest.permission.READ_CONTACTS)) app.contacts.ensureLoaded()
        // Refused twice, Android stops asking: the app's own page is the only way left.
        for ((i, p) in permissions.withIndex()) {
            if (grantResults.getOrNull(i) == PackageManager.PERMISSION_DENIED && !shouldShowRequestPermissionRationale(p)) {
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                break
            }
        }
        build()
    }

    // ---- Preview -------------------------------------------------------------------------------

    /** The card exactly as the panel draws it, on whatever is behind this window: the wallpaper. */
    private fun preview() {
        glass.apply(systemBlur = false)
        dim.alpha = glass.dim
    }

    private fun fillPreview() {
        results.iconLoader = app.icons
        results.columns = 6
        val top = ArrayList<AppEntry>(Ranker.MAX_RESULTS)
        Ranker.rank(app.index.awaitSnapshot(), "", System.currentTimeMillis(), top)
        results.bind(listOf(Section(top.take(6).map { app.composer.rows.app(it) }, Layout.GRID))) { key, b -> results.onIconLoaded(key, b) }
        results.onClick = { startActivity(Intent(this, EntryActivity::class.java)) }
    }

    // ---- List ----------------------------------------------------------------------------------

    private fun build() {
        val y = scroll.scrollY
        list.removeAllViews()
        ui = SettingsViews(this, list)
        ui.title("Quick Launch", if (update != null) updateText else "Tap the box above to open it.")
        update?.let { r ->
            ui.group(null)
            ui.row("Update to ${r.version}", "Downloads the new version; open it to install.", value = "Get", icon = R.drawable.ic_update) { Browser.open(this, r.url) }
        }
        setup()
        ways()
        look()
        search()
        assistants()
        messages()
        about()
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun setup() {
        val steps = SetupStep.entries.filter { it != SetupStep.KEYBOARD && it != SetupStep.ASSISTANT && it != SetupStep.FINDER }
        val missing = steps.filter { !it.isDone(this) }
        val shown = if (showAllSteps) steps else missing
        ui.group("Setup")
        for (s in shown) {
            val done = s !in missing
            ui.row(s.title, s.why, value = "Turn on", icon = s.icon, done = done) { turnOn(s) }
        }
        if (!showAllSteps && missing.size < steps.size) {
            val done = steps.filter { it !in missing }
            ui.row(
                if (missing.isEmpty()) "Everything is set up" else "${done.size} more set up",
                done.joinToString(", ") { it.title }, icon = R.drawable.ic_check, value = "Show",
            ) {
                showAllSteps = true
                build()
            }
        }
        if (missing.any { it == SetupStep.NOTIFICATIONS || it == SetupStep.AUTO_SEND }) {
            ui.note("If a switch is greyed out: App info › ⋮ › Allow restricted settings, then try again.")
        }
    }

    private fun turnOn(s: SetupStep) {
        if (s == SetupStep.CONTACTS && !s.isDone(this)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_PERMISSION)
        } else if (!s.open(this)) {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun ways() {
        ui.group("Ways to open it")
        if (SetupStep.FINDER.isOffered(this)) {
            val on = FinderService.isEnabled(this)
            ui.row(
                "Finder button on the Home screen",
                when {
                    !on -> "Samsung’s own button opens Quick Launch instead of Finder. Hold it for Finder."
                    FinderService.hasFoundButton -> "Opens Quick Launch. Hold it for Finder."
                    else -> "On, but the button hasn’t been found yet. Go to the Home screen once, then look here again."
                },
                value = if (on) "Details" else "Turn on", icon = R.drawable.ic_search, done = on && FinderService.hasFoundButton,
            ) { if (on) finderDetails() else SetupStep.FINDER.open(this) }
        }
        val state = SetupStep.assistantState(this)
        ui.row(
            "Side button and corner swipe",
            when (state) {
                AssistantState.FULL ->
                    if (prefs.screenWithheld) "Quick Launch is your digital assistant. To also ask about your screen, let it use screenshots: that is in the same place."
                    else "Quick Launch is your digital assistant. It can also hand your screen to an AI app and show apps' own shortcuts."
                AssistantState.BASIC -> "On. To also ask about your screen and see apps' shortcuts, choose None as the assistant app and then Quick Launch again."
                AssistantState.OFF -> "Choose Quick Launch as the digital assistant app."
            },
            value = if (state == AssistantState.BASIC) "Upgrade" else "Choose", icon = R.drawable.ic_assistant, done = state == AssistantState.FULL,
        ) { SetupStep.ASSISTANT.open(this) }
        ui.row(
            "Search bar on the Home screen", "A widget with the same glass as the search box.", value = "Add", icon = R.drawable.ic_widget,
        ) { addWidget() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ui.row("Quick settings button", null, value = "Add", icon = R.drawable.ic_tile) { addTile() }
        }
        ui.row("Ctrl+Space", SetupStep.KEYBOARD.why, value = "Turn on", icon = R.drawable.ic_keyboard, done = SetupStep.KEYBOARD.isDone(this)) { SetupStep.KEYBOARD.open(this) }
        ui.row(
            "Links for gestures and routines", "quicklaunch://search?q=…  quicklaunch://ask?to=claude&q=…  quicklaunch://action/timer",
            value = "Copy", icon = R.drawable.ic_gesture,
        ) { copy("quicklaunch://search?q=") }
    }

    private fun look() {
        ui.group("Look")
        val styles = Prefs.Glass.entries
        lateinit var blur: SettingsViews.Slider
        lateinit var tint: SettingsViews.Slider
        val markStyle = ui.choices("Glass", null, styles.map { it.label }, styles.indexOf(prefs.glass)) { i ->
            prefs.glass = styles[i]
            blur.set(prefs.glassBlurDp)
            tint.set(prefs.glassTint)
            preview()
        }
        fun custom() {
            prefs.glassFrosted = false
            markStyle(styles.indexOf(prefs.glass))
            preview()
        }
        blur = ui.slider("Blur", 40, prefs.glassBlurDp, { if (it == 0) "None" else "$it" }) {
            prefs.glassBlurDp = it
            custom()
        }
        tint = ui.slider("Color strength", 100, prefs.glassTint, { "$it%" }) {
            prefs.glassTint = it
            custom()
        }
        // Under a stronger blur of the whole screen the box is only color: blurring it again changes nothing.
        fun ownBlur() = blur.setUsed(prefs.backdrop == Prefs.Backdrop.CLEAR || prefs.backdrop == Prefs.Backdrop.SOFT, "Same as behind it")
        ownBlur()
        val places = Prefs.Backdrop.entries
        ui.choices("Behind the search box", "The rest of the screen while it's open.", places.map { it.label }, places.indexOf(prefs.backdrop)) { i ->
            prefs.backdrop = places[i]
            ownBlur()
            preview()
        }
        ui.slider("Darkness behind", 71, prefs.dimPercent + 1, { if (it == 0) "Automatic" else "${it - 1}%" }) {
            prefs.dimPercent = it - 1
            preview()
        }
        ui.choices("Search box", null, listOf("At the top", "Above the keyboard"), if (prefs.barAtBottom) 1 else 0) { prefs.barAtBottom = it == 1 }
        if (OneUiBlur.isOneUi) {
            ui.row("Blur details", OneUiBlur.blockedBy(this)?.let { "Blur is off: $it." } ?: "What One UI's blur reports, for when it doesn't look right.", value = "Show") { blurDetails() }
        } else {
            val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && windowManager.isCrossWindowBlurEnabled
            ui.note(if (blurs) "On this phone the whole screen is blurred, by Android itself. The box above can't show that." else "This phone can't blur what's behind a window, so the box is solid.")
        }
    }

    private fun search() {
        ui.group("Search")
        ui.row("Search engine", null, value = prefs.engine.label, icon = R.drawable.ic_search) {
            val all = SearchEngine.entries
            choose("Search engine", all.map { it.label }, all.indexOf(prefs.engine)) { prefs.engine = all[it] }
        }
        ui.toggle("Suggestions while typing", "Sends what you type to ${prefs.engine.label}, like a browser does.", prefs.webSuggestions) { prefs.webSuggestions = it }
        if (prefs.engine == SearchEngine.GOOGLE) {
            ui.toggle("Pictures and descriptions", "For people, films, places and other things Google knows.", prefs.richSuggestions) { prefs.richSuggestions = it }
        }
        ui.toggle("Trending searches", "What others are searching for, while nothing is typed.", prefs.trending) { prefs.trending = it }
        ui.toggle("Open searches in the Google app", "Signed in, so results are personal. Otherwise they open in your browser.", prefs.searchInGoogleApp) { prefs.searchInGoogleApp = it }
        ui.toggle("Remember my searches", "On this phone only.", prefs.saveHistory) { prefs.saveHistory = it }
        ui.row("Forget searches and choices", "Your search history, and what you usually pick for what you type.", value = "Clear") {
            app.history.clear()
            app.picks.clear()
            Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
        }
        ui.group("Also look through")
        ui.toggle("Notifications", null, prefs.searchNotifications, R.drawable.ic_notification) { prefs.searchNotifications = it }
        ui.toggle("Contacts", null, prefs.searchContacts, R.drawable.ic_person) { prefs.searchContacts = it }
        ui.toggle("Phone settings", null, prefs.searchSettings, R.drawable.ic_settings) { prefs.searchSettings = it }
    }

    private fun assistants() {
        ui.group("AI assistants")
        val service = AutoSendService.isEnabled(this)
        ui.toggle(
            "Send prompts right away",
            if (service) "Presses Send in the AI app once your prompt is in its box." else "Needs the auto-send service: Android then lets Quick Launch press Send for you.",
            prefs.autoSendPrompts && service,
        ) { on ->
            prefs.autoSendPrompts = on
            if (on && !service) SetupStep.AUTO_SEND.open(this)
        }
        ui.toggle("Offer them for anything typed", "A line of assistants under every search.", prefs.askChips) { prefs.askChips = it }
        val found = app.assistants.list
        val known = Assistants.KNOWN.filter { a -> found.any { it.id == a.id } || (a.id in prefs.disabledAssistants && isInstalled(a.packageName)) }
        val own = found.filter { f -> Assistants.KNOWN.none { it.id == f.id } }
        val off = prefs.disabledAssistants.filter { it.startsWith("app:") && own.none { o -> o.id == it } }
        for (a in known + own) {
            ui.toggle(a.label, if (a.uriTemplate != null) "Starts a new Claude Code session." else null, a.id !in prefs.disabledAssistants) { on -> enable(a.id, on) }
        }
        for (id in off) {
            val label = app.index.snapshot.firstOrNull { it.component.packageName == id.removePrefix("app:") }?.label ?: continue
            ui.toggle(label, null, false) { on -> enable(id, on) }
        }
        ui.row("Assistants by name", "Any app with one of these names counts: ${prefs.assistantNames.sorted().joinToString(", ")}.", value = "Edit") { editNames() }
        ui.row("Use another app as an assistant", "For agents that take shared text.", value = "Choose") { chooseApps() }
        ui.toggle("Also copy prompts", "In case an app ignores what it's handed.", prefs.copyPrompts) { prefs.copyPrompts = it }
        ui.note("Type a name and then your prompt, like “claude what's on this week”. “ask” lists them all.")
        app.assistants.refresh(force = found.isEmpty()) { if (!isDestroyed) build() }
    }

    private fun enable(id: String, on: Boolean) {
        prefs.disabledAssistants = if (on) prefs.disabledAssistants - id else prefs.disabledAssistants + id
        app.assistants.refresh(force = true) {}
    }

    private fun messages() {
        ui.group("Messages and calls")
        val service = AutoSendService.isEnabled(this)
        ui.toggle(
            "Send through Google Messages for me",
            if (service) "Messages opens with your text and it's sent, as RCS when the chat has it." else "Needs the auto-send service.",
            prefs.autoSendMessages && service,
        ) { on ->
            prefs.autoSendMessages = on
            if (on && !service) SetupStep.AUTO_SEND.open(this)
        }
        val sms = has(Manifest.permission.SEND_SMS)
        ui.toggle("Send as SMS without opening Messages", "Always a plain SMS, never RCS.", prefs.smsDirect && sms) { on ->
            prefs.smsDirect = on
            if (on && !sms) requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_PERMISSION)
        }
        val call = has(Manifest.permission.CALL_PHONE)
        ui.row("Call without opening the dialer", null, value = "Allow", done = call) {
            if (call) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            else requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQ_PERMISSION)
        }
    }

    private fun about() {
        ui.group("About")
        ui.row("Quick Launch", updateText, value = if (update != null) "Update" else null, icon = R.drawable.ic_info) {
            Browser.open(this, update?.url ?: "https://github.com/${Updates.REPO}")
        }
        ui.note(
            "A fork of Quick Launch by AhmedTheGeek, GPL-3.0. It goes online for suggestions, site icons, trending searches, " +
                "exchange rates and to look for updates. Contacts, notifications, messages and prompts never leave the phone through it.",
        )
        ui.space(16)
    }

    // ---- Dialogs -------------------------------------------------------------------------------

    private fun choose(title: String, options: List<String>, chosen: Int, onChoose: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(options.toTypedArray(), chosen) { d, which ->
                onChoose(which)
                d.dismiss()
                build()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun blurDetails() = details("Blur details", OneUiBlur.report(this)).show()

    private fun finderDetails() = details("Finder button", FinderService.report(this))
        .setNeutralButton("Turn off") { _, _ -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        .show()

    private fun details(title: String, report: String): AlertDialog.Builder = AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(report)
        .setPositiveButton("Copy") { _, _ -> copy(report) }
        .setNegativeButton(android.R.string.cancel, null)

    private fun editNames() {
        val field = EditText(this)
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        field.setText(prefs.assistantNames.sorted().joinToString(", "))
        val box = LinearLayout(this)
        box.setPadding(ui.px(20), ui.px(8), ui.px(20), 0)
        box.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle("Assistants by name")
            .setMessage("App names as they appear under the icon, separated by commas.")
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.assistantNames = field.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                app.assistants.refresh(force = true) { if (!isDestroyed) build() }
                build()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseApps() {
        val apps = app.assistants.shareCapableApps()
        if (apps.isEmpty()) {
            Toast.makeText(this, "Still looking for apps, try again in a moment", Toast.LENGTH_SHORT).show()
            app.assistants.refresh(force = true) {}
            return
        }
        val chosen = prefs.extraAssistantPackages.toMutableSet()
        AlertDialog.Builder(this)
            .setTitle("Apps that take a prompt")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), BooleanArray(apps.size) { apps[it].first in chosen }) { _, which, on ->
                if (on) chosen.add(apps[which].first) else chosen.remove(apps[which].first)
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.extraAssistantPackages = chosen
                app.assistants.refresh(force = true) { if (!isDestroyed) build() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- Doing ---------------------------------------------------------------------------------

    private fun addWidget() {
        val awm = getSystemService(AppWidgetManager::class.java)
        if (awm != null && awm.isRequestPinAppWidgetSupported) {
            awm.requestPinAppWidget(ComponentName(this, SearchBarWidget::class.java), null, null)
        } else {
            Toast.makeText(this, "Long-press the Home screen › Widgets › Quick Launch", Toast.LENGTH_LONG).show()
        }
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        getSystemService(StatusBarManager::class.java)?.requestAddTileService(
            ComponentName(this, SearchTileService::class.java), getString(R.string.app_name), Icon.createWithResource(this, R.drawable.ic_search), mainExecutor,
        ) {}
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun isInstalled(pkg: String) = packageManager.getLaunchIntentForPackage(pkg) != null

    private fun open(i: Intent) {
        try {
            startActivity(i)
        } catch (e: RuntimeException) {
            Toast.makeText(this, R.string.error_nothing_opened, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copy(text: String) = app.runner.copy(text)

    companion object {
        /** A permission to request right away (from a row in the search panel). */
        const val EXTRA_REQUEST = "request"
        private const val REQ_PERMISSION = 7
    }
}
