package com.ahmedgeek.quicklaunch.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ContextThemeWrapper
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.ahmedgeek.quicklaunch.LaunchActivity
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.ui.KeyboardUtil
import com.ahmedgeek.quicklaunch.ui.LauncherPanel
import com.ahmedgeek.quicklaunch.ui.OneUiBlur
import java.util.function.Consumer

/**
 * Instant mode. Hosts [LauncherPanel] in a TYPE_APPLICATION_OVERLAY window instead of an activity.
 *
 * Why: an activity that opens in its own task always gets the system's ~330 ms translucent fade,
 * which the app cannot override. A plain window uses its own animation style, so it appears on the
 * very next frame. Requires the "Display over other apps" permission.
 */
class OverlayController(private val app: QuickLaunchApp) {

    private val wm = app.getSystemService(WindowManager::class.java)
    private var root: OverlayRootView? = null
    private var panel: LauncherPanel? = null
    private var blurListener: Consumer<Boolean>? = null
    /** How dark and how blurred the screen behind is, as the panel wants it. */
    private var dim = 0f
    private var blurRadius = 0

    val isShowing: Boolean get() = root != null

    /** The number under which Android lists the panel's window for accessibility services; -1 while there is none. */
    val windowId: Int
        get() = root?.let { @Suppress("DEPRECATION") AccessibilityNodeInfo.obtain(it).windowId } ?: -1

    /** For whoever has to know what becomes of the panel. */
    interface Watcher {
        /** It has been told to open. */
        fun onOpening()

        /** It is there: from now on it gets the touches. */
        fun onInPlace()

        /**
         * It is closed. [back]: what was behind it, or the Home screen, is in front again; nothing was opened from it.
         * Whoever puts something in its place may return true and run [remove] once that is there: so nothing gets touched
         * in between. That has to be soon, the panel is still on the screen.
         */
        fun onClosed(back: Boolean, remove: Runnable): Boolean
    }

    var watcher: Watcher? = null

