package com.ahmedgeek.quicklaunch.web

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/** Opens web pages in the default browser, so a website never gets swallowed by its own app via app links. */
object Browser {
    @Volatile
    private var cached: String? = null

    fun defaultBrowser(context: Context): String? {
        cached?.let { return it.ifEmpty { null } }
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val pkg = try {
            context.packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        } catch (e: RuntimeException) {
            null
        }
        // "android" is the chooser: several browsers and none set as default.
        val result = if (pkg == null || pkg == "android") "" else pkg
        cached = result
        return result.ifEmpty { null }
    }

    /** Call when the default browser may have changed (package events). */
    fun invalidate() {
        cached = null
    }

    fun open(context: Context, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        defaultBrowser(context)?.let { intent.setPackage(it) }
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            try {
                context.startActivity(intent.setPackage(null))
                true
            } catch (e2: RuntimeException) {
                false
            }
        } catch (e: RuntimeException) {
            Log.w("QL", "open in browser failed", e)
            false
        }
    }
}
