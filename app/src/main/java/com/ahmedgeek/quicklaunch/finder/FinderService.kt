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
import com.ahmedgeek.quicklaunch.overlay.OverlayController
import java.util.concurrent.atomic.AtomicBoolean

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
 *  - A tap can still come before the cover is back in place: Android takes up to half a second to tell that something
 *    has gone from the screen. Then One UI Home reports the tap itself, or Finder is seen to open. Quick Launch opens
 *    at once, on top of it, and what is underneath is sent away ([slipped]).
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

    private class Look(val sight: Sight, val button: FinderButton.Found? = null, private val under: Boolean = false) {
        val at = SystemClock.uptimeMillis()

        /** One UI Home is on the screen, if only underneath something else. */
        val atHome get() = under || sight != Sight.AWAY

        /** And so is the button. */
        val shows get() = under || sight == Sight.BUTTON
    }

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("ql-finder").apply { start() }

    /** For everything that asks One UI Home something and has to wait for the answer. */
    private val work = Handler(thread.looper)
    private lateinit var finder: FinderButton
    private lateinit var cover: ButtonCover
    private lateinit var app: QuickLaunchApp

    private var last = Look(Sight.AWAY)

    /** The last look at the Home screen itself, whatever has been over it since. */
    private var home = Look(Sight.HOME)

    /** One UI Home was the last app to come to the front. Something may still be lying over it. */
    private var homeLast = false

    /** The button as it was last found. Where it was then is forgotten when the screen changes shape. */
    private var button: FinderButton.Found? = null

    @Volatile
    private var spot: FinderButton.Found? = null

    /** Up to this time the button has been on the screen, as far as anybody can tell. */
    private var seenAt = 0L

    /**
     * Android's list of windows is up to half a second behind. Until these times something quicker counts more:
     * that the Home screen has just come back, or that another app has just opened over it.
     */
    private var backUntil = 0L
    private var goneUntil = 0L

    /** The panel is open. It is underneath the cover, so the cover has to go. */
    @Volatile
    private var panelUp = false

    /** And it has the focus, and with it the keyboard. */
    private var inPlace = false

    /** And it was opened over the Home screen with the button on it. */
    private var overButton = false
    private var opening = false

    /** When the panel closed, and how Android calls its window, which it goes on listing for a while. */
    @Volatile
    private var closedAt = 0L

    @Volatile
    private var panelId = -1

    /** A touch is on its way through to the Home screen. */
    private var passing = false

    /** A tap that waits to hear whether the button is still there. */
    private var tap: PointF? = null
    private var lookedSinceTouch = false

    /** The microphone was tapped, and the phone is getting ready to listen. */
    private var busyUntil = 0L

    /** The user held the button: Samsung's Finder is welcome until it closes. */
    private var finderWanted = false

    /** Samsung's button was tapped itself, at this time. */
    private var tappedAt = 0L

    /** Samsung's Finder is, or was, open where Quick Launch should be; how often and when it has been told to go. */
    private var behind = false
    private var sent = 0
    private var sentAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        app = QuickLaunchApp.get(this)
        finder = FinderButton(this)
        cover = ButtonCover(this, this)
        app.overlay.watcher = panel
        panelUp = app.overlay.isShowing
        inPlace = panelUp
        instance = this
        listen()
        look(0)
    }

    private val panel = object : OverlayController.Watcher {
        override fun onOpening() {
            panelUp = true
            inPlace = false
            panelId = -1
            overButton = opening || last.sight == Sight.BUTTON
            // It takes a few frames before the panel gets the touches, and the second of two quick taps must not get past it.
            main.postDelayed(uncover, 500)
        }

        override fun onInPlace() {
            inPlace = true
            panelId = app.overlay.windowId
            uncover.run()
        }

        override fun onClosed(back: Boolean, remove: Runnable): Boolean {
            val now = SystemClock.uptimeMillis()
            closedAt = now
            panelUp = false
            main.removeCallbacks(uncover)
            look(0)
            val b = spot
            if (!back || !overButton || b == null) {
                backUntil = 0
                cover.hide()
                return false
            }
            // The Home screen is as it was, so be there before the next tap, and make sure afterwards.
            last = Look(Sight.AWAY)
            backUntil = now + BEHIND_MS + 200 // the panel's keyboard takes a little longer to go
            listen()
            layCover(b)
            return cover.whenInPlace(remove)
        }
    }

    private val uncover = Runnable { if (panelUp) cover.rest() }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            app.overlay.watcher = null
        }
        if (::cover.isInitialized) cover.remove()
        main.removeCallbacksAndMessages(null)
        thread.quit()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private var asked = 0

    /**
     * What happens within windows is only of interest, and only asked for, while One UI Home is on the screen; taps
     * also while it may be, underneath something that is about to go.
     */
    private fun listen() {
        val here = last.atHome || SystemClock.uptimeMillis() < backUntil
        val types = AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (here || homeLast) AccessibilityEvent.TYPE_VIEW_CLICKED else 0) or
            (if (here) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0)
        if (types == asked) return
        val info = serviceInfo ?: return
        asked = types
        info.eventTypes = types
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
        val now = SystemClock.uptimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> look(if (last.sight == Sight.AWAY) 0 else 30)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (fromHome) {
                    homeLast = true
                    goneUntil = 0
                    // The button is most likely where it was: cover it first and make sure afterwards.
                    if (last.sight == Sight.AWAY && !panelUp && !passing) {
                        backUntil = now + BEHIND_MS
                        spot?.let { layCover(it) }
                    }
                    listen()
                } else if (from != packageName && from != SYSTEM_UI && event.isFullScreen && event.contentChangeTypes == 0 && !passing) {
                    // An app, not one of the small things that also announce themselves: a keyboard, a recorder's button.
                    if (homeLast && home.shows) seenAt = now
                    homeLast = false
                    backUntil = 0
                    goneUntil = now + BEHIND_MS
                    cover.hide()
                }
                look(0)
            }
            // The first of many: quickly. The rest: not all of them.
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> look(if (now - lookedAt > 300) 20 else 90)
            AccessibilityEvent.TYPE_VIEW_CLICKED -> if (fromHome) button?.let { onTapped(event, it) }
        }
        // Not every change is announced, animations least of all: look once more when it has gone quiet.
        main.removeCallbacks(quiet)
        main.postDelayed(quiet, 400)
    }

    /** One UI Home reports a tap on something of its own. It should never be on the button, [b]. */
    private fun onTapped(event: AccessibilityEvent, b: FinderButton.Found) {
        if (home.shows && finder.isAbout(event, b)) return slipped()
        // It doesn't say, or the button isn't supposed to be there, and then a setting could be called the same.
        @Suppress("DEPRECATION") val tapped = AccessibilityEvent.obtain(event)
        work.postAtFrontOfQueue { // ahead of any look
            val n = tapped.source
            if (n != null && finder.isSame(n, b)) main.post { if (instance === this) slipped() }
        }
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

    /** When the last look ended. */
    @Volatile
    private var lookedAt = 0L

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
        lookedAt = SystemClock.uptimeMillis()
        main.post { if (instance === this) if (l != null) take(l) else nothingNew() }
    }

    /** Null when there is nothing to see yet: Android still lists the panel, which has closed. */
    private fun lookNow(): Look? {
        val windows = windows
        if (!panelUp && panelId != -1 && SystemClock.uptimeMillis() - closedAt < 1_500 && windows.any { it.id == panelId }) return null
        val above = ArrayList<AccessibilityWindowInfo>()
        val thoroughly = thoroughly.getAndSet(false)
        var home: Look? = null
        for (w in windows.sortedByDescending { it.layer }) {
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                val root = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) w.getRoot(0) else w.root
                when (root?.packageName?.toString()) {
                    // In case One UI Home has more than one window: any of them may be the one with the button.
                    FinderButton.HOME -> lookAtHome(root, above, thoroughly).let { if (it.sight == Sight.HOME) home = home ?: it else return it }
                    FinderButton.FINDER_APP -> return Look(Sight.FINDER)
                }
            }
            above.add(w)
        }
        return home ?: Look(Sight.AWAY)
    }

    private fun lookAtHome(root: AccessibilityNodeInfo, above: List<AccessibilityWindowInfo>, thoroughly: Boolean): Look {
        val button = finder.find(root, thoroughly)
        if (button == null) {
            if (finder.isFinderOpen(root)) return Look(Sight.FINDER)
            // A keyboard on its way out hides it for a moment longer than the panel that it belonged to.
            val b = spot
            if (b != null && above.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && covers(it, b.place) }) return Look(Sight.AWAY, b, under = true)
            note(root)
            finder.tryAgainIn.let { if (it > 0) main.post { look(it, thoroughly) } }
            return Look(Sight.HOME)
        }
        found = "$FOUND at ${button.place.toShortString()}" + (button.mic?.let { ", microphone at ${it.toShortString()}" } ?: "")
        if (thoroughly || buried) buried = !finder.isOnTop(root, button)
        if (buried) return Look(Sight.HOME, button)
        // The notification shade, a pop-up window: then a touch there isn't for the Home screen.
        return if (above.any { covers(it, button.place) }) Look(Sight.AWAY, button, under = true) else Look(Sight.BUTTON, button)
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
        val now = SystemClock.uptimeMillis()
        if (homeLast && home.shows && before.sight != Sight.FINDER) seenAt = now
        if (l.atHome && l.sight != Sight.FINDER) {
            home = l
            if (now >= goneUntil) homeLast = true
        }
        listen()
        l.button?.let {
            button = it
            spot = it
        }
        when {
            l.sight == Sight.BUTTON && now < goneUntil -> look(100)
            l.sight == Sight.BUTTON -> if (!panelUp && !passing) layCover(l.button!!)
            l.sight == Sight.AWAY && now < backUntil -> look(100)
            panelUp && overButton -> cover.rest()
            else -> cover.hide()
        }
        when (l.sight) {
            Sight.FINDER -> onFinder(now)
            // Gone, unless it has yet to come up. This phone may have been busy for a while since that look.
            Sight.BUTTON, Sight.HOME -> if (l.at - tappedAt > 1_000 || sent > 0 && l.at - sentAt > 200) behind = false
            Sight.AWAY -> {}
        }
        if (before.sight == Sight.FINDER && l.sight != Sight.FINDER) finderWanted = false
        lookedSinceTouch = true
        tap?.let { decide(it) }
    }

    /** What was assumed when the panel closed holds a little longer. */
    private fun nothingNew() {
        if (backUntil > 0) backUntil = maxOf(backUntil, SystemClock.uptimeMillis() + 300)
        look(40)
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
        if (panelUp || SystemClock.uptimeMillis() < busyUntil) return cover.release() // the second of two quick ones
        if (lookedSinceTouch) {
            decide(at)
        } else {
            tap = at
            main.postDelayed(late, 120)
        }
    }

    private val late = Runnable {
        tap?.let { at ->
            val now = SystemClock.uptimeMillis()
            val there = last.sight == Sight.BUTTON && now >= goneUntil || now < backUntil
            debug("a tap, and no answer yet, ${if (there) "opening" else "handed on"}")
            tap = null
            if (there) open() else passOn(listOf(at), 40)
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
                busyUntil = now + 800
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
        if (panelUp) return
        val button = last.button
        wantFinder()
        cover.hide()
        work.post { (button ?: lookNow()?.button)?.node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
    }

    private fun wantFinder() {
        finderWanted = true
        main.postDelayed({ if (last.sight != Sight.FINDER) finderWanted = false }, 3_000)
    }

    override fun onMoving() {
        if (panelUp) return
        movingAt = SystemClock.uptimeMillis()
        passing = true
        cover.letThrough() // so that nothing is in the way any more when the finger lifts
    }

    // Quickly: Android accepts no touches from elsewhere while the finger is down, so all of this comes late already.
    override fun onSwipe(path: List<PointF>, ms: Long) = if (panelUp) cover.release() else passOn(path, ms.coerceIn(40, 150))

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
        app.screen.clear() // whatever the assistant saw last belongs to another time
        opening = true
        if (app.overlay.canShow()) {
            app.overlay.show { shown -> if (!shown) EntryActivity.openActivityHost(app) }
        } else {
            cover.hide()
            EntryActivity.openActivityHost(app)
        }
        opening = false
    }

    // ---- Finder opened after all ---------------------------------------------------------------

    /**
     * Samsung's button got the tap, and its Finder is opening. Quick Launch opens on top of it right away. What is
     * underneath is told to go by pressing Home, which reaches it there, unlike Back.
     */
    private fun slipped() {
        tappedAt = SystemClock.uptimeMillis()
        if (finderWanted) return
        Log.i(QuickLaunchApp.TAG, "finder: a tap slipped through to Samsung's")
        behind = true
        sent = 0
        sentAt = 0
        if (!panelUp) open()
        main.removeCallbacks(clearBehind)
        main.postDelayed(clearBehind, OPENING_MS)
    }

    /**
     * One UI Home ignores Home while Finder is still coming up. And it had better not come before the panel has the
     * focus: until then Finder can still take the keyboard with it.
     */
    private val clearBehind = object : Runnable {
        override fun run() {
            if (!behind || !panelUp || sent > 0) return
            if (inPlace || SystemClock.uptimeMillis() - tappedAt > 2_000) sendAway() else main.postDelayed(this, 50)
        }
    }

    private fun onFinder(now: Long) {
        if (finderWanted) return
        if (!behind) {
            // From the button, not from the search box in the app list: that one takes longer to get to.
            if (now - tappedAt > 2_000 && now - seenAt > 700) return
            if (panelUp || now - closedAt > 500) return slipped()
            // It has been there all along, behind the panel that the user has just put away.
            behind = true
            sent = 0
            sendAway()
        } else if (panelUp) {
            return // it will be told, or has been, and what is behind the panel can't be told apart from what was
        } else if (sent >= 4) {
            behind = false
            finderWanted = true // it won't go: leave it be
            return
        } else if (now - maxOf(tappedAt, sentAt) > OPENING_MS) {
            sendAway()
        }
        look(100)
    }

    private fun sendAway() {
        sent++
        sentAt = SystemClock.uptimeMillis()
        debug("Finder is open${if (panelUp) " behind Quick Launch" else ""}, sending it away")
        if (panelUp) app.overlay.stayThroughHome()
        performGlobalAction(GLOBAL_ACTION_HOME)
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

        /** Samsung's Finder is open, and One UI Home listens again, after this long. */
        private const val OPENING_MS = 300L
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
