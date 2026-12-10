package com.ahmedgeek.quicklaunch.ui

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.ahmedgeek.quicklaunch.R

/**
 * Long-press menu for a result row, drawn inside the panel's own window.
 *
 * Not a PopupWindow: a focusable popup takes window focus from the overlay, and the overlay treats
 * focus loss as "something else is on top, go away". Instead a full-size transparent catcher is added
 * over the whole root and the menu on top of it, so the first tap anywhere else only closes the menu,
 * never launches a row or dismisses the panel. Both views are created once and re-attached per show.
 */
class RowMenu(private val root: FrameLayout) {
    /** One line of the menu. */
    class Item(val iconRes: Int, val label: CharSequence, val action: () -> Unit)

    private val catcher = View(root.context).apply {
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        isClickable = true
        // Just under the menu but above the card: touch order follows elevation, and this has no outline, so no shadow.
        elevation = root.resources.getDimension(R.dimen.menu_elevation) - 1f
        setOnClickListener { hide() }
    }
    private val inflater = LayoutInflater.from(root.context)

    // Absolute gravity on purpose: the menu is placed by window coordinates, which are already resolved for RTL.
    @SuppressLint("RtlHardcoded")
    private val menu: LinearLayout = (inflater.inflate(R.layout.menu_row, root, false) as LinearLayout).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT,
        )
    }
    private val title: TextView = menu.findViewById(R.id.menu_title)
    private val gap = root.resources.getDimensionPixelSize(R.dimen.menu_gap)
    private val itemViews = ArrayList<TextView>()

    var isShowing = false
        private set

    /** Applies One UI's blur to the menu surface; returns whether it took. Tried once, on first show. */
    var blur: ((View) -> Boolean)? = null
    private var blurTried = false

    /** Show [items] under [heading], hanging off [anchor] (the row): below it when it fits, above it otherwise. */
    fun show(heading: CharSequence, items: List<Item>, anchor: View) {
        if (items.isEmpty()) return
        if (isShowing) hide()
        isShowing = true
        title.text = heading
        while (itemViews.size < items.size) {
            itemViews.add(inflater.inflate(R.layout.menu_item, menu, false) as TextView)
        }
        // Drop old items (everything after the title) and add this menu's.
        while (menu.childCount > 1) menu.removeViewAt(1)
        for ((i, item) in items.withIndex()) {
            val tv = itemViews[i]
            tv.text = item.label
            tv.setCompoundDrawablesRelativeWithIntrinsicBounds(item.iconRes, 0, 0, 0)
            tv.setOnClickListener {
                hide()
                item.action()
            }
            menu.addView(tv)
        }
        root.addView(catcher)
        root.addView(menu)
        if (!blurTried) {
            blurTried = true
            if (blur?.invoke(menu) == true) menu.setBackgroundResource(R.drawable.bg_menu_blur)
        }

        // Position relative to the root's content box, where FrameLayout lays out a top|left child.
        val rootPos = IntArray(2).also { root.getLocationInWindow(it) }
        val anchorPos = IntArray(2).also { anchor.getLocationInWindow(it) }
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        menu.measure(spec, spec)
        val w = menu.measuredWidth
        val h = menu.measuredHeight
        val contentLeft = root.paddingLeft
        val contentRight = root.width - root.paddingRight
        val contentBottom = root.height - root.paddingBottom

        val anchorX = anchorPos[0] - rootPos[0]
        val anchorY = anchorPos[1] - rootPos[1]
        val x = (anchorX + anchor.paddingLeft).coerceIn(contentLeft, maxOf(contentLeft, contentRight - w))
        val below = anchorY + anchor.height + gap
        val y = if (below + h <= contentBottom) below else maxOf(root.paddingTop, anchorY - gap - h)
        menu.translationX = (x - contentLeft).toFloat()
        menu.translationY = (y - root.paddingTop).toFloat()
    }

    fun hide() {
        if (!isShowing) return
        isShowing = false
        root.removeView(menu)
        root.removeView(catcher)
    }
}
