package com.ahmedgeek.quicklaunch.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator

/**
 * How the panel arrives: the search box drops in as a pill and unfolds into the card, the results fade in
 * and the screen behind darkens. It takes [DURATION_MS], nearly all of it in the first half, and the box can
 * be typed in from its first frame. With Android's animations turned off the panel is simply there.
 *
 * The card really changes size instead of being masked or faded in: One UI's blur follows where a view is
 * and how large, but not its clipping or transparency.
 */
class PanelEntrance(
    private val card: GlassCard,
    private val results: View,
    private val backdrop: View,
    /** The darkness and blur behind the panel have come up by another bit, see [behind]. */
    private val onBehind: () -> Unit,
) {
    /** How much of the darkness and blur behind the panel there is by now, 0 to 1. */
    var behind = 1f
        private set

    /** From before the first frame until everything is in place. */
    var isRunning = false
        private set

    /** Debug builds: stop at this many milliseconds, to look at it. */
    var freezeAt = -1

    private val density = card.resources.displayMetrics.density
    private var animator: ValueAnimator? = null
    private var up = false

    /** Before the first frame: only the search box is there. [up]: it sits at the bottom and unfolds upwards. */
    fun prepare(up: Boolean) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        this.up = up
        card.unfoldsUp = up
        isRunning = true
        show(0f)
    }

    /** [root] is in its window: go as soon as its first frame has been drawn, however long that took. */
    fun begin(root: View) {
        if (!isRunning) return
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                root.viewTreeObserver.removeOnPreDrawListener(this)
                if (isRunning) {
                    show(0f) // again, now that the card has a size to be scaled around
                    root.post { run() }
                }
                return true
            }
        })
        // Whatever goes wrong, never leave the panel folded up.
        root.postDelayed({ if (freezeAt < 0) finish() }, 1_500)
    }

    private fun run() {
        if (!isRunning || animator != null) return
        if (freezeAt >= 0) {
            show(freezeAt.toFloat())
            return
        }
        // The first frame has already been on screen for a moment, so this picks up from there.
        animator = ValueAnimator.ofFloat(FIRST_MS, DURATION_MS).apply {
            duration = (DURATION_MS - FIRST_MS).toLong()
            interpolator = null // evenly; each part has its own pace
            addUpdateListener { show(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finish()
            })
            start()
        }
    }

    /** Everything in place, now. */
    fun finish() {
        if (!isRunning) return
        isRunning = false
        val a = animator
        animator = null
        a?.cancel()
        show(DURATION_MS)
        card.unfoldsUp = false
    }

    /** The background was replaced (new glass): it starts out fully there. */
    fun refresh() {
        backdrop.background?.alpha = (behind * 255).toInt()
        onBehind()
    }

    private fun show(ms: Float) {
        val e = EASE.getInterpolation((ms / DURATION_MS).coerceIn(0f, 1f))
        val rest = 1f - e
        val away = if (up) 1 else -1
        card.unfolded = e
        card.alpha = 0.4f + 0.6f * part(ms, 0f, 80f)
        card.pivotX = card.width / 2f
        card.pivotY = if (up) card.height.toFloat() else 0f
        card.scaleX = 1f - 0.06f * rest
        card.scaleY = card.scaleX
        card.translationY = away * rest * 18f * density
        results.alpha = part(ms, 35f, 150f)
        results.translationY = away * rest * 16f * density
        // Each step of this one is a message to the window manager, so it goes in sixteen of them.
        val b = Math.round(part(ms, 0f, 220f) * 16f) / 16f
        if (b != behind) {
            behind = b
            refresh()
        }
    }

    private fun part(ms: Float, from: Float, to: Float) = ((ms - from) / (to - from)).coerceIn(0f, 1f)

    private companion object {
        const val DURATION_MS = 300f
        const val FIRST_MS = 16f

        /** A short lift, most of the way in the first third, then settling. */
        val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}
