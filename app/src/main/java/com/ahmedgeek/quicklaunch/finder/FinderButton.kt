package com.ahmedgeek.quicklaunch.finder

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

/**
 * Finds Samsung's Finder among the views of One UI Home: a small button next to Google's search box, or, with
 * Google's turned off, a bar across the screen with a microphone at its end. It goes by what the button is called,
 * in the words of One UI Home itself, since its place, size and names in the code change between versions, with
 * the grid and with the side of the fold.
 *
 * Every call here waits for an answer from One UI Home, so none of them belongs on the main thread.
 */
class FinderButton(private val context: Context) {
    /** Finder's button or bar, where it is on the screen now. */
    class Found(
        /** What opens Finder when it is pressed. */
        val node: AccessibilityNodeInfo,
        /** Where that is. */
        val own: Rect,
        /** All of it: with a microphone that sits next to it rather than in it. */
        val place: Rect,
        /** The end of it that belongs to the microphone, if there is one. */
        val mic: Rect?,
    ) {
        /** What it says about itself, for recognizing it by. */
        internal val kind = node.className?.toString()
        internal val description = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
    }

    private class Parts(val button: AccessibilityNodeInfo, val mic: AccessibilityNodeInfo?) {
        fun refresh() = button.refresh() && mic?.refresh() != false

        fun found(): Found {
            val own = boundsOf(button)
            val m = mic?.takeIf { it.isVisibleToUser }?.let { boundsOf(it) } ?: return Found(button, own, own, null)
            val all = Rect(own).apply { union(m) }
            val end = if (m.centerX() > all.centerX()) Rect(m.left, all.top, all.right, all.bottom) else Rect(all.left, all.top, m.right, all.bottom)
            return Found(button, own, all, end)
        }
    }

    private val density = context.resources.displayMetrics.density

    /** "Finder" in the phone's language. */
    private val names: List<String> by lazy { listOf("Finder") + ownWords("finder_on_indicator", "search_app_name", "tooltip_finder") }

    private val voice: List<String> by lazy { ownWords("search_tts_voice_search", "voice_search_button", "voice_search") }

    /** What One UI Home calls these things. */
    private fun ownWords(vararg keys: String): List<String> = try {
        val res = context.packageManager.getResourcesForApplication(HOME)
        keys.mapNotNull { k ->
            res.getIdentifier(k, "string", HOME).takeIf { it != 0 }?.let { res.getString(it).trim() }?.takeIf { it.isNotEmpty() }
        }.distinct()
    } catch (e: PackageManager.NameNotFoundException) {
        emptyList() // not a Galaxy phone
    } catch (e: Resources.NotFoundException) {
        emptyList()
    }

    /** As found the last time. Asking whether it's still there is much quicker than searching. */
    private var known: Parts? = null

    /** It only turned up by going through everything, so that is the way to find it again. */
    private var hardToFind = true
    private var walkedAt = 0L

    /** A search was cut short because the last one was only just now: worth trying again after this many ms. */
    var tryAgainIn = 0L
        private set

    /**
     * The button, if it is on the screen in the window [root] belongs to. When it doesn't turn up the usual way
     * there could be another kind of it by now; [thoroughly] looks for that as well.
     */
    fun find(root: AccessibilityNodeInfo, thoroughly: Boolean): Found? {
        tryAgainIn = 0
        val before = known?.takeIf { it.refresh() }
        if (before != null && fits(before.button)) return before.found()
        var parts = byId(root) ?: byName(root)
        if (parts != null) hardToFind = false
        else if (thoroughly || hardToFind && before == null) parts = byWalking(root)?.also { hardToFind = true }
        known = parts ?: before // out of sight for now, but still the same view
        return parts?.found()
    }

    /**
     * Whether a touch on the button would land on it. One UI Home may well keep the Home screen as it is behind an
     * open app list, and then the button counts as visible although something else lies over it.
     */
    fun isOnTop(root: AccessibilityNodeInfo, button: Found): Boolean =
        topmost(root, button.own.centerX(), button.own.centerY(), 0) == button.node

    /** What reacts to a touch at this place, going by what is drawn last. */
    private fun topmost(n: AccessibilityNodeInfo, x: Int, y: Int, depth: Int): AccessibilityNodeInfo? {
        if (depth > 40 || !n.isVisibleToUser || !boundsOf(n).contains(x, y)) return null
        val inside = childrenOf(n).sortedByDescending { it.drawingOrder }
        for (c in inside) topmost(c, x, y, depth + 1)?.let { return it }
        return n.takeIf { it.isClickable }
    }

