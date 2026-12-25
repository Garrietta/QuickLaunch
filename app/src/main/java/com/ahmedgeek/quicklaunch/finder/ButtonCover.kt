package com.ahmedgeek.quicklaunch.finder

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowManager
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import kotlin.math.hypot

/**
 * An invisible button in a window of its own, laid exactly over Samsung's. Whatever it is touched with ends
 * here; the views underneath never hear of it. Main thread only.
 */
class ButtonCover(service: AccessibilityService, private val listener: Listener) {
    /** A tap, a swipe and a cancelled touch each have to lead to [release] in the end. */
    interface Listener {
        /** A finger has just come down: time to make sure that the button is still underneath. */
        fun onTouched()
        fun onTap(at: PointF)
        fun onHold()

        /** The finger is moving: a swipe across the Home screen that happened to begin here. */
        fun onMoving()

        /** And this is where it went. */
        fun onSwipe(path: List<PointF>, ms: Long)

        /** Android took the touch away: a gesture of its own, for instance. */
        fun onCancelled()
    }

    private val dry = QuickLaunchApp.get(service).testInt("test_dry", 0) != 0
    private val wm = service.getSystemService(WindowManager::class.java)
    private val view = Touch(service)
    private var attached = false

    private val params = WindowManager.LayoutParams(
        0, 0, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        title = "Finder button cover"
        gravity = Gravity.TOP or Gravity.LEFT
        windowAnimations = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** Where it lies on the screen; null while it is away. */
    var place: Rect? = null
        private set

    /** The end of it that is Finder's microphone, on the screen. */
    private var mic: Rect? = null

    /** From a finger coming down until what it wanted has been seen to. */
    private var inUse = false

    /** Asked to go meanwhile. It stays that long, or the touch would be lost. */
    private var leaving = false

    /** Out of the way of touches, although still there: it is back in the way sooner than if it had to be shown again. */
    private var through = false

    /** A touch that was meant to go through ended here after all: Android hadn't caught up yet. */
    var wasInTheWay = false
        private set

    /** In case nobody sees to it. Nothing invisible may ever stay behind on the screen. */
    private val forgotten = Runnable { release() }

    fun show(r: Rect, mic: Rect?) {
        leaving = false
        this.mic = mic
        if (r == place && !through) return
        through = false
        place = Rect(r)
        params.x = r.left
        params.y = r.top
        params.width = r.width()
        params.height = r.height()
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        view.visibility = View.VISIBLE
        update()
    }

    fun hide() {
        if (place == null) return
        if (inUse) {
            leaving = true
            return
        }
        leaving = false
        place = null
        view.visibility = View.GONE
        Log.d(QuickLaunchApp.TAG, "cover: gone")
    }

    /** Out of the way for a while, but ready. */
    fun rest() {
        if (inUse) leaving = true else letThrough()
    }

    /** Runs [then] as soon as Android has been told what was asked for last. False if there is nothing to wait for. */
    fun whenInPlace(then: Runnable): Boolean {
        if (place == null || !view.isAttachedToWindow) return false
        view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                view.viewTreeObserver.removeOnPreDrawListener(this)
                view.post(then)
                return true
            }
        })
        view.invalidate()
        return true
    }

    /** What the finger wanted has been seen to. */
    fun release() {
        view.removeCallbacks(forgotten)
        inUse = false
        if (leaving) hide()
    }

    /** Let new touches through from now on, for handing one on to the Home screen. A finger that is down stays here. */
    fun letThrough() {
        wasInTheWay = false
        if (through) return
        through = true
        if (place == null) return // it is on its way out as it is, which can take Android a moment as well
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        update()
    }

    fun remove() {
        view.letGo()
        view.removeCallbacks(forgotten)
        inUse = false
        place = null
        if (attached) wm.removeViewImmediate(view)
        attached = false
    }

    private fun update() {
        Log.d(QuickLaunchApp.TAG, "cover: update, flags ${Integer.toHexString(params.flags)}, visible ${view.visibility}")
        android.view.Choreographer.getInstance().postFrameCallback { view.post { Log.d(QuickLaunchApp.TAG, "cover: laid out") } }
        try {
            if (attached) wm.updateViewLayout(view, params) else wm.addView(view, params)
            attached = true
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "finder: can't cover the button", e)
            place = null
        }
    }

    private inner class Touch(context: Context) : View(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val path = ArrayList<PointF>()
        private var downAt = 0L
        private var moved = false
        private var held = false
        private var notForUs = false

        /** Nothing to see, except a touch of light while a finger is on it, like any button. */
        private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x30FFFFFF }
        private var lit: RectF? = null

        private val hold = Runnable {
            held = true
            glow(null)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener.onHold()
        }

        init {
            contentDescription = context.getString(R.string.app_name)
            // Without a finger it is an accessibility tool that presses it.
            setOnClickListener { listener.onTap(path.firstOrNull() ?: PointF(params.x + params.width / 2f, params.y + params.height / 2f)) }
        }

        private fun glow(where: RectF?) {
            lit = where
            invalidate()
        }

        /** The whole shape, or a circle for the microphone. */
        private fun shapeAt(x: Float, y: Float): RectF {
            val m = mic?.takeIf { it.contains(x.toInt(), y.toInt()) } ?: return RectF(0f, 0f, width.toFloat(), height.toFloat())
            val half = minOf(m.width(), m.height()) / 2f
            return RectF(m.exactCenterX() - half, m.exactCenterY() - half, m.exactCenterX() + half, m.exactCenterY() + half)
                .apply { offset(-params.x.toFloat(), -params.y.toFloat()) }
        }

        override fun onDraw(canvas: Canvas) {
            lit?.let { canvas.drawRoundRect(it, it.height() / 2, it.height() / 2, light) }
        }

        fun letGo() {
            removeCallbacks(hold)
            glow(null)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) notForUs = through
            if (dry) {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) Log.d(QuickLaunchApp.TAG, "cover: GOT IT, through $through")
                return true
            }
            if (notForUs) {
                wasInTheWay = true
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    path.clear()
                    path.add(PointF(e.rawX, e.rawY))
                    downAt = e.eventTime
                    moved = false
                    held = false
                    inUse = true
                    removeCallbacks(forgotten)
                    glow(shapeAt(e.rawX, e.rawY))
                    postDelayed(hold, ViewConfiguration.getLongPressTimeout() + LONGER_MS)
                    listener.onTouched()
                }
                MotionEvent.ACTION_MOVE -> {
                    val start = path.firstOrNull() ?: return true
                    for (i in 0 until e.historySize) path.add(PointF(e.getHistoricalX(i) + e.rawX - e.x, e.getHistoricalY(i) + e.rawY - e.y))
                    path.add(PointF(e.rawX, e.rawY))
                    if (!moved && hypot(e.rawX - start.x, e.rawY - start.y) > slop) {
                        moved = true
                        letGo()
                        listener.onMoving()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    letGo()
                    postDelayed(forgotten, 2_500)
                    when {
                        held || path.isEmpty() -> release()
                        moved -> listener.onSwipe(ArrayList(path), e.eventTime - downAt)
                        else -> performClick()
                    }
                    path.clear()
                }
                MotionEvent.ACTION_CANCEL -> {
                    letGo()
                    path.clear()
                    listener.onCancelled()
                }
            }
            return true
        }
    }

    private companion object {
        /** Holding opens Samsung's Finder, which a slow tap must not: so it takes a little longer than elsewhere. */
        const val LONGER_MS = 250L
    }
}
