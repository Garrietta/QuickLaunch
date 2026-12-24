package com.ahmedgeek.quicklaunch.finder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.ahmedgeek.quicklaunch.EntryActivity
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.VoiceActivity
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Samsung's Finder button on the Home screen, or its bar with a microphone, opens Quick Launch.
 *
 * There is no setting for that, and nothing to intercept either: One UI Home draws the button itself, and a tap
 * only turns the Home screen into its Finder screen, without starting an app. So the tap is taken before Home
 * gets it. While the button is showing, an invisible one of ours lies exactly over it ([ButtonCover]).
 *
 *  - Android tells the service when windows come and go, and while One UI Home is in front also when something in
 *    it changes. Each time it looks where the button is now, if anywhere ([FinderButton]).
 *  - What wasn't meant for the button goes on to the Home screen: swipes that begin on it, and a tap when the button
 *    turns out to be gone. Holding the button opens Samsung's Finder. The microphone listens for Quick Launch.
 *  - If Finder opens anyway, because a tap came before the cover was back in place, it is closed again and
 *    Quick Launch opens.
 */
class FinderService : AccessibilityService(), ButtonCover.Listener {
    /** What was on the screen when the service last looked. */
    private enum class Sight {
        /** Something other than the Home screen. */
        AWAY,

        /** The Home screen without the button, or with something over it: the app list, a folder, the recent apps. */
        HOME,
        BUTTON,

        /** Samsung's Finder. */
        FINDER,
    }

    private class Look(val sight: Sight, val button: FinderButton.Found? = null, val keyboard: Boolean = false)

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("ql-finder").apply { start() }

    /** For everything that asks One UI Home something and has to wait for the answer. */
    private val work = Handler(thread.looper)
    private lateinit var finder: FinderButton
    private lateinit var cover: ButtonCover
    private lateinit var app: QuickLaunchApp

    private var last = Look(Sight.AWAY)

    /** When the button was last seen, and where; that is forgotten when the screen changes shape. */
    private var seenAt = 0L
    private var spot: FinderButton.Found? = null

    /**
     * Android's list of windows is up to half a second behind. Until these times something quicker counts more:
     * that Home has just come back, or that another app has just opened over it.
     */
    private var backUntil = 0L
    private var goneUntil = 0L

    /** The panel is open. It is underneath the cover, so the cover has to go. */
    private var panelUp = false

    /** A touch is on its way through to the Home screen. */
    private var passing = false

    /** A tap that waits to hear whether the button is still there. */
    private var tap: PointF? = null
    private var lookedSinceTouch = false

    /** The user held the button: Samsung's Finder is welcome until it closes. */
    private var finderWanted = false

    /** Samsung's button was tapped itself, at this time. */
    private var tappedAt = 0L