    /**
     * Whether the report of a tap, [tapped], is about [b], going by what it says; null if that doesn't settle it. This
     * saves asking One UI Home, which is busy opening Finder by then.
     */
    fun isAbout(tapped: AccessibilityEvent, b: Found): Boolean? {
        if (b.kind == null || tapped.className?.toString() != b.kind) return false
        val description = tapped.contentDescription?.toString()
        return if (tapped.text.any { isName(it) } || isName(description) || b.description != null && description == b.description) true else null
    }

    /** Whether [n] is [b]: the same view, or, if One UI Home has made it anew, one in the same place and just as large. */
    fun isSame(n: AccessibilityNodeInfo, b: Found): Boolean {
        if (n == b.node) return true
        val r = boundsOf(n)
        return abs(r.left - b.own.left) + abs(r.top - b.own.top) + abs(r.right - b.own.right) + abs(r.bottom - b.own.bottom) < dp(15)
    }

    private fun byId(root: AccessibilityNodeInfo): Parts? =
        root.findAccessibilityNodeInfosByViewId("$HOME:id/finderContainer").orEmpty().firstOrNull { fits(it) }
            ?.let { Parts(it, microphone(it, others(it).orEmpty())) }

    private fun byName(root: AccessibilityNodeInfo): Parts? {
        for (name in names) {
            for (n in root.findAccessibilityNodeInfosByText(name).orEmpty()) if (isNamed(n)) buttonAround(n)?.let { return it }
        }
        return null
    }

    /** Views that draw their own content don't answer to a search by name. Slow, so not more often than needed. */
    private fun byWalking(root: AccessibilityNodeInfo): Parts? {
        val now = SystemClock.uptimeMillis()
        val wait = walkedAt + (if (hardToFind) 600 else 3_000) - now
        if (wait > 0) {
            tryAgainIn = wait
            return null
        }
        walkedAt = now
        var found: Parts? = null
        visit(root, 700) { n ->
            if (found == null && isNamed(n)) found = buttonAround(n)
            found == null
        }
        return found
    }

    /**
     * What reacts to a tap on [label]: itself, or the shape it sits in with its icon and perhaps a microphone, but
     * nothing with more in it, and nothing in a line with a switch: that would be a setting called Finder.
     */
    private fun buttonAround(label: AccessibilityNodeInfo): Parts? {
        var button: AccessibilityNodeInfo? = null
        var mic: AccessibilityNodeInfo? = null
        var alone = true // so far nothing but Finder in here
        var n: AccessibilityNodeInfo? = label
        repeat(8) {
            val c = n?.takeIf { fits(it) } ?: return button?.let { Parts(it, mic) }
            if (isSetting(c)) return null
            val others = if (alone && (isNamed(c) || !says(c))) others(c) else null
            if (others == null) {
                alone = false
            } else {
                if (c.isClickable && mic == null) button = c
                if (mic == null) mic = button?.let { microphone(it, others) }
            }
            n = c.parent
        }
        return button?.let { Parts(it, mic) }
    }

    /**
     * What there is in [n] besides the name: small things such as a microphone, or the magnifier if it has a
     * description. Null when it is more than that, like Google's box next to Finder's.
     */
    private fun others(n: AccessibilityNodeInfo, depth: Int = 0): List<AccessibilityNodeInfo>? {
        if (depth > 8) return null
        val out = ArrayList<AccessibilityNodeInfo>()
        for (c in childrenOf(n)) {
            if (!c.isVisibleToUser) continue
            if (!isNamed(c)) {
                val small = c.text.isNullOrBlank() && boundsOf(c).width() <= dp(64)
                if (small && (c.isClickable || says(c))) {
                    out.add(c)
                    continue
                }
                if (says(c) || c.isClickable && !holdsTheName(c)) return null
            }
            out.addAll(others(c, depth + 1) ?: return null)
        }
        return out
    }

    /** The microphone among [small] things: at the far end of the bar, where the magnifier isn't. */
    private fun microphone(button: AccessibilityNodeInfo, small: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val own = boundsOf(button)
        val toTheLeft = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val atTheEnd = small.filter { m ->
            val all = Rect(own).apply { union(boundsOf(m)) }
            val at = (boundsOf(m).centerX() - all.left).toFloat() / maxOf(1, all.width())
            if (toTheLeft) at < 0.25f else at > 0.75f
        }
        return atTheEnd.singleOrNull() ?: atTheEnd.firstOrNull { m ->
            val id = m.viewIdResourceName?.substringAfterLast('/').orEmpty()
            id.contains("voice", ignoreCase = true) || id.contains("mic", ignoreCase = true) || voice.any { it.equals(m.contentDescription?.trim()?.toString(), ignoreCase = true) }
        }
    }

