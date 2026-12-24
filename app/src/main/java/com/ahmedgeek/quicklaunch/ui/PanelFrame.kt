package com.ahmedgeek.quicklaunch.ui

import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ahmedgeek.quicklaunch.R

/**
 * Where the card sits and how much room the results get: under the status bar, clear of the keyboard,
 * full width on a phone and a centered card on anything wider. Recomputed on every inset or size change
 * (keyboard, folding, rotation, DeX windows).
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

    /** The keyboard was asked for and is on its way. */
    private var expecting = false
    private val noKeyboard = Runnable {
        if (!expecting) return@Runnable
        expecting = false
        keyboardHeight = 0 // a floating one, or none at all: nothing to keep free next time
        ViewCompat.requestApplyInsets(windowRoot)
    }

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

    init {
        columns = columnsIn(minOf(res.displayMetrics.widthPixels - side * 2, maxWidth)) // until the real width is known
        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { _, insets ->
            val bars: Insets = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime: Insets = insets.getInsets(WindowInsetsCompat.Type.ime())
            keyboardVisible = ime.bottom > bars.bottom
            if (keyboardVisible) {
                expecting = false
                keyboardHeight = ime.bottom
            }
            arrange(bars, if (expecting) maxOf(ime.bottom, usualKeyboard()) else ime.bottom)
            insets
        }
        val again = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) ViewCompat.requestApplyInsets(windowRoot)
        }
        windowRoot.addOnLayoutChangeListener(again)
        searchBar.addOnLayoutChangeListener(again) // grows with a long prompt
        keysHint.addOnLayoutChangeListener(again)
    }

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
    fun expectKeyboard() {
        expecting = true
        windowRoot.removeCallbacks(noKeyboard)
        windowRoot.postDelayed(noKeyboard, 1_000)
    }

    /** The panel is closing; a keyboard that hasn't come yet says nothing about the next time. */
    fun onHidden() {
        expecting = false
        windowRoot.removeCallbacks(noKeyboard)
    }

    private fun arrange(bars: Insets, keyboard: Int) {
        val w = if (windowRoot.width > 0) windowRoot.width else res.displayMetrics.widthPixels
        val h = windowHeight()
        val bottom = maxOf(bars.bottom, keyboard) + bottomGap
        if (stage.paddingLeft != bars.left || stage.paddingRight != bars.right || stage.paddingBottom != bottom) {
            stage.setPadding(bars.left, 0, bars.right, bottom)
        }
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
        scroll.maxHeight = maxOf(rowHeight, h - top - bottom - bar - hint)
        val fit = columnsIn(width)
        if (fit != columns) {
            columns = fit
            onColumnsChanged?.invoke()
        }
    }

    private fun columnsIn(cardWidth: Int) = ((cardWidth - cardPadding * 2) / cellWidth).coerceIn(4, 10)

    fun hideKeyboard(input: View) {
        if (keyboardVisible) KeyboardUtil.hideIme(input)
    }

    /** Search box at the top with results under it, or just above the keyboard with results over it. */
    fun setBarAtBottom(bottom: Boolean) {
        (card.layoutParams as FrameLayout.LayoutParams).gravity = (if (bottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        val wanted = if (bottom) 1 else 0
        if (content.indexOfChild(searchBar) == wanted) return
        content.removeView(searchBar)
        content.addView(searchBar, wanted)
        val pad = cardPadding
        scroll.setPadding(0, if (bottom) pad else 0, 0, if (bottom) 0 else pad)
    }
}