    /** The system sends this on Home, Recents and similar; an overlay window gets no focus loss for those. */
    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_CLOSE_SYSTEM_DIALOGS) return
            val home = intent.getStringExtra("reason") == "homekey"
            val now = SystemClock.uptimeMillis()
            if (now < stayUntil || home && homeToCome && now < stayUntil + 4_000) {
                homeToCome = false
                return
            }
            hide(back = home, why = if (home) "Home" else "recent apps and the like")
        }
    }
    private var receiverRegistered = false

    /** Until then nothing about the Home button closes the panel, and later on not the press still to come. */
    private var stayUntil = 0L
    private var homeToCome = false

    /** Home is about to be pressed for the sake of what is behind the panel. The panel stays, and so does its keyboard. */
    fun stayThroughHome() {
        if (root == null) return
        stayUntil = SystemClock.uptimeMillis() + 1_000
        homeToCome = true
        panel?.holdKeyboard()
    }

    fun canShow(): Boolean = Settings.canDrawOverlays(app)

    /**
     * Main thread. Shows the overlay, or resets it to a fresh search if it is already up.
     * [onOutcome] is called once with true when the window is on screen and focused, or false if the
     * foreground app hides non-system overlays (Settings, secure screens): the overlay is gone by then
     * and the caller should fall back to the activity host.
     */
    fun show(initialQuery: String? = null, onOutcome: (Boolean) -> Unit) {
        val existing = root
        if (existing != null) {
            if (existing.alpha == 0f) setPassThrough(false) // recover from an interrupted drag
            panel?.onShownAgain(initialQuery)
            onOutcome(true)
            return
        }
        val themed: Context = ContextThemeWrapper(app, R.style.Theme_QuickLaunch)
        val newRoot = OverlayRootView(themed)
        LayoutInflater.from(themed).inflate(R.layout.activity_launch, newRoot, true)

        val host = object : LauncherPanel.Host {
            override fun dismiss() = hide(back = panel?.launched == false, why = "dismissed")
            override fun onDragStarted() = setPassThrough(true)
            override fun onDragCancelled() = setPassThrough(false)
            override fun setBehind(dim: Float, blurRadius: Int) = applyBehind(dim, blurRadius)
        }
        val newPanel = LauncherPanel(app, newRoot, host)
        newRoot.onKey = { newPanel.handleKey(it) }
        newRoot.onFocusLost = {
            if (newRoot.alpha > 0f) {
                // While Home is pressed for what is behind the panel, the focus may be elsewhere for a moment.
                val wait = stayUntil - SystemClock.uptimeMillis()
                if (wait <= 0) hide(why = "no focus")
                else newRoot.postDelayed({ if (root === newRoot && !newRoot.hasWindowFocus()) hide(why = "no focus") }, wait)
            }
        }

        val lp = buildLayoutParams(newPanel)
        val debug = Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)
        if (debug) {
            Log.d(QuickLaunchApp.TAG, "overlay addView")
            newRoot.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    newRoot.viewTreeObserver.removeOnPreDrawListener(this)
                    Log.d(QuickLaunchApp.TAG, "overlay first draw")
                    return true
                }
            })
        }
        try {
            wm.addView(newRoot, lp)
            if (debug) Log.d(QuickLaunchApp.TAG, "overlay addView done")
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "overlay addView failed", e)
            onOutcome(false)
            return
        }
        root = newRoot
        panel = newPanel
        watcher?.onOpening()
        // Some apps (Settings, secure screens) set HIDE_NON_SYSTEM_OVERLAY_WINDOWS: our window then exists but is
        // never shown or focused. Focus is the only client-visible signal, and WM defers focus changes until the
        // pending transition ends, so the timeout has to be generous and counted from our first frame.
        var decided = false
        newRoot.onFocusGained = {
            newPanel.onWindowFocusGained() // clipboard becomes readable only now
            if (!decided) {
                decided = true
                watcher?.onInPlace()
                LaunchActivity.closeIfOpen()
                onOutcome(true)
            }
        }
        val waited = object : Runnable {
            private var due = 0L
            private var again = false

            fun startIn(ms: Long) {
                due = SystemClock.uptimeMillis() + ms
                newRoot.postDelayed(this, ms)
            }

            override fun run() {
                if (decided || root !== newRoot) return
                val late = SystemClock.uptimeMillis() - due > 150
                if (late || !again) {
                    // This thread may have been held up, by a slow first start for instance: then news of the focus is next.
                    again = true
                    startIn(if (late) 300 else 100)
                    return
                }
                decided = true
                Log.i(QuickLaunchApp.TAG, "overlay never focused: hidden by the foreground app, falling back")
                hide(why = "hidden")
                onOutcome(false)
            }
        }
        newRoot.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                newRoot.viewTreeObserver.removeOnPreDrawListener(this)
                waited.startIn(FOCUS_TIMEOUT_MS)
                return true
            }
        })
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                app, closeReceiver, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), ContextCompat.RECEIVER_EXPORTED,
            )
            receiverRegistered = true
        }
        newPanel.onShown(initialQuery)
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) {
            newRoot.post {
                Log.d(QuickLaunchApp.TAG, "overlay first frame ${SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()} ms after process start")
            }
        }

        // Request the keyboard once our first frame is committed, skipping its slide-in animation.
        newRoot.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                newRoot.viewTreeObserver.removeOnPreDrawListener(this)
                newRoot.post {
                    if (root === newRoot && !KeyboardUtil.hasHardwareKeyboard(app.resources.configuration)) {
                        KeyboardUtil.showImeInstantly(newPanel.input)
                    }
                }
                return true
            }
        })
    }

    /** [back]: to whatever was there before, or to the Home screen. */
    fun hide(back: Boolean = false, why: String = "asked to") {
        val r = root ?: return
        root = null
        stayUntil = 0
        homeToCome = false
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, "overlay closed: $why")
        panel?.onHidden()
        panel = null
        if (receiverRegistered) {
            receiverRegistered = false
            try { app.unregisterReceiver(closeReceiver) } catch (_: IllegalArgumentException) {}
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurListener?.let { wm.removeCrossWindowBlurEnabledListener(it) }
            blurListener = null
        }
        var removed = false
        val remove = Runnable {
            if (removed) return@Runnable
            removed = true
            try {
                wm.removeViewImmediate(r)
            } catch (e: RuntimeException) {
                Log.w(QuickLaunchApp.TAG, "overlay removeView failed", e)
            }
            Log.d(QuickLaunchApp.TAG, "overlay removed")
        }
        if (watcher?.onClosed(back, remove) == true) {
            r.viewTreeObserver.addOnPreDrawListener { false } // what is on the screen stays as it is until then
            r.postDelayed(remove, 60)
        } else {
            remove.run()
        }
    }

    private fun buildLayoutParams(panel: LauncherPanel): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        lp.title = "QuickLaunch"
        lp.gravity = Gravity.TOP or Gravity.START
        // Not STATE_VISIBLE: on Android 15+ the IME joins the pending window transition, and WM then
        // holds our first frame until the keyboard has drawn (150-500 ms). Request it after our frame instead.
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        lp.windowAnimations = R.style.NoWindowAnim
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.fitInsetsTypes = 0
        }
        // One UI has its own blur, which the panel sets up itself; elsewhere Android's goes behind the window.
        var blur = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !OneUiBlur.usable(app)) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            blur = wm.isCrossWindowBlurEnabled
            var known = blur
            val listener = Consumer<Boolean> { enabled ->
                if (enabled != known) {
                    known = enabled
                    this.panel?.applyGlass(enabled)
                }
            }
            blurListener = listener
            wm.addCrossWindowBlurEnabledListener(listener)
        }
        panel.applyGlass(blur)
        lp.dimAmount = dim
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.blurBehindRadius = blurRadius
        return lp
    }

    /** During a drag the window must stay alive (it owns the drag) but let the drop reach windows beneath. */
    private fun setPassThrough(enabled: Boolean) {
        val r = root ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        if (enabled) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            r.alpha = 0f
        } else {
            lp.flags = lp.flags and (WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).inv()
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            r.alpha = 1f
        }
        wm.updateViewLayout(r, lp)
        if (!enabled) panel?.input?.requestFocus()
    }

    private fun applyBehind(dim: Float, blurRadius: Int) {
        if (this.dim == dim && this.blurRadius == blurRadius) return
        this.dim = dim
        this.blurRadius = blurRadius
        val r = root ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        lp.dimAmount = dim
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.blurBehindRadius = blurRadius
        wm.updateViewLayout(r, lp)
    }

    private companion object {
        const val FOCUS_TIMEOUT_MS = 900L
    }
}