    private fun isSetting(n: AccessibilityNodeInfo): Boolean {
        var it = false
        visit(n, 40) { c ->
            if (c.isCheckable || c.isEditable) it = true
            !it
        }
        return it
    }

    private fun holdsTheName(n: AccessibilityNodeInfo): Boolean {
        var it = false
        visit(n, 40) { c ->
            if (isNamed(c)) it = true
            !it
        }
        return it
    }

    private fun says(n: AccessibilityNodeInfo) = !n.text.isNullOrBlank() || !n.contentDescription.isNullOrBlank()

    /** "Finder", or "Finder, Button" and the like. */
    private fun isName(s: CharSequence?): Boolean = s != null && s.trim().let { t ->
        names.any { name -> t.startsWith(name, ignoreCase = true) && (t.length == name.length || t[name.length] == ',' && t.length < name.length + 24) }
    }

    /** The same, and for something as wide as a bar it may also be part of a longer description. */
    private fun isNamed(n: AccessibilityNodeInfo): Boolean {
        if (isName(n.text) || isName(n.contentDescription)) return true
        val s = n.contentDescription?.trim() ?: return false
        if (names.none { s.length < it.length + 24 && Regex("(?<!\\p{L})" + Regex.escape(it) + "(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(s) }) return false
        return boundsOf(n).let { it.width() > it.height() * 2 && fits(n) }
    }

    /** Showing, and no taller than a button: an app icon with that name under it is not meant. */
    private fun fits(n: AccessibilityNodeInfo): Boolean {
        if (!n.isVisibleToUser) return false
        val r = boundsOf(n)
        return r.height() in dp(12)..dp(76) && r.width() >= dp(28)
    }

    private fun dp(v: Int) = (v * density).toInt()

    /** Whether Samsung's Finder is open in this window: then its search box is being typed in. */
    fun isFinderOpen(root: AccessibilityNodeInfo): Boolean =
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { it.isEditable && it.isVisibleToUser } == true

    /**
     * For finding out from afar why the button isn't recognized: the views in the lower part of the Home screen.
     * What they say is left out, unless it is one of the words a search bar would have.
     */
    fun describe(root: AccessibilityNodeInfo): String {
        val all = boundsOf(root)
        val harmless = names + voice + listOf("Google", "Search", "Voice")
        val out = StringBuilder()
        visit(root, 700) { n ->
            val r = boundsOf(n)
            if (r.centerY() > all.top + all.height() * 0.6 && r.height() in 1..dp(90) && out.length < 6000) {
                out.append(n.className?.toString()?.substringAfterLast('.') ?: "?")
                n.viewIdResourceName?.let { out.append(" #").append(it.substringAfterLast('/')) }
                out.append(' ').append(r.toShortString())
                if (n.isClickable) out.append(" tap")
                if (n.isCheckable) out.append(" switch")
                if (!n.isVisibleToUser) out.append(" hidden")
                val word = harmless.firstOrNull { w -> listOf(n.text, n.contentDescription).any { it?.contains(w, ignoreCase = true) == true } }
                if (word != null) out.append(" “").append(word).append('”') else if (says(n)) out.append(" says something")
                out.append('\n')
            }
            true
        }
        return out.toString().trim()
    }

    /** Goes through [n] and everything in it until [look] has seen enough and says false. */
    private fun visit(n: AccessibilityNodeInfo, max: Int, look: (AccessibilityNodeInfo) -> Boolean) {
        val open = ArrayDeque<AccessibilityNodeInfo>()
        open.add(n)
        var seen = 0
        while (open.isNotEmpty() && seen++ < max) {
            val c = open.removeFirst()
            if (!look(c)) return
            open.addAll(childrenOf(c))
        }
    }

    companion object {
        /** One UI Home. Since One UI 6 the Finder that opens from the Home screen is part of it, not an app. */
        const val HOME = "com.sec.android.app.launcher"

        /** The app it was before, and what a later version may well go back to. */
        const val FINDER_APP = "com.samsung.android.app.galaxyfinder"

        private fun boundsOf(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }

        private fun childrenOf(n: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = (0 until n.childCount).mapNotNull { n.getChild(it) }

        /** Whether One UI Home is what this phone goes home to. */
        fun isOffered(context: Context): Boolean {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            return try {
                context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == HOME
            } catch (e: RuntimeException) {
                false
            }
        }
    }
}
