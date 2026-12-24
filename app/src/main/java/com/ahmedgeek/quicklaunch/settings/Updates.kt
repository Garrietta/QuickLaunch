package com.ahmedgeek.quicklaunch.settings

import android.content.Context
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.web.MiniJson
import com.ahmedgeek.quicklaunch.web.Net

/** Looks for a newer build on this fork's GitHub releases. Only while the settings screen is open. */
class Updates(context: Context) {
    class Release(val version: String, val url: String, val notes: String)

    private val app = context.applicationContext

    val installed: String = try {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    /** Main thread. [onResult] runs on main: the newer release, null when up to date; [failed] when offline. */
    fun check(onResult: (release: Release?, failed: Boolean) -> Unit) {
        Bg.downloads.execute {
            val latest = Net.text("https://api.github.com/repos/$REPO/releases/latest", 6000)?.let { parse(it) }
            val newer = latest?.takeIf { build(it.version) > build(installed) }
            Bg.main.post { onResult(newer, latest == null) }
        }
    }

    private fun parse(body: String): Release? {
        val root = try {
            MiniJson.parse(body) as? Map<*, *>
        } catch (e: MiniJson.ParseException) {
            null
        } ?: return null
        val version = (root["name"] as? String)?.substringAfterLast(' ')?.trim() ?: return null
        val asset = (root["assets"] as? List<*>)?.firstNotNullOfOrNull { a ->
            ((a as? Map<*, *>)?.get("browser_download_url") as? String)?.takeIf { it.endsWith(".apk") }
        }
        return Release(version, asset ?: "https://github.com/$REPO/releases/latest", (root["body"] as? String).orEmpty())
    }

    companion object {
        const val REPO = "Garrietta/QuickLaunch"

        /** Versions are 2.1.<build number>; a local build has no number and is never out of date. */
        internal fun build(version: String): Int = version.substringBefore('-').substringAfterLast('.').toIntOrNull() ?: Int.MAX_VALUE
    }
}