    /** Finder is being closed: until when that is worth trying, and when it was last told to. 0 when it isn't. */
    private var closeUntil = 0L
    private var closeAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        app = QuickLaunchApp.get(this)
        finder = FinderButton(this)
        cover = ButtonCover(this, this)
        app.overlay.onShowing = { up ->
            panelUp = up
            if (up) cover.hide() else look(0)
        }
        panelUp = app.overlay.isShowing
        listen(closely = false)
        instance = this
        look(0)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            app.overlay.onShowing = null
        }
        if (::cover.isInitialized) cover.remove()
        main.removeCallbacksAndMessages(null)
        thread.quit()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private var closely: Boolean? = null

    /** Changes within windows are only of interest, and only asked for, while One UI Home is in front. */
    private fun listen(closely: Boolean) {
        if (closely == this.closely) return
        val info = serviceInfo ?: return
        this.closely = closely
        info.eventTypes = AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (closely) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_CLICKED else 0)
        info.notificationTimeout = 0
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || instance !== this) return
        val from = event.packageName?.toString()
        val fromHome = from == FinderButton.HOME
        // The clock in the status bar, a widget that counts seconds.
        if (!fromHome && event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> look(30)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val now = SystemClock.uptimeMillis()
                if (fromHome) {
                    goneUntil = 0
                    // The button is most likely where it was: cover it first and make sure afterwards.
                    if (last.sight == Sight.AWAY && !panelUp && !passing) {
                        backUntil = now + BEHIND_MS
                        spot?.let { layCover(it) }
                    }
                } else if (from != packageName && from != SYSTEM_UI && event.contentChangeTypes == 0 && !passing) {
                    backUntil = 0
                    goneUntil = now + BEHIND_MS
                    cover.hide()
                }
                look(0)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> look(90)
            AccessibilityEvent.TYPE_VIEW_CLICKED -> if (fromHome) {
                val at = spot?.own
                val clicked = @Suppress("DEPRECATION") AccessibilityEvent.obtain(event)
                work.post {
                    val r = clicked.source?.let { n -> Rect().also { n.getBoundsInScreen(it) } }
                    // An app in the list may well be where the button was; only the button is just as large.
                    val same = r != null && at != null && abs(r.left - at.left) + abs(r.top - at.top) + abs(r.right - at.right) + abs(r.bottom - at.bottom) < 40
                    if (same || clicked.text.any { finder.isName(it) }) main.post { tappedAt = SystemClock.uptimeMillis() }
                }
            }
        }
        // Not every change is announced, animations least of all: look once more when it has gone quiet.
        main.removeCallbacks(quiet)
        main.postDelayed(quiet, 400)
    }

    private val quiet = Runnable { look(0, thoroughly = true) }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (instance !== this) return
        spot = null // folded, unfolded or turned
        cover.hide()
        look(150)
    }

    // ---- Looking -------------------------------------------------------------------------------

    @Volatile
    private var due = Long.MAX_VALUE

    private val thoroughly = AtomicBoolean()

    /** Something lies over the button. Only used by the looks themselves. */
    private var buried = false

    /**
     * Look at the screen in [delay] ms, unless that is going to happen sooner anyway. [thoroughly] also finds out
     * whether something lies over the button, which takes One UI Home longer to answer.
     */
    private fun look(delay: Long, thoroughly: Boolean = false) {
        if (thoroughly) this.thoroughly.set(true)
        val at = SystemClock.uptimeMillis() + delay
        if (at >= due) return
        due = at
        work.removeCallbacks(looking)
        work.postAtTime(looking, at)
    }

    private val looking = Runnable {
        due = Long.MAX_VALUE // whatever happens from here on calls for another look
        val l = try {
            lookNow()
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "finder: couldn't look", e)
            Look(Sight.AWAY)
        }
        main.post { if (instance === this) take(l) }
    }

    private fun lookNow(): Look {
        val above = ArrayList<AccessibilityWindowInfo>()
        val all = windows.sortedByDescending { it.layer }
        val keyboard = all.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        val thoroughly = thoroughly.getAndSet(false)
        var home: Look? = null
        for (w in all) {
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                val root = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) w.getRoot(0) else w.root
                when (root?.packageName?.toString()) {
                    // In case One UI Home has more than one window: any of them may be the one with the button.
                    FinderButton.HOME -> lookAtHome(root, above, keyboard, thoroughly).let { if (it.sight == Sight.HOME) home = home ?: it else return it }
                    FinderButton.FINDER_APP -> return Look(Sight.FINDER, keyboard = keyboard)
                }
            }
            above.add(w)
        }
        return home ?: Look(Sight.AWAY)
    }

    private fun lookAtHome(root: AccessibilityNodeInfo, above: List<AccessibilityWindowInfo>, keyboard: Boolean, thoroughly: Boolean): Look {
        val button = finder.find(root, thoroughly)
        if (button == null) {
            if (finder.isFinderOpen(root)) return Look(Sight.FINDER, keyboard = keyboard)
            note(root)
            finder.tryAgainIn.let { if (it > 0) main.post { look(it, thoroughly) } }
            return Look(Sight.HOME)
        }
        found = "$FOUND at ${button.place.toShortString()}" + (button.mic?.let { ", microphone at ${it.toShortString()}" } ?: "")
        if (thoroughly || buried) buried = !finder.isOnTop(root, button)
        if (buried) return Look(Sight.HOME, button)
        // The notification shade, a pop-up window: then a touch there isn't for the Home screen.
        return if (above.any { covers(it, button.place) }) Look(Sight.AWAY) else Look(Sight.BUTTON, button)
    }

    private fun covers(w: AccessibilityWindowInfo, r: Rect): Boolean {
        val b = Rect().also { w.getBoundsInScreen(it) }
        if (!Rect.intersects(b, r)) return false
        if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && r.contains(b.centerX(), b.centerY())) return false // our own
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        // Only as far as it takes touches: some windows span the screen for a small thing at its edge.
        val touchable = Region().also { w.getRegionInScreen(it) }
        return touchable.op(r, Region.Op.INTERSECT)
    }

    /** What is on the screen now, and what follows from it. */
    private fun take(l: Look) {
        val before = last
        last = l
        if (l.sight != before.sight || l.button?.place != before.button?.place) {
            debug("${l.sight} ${l.button?.place?.toShortString() ?: ""}")
            look(200) // things are moving
        }
        listen(closely = l.sight != Sight.AWAY)
        val now = SystemClock.uptimeMillis()
        l.button?.let { spot = it }
        when {
            l.sight == Sight.BUTTON && now < goneUntil -> look(100)
            l.sight == Sight.BUTTON -> {
                seenAt = now
                if (!panelUp && !passing) layCover(l.button!!)
            }
            l.sight == Sight.AWAY && now < backUntil -> look(100)
            else -> cover.hide()
        }
        when {
            panelUp && closeUntil > 0 -> stopClosing() // somebody was quicker
            l.sight == Sight.FINDER -> onFinder(now, l.keyboard)
            closeUntil > 0 -> onFinderGone(now)
            before.sight == Sight.FINDER -> finderWanted = false
        }
        lookedSinceTouch = true
        tap?.let { decide(it) }
    }

    private fun debug(what: String) {
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, "finder: $what")
    }

    private fun layCover(b: FinderButton.Found) {
        if (app.testInt("test_cover", 1) != 0) cover.show(b.place, b.mic)
    }

    // ---- The cover is touched ------------------------------------------------------------------

    override fun onTouched() {
        lookedSinceTouch = false
        look(0, thoroughly = true)
    }

    override fun onTap(at: PointF) {
        if (lookedSinceTouch) {
            decide(at)
        } else {
            tap = at
            main.postDelayed(late, 120)
        }
    }

    private val late = Runnable {
        if (tap != null) {
            debug("a tap, and no answer yet")
            open()
        }
    }

    private fun decide(at: PointF) {
        tap = null
        main.removeCallbacks(late)
        val now = SystemClock.uptimeMillis()
        val there = last.sight == Sight.BUTTON && now >= goneUntil || last.sight == Sight.AWAY && now < backUntil
        val onMic = there && spot?.mic?.contains(at.x.toInt(), at.y.toInt()) == true
        debug("a tap on ${last.sight}, ${if (onMic) "listening" else if (there) "opening" else "handed on"}")
        when {
            onMic && VoiceActivity.isPossible(app) -> {
                cover.release()
                cover.hide()
                if (!VoiceActivity.open(app)) open()
            }
            onMic -> { // Samsung may have a way to listen that others haven't
                wantFinder()
                passOn(listOf(at), 40)
            }
            there -> open()
            else -> passOn(listOf(at), 40)
        }
    }

    override fun onHold() {
        val button = last.button
        wantFinder()
        cover.hide()
        work.post { (button ?: lookNow().button)?.node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
    }

    private fun wantFinder() {
        finderWanted = true
        main.postDelayed({ if (last.sight != Sight.FINDER) finderWanted = false }, 3_000)
    }

    override fun onMoving() {
        movingAt = SystemClock.uptimeMillis()
        passing = true
        cover.letThrough() // so that nothing is in the way any more when the finger lifts
    }

    // Quickly: Android accepts no touches from elsewhere while the finger is down, so all of this comes late already.
    override fun onSwipe(path: List<PointF>, ms: Long) = passOn(path, ms.coerceIn(40, 150))

    private var movingAt = 0L

    /** Does over again, on the Home screen itself, what the finger did on the cover. */
    private fun passOn(path: List<PointF>, ms: Long, attempt: Int = 1) {
        val ready = passing && attempt == 1 && SystemClock.uptimeMillis() - movingAt > 50
        passing = true
        cover.letThrough()
        val line = Path()
        line.moveTo(path[0].x.coerceAtLeast(0f), path[0].y.coerceAtLeast(0f))
        for (i in 1 until path.size) line.lineTo(path[i].x.coerceAtLeast(0f), path[i].y.coerceAtLeast(0f))
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(line, 0, ms)).build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) = if (cover.wasInTheWay && attempt < 4) passOn(path, ms, attempt + 1) else passed()
            override fun onCancelled(g: GestureDescription?) = passed()
        }
        // The window manager needs a moment to make the cover let things through, and a busy phone a longer one.
        main.postDelayed({ if (!dispatchGesture(gesture, callback, main)) passed() }, if (ready) 0 else 50L * attempt)
        main.removeCallbacks(passedLate)
        main.postDelayed(passedLate, 2_000)
    }

    /** In case Android never says how it went. */
    private val passedLate = Runnable { passed() }

    override fun onCancelled() = passed()

    private fun passed() {
        main.removeCallbacks(passedLate)
        passing = false
        cover.release()
        cover.hide()
        look(0)
    }

    private fun open() {
        tap = null
        main.removeCallbacks(late)
        cover.release()
        cover.hide()
        app.screen.clear() // whatever the assistant saw last belongs to another time
        if (app.overlay.canShow()) app.overlay.show { shown -> if (!shown) EntryActivity.openActivityHost(app) }
        else EntryActivity.openActivityHost(app)
    }

    // ---- Finder opened after all ---------------------------------------------------------------

    private fun onFinder(now: Long, keyboard: Boolean) {
        if (finderWanted || panelUp) return
        if (closeUntil == 0L) {
            // From the button, not from the search box in the app list: that one takes longer to get to.
            if (now - tappedAt > 2_000 && now - seenAt > 700) return
            closeUntil = now + 2_500
            closeAt = 0
        }
        if (now > closeUntil) return stopClosing() // it won't go away: leave it be
        // Back puts a keyboard away first, and only then Finder. Either takes a moment to show.
        val wait = closeAt + 260 - now
        if (wait <= 0) {
            closeAt = now
            debug("Finder is open${if (keyboard) " with a keyboard" else ""}, closing it")
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
        look(60)
    }

    private fun onFinderGone(now: Long) {
        if (last.sight == Sight.AWAY) { // its keyboard is still going down over the button, or it is some other app by now
            if (now > closeUntil) stopClosing() else look(60)
            return
        }
        stopClosing()
        Log.i(QuickLaunchApp.TAG, "finder: closed Samsung's and opened Quick Launch")
        open()
    }

    private fun stopClosing() {
        closeUntil = 0
        tappedAt = 0
    }

    // ---- For the settings ----------------------------------------------------------------------

    private var notedAt = 0L

    private fun note(root: AccessibilityNodeInfo) {
        val now = SystemClock.uptimeMillis()
        if (found?.startsWith(FOUND) == true || now - notedAt < 5_000) return
        notedAt = now
        found = "Not found. What is there:\n" + finder.describe(root)
    }

    companion object {
        private const val BEHIND_MS = 500L
        private const val SYSTEM_UI = "com.android.systemui"
        private const val FOUND = "Found"

        /** The running service, when the user has turned it on. */
        @Volatile
        var instance: FinderService? = null
            private set

        /** What the last search for the button came to; null before the first. */
        @Volatile
        private var found: String? = null

        val hasFoundButton: Boolean get() = found?.startsWith(FOUND) == true

        fun report(context: Context): String {
            val home = try {
                context.packageManager.getPackageInfo(FinderButton.HOME, 0).versionName
            } catch (e: Exception) {
                "not there"
            }
            return "One UI Home $home, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}\n" +
                "Service: ${if (instance != null) "running" else if (isEnabled(context)) "on, but not running" else "off"}\n" +
                "Button: ${found ?: "not looked for yet. Go to the Home screen once"}"
        }

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            val me = ComponentName(context, FinderService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
