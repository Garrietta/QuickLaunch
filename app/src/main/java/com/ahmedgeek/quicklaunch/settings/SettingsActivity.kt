package com.ahmedgeek.quicklaunch.settings

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.ahmedgeek.quicklaunch.EntryActivity
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.Assistants
import com.ahmedgeek.quicklaunch.notify.NotificationListener
import com.ahmedgeek.quicklaunch.shortcut.SearchTileService
import com.ahmedgeek.quicklaunch.web.SearchEngine
import com.ahmedgeek.quicklaunch.widget.SearchBarWidget

/**
 * Setup and settings: how to make Quick Launch the phone's search, what it searches, permissions,
 * and which apps count as AI assistants. Plain views built in code, rebuilt on every resume so
 * permission states are always current.
 */
class SettingsActivity : Activity() {
    private lateinit var app: QuickLaunchApp
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private var pendingRequest: String? = null

    private val dp: Float get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = QuickLaunchApp.get(this)
        prefs = app.prefs
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(getColor(R.color.settings_bg))
        scroll.isFillViewport = true
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        pendingRequest = intent?.getStringExtra(EXTRA_REQUEST)
    }

    override fun onResume() {
        super.onResume()
        build()
        pendingRequest?.let { req ->
            pendingRequest = null
            if (req.startsWith("android.permission.")) requestPermissions(arrayOf(req), REQ_PERMISSION)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (permissions.contains(Manifest.permission.READ_CONTACTS)) app.contacts.ensureLoaded()
        build()
    }

    // ---- Content -------------------------------------------------------------------------------

    private fun build() {
        list.removeAllViews()
        title("Quick Launch", "Apps, web, notifications and actions, from one search bar.")

        section("Make it your phone's search")
        val assistantHeld = isAssistant()
        row(
            "Default digital assistant", if (assistantHeld) "On. Hold the side button or swipe up from a bottom corner to open Quick Launch."
            else "Settings › Apps › Default apps › Digital assistant app › Quick Launch. Then the side button (hold) and corner swipe open it.",
            status = if (assistantHeld) "On" else "Set up",
        ) { open(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_VOICE_INPUT_SETTINGS) }
        row(
            "Search bar widget for the Home screen",
            "Turn off Finder under Home screen settings › Show search on Home screen, then put this bar in its place above the dock.",
            status = "Add",
        ) { addWidget() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            row("Quick Settings tile", "Open Quick Launch from the notification shade.", status = "Add") { addTile() }
        }
        row(
            "Instant mode", if (Settings.canDrawOverlays(this)) "On: appears on the next frame, over any app." else "Display over other apps makes it appear instantly.",
            status = if (Settings.canDrawOverlays(this)) "On" else "Turn on",
        ) { openForPackage(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) }
        row(
            "Links for gestures and automation",
            "quicklaunch://search?q=… opens with text. quicklaunch://ask?to=claude&q=… starts a prompt. Tap to copy.",
            status = "Copy",
        ) {
            copy("quicklaunch://search?q=")
        }

        section("Look")
        val blurOk = com.ahmedgeek.quicklaunch.ui.OneUiBlur.isOneUi
        val blurAllowed = com.ahmedgeek.quicklaunch.ui.OneUiBlur.allowed(this)
        row(
            "Glass",
            if (!blurOk) "The card's glass uses One UI's blur, which this phone doesn't have."
            else "The search card is a tinted shape over a blur of what's behind it, like One UI 9 draws widgets. " +
                "Clear shows the most detail; Frosted is One UI's dialog material.",
            status = prefs.glass.label,
        ) {
            val all = Prefs.Glass.entries
            prefs.glass = all[(all.indexOf(prefs.glass) + 1) % all.size]
            build()
        }
        row(
            "Background blur",
            when {
                !blurOk -> "Uses One UI's own blur, which this phone doesn't have; Android's blur or a dim is used instead."
                !blurAllowed -> "Off while Accessibility › Reduce transparency and blur is on, or a Galaxy Theme is applied."
                else -> "One UI's blur behind the panel, light or dark to match the system. The panel itself uses One UI's dialog material."
            },
            status = prefs.backgroundBlur.name.lowercase().replaceFirstChar { it.uppercase() },
        ) {
            val all = com.ahmedgeek.quicklaunch.ui.OneUiBlur.Level.entries
            prefs.backgroundBlur = all[(all.indexOf(prefs.backgroundBlur) + 1) % all.size]
            build()
        }

        section("Search")
        toggle("Live web suggestions", "Sends what you type to ${prefs.engine.label} as you type, like a browser's search bar.", prefs.webSuggestions) { prefs.webSuggestions = it }
        row("Search engine", "Where web searches and suggestions come from.", status = prefs.engine.label) {
            val all = SearchEngine.entries
            prefs.engine = all[(all.indexOf(prefs.engine) + 1) % all.size]
            build()
        }
        toggle(
            "Search in the Google app", "Web searches open in the Google app, signed in to your account, so results and its " +
                "suggestions are personalized. Off: your browser.", prefs.searchInGoogleApp,
        ) { prefs.searchInGoogleApp = it }
        toggle("Search history", "Remember your web searches on this phone and suggest them again.", prefs.saveHistory) { prefs.saveHistory = it }
        row("Clear search history", null, status = "Clear") {
            app.history.clear()
            Toast.makeText(this, "Search history cleared", Toast.LENGTH_SHORT).show()
        }
        val notif = app.notifications.permitted()
        row(
            "Notification access", if (notif) "On. Your notifications show up in results and next to their app."
            else "Lets results include your notifications. If the switch is greyed out: App info › ⋮ › Allow restricted settings.",
            status = if (notif) "On" else "Allow",
        ) { openNotificationAccess() }
        toggle("Show notifications in results", null, prefs.searchNotifications) { prefs.searchNotifications = it }
        val contacts = app.contacts.permitted()
        row(
            "Contacts", if (contacts) "On. Find people by name and use them in Message, Call and Email." else "To message, call and email people by name.",
            status = if (contacts) "On" else "Allow",
        ) { if (!contacts) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_PERMISSION) else openForPackage(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }
        toggle("Show contacts in results", null, prefs.searchContacts) { prefs.searchContacts = it }
        toggle("Show settings pages in results", "Wi-Fi, Bluetooth, Battery and other system pages.", prefs.searchSettings) { prefs.searchSettings = it }

        section("Actions")
        val sms = has(Manifest.permission.SEND_SMS)
        toggle(
            "Send texts instantly", "Off: Google Messages opens with your text ready, one tap to send (RCS works). " +
                "On: sent right away as SMS and shown in Messages.", prefs.smsDirect && sms,
        ) { on ->
            prefs.smsDirect = on
            if (on && !has(Manifest.permission.SEND_SMS)) requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_PERMISSION)
        }
        val call = has(Manifest.permission.CALL_PHONE)
        row(
            "Call directly", if (call) "On. Call actions dial right away." else "Without it, the dialer opens with the number filled in.",
            status = if (call) "On" else "Allow",
        ) { if (!call) requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQ_PERMISSION) }

        section("Send automatically")
        val autoSend = com.ahmedgeek.quicklaunch.shortcut.AutoSendService.isEnabled(this)
        row(
            "Auto-send service", if (autoSend) "On. It presses Send only right after Quick Launch hands text to an app, and only if that exact text is in the box."
            else "Android lets no app press Send in another app's chat except through accessibility. Turn on \"Quick Launch auto-send\" " +
                "(if it's greyed out: App info › ⋮ › Allow restricted settings).",
            status = if (autoSend) "On" else "Turn on",
        ) { tryStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        toggle("Send AI prompts right away", "Claude, ChatGPT, Gemini and the rest send your prompt instead of waiting for you.", prefs.autoSendPrompts) { prefs.autoSendPrompts = it }
        toggle("Send texts in Google Messages", "Messages opens with your text and it's sent for you, as RCS when the chat supports it.", prefs.autoSendMessages) { prefs.autoSendMessages = it }

        section("AI assistants")
        note("Type an assistant's name, then your prompt: \"claude what's on my calendar\", or \"ask\" to pick one. Enter hands the prompt to the app.")
        app.assistants.refresh { build() }
        val found = app.assistants.list
        if (found.isEmpty()) note("None found yet. Install Claude, ChatGPT or Gemini, or add your own below.")
        for (a in Assistants.KNOWN + found.filter { k -> Assistants.KNOWN.none { it.id == k.id } }) {
            val installed = found.any { it.id == a.id } || (a.id in prefs.disabledAssistants && isInstalled(a.packageName))
            if (!installed) continue
            val enabled = a.id !in prefs.disabledAssistants
            toggle("Ask ${a.label}", if (a.uriTemplate != null) "Opens a new Claude Code session with your prompt." else null, enabled) { on ->
                prefs.disabledAssistants = if (on) prefs.disabledAssistants - a.id else prefs.disabledAssistants + a.id
                app.assistants.refresh { }
            }
        }
        row("Your assistants by name", "Apps with these names count as assistants: ${prefs.assistantNames.joinToString(", ")}.", status = "Edit") { editNames() }
        row("Add any app as an assistant", "For agents that take shared text.", status = "Choose") { chooseApps() }
        toggle("Also copy prompts", "Puts the prompt on the clipboard too, in case an app ignores shared text.", prefs.copyPrompts) { prefs.copyPrompts = it }

        section("About")
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
        note("Version ${version ?: "?"}. Fork of Quick Launch by AhmedTheGeek, GPL-3.0. Web suggestions and site icons are the only things that use the internet; history stays on the phone.")
        spacer(24)
    }

    // ---- Actions -------------------------------------------------------------------------------

    private fun isAssistant(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        } catch (e: RuntimeException) {
            false
        }
    }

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
        val sbm = getSystemService(StatusBarManager::class.java) ?: return
        sbm.requestAddTileService(
            ComponentName(this, SearchTileService::class.java), getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_search), mainExecutor,
        ) { }
    }

    private fun openNotificationAccess() {
        val me = ComponentName(this, NotificationListener::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())
            if (tryStart(i)) return
        }
        tryStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun editNames() {
        val field = EditText(this)
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        field.setText(prefs.assistantNames.joinToString(", "))
        val pad = (20 * dp).toInt()
        val box = LinearLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle("Assistant app names")
            .setMessage("Comma-separated app names, as they appear under the icon.")
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.assistantNames = field.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                app.assistants.refresh { build() }
                build()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseApps() {
        val apps = app.assistants.shareCapableApps()
        if (apps.isEmpty()) {
            Toast.makeText(this, "Still looking for apps, try again in a moment", Toast.LENGTH_SHORT).show()
            app.assistants.refresh { }
            return
        }
        val chosen = prefs.extraAssistantPackages.toMutableSet()
        val checked = BooleanArray(apps.size) { apps[it].first in chosen }
        AlertDialog.Builder(this)
            .setTitle("Apps that take a prompt")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, which, isChecked ->
                if (isChecked) chosen.add(apps[which].first) else chosen.remove(apps[which].first)
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.extraAssistantPackages = chosen
                app.assistants.refresh { build() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun isInstalled(pkg: String) = packageManager.getLaunchIntentForPackage(pkg) != null

    private fun open(vararg actions: String) {
        for (a in actions) if (tryStart(Intent(a))) return
    }

    private fun openForPackage(action: String) {
        tryStart(Intent(action, Uri.parse("package:$packageName")))
    }

    private fun tryStart(i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (e: RuntimeException) {
        false
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Quick Launch link", text))
        Toast.makeText(this, "Copied $text", Toast.LENGTH_SHORT).show()
    }

    // ---- Views ---------------------------------------------------------------------------------

    private fun px(v: Int) = (v * dp).toInt()

    private fun title(text: String, sub: String) {
        val t = TextView(this)
        t.text = text
        t.setTextColor(getColor(R.color.text_primary))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        t.paint.isFakeBoldText = true
        t.setPadding(px(24), px(28), px(24), px(4))
        list.addView(t)
        val s = TextView(this)
        s.text = sub
        s.setTextColor(getColor(R.color.text_secondary))
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        s.setPadding(px(24), 0, px(24), px(8))
        list.addView(s)
        val open = TextView(this)
        open.text = "Open Quick Launch"
        open.setTextColor(getColor(R.color.card))
        open.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        open.paint.isFakeBoldText = true
        open.background = getDrawable(R.drawable.bg_button_primary)
        open.gravity = Gravity.CENTER
        open.setPadding(px(18), px(10), px(18), px(10))
        open.setOnClickListener {
            startActivity(Intent(this, EntryActivity::class.java))
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(px(24), px(8), px(24), px(8))
        list.addView(open, lp)
    }

    private fun section(text: String) {
        val t = TextView(this)
        t.text = text.uppercase()
        t.setTextColor(getColor(R.color.text_secondary))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        t.letterSpacing = 0.06f
        t.paint.isFakeBoldText = true
        t.setPadding(px(28), px(22), px(28), px(8))
        list.addView(t)
    }

    private fun note(text: String) {
        val t = TextView(this)
        t.text = text
        t.setTextColor(getColor(R.color.text_secondary))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        t.setPadding(px(28), px(2), px(28), px(8))
        list.addView(t)
    }

    private fun spacer(h: Int) = list.addView(View(this), LinearLayout.LayoutParams(1, px(h)))

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.HORIZONTAL
        c.gravity = Gravity.CENTER_VERTICAL
        c.background = getDrawable(R.drawable.bg_settings_card)
        c.setPadding(px(18), px(14), px(14), px(14))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(px(14), px(3), px(14), px(3))
        list.addView(c, lp)
        return c
    }

    private fun texts(parent: LinearLayout, title: String, sub: String?) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = title
        t.setTextColor(getColor(R.color.text_primary))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        box.addView(t)
        if (sub != null) {
            val s = TextView(this)
            s.text = sub
            s.setTextColor(getColor(R.color.text_secondary))
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            s.setPadding(0, px(2), 0, 0)
            box.addView(s)
        }
        parent.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun row(title: String, sub: String?, status: String? = null, onClick: () -> Unit) {
        val c = card()
        texts(c, title, sub)
        if (status != null) {
            val s = TextView(this)
            s.text = status
            s.setTextColor(getColor(R.color.accent))
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            s.paint.isFakeBoldText = true
            s.setPadding(px(12), 0, px(4), 0)
            c.addView(s)
        }
        c.isClickable = true
        c.foreground = getDrawable(R.drawable.bg_row)
        c.setOnClickListener { onClick() }
    }

    private fun toggle(title: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
        val c = card()
        texts(c, title, sub)
        val sw = Switch(this)
        sw.isChecked = value
        sw.setPadding(px(12), 0, 0, 0)
        sw.setOnCheckedChangeListener { _, on -> onChange(on) }
        c.addView(sw)
        c.setOnClickListener { sw.toggle() }
    }

    companion object {
        /** A permission to request right away (from a row in the search panel). */
        const val EXTRA_REQUEST = "request"
        private const val REQ_PERMISSION = 7
    }
}
