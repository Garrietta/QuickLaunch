package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Scrolls the results when they don't all fit above the keyboard, with a fading bottom edge as the hint
 * that there is more. As tall as its content, but at least [floor] and [least] and at most [maxHeight].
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

    /** Nor than this, for as long as it is set: the height at which the card's top edge stays where it is. */
    var least: Int = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** While on the way from one height to another: the one it left, otherwise -1. */
    private var from = -1

    /**
     * How far along that way it is, 0 to 1. Where it leads is worked out again on every pass, so results
     * that arrive meanwhile are simply taken along.
     */
    var grown = 1f
        set(value) {
            if (field == value) return
            field = value
            if (from >= 0) requestLayout()
        }

    /** Stay as tall as now, whatever else changes, until [grown] says otherwise. */
    fun startGrowing() {
        from = height
        grown = 0f
    }

    fun stopGrowing() {
        if (from < 0) return
        from = -1
        grown = 1f
        requestLayout()
    }

    /** A finger is on the results: moving them now would put something else under it. */
    var touching = false
        private set
    var onTouchEnd: (() -> Unit)? = null

    /** The user started moving through the results by hand, or tried to: they may all be showing already. */
    var onUserScroll: (() -> Unit)? = null
    private var reportedScroll = false
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    /** A row or a line of chips has claimed the finger, for its menu or to move sideways. */
    private var claimed = false

    init {
        isVerticalFadingEdgeEnabled = true
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maxHeight else MeasureSpec.getSize(heightMeasureSpec)
        // On the way to another height, what counts is the room there will be in the end.
        val limit = if (from >= 0) maxHeight else minOf(room, maxHeight)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        var h = maxOf(measuredHeight, minOf(maxOf(floor, least), limit))
        if (from >= 0) h = minOf(from + ((h - from) * grown).roundToInt(), room)
        if (h != measuredHeight) setMeasuredDimension(measuredWidth, h)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                reportedScroll = false
                claimed = false
                downY = ev.y
            }
            // A ScrollView with nothing to scroll ignores this, but it means the same: show me more.
            MotionEvent.ACTION_MOVE -> if (!claimed && abs(ev.y - downY) > slop * 2) reportScroll()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                onTouchEnd?.let { post(it) }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (disallow) claimed = true
        super.requestDisallowInterceptTouchEvent(disallow)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (t != oldt) reportScroll()
    }

    private fun reportScroll() {
        if (!touching || reportedScroll) return
        reportedScroll = true
        onUserScroll?.invoke()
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
