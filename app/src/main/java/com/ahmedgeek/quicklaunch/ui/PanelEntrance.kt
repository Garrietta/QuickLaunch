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
 * Just then the phone has its hands full: a window and a keyboard are coming up. A frame that is late makes what is left
 * come later instead of skipping a part of it. A short pause goes unnoticed, a jump doesn't.
 *
 * The card really changes size instead of being masked or faded in: One UI's blur follows where a view is
 * and how large, but not its clipping or transparency.
 */
class PanelEntrance(
    private val card: GlassCard,
    private val results: View,
    private val backdrop: View,
    /** The darkness and blur behind the panel have come up a bit more, see [behind]. */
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
        var at = FIRST_MS
        var before = 0f
        animator = ValueAnimator.ofFloat(0f, LONGEST_MS).apply {
            duration = LONGEST_MS.toLong()
            interpolator = null // evenly; each part has its own pace
            addUpdateListener {
                val now = it.animatedValue as Float
                at += if (now < PATIENCE_MS) minOf(now - before, STEP_MS) else now - before
                before = now
                if (at < DURATION_MS) show(at) else finish()
            }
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
        val b = part(ms, 0f, 220f)
        if (b != behind) {
            behind = b
            refresh()
        }
    }

    private fun part(ms: Float, from: Float, to: Float) = ((ms - from) / (to - from)).coerceIn(0f, 1f)

    private companion object {
        const val DURATION_MS = 300f
        const val FIRST_MS = 16f

        /** What one frame may show of it at most: that's two on the phone's 120 Hz screen, one on a 60 Hz one. */
        const val STEP_MS = 17f

        /** On a phone that is slow all the time it goes on by the clock after this. */
        const val PATIENCE_MS = 2 * DURATION_MS
        const val LONGEST_MS = 1_400f

        /** A short lift, most of the way in the first third, then settling. */
        val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}
