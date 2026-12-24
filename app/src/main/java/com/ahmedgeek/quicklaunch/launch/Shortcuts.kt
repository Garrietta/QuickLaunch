package com.ahmedgeek.quicklaunch.launch

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.index.AppIndex
import org.xmlpull.v1.XmlPullParser

/** One of an app's own shortcuts ("New chat", "Subscriptions"): what the home app shows on a long press. */
class AppShortcut(
    val packageName: String,
    val id: String,
    val label: String,
    /** From the system, when Quick Launch may read shortcuts; it then also starts them. */
    val info: ShortcutInfo?,
    /** Otherwise read from the app itself: what to start, and its icon in the app's resources. */
    val intents: Array<Intent>?,
    val iconRes: Int,
) {
    val key: String get() = "shortcut|$packageName|$id"
}

/**
 * App shortcuts, for the top result and the long-press menu.
 *
 * Android lets only the home app and the active digital assistant ask for shortcuts, so with Quick Launch
 * as the assistant this returns everything, including recent conversations. Without that, the fixed
 * shortcuts are read from the app's own manifest, keeping those another app is allowed to start.
 */
class Shortcuts(context: Context, private val index: AppIndex) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)

    /** By app key, and which of those were read since the panel last opened. Main thread only. */
    private val cache = HashMap<String, List<AppShortcut>>()
    private val fresh = HashSet<String>()

    /** Android hands out every app's shortcuts to the active assistant (and the home app). */
    fun hasAccess(): Boolean = try {
        launcherApps.hasShortcutHostPermission()
    } catch (e: RuntimeException) {
        false
    }

    /** Main thread. What is known now, or null when it hasn't been loaded yet. */
    fun peek(entry: AppEntry): List<AppShortcut>? = cache[entry.key]

    /** Main thread. Read [entry]'s shortcuts, once per opening; [onLoaded] runs on main if they are new or changed. */
    fun load(entry: AppEntry, onLoaded: () -> Unit) {
        if (entry.paused || !fresh.add(entry.key)) return
        Bg.icons.execute {
            val list = try {
                query(entry)
            } catch (e: RuntimeException) {
                Log.w(TAG, "shortcuts failed for ${entry.key}", e)
                emptyList()
            }
            Bg.main.post {
                val before = cache.put(entry.key, list).orEmpty()
                if (list.map { it.key to it.label } != before.map { it.key to it.label }) onLoaded()
            }
        }
    }

    /** Main thread. Recent conversations and the like change all the time: read them again next time. */
    fun expire() = fresh.clear()

    private fun query(entry: AppEntry): List<AppShortcut> {
        val fromSystem = if (hasAccess()) systemShortcuts(entry) else null
        return fromSystem ?: if (entry.isWork) emptyList() else manifestShortcuts(entry)
    }

    private fun systemShortcuts(entry: AppEntry): List<AppShortcut>? {
        val user = index.userHandle(entry.userSerial) ?: return null
        val q = LauncherApps.ShortcutQuery()
            .setPackage(entry.component.packageName)
            .setActivity(entry.component)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
        val found = try {
            launcherApps.getShortcuts(q, user)
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalStateException) {
            null
        } ?: return null
        return found.filter { it.isEnabled }
            .sortedWith(compareByDescending<ShortcutInfo> { it.isDeclaredInManifest }.thenBy { it.rank })
            .mapNotNull { s ->
                val label = (s.shortLabel ?: s.longLabel)?.toString()?.trim()
                if (label.isNullOrEmpty()) null else AppShortcut(s.`package`, s.id, label, s, null, 0)
            }
            .take(MAX)
    }

    /** The app's android.app.shortcuts resource, the way the system reads it. */
    private fun manifestShortcuts(entry: AppEntry): List<AppShortcut> {
        val pkg = entry.component.packageName
        val out = ArrayList<AppShortcut>()
        try {
            val activity = pm.getActivityInfo(entry.component, PackageManager.GET_META_DATA)
            val res = pm.getResourcesForApplication(pkg)
            val parser = activity.loadXmlMetaData(pm, "android.app.shortcuts") ?: return emptyList()
            parser.use {
                val attrs = Xml.asAttributeSet(parser)
                var id: String? = null
                var label = ""
                var icon = 0
                var enabled = true
                val intents = ArrayList<Intent>()
                var type = parser.next()
                while (type != XmlPullParser.END_DOCUMENT) {
                    if (type == XmlPullParser.START_TAG && parser.name == "shortcut") {
                        id = text(res, attrs, "shortcutId")
                        label = text(res, attrs, "shortcutShortLabel") ?: text(res, attrs, "shortcutLongLabel") ?: ""
                        icon = attrs.getAttributeResourceValue(ANDROID, "icon", 0)
                        enabled = bool(res, attrs, "enabled", true)
                        intents.clear()
                    } else if (type == XmlPullParser.START_TAG && parser.name == "intent" && id != null) {
                        intents.add(Intent.parseIntent(res, parser, attrs))
                    } else if (type == XmlPullParser.END_TAG && parser.name == "shortcut") {
                        val last = intents.lastOrNull()
                        if (id != null && enabled && label.isNotBlank() && last != null && startable(last)) {
                            // Only the last screen: the ones under it are often private to the app.
                            out.add(AppShortcut(pkg, id, label.trim(), null, arrayOf(last), icon))
                        }
                        id = null
                    }
                    type = parser.next()
                }
            }
        } catch (e: PackageManager.NameNotFoundException) {
            return emptyList()
        } catch (e: Exception) {
            Log.i(TAG, "unreadable shortcuts in $pkg: $e")
        }
        return out.take(MAX)
    }

    private fun startable(i: Intent): Boolean {
        val a = pm.resolveActivity(i, 0)?.activityInfo ?: return false
        return a.exported && a.permission == null
    }

    private fun text(res: Resources, attrs: android.util.AttributeSet, name: String): String? {
        val id = attrs.getAttributeResourceValue(ANDROID, name, 0)
        return if (id != 0) res.getString(id) else attrs.getAttributeValue(ANDROID, name)
    }

    private fun bool(res: Resources, attrs: android.util.AttributeSet, name: String, default: Boolean): Boolean {
        val id = attrs.getAttributeResourceValue(ANDROID, name, 0)
        return if (id != 0) res.getBoolean(id) else attrs.getAttributeBooleanValue(ANDROID, name, default)
    }

    /** Background thread. */
    fun icon(s: AppShortcut): Drawable? = try {
        when {
            s.info != null -> launcherApps.getShortcutIconDrawable(s.info, appContext.resources.displayMetrics.densityDpi)
            s.iconRes != 0 -> pm.getDrawable(s.packageName, s.iconRes, null)
            else -> null
        }
    } catch (e: RuntimeException) {
        null
    }

    fun start(s: AppShortcut): Boolean = try {
        if (s.info != null) {
            launcherApps.startShortcut(s.info, null, null)
        } else {
            val i = Intent(s.intents!!.last())
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            appContext.startActivity(i)
        }
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "shortcut ${s.key} failed", e)
        false
    }

    private companion object {
        const val TAG = "QL"
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val MAX = 5
    }
}
