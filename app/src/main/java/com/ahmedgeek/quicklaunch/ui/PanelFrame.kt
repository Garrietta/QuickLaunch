package com.ahmedgeek.quicklaunch.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import kotlin.math.abs

/**
 * Where the card sits and how much room the results get: under the status bar, clear of the keyboard,
 * full width on a phone and a centered card on anything wider. Recomputed on every inset or size change
 * (keyboard, folding, rotation, DeX windows).
 *
 * When the keyboard is put away the card grows into the space it leaves, all the way to the bottom of the
 * screen, while its top edge stays put; when the keyboard comes back the card makes room again.
 */
class PanelFrame(
    private val windowRoot: View,
    private val stage: FrameLayout,
    private val card: View,
    private val content: LinearLayout,
    private val searchBar: View,
    private val scroll: ResultsScroll,
    private val keysHint: View,
    /** Remembers how tall the keyboard is. */
    private val memory: SharedPreferences,
) {
    /** How many app icons fit side by side. */
    var columns = 0
        private set
    var onColumnsChanged: (() -> Unit)? = null

    var keyboardVisible = false
        private set

    /** No keyboard on the screen, and none on its way: room for more than the best results. */
    var roomy = false
        private set
    var onRoomChanged: (() -> Unit)? = null

    /**
     * The keyboard was asked for and hasn't come to rest yet. Until it has, its place is kept free and nothing
     * moves: newer Android versions report it as there first and slide it in afterwards, or even take it back in between.
     */
    private var expecting = false

    /** It may well be there now and gone in a moment: only what is there when the wait is over counts. */
    private var unsettled = false

    /** Slides of the keyboard that have begun, or are just about to, and haven't ended. */
    private val sliding = ArrayList<WindowInsetsAnimationCompat>(2)
    private val atRest = Runnable { if (keyboardVisible && sliding.isEmpty()) hasArrived() }

    /** It is taking its time: ask for it again. Requests can get lost while windows come and go. */
    var onKeyboardLate: (() -> Unit)? = null
    private var askedAgain = false
    private val noKeyboard = Runnable { waitedForKeyboard() }

    private val res = windowRoot.resources
    private val side = res.getDimensionPixelSize(R.dimen.card_margin_h)
    private val topGap = res.getDimensionPixelSize(R.dimen.card_top_gap)
    private val bottomGap = res.getDimensionPixelSize(R.dimen.card_bottom_gap)
    private val maxWidth = res.getDimensionPixelSize(R.dimen.card_max_width)
    private val barHeight = res.getDimensionPixelSize(R.dimen.input_height)
    private val rowHeight = res.getDimensionPixelSize(R.dimen.row_height)
    private val cellWidth = res.getDimensionPixelSize(R.dimen.cell_min_width)
    private val cardPadding = res.getDimensionPixelSize(R.dimen.card_padding)

    /** Top of the space the card may use, in the stage: also how high the long-press menu may reach. */
    var top = 0
        private set

    private var bars = Insets.NONE

    /** How much of the screen is the keyboard's, from the bottom edge, once it has stopped moving. */
    private var keyboard = 0

    /** The same as the card stands right now. The two differ while the keyboard is sliding. */
    private var placed = 0

    /** What moves the card at the moment: the keyboard's own slide, or an animator of ours. */
    private var slide: Any? = null
    private var slideFrom = 0

    /** A slide of the keyboard has been announced, but not yet where it begins. */
    private var unsure = false
    private var barAtBottom = false
    private val slideLost = Runnable { endSlide() }

    init {
        columns = columnsIn(minOf(res.displayMetrics.widthPixels - side * 2, maxWidth)) // until the real width is known
        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { _, insets ->
            bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = maxOf(insets.getInsets(IME).bottom, KeyboardUtil.pretended)
            keyboardVisible = ime > bars.bottom
            if (keyboardVisible) {
                keyboardHeight = ime
                awaitRest(REST_MS)
            }
            val before = keyboard
            keyboard = if (expecting) maxOf(ime, usualKeyboard()) else ime
            if (keyboard != before && slide is Animator) dropSlide() // ours was on its way to somewhere else
            fit()
            val changed = roomIs(!keyboardVisible && !expecting)
            // Without a slide of the keyboard to follow this makes one; if one is announced after all, that takes over.
            val wayDown = roomy && over(placed) > over(keyboard)
            val wayUp = changed && !roomy && !expecting && SLIDES && over(placed) < over(keyboard)
            if (slide == null && (wayDown || wayUp) && scroll.isLaidOut) slideAlone()
            if (changed) onRoomChanged?.invoke()
            if (slide == null) place(keyboard)
            insets
        }
        if (SLIDES) ViewCompat.setWindowInsetsAnimationCallback(windowRoot, FollowKeyboard())
        val again = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) ViewCompat.requestApplyInsets(windowRoot)
        }
        windowRoot.addOnLayoutChangeListener(again)
        searchBar.addOnLayoutChangeListener(again) // grows with a long prompt
        keysHint.addOnLayoutChangeListener(again)
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) windowRoot.viewTreeObserver.addOnPreDrawListener(EveryFrame())
    }

    /** For the emulator check: where the card is in every frame of the panel's first moments. */
    private inner class EveryFrame : ViewTreeObserver.OnPreDrawListener {
        private var began = 0L

        override fun onPreDraw(): Boolean {
            val now = SystemClock.uptimeMillis()
            if (began == 0L) began = now
            val off = card.translationY.toInt()
            Log.d(QuickLaunchApp.TAG, "frame: ${now - began} ms, card ${card.top + off}..${card.bottom + off}, keyboard $keyboard${if (expecting) " expected" else ""}")
            if (now - began > 1_500) windowRoot.viewTreeObserver.removeOnPreDrawListener(this)
            return true
        }
    }

    // ---- How tall the keyboard is --------------------------------------------------------------

    /** What the keyboard took the last time, on this side of the fold and this way up; -1 before the first time. */
    private var keyboardHeight: Int
        get() = memory.getInt(memoryKey(), -1)
        set(v) {
            if (v != keyboardHeight) memory.edit().putInt(memoryKey(), v).apply()
        }

    /** That, or a guess close enough that the correction hardly shows. */
    private fun usualKeyboard(): Int = keyboardHeight.let { if (it >= 0) it else (windowHeight() * 0.43f).toInt() }

    private fun windowHeight() = if (windowRoot.height > 0) windowRoot.height else res.displayMetrics.heightPixels

    private fun memoryKey() = res.configuration.let { "keyboard_${it.screenWidthDp}x${it.screenHeightDp}" }

    /**
     * The panel opens and the keyboard will follow: leave its place free from the first frame on, so the
     * card gets its final height at once instead of shrinking when the keyboard arrives.
     */
    fun expectKeyboard(unsettled: Boolean = false) {
        expecting = true
        this.unsettled = unsettled
        askedAgain = false
        roomIs(false)
        windowRoot.removeCallbacks(noKeyboard)
        windowRoot.postDelayed(noKeyboard, KEYBOARD_MS)
        if (windowRoot.isAttachedToWindow) ViewCompat.requestApplyInsets(windowRoot)
    }

    /** The panel can be typed in from now on. A keyboard that was asked for before may not have heard it. */
    fun onFocus() {
        if (!expecting || keyboardVisible) return
        askedAgain = false
        windowRoot.removeCallbacks(noKeyboard)
        windowRoot.postDelayed(noKeyboard, KEYBOARD_MS)
    }

    /** It is there. If nothing about it moves for this long, that's it. */
    private fun awaitRest(ms: Long) {
        if (!expecting || unsettled) return
        windowRoot.removeCallbacks(atRest)
        windowRoot.postDelayed(atRest, ms)
    }

    private fun hasArrived() {
        expecting = false
        unsettled = false
        windowRoot.removeCallbacks(noKeyboard)
        windowRoot.removeCallbacks(atRest)
    }

    private fun waitedForKeyboard() {
        if (!expecting) return
        if (!windowRoot.hasWindowFocus()) {
            windowRoot.postDelayed(noKeyboard, KEYBOARD_MS) // until then none can come
        } else if (keyboardVisible) {
            // Perhaps only since a moment ago, so see whether that lasts.
            unsettled = false
            awaitRest(REST_MS)
            windowRoot.postDelayed(noKeyboard, KEYBOARD_MS)
        } else if (!askedAgain) {
            unsettled = false
            askedAgain = true
            onKeyboardLate?.invoke()
            windowRoot.postDelayed(noKeyboard, KEYBOARD_MS)
        } else {
            if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, "no keyboard came")
            expecting = false
            keyboardHeight = 0 // a floating one, or none at all: nothing to keep free next time
            ViewCompat.requestApplyInsets(windowRoot)
        }
    }

    /** The panel is closing; a keyboard that hasn't come yet says nothing about the next time. */
    fun onHidden() {
        hasArrived()
        KeyboardUtil.pretended = 0
        sliding.clear()
        endSlide()
    }

    // ---- Room ----------------------------------------------------------------------------------

    /** Returns whether that is news. */
    private fun roomIs(room: Boolean): Boolean {
        if (room == roomy) return false
        roomy = room
        // A search box at the bottom goes down with the keyboard. The results stay where they are, few as they may be.
        scroll.least = if (room && barAtBottom && scroll.isLaidOut) scroll.height + over(placed) - over(keyboard) else 0
        return true
    }

    /** Sizes for where the keyboard is going to be, which is where it is unless it is sliding. */
    private fun fit() {
        val w = if (windowRoot.width > 0) windowRoot.width else res.displayMetrics.widthPixels
        top = bars.top + topGap
        val width = minOf(w - bars.left - bars.right - side * 2, maxWidth)
        val lp = card.layoutParams as ViewGroup.MarginLayoutParams
        if (lp.width != width || lp.topMargin != top) {
            lp.width = width
            lp.topMargin = top
            card.layoutParams = lp
        }
        val bar = maxOf(barHeight, searchBar.height)
        val hint = if (keysHint.visibility == View.VISIBLE) keysHint.height else 0
        scroll.maxHeight = maxOf(rowHeight, windowHeight() - top - over(keyboard) - bottomGap - bar - hint)
        val fit = columnsIn(width)
        if (fit != columns) {
            columns = fit
            onColumnsChanged?.invoke()
        }
    }

    /** The keyboard covers the navigation bar, it doesn't sit on top of it. */
    private fun over(keyboard: Int) = maxOf(bars.bottom, keyboard)

    /** The card ends just above a keyboard this tall. */
    private fun place(keyboard: Int) {
        placed = keyboard
        val bottom = over(keyboard) + bottomGap
        if (stage.paddingLeft == bars.left && stage.paddingRight == bars.right && stage.paddingBottom == bottom) return
        stage.setPadding(bars.left, 0, bars.right, bottom)
    }

    private fun columnsIn(cardWidth: Int) = ((cardWidth - cardPadding * 2) / cellWidth).coerceIn(4, 10)

    // ---- Sliding -------------------------------------------------------------------------------

    private inner class FollowKeyboard : WindowInsetsAnimationCompat.Callback(WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_STOP) {
        override fun onPrepare(animation: WindowInsetsAnimationCompat) {
            if (animation.typeMask and IME == 0) return
            sliding.add(animation)
            KeyboardUtil.pretended = 0
            if (!expecting) startSlide(animation)
        }

        override fun onProgress(insets: WindowInsetsCompat, running: MutableList<WindowInsetsAnimationCompat>): WindowInsetsCompat {
            if (running.any { it === slide }) {
                val ime = insets.getInsets(IME).bottom
                // The card goes along with a keyboard that it stands on, and with no other.
                if (unsure && abs(over(ime) - over(placed)) > over(usualKeyboard()) / 2) endSlide() else slideTo(ime)
                unsure = false
            }
            return insets
        }

        override fun onEnd(animation: WindowInsetsAnimationCompat) {
            sliding.remove(animation)
            if (animation === slide) endSlide()
            if (keyboardVisible) awaitRest(REST_MS / 3) // another one may well be next
        }
    }

    private fun startSlide(by: Any) {
        val before = slide
        slide = by
        unsure = by is WindowInsetsAnimationCompat
        (before as? Animator)?.cancel()
        slideFrom = placed
        scroll.startGrowing()
        watch()
    }

    private fun watch() {
        windowRoot.removeCallbacks(slideLost)
        windowRoot.postDelayed(slideLost, STUCK_MS)
    }

    /** Both edges of the card arrive together: the bottom one with the keyboard, the top one wherever the results end. */
    private fun slideTo(keyboard: Int) {
        val way = over(this.keyboard) - over(slideFrom)
        scroll.grown = if (way == 0) 1f else ((over(keyboard) - over(slideFrom)).toFloat() / way).coerceIn(0f, 1f)
        place(keyboard)
        watch()
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, "slide: keyboard $keyboard, card ${card.top}..${card.bottom}")
    }

    private fun endSlide() {
        if (slide == null) return
        dropSlide()
        place(keyboard)
    }

    private fun dropSlide() {
        val s = slide
        slide = null
        (s as? Animator)?.cancel()
        windowRoot.removeCallbacks(slideLost)
        scroll.stopGrowing()
    }

    private fun slideAlone() = animate(ValueAnimator.ofInt(placed, keyboard), 260) { slideTo(it.animatedValue as Int) }

    /**
     * More or fewer results are about to be shown while there is room for them: let the card glide to its
     * new height, unless it is on the move anyway.
     */
    fun easeHeight() {
        if (slide == null && scroll.isLaidOut) {
            animate(ValueAnimator.ofFloat(0f, 1f), 200) {
                scroll.grown = it.animatedValue as Float
                watch()
            }
        }
    }

    private fun animate(a: ValueAnimator, ms: Long, step: (ValueAnimator) -> Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        startSlide(a)
        a.duration = ms
        a.interpolator = EASE
        a.addUpdateListener { if (slide === a) step(it) }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (slide === a) endSlide()
            }
        })
        a.start()
    }

    // --------------------------------------------------------------------------------------------

    fun hideKeyboard(input: View) {
        if (!keyboardVisible) return
        hasArrived() // or it would be asked back
        KeyboardUtil.hideIme(input)
    }

    /** Search box at the top with results under it, or just above the keyboard with results over it. */
    fun setBarAtBottom(bottom: Boolean) {
        barAtBottom = bottom
        (card.layoutParams as FrameLayout.LayoutParams).gravity = (if (bottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        val wanted = if (bottom) 1 else 0
        if (content.indexOfChild(searchBar) == wanted) return
        content.removeView(searchBar)
        content.addView(searchBar, wanted)
        val pad = cardPadding
        scroll.setPadding(0, if (bottom) pad else 0, 0, if (bottom) 0 else pad)
    }

    private companion object {
        val IME = WindowInsetsCompat.Type.ime()

        /** Before Android 11 there is no following the keyboard: it is there or it isn't. */
        val SLIDES = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        /** By then the slide of a keyboard that says it is there would have begun, even on a busy phone. */
        const val REST_MS = 400L

        /** Long enough for a keyboard to come up, twice in a row. */
        const val KEYBOARD_MS = 900L

        /** A slide that hasn't moved for this long never will. */
        const val STUCK_MS = 500L

        val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}
