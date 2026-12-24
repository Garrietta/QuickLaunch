package com.ahmedgeek.quicklaunch.shortcut

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Presses Send for you, once, right after Quick Launch hands text to an app: a prompt to an AI app,
 * or a message to Google Messages. Android gives other apps no way to send in someone else's chat,
 * so this is done the way an accessibility tool would, with narrow rules:
 *
 *  - It is idle until armed. Idle, it subscribes to no events and is told about no app.
 *  - Armed, it watches only the one app the text was handed to, for at most [ARMED_MS] (longer when a
 *    picture goes along, since apps wait for it to upload before Send works).
 *  - It presses only a button labelled Send/Submit, and only when that app's message box holds
 *    exactly the text Quick Launch handed over, so it never sends anything you didn't type.
 */
class AutoSendService : AccessibilityService() {
    private class Pending(val packageName: String, val text: String, val deadline: Long)

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Pending? = null

    private val attempt = Runnable { tryToSend() }
    private val expire = Runnable {
        if (pending != null) Log.i(TAG, "auto-send: gave up, no Send button with the text in place")
        disarm()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        idle()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val p = pending ?: return
        if (event?.packageName?.toString() != p.packageName) return
        handler.removeCallbacks(attempt)
        handler.postDelayed(attempt, 250)
    }

    /** Main thread. Watch [packageName] until its message box holds [text], then press Send. */
    fun arm(packageName: String, text: String, withPicture: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val patience = if (withPicture) ARMED_WITH_PICTURE_MS else ARMED_MS
        pending = Pending(packageName, clean, SystemClock.uptimeMillis() + patience)
        serviceInfo = (serviceInfo ?: AccessibilityServiceInfo()).apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            packageNames = arrayOf(packageName)
            notificationTimeout = 120
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        handler.removeCallbacks(expire)
        handler.postDelayed(expire, patience)
        handler.postDelayed(attempt, 900)
    }

    private fun disarm() {
        pending = null
        handler.removeCallbacks(attempt)
        handler.removeCallbacks(expire)
        idle()
    }

    private fun idle() {
        serviceInfo = (serviceInfo ?: AccessibilityServiceInfo()).apply {
            eventTypes = 0
            packageNames = arrayOf(packageName) // our own: nothing else is reported while idle
            notificationTimeout = 0
        }
    }

    private fun tryToSend() {
        val p = pending ?: return
        if (SystemClock.uptimeMillis() > p.deadline) {
            disarm()
            return
        }
        val root = rootFor(p.packageName)
        if (root == null) {
            handler.postDelayed(attempt, 500)
            return
        }
        val nodes = ArrayList<AccessibilityNodeInfo>(64)
        collect(root, nodes, 0)
        val target = squash(p.text)
        val editor = nodes.firstOrNull { it.isEditable && squash(it.text?.toString().orEmpty()) == target }
        if (editor == null) {
            handler.postDelayed(attempt, 500)
            return
        }
        val editorBox = Rect().also { editor.getBoundsInScreen(it) }
        val send = nodes
            .filter { it.isEnabled && it.isVisibleToUser && isSendButton(it) }
            .minByOrNull { distance(Rect().also { r -> it.getBoundsInScreen(r) }, editorBox) }
        if (send == null) {
            handler.postDelayed(attempt, 500)
            return
        }
        val clickable = clickableSelfOrParent(send)
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.i(TAG, "auto-send: pressed Send in ${p.packageName}")
            disarm()
        } else {
            handler.postDelayed(attempt, 500)
        }
    }

    private fun rootFor(pkg: String): AccessibilityNodeInfo? {
        rootInActiveWindow?.let { if (it.packageName?.toString() == pkg) return it }
        return try {
            windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == pkg }
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (depth > 40 || out.size > 1500) return
        out.add(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, out, depth + 1) }
    }

    private fun isSendButton(n: AccessibilityNodeInfo): Boolean {
        val label = listOfNotNull(n.contentDescription?.toString(), n.text?.toString(), n.viewIdResourceName?.substringAfterLast('/'))
            .joinToString(" ").lowercase()
        if (label.isEmpty() || n.isEditable) return false
        if (EXCLUDE.containsMatchIn(label)) return false
        return SEND.containsMatchIn(label)
    }

    private fun clickableSelfOrParent(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        var hops = 0
        while (cur != null && hops < 4) {
            if (cur.isClickable) return cur
            cur = cur.parent
            hops++
        }
        return null
    }

    private fun distance(a: Rect, b: Rect): Int {
        val dx = a.centerX() - b.centerX()
        val dy = a.centerY() - b.centerY()
        return dx * dx + dy * dy
    }

    companion object {
        private const val TAG = "QL"
        private const val ARMED_MS = 12_000L
        private const val ARMED_WITH_PICTURE_MS = 30_000L
        private val SEND = Regex("""(^|[^a-z])(send|submit)([^a-z]|$)|send_?button|send_message|btn_?send""")
        private val EXCLUDE = Regex("""feedback|voice|audio|record|gif|sticker|emoji|photo|image|camera|file|attach|location|schedule|later|money|payment""")

        /** The running service, when the user has turned it on. */
        @Volatile
        var instance: AutoSendService? = null
            private set

        /** Whitespace-insensitive comparison, since apps may reflow or trim what was shared. */
        fun squash(s: String): String = s.filterNot { it.isWhitespace() }

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            val me = ComponentName(context, AutoSendService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        /** Arms the service if it is running; returns whether it will try. */
        fun armIfOn(packageName: String, text: String, withPicture: Boolean = false): Boolean {
            val s = instance ?: return false
            s.arm(packageName, text, withPicture)
            return true
        }
    }
}
