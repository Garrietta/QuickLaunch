package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView

/**
 * Scrolls the results when they don't all fit above the keyboard, with a fading bottom edge as the hint
 * that there is more. As tall as its content, between [floor] and [maxHeight].
 *
 * Touches: a quick vertical swipe scrolls; a long press on a row asks its parents not to intercept, so
 * sliding on from it still becomes the row's drag (split screen).
 */
class ResultsScroll @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ScrollView(context, attrs) {

    var maxHeight: Int = Int.MAX_VALUE
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /**
     * Never shorter than this. Held at the current height for a moment after each keystroke, so the
     * card doesn't shrink and grow again while live results are on their way.
     */
    var floor: Int = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** A finger is on the results: moving them now would put something else under it. */
    var touching = false
        private set
    var onTouchEnd: (() -> Unit)? = null

    /** The user started scrolling through the results by hand. */
    var onUserScroll: (() -> Unit)? = null
    private var reportedScroll = false

    init {
        isVerticalFadingEdgeEnabled = true
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val limit = if (mode == MeasureSpec.UNSPECIFIED) maxHeight else minOf(size, maxHeight)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        val least = minOf(floor, limit)
        if (measuredHeight < least) setMeasuredDimension(measuredWidth, least)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                reportedScroll = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                onTouchEnd?.let { post(it) }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (touching && !reportedScroll && t != oldt) {
            reportedScroll = true
            onUserScroll?.invoke()
        }
    }

    /**
     * The scroll bar only shows once the list is actually scrolled: Android also flashes it when the view
     * appears or its content changes, which here is every keystroke.
     */
    override fun awakenScrollBars(startDelay: Int, invalidate: Boolean): Boolean =
        if (touching || scrollY != 0) super.awakenScrollBars(startDelay, invalidate) else false

    /** Nothing fades at the top edge until there is something above it. */
    override fun getTopFadingEdgeStrength(): Float = if (scrollY == 0) 0f else super.getTopFadingEdgeStrength()

    // Results scroll through the padding, so the fade has to reach the real edges: by itself it ends where the
    // padding begins, and what is under it would come back at full strength for the last few pixels.
    override fun isPaddingOffsetRequired(): Boolean = true
    override fun getTopPaddingOffset(): Int = -paddingTop
    override fun getBottomPaddingOffset(): Int = paddingBottom

    /** Scroll just enough to show [target]; the first line goes all the way up. */
    fun reveal(target: View, first: Boolean) {
        post {
            if (first) {
                smoothScrollTo(0, 0)
                return@post
            }
            var top = 0
            var v: View = target
            while (v !== this) {
                top += v.top
                v = v.parent as? View ?: return@post
            }
            val bottom = top + target.height
            when {
                top < scrollY -> smoothScrollTo(0, top)
                bottom > scrollY + height -> smoothScrollTo(0, bottom - height)
            }
        }
    }
}
