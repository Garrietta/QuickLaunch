package com.ahmedgeek.quicklaunch.notify

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.search.Match

/** A button on a notification. [inputs] is set when it takes typed text: that is how replying works. */
class NotifAction(val title: String, val intent: PendingIntent, val inputs: Array<RemoteInput>?)

/** One notification, flattened to what search needs. Removed ones are kept for a while too. */
class NotifRecord(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val time: Long,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
    actions: List<NotifAction> = emptyList(),
) {
    /** Its text-reply action, if it has one. */
    val reply: NotifAction? = actions.firstOrNull { a -> a.inputs?.any { it.allowFreeFormInput } == true }

    /** Its other buttons: Mark as read, Archive and so on. */
    val buttons: List<NotifAction> = actions.filter { it.inputs.isNullOrEmpty() }.take(3)

    @Volatile
    var removed = false
    val match = Match.Target("$title $text")
}

/**
 * Recent notifications, fed by [NotificationListener] while notification access is granted.
 * Lives in the app process (the listener runs there too), so the panel reads it directly.
 */
class NotificationStore(private val app: Context) {
    private val lock = Any()
    private val records = LinkedHashMap<String, NotifRecord>()

    @Volatile
    var listener: NotificationListener? = null

    /** Main thread: called after any change, so an open panel can refresh. */
    var onChanged: (() -> Unit)? = null

    fun permitted(): Boolean {
        val flat = Settings.Secure.getString(app.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(app, NotificationListener::class.java)
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Newest first; active ones before removed ones of the same age bracket. */
    fun snapshot(): List<NotifRecord> = synchronized(lock) {
        prune()
        records.values.sortedByDescending { it.time }
    }

    fun forPackage(pkg: String, max: Int): List<NotifRecord> = snapshot().filter { it.packageName == pkg }.take(max)

    fun search(normalizedQuery: String, max: Int, exclude: Set<String>): List<NotifRecord> {
        val q = normalizedQuery.trim()
        if (q.length < 2) return emptyList()
        val scored = ArrayList<Pair<Int, NotifRecord>>()
        for (r in snapshot()) {
            if (r.key in exclude) continue
            var s = Match.score(r.match, q)
            if (s == Match.NONE && Match.allTokens(r.match, q)) s = Match.SUBSTRING
            if (s == Match.NONE) continue
            if (r.removed) s -= 300
            scored.add(s to r)
        }
        scored.sortWith(compareByDescending<Pair<Int, NotifRecord>> { it.first }.thenByDescending { it.second.time })
        return scored.take(max).map { it.second }
    }

    internal fun posted(sbn: StatusBarNotification) {
        val r = toRecord(sbn) ?: return
        synchronized(lock) {
            records.remove(r.key)
            records[r.key] = r
            prune()
        }
        changed()
    }

    internal fun removed(sbn: StatusBarNotification) {
        synchronized(lock) { records[sbn.key]?.removed = true }
        changed()
    }

    internal fun seed(all: Array<StatusBarNotification>) {
        synchronized(lock) {
            for (r in records.values) r.removed = true
            for (sbn in all) toRecord(sbn)?.let { records.remove(it.key); records[it.key] = it }
            prune()
        }
        changed()
    }

    private fun changed() {
        Bg.main.post { onChanged?.invoke() }
    }

    /** Drop removed notifications after a few hours and keep the store small. */
    private fun prune() {
        val cutoff = System.currentTimeMillis() - REMOVED_TTL_MS
        val it = records.values.iterator()
        while (it.hasNext()) {
            val r = it.next()
            if (r.removed && r.time < cutoff) it.remove()
        }
        while (records.size > MAX) {
            val oldest = records.values.minByOrNull { it.time } ?: break
            records.remove(oldest.key)
        }
    }

    private fun toRecord(sbn: StatusBarNotification): NotifRecord? {
        if (sbn.packageName == app.packageName) return null
        val n = sbn.notification ?: return null
        if (sbn.isOngoing || (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val extras = n.extras ?: Bundle.EMPTY
        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim()?.replace('\n', ' ').orEmpty()
        if (title.isEmpty() && text.isEmpty()) return null
        val time = if (n.`when` > 0) n.`when` else sbn.postTime
        val actions = n.actions.orEmpty().mapNotNull { a ->
            val label = a.title?.toString()?.trim()
            val intent = a.actionIntent
            if (label.isNullOrEmpty() || intent == null) null else NotifAction(label, intent, a.remoteInputs)
        }
        return NotifRecord(
            sbn.key, sbn.packageName, title, text.take(300), time, n.contentIntent,
            (n.flags and Notification.FLAG_AUTO_CANCEL) != 0, actions,
        )
    }

    /** Send [text] as the answer, straight from the notification: the app itself never opens. */
    fun reply(r: NotifRecord, text: String): Boolean {
        val a = r.reply ?: return false
        val inputs = a.inputs ?: return false
        if (text.isBlank()) return false
        val results = Bundle()
        for (i in inputs) if (i.allowFreeFormInput) results.putCharSequence(i.resultKey, text)
        val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(inputs, fill, results)
        return send(a.intent, fill)
    }

    fun press(a: NotifAction): Boolean = send(a.intent, null)

    private fun send(intent: PendingIntent, fill: Intent?): Boolean = try {
        intent.send(app, 0, fill, null, null, null, backgroundStartOptions())
        true
    } catch (e: PendingIntent.CanceledException) {
        Log.i(TAG, "notification action is gone")
        false
    } catch (e: RuntimeException) {
        Log.w(TAG, "notification action failed", e)
        false
    }

    /**
     * Opens what tapping the notification would open. Our overlay is a visible window, which is what
     * lets the PendingIntent start an activity from here; on Android 14+ that has to be passed on explicitly.
     */
    fun open(r: NotifRecord): Boolean {
        val pi = r.contentIntent
        if (pi != null) {
            try {
                pi.send(app, 0, null, null, null, null, backgroundStartOptions())
                if (r.autoCancel && !r.removed) listener?.dismiss(r.key)
                return true
            } catch (e: PendingIntent.CanceledException) {
                Log.i(TAG, "notification intent gone, opening the app instead")
            } catch (e: RuntimeException) {
                Log.w(TAG, "notification open failed", e)
            }
        }
        val launch = app.packageManager.getLaunchIntentForPackage(r.packageName) ?: return false
        return try {
            app.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    @Suppress("DEPRECATION") // ALLOW_ALWAYS replaces it on API 36, with the same meaning for a visible sender.
    private fun backgroundStartOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            .toBundle()
    }

    fun dismiss(r: NotifRecord) {
        listener?.dismiss(r.key)
        synchronized(lock) { records.remove(r.key) }
        changed()
    }

    private companion object {
        const val TAG = "QL"
        const val MAX = 150
        const val REMOVED_TTL_MS = 6L * 60 * 60 * 1000
    }
}

/** Bound by the system while notification access is on. Only mirrors notifications into [NotificationStore]. */
class NotificationListener : NotificationListenerService() {
    private val store: NotificationStore get() = QuickLaunchApp.get(this).notifications

    override fun onListenerConnected() {
        store.listener = this
        try {
            store.seed(activeNotifications ?: emptyArray())
        } catch (e: RuntimeException) {
            Log.w("QL", "seed notifications failed", e)
        }
    }

    override fun onListenerDisconnected() {
        if (store.listener === this) store.listener = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn?.let { store.posted(it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let { store.removed(it) }
    }

    fun dismiss(key: String) {
        try {
            cancelNotification(key)
        } catch (e: RuntimeException) {
            Log.w("QL", "cancel notification failed", e)
        }
    }
}
