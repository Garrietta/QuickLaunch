package com.ahmedgeek.quicklaunch.actions

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.index.AppIndex
import com.ahmedgeek.quicklaunch.search.Match
import com.ahmedgeek.quicklaunch.search.TextNormalizer
import com.ahmedgeek.quicklaunch.settings.Prefs

/**
 * An AI app a prompt can be handed to. [uriTemplate] (with %s for the prompt) is used when the app
 * documents a deep link; otherwise the prompt goes in as shared text, or as "process text".
 */
class Assistant(
    val id: String,
    val label: String,
    val packageName: String,
    val uriTemplate: String? = null,
) {
    val match = Match.Target(label)
    val key: String get() = "assistant|$id"
}

/**
 * Knows which AI apps are installed and how each one accepts a prompt. Detection runs on the
 * background thread when the panel opens; [list] is then a plain read.
 */
class Assistants(context: Context, private val index: AppIndex, private val prefs: Prefs) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager

    /** Packages with an exported activity taking text/plain via ACTION_SEND, and the activity. */
    @Volatile
    private var shareTargets: Map<String, ComponentName> = emptyMap()

    @Volatile
    private var processTextTargets: Map<String, ComponentName> = emptyMap()

    @Volatile
    var list: List<Assistant> = emptyList()
        private set

    @Volatile
    private var lastScan = 0L

    /** Main thread: rescans at most every few minutes. [onChanged] runs on main if the list changed. */
    fun refresh(onChanged: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastScan < 3 * 60_000L && list.isNotEmpty()) return
        lastScan = now
        Bg.bg.post {
            val before = list.map { it.id }
            scan()
            if (list.map { it.id } != before) Bg.main.post(onChanged)
        }
    }

    /** Apps that accept shared text, as package -> label, for the settings screen. */
    fun shareCapableApps(): List<Pair<String, String>> {
        val labels = launcherLabels()
        return shareTargets.keys.map { it to (labels[it] ?: it) }.sortedBy { it.second.lowercase() }
    }

    fun acceptsText(packageName: String): Boolean = shareTargets.containsKey(packageName)

    private fun launcherLabels(): Map<String, String> {
        val out = HashMap<String, String>()
        for (e in index.snapshot) if (!e.isWork) out.putIfAbsent(e.component.packageName, e.label)
        return out
    }

    private fun scan() {
        shareTargets = resolve(Intent(Intent.ACTION_SEND).setType("text/plain"))
        processTextTargets = resolve(Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"))
        val labels = launcherLabels()
        val installed = labels.keys
        val out = ArrayList<Assistant>()
        for (k in KNOWN) {
            if (k.packageName in installed && k.id !in prefs.disabledAssistants) out.add(k)
        }
        // The user's own agents (Muse, Droid, ...) by app name, plus any app they turned on by hand.
        val wantedNames = prefs.assistantNames.map { TextNormalizer.normalize(it) }.toSet()
        for ((pkg, label) in labels) {
            if (KNOWN.any { it.packageName == pkg }) continue
            val norm = TextNormalizer.normalize(label)
            if (norm in wantedNames || pkg in prefs.extraAssistantPackages) {
                val id = "app:$pkg"
                if (id !in prefs.disabledAssistants) out.add(Assistant(id, label, pkg))
            }
        }
        list = out
    }

    private fun resolve(intent: Intent): Map<String, ComponentName> {
        val out = LinkedHashMap<String, ComponentName>()
        try {
            for (ri in pm.queryIntentActivities(intent, 0)) {
                val ai = ri.activityInfo ?: continue
                if (!ai.exported) continue
                out.putIfAbsent(ai.packageName, ComponentName(ai.packageName, ai.name))
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "resolve failed for ${intent.action}", e)
        }
        return out
    }

    fun byPackage(pkg: String): Assistant? = list.firstOrNull { it.packageName == pkg && it.uriTemplate == null }

    /**
     * Hands [prompt] to [a]. Order: documented deep link, shared text, process-text, and finally
     * opening the app with the prompt on the clipboard. Returns false only when nothing opened.
     */
    fun ask(a: Assistant, prompt: String): Boolean {
        a.uriTemplate?.let { template ->
            val uri = Uri.parse(template.replace("%s", Uri.encode(prompt)))
            if (start(Intent(Intent.ACTION_VIEW, uri).setPackage(a.packageName))) return handedOff(a, prompt)
        }
        shareTargets[a.packageName]?.let { component ->
            val i = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, prompt)
                .setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (start(i)) {
                if (prefs.copyPrompts) copy(prompt)
                return handedOff(a, prompt)
            }
        }
        processTextTargets[a.packageName]?.let { component ->
            val i = Intent(Intent.ACTION_PROCESS_TEXT)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT, prompt)
                .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                .setComponent(component)
            if (start(i)) return handedOff(a, prompt)
        }
        val launch = pm.getLaunchIntentForPackage(a.packageName) ?: return false
        copy(prompt)
        return start(launch)
    }

    /** The prompt is in the app's message box: with auto-send on, press Send there. */
    private fun handedOff(a: Assistant, prompt: String): Boolean {
        if (prefs.autoSendPrompts) com.ahmedgeek.quicklaunch.shortcut.AutoSendService.armIfOn(a.packageName, prompt)
        return true
    }

    /** Shared text to any app ("keep buy milk" -> Keep). */
    fun sendText(packageName: String, text: String): Boolean {
        val component = shareTargets[packageName]
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (component != null) i.component = component else i.setPackage(packageName)
        return start(i)
    }

    private fun copy(text: String) {
        val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return
        try {
            cm.setPrimaryClip(ClipData.newPlainText("Prompt", text))
        } catch (e: RuntimeException) {
            Log.w(TAG, "clipboard write failed", e)
        }
    }

    private fun start(i: Intent): Boolean = try {
        appContext.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "assistant start refused", e)
        false
    } catch (e: RuntimeException) {
        Log.w(TAG, "assistant start failed", e)
        false
    }

    companion object {
        private const val TAG = "QL"

        /** Well-known AI apps. Claude Code has a documented claude://code/new?q= deep link. */
        val KNOWN: List<Assistant> = listOf(
            Assistant("claude", "Claude", "com.anthropic.claude"),
            Assistant("claude_code", "Claude Code", "com.anthropic.claude", "claude://code/new?q=%s"),
            Assistant("chatgpt", "ChatGPT", "com.openai.chatgpt"),
            Assistant("gemini", "Gemini", "com.google.android.apps.bard"),
            Assistant("perplexity", "Perplexity", "ai.perplexity.app.android"),
            Assistant("copilot", "Copilot", "com.microsoft.copilot"),
        )
    }
}
