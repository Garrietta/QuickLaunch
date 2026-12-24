package com.ahmedgeek.quicklaunch.ui

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.ahmedgeek.quicklaunch.R

/**
 * Long-press menu, drawn inside the panel's own window: a solid sheet, with everything behind it blurred
 * and faded while it is open.
 *
 * Not a PopupWindow: a focusable popup takes window focus from the overlay, and the overlay treats focus
 * loss as "something else is on top, go away". Instead a full-size transparent catcher is added over the
 * stage and the menu on top of it, so the first tap anywhere else only closes the menu, never launches a
 * row or dismisses the panel.
 */
class RowMenu(
    private val stage: FrameLayout,
    /** What gets blurred while the menu is open. */
    private val behind: View,
) {
    /** One line of the menu, or one icon of its strip. [glyph] is used unless there is an [icon]. */
    class Item(val glyph: Int, val label: CharSequence, val icon: Bitmap? = null, val danger: Boolean = false, val action: () -> Unit)

    private val context = stage.context
    private val density = context.resources.displayMetrics.density
    private val catcher = View(context).apply {
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        isClickable = true
        // Just under the menu but above the card: touch order follows elevation, and this has no outline, so no shadow.
        elevation = context.resources.getDimension(R.dimen.menu_elevation) - 1f
        setOnClickListener { hide() }
    }

    // Absolute gravity on purpose: the menu is placed by window coordinates, which are already resolved for RTL.
    @SuppressLint("RtlHardcoded")
    private val menu: ResultsScroll = (LayoutInflater.from(context).inflate(R.layout.menu_row, stage, false) as ResultsScroll).apply {
        layoutParams = FrameLayout.LayoutParams(
            context.resources.getDimensionPixelSize(R.dimen.menu_width), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT,
        )
        isVerticalFadingEdgeEnabled = false
    }
    private val content: LinearLayout = menu.findViewById(R.id.menu_content)
    private val headerIcon: ImageView = menu.findViewById(R.id.menu_icon)
    private val headerTitle: TextView = menu.findViewById(R.id.menu_title)
    private val gap = context.resources.getDimensionPixelSize(R.dimen.menu_gap)
    private val primary = context.getColor(R.color.text_primary)
    private val secondary = context.getColor(R.color.text_secondary)
    private val danger = context.getColor(R.color.danger)

    var isShowing = false
        private set
    var onHide: (() -> Unit)? = null

    /**
     * Show [items] and the icon strip [tools] for what was pressed, next to [anchor]: below it when that
     * fits above the keyboard, otherwise above it, otherwise as low as it goes. [top] is the highest it may reach.
     */
    fun show(anchor: View, top: Int, title: CharSequence, icon: Bitmap?, glyph: Int, items: List<Item>, tools: List<Item>) {
        if (items.isEmpty() && tools.isEmpty()) return
        val again = isShowing
        if (again) detach()
        isShowing = true

        headerTitle.text = title
        if (icon != null) {
            headerIcon.imageTintList = null
            headerIcon.setImageBitmap(icon)
        } else {
            headerIcon.imageTintList = ColorStateList.valueOf(secondary)
            headerIcon.setImageResource(glyph)
        }
        headerIcon.visibility = if (icon == null && glyph == 0) View.GONE else View.VISIBLE
        while (content.childCount > 1) content.removeViewAt(1)
        if (tools.isNotEmpty()) content.addView(strip(tools))
        if (tools.isNotEmpty() && items.isNotEmpty()) content.addView(line())
        for (item in items) content.addView(row(item))

        focus(true)
        stage.addView(catcher)
        stage.addView(menu)
        place(anchor, top)
        if (!again) {
            menu.alpha = 0f
            menu.scaleX = 0.94f
            menu.scaleY = 0.94f
            menu.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(110).start()
        }
    }

    private fun place(anchor: View, top: Int) {
        val stagePos = IntArray(2).also { stage.getLocationInWindow(it) }
        val anchorPos = IntArray(2).also { anchor.getLocationInWindow(it) }
        val bottom = stage.height - stage.paddingBottom
        val width = menu.layoutParams.width
        menu.maxHeight = bottom - top
        menu.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(bottom - top, View.MeasureSpec.AT_MOST),
        )
        val h = menu.measuredHeight
        // Never past the sides of the card.
        val cardPos = IntArray(2).also { behind.getLocationInWindow(it) }
        val left = cardPos[0] - stagePos[0] + gap
        val right = left + behind.width - gap * 2
        val anchorX = anchorPos[0] - stagePos[0]
        val anchorY = anchorPos[1] - stagePos[1]
        // Full-width rows: line up with their left edge. Icons and chips: center on them.
        val wanted = if (anchor.width > width) anchorX + (8 * density).toInt() else anchorX + anchor.width / 2 - width / 2
        val x = wanted.coerceIn(left, maxOf(left, right - width))
        val below = anchorY + anchor.height + gap
        val above = anchorY - gap - h
        val y = when {
            below + h <= bottom -> below
            above >= top -> above
            else -> maxOf(top, bottom - h)
        }
        menu.pivotX = (anchorX + anchor.width / 2f - x).coerceIn(0f, width.toFloat())
        menu.pivotY = if (y >= anchorY) 0f else h.toFloat()
        menu.translationX = (x - stage.paddingLeft).toFloat()
        menu.translationY = (y - stage.paddingTop).toFloat()
    }

    /** The rows behind step back, so the menu's words are the only ones in focus. */
    private fun focus(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val r = 7 * density
            behind.setRenderEffect(if (on) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null)
        }
        behind.alpha = if (on) 0.5f else 1f
    }

    fun hide() {
        if (!isShowing) return
        detach()
        isShowing = false
        focus(false)
        onHide?.invoke()
    }

    private fun detach() {
        menu.animate().cancel()
        menu.alpha = 1f
        menu.scaleX = 1f
        menu.scaleY = 1f
        menu.scrollTo(0, 0)
        stage.removeView(menu)
        stage.removeView(catcher)
    }

    // ---- Pieces --------------------------------------------------------------------------------

    private fun press(item: Item) {
        hide()
        item.action()
    }

    private fun row(item: Item): View {
        val v = TextView(context)
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.resources.getDimensionPixelSize(R.dimen.menu_item_height)).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        }
        v.setBackgroundResource(R.drawable.bg_row)
        v.gravity = Gravity.CENTER_VERTICAL
        v.setPaddingRelative(dp(12), 0, dp(12), 0)
        v.compoundDrawablePadding = dp(14)
        v.setTextColor(if (item.danger) danger else primary)
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
        v.maxLines = 1
        v.ellipsize = TextUtils.TruncateAt.END
        v.text = item.label
        v.setCompoundDrawablesRelative(picture(item, 22), null, null, null)
        v.setOnClickListener { press(item) }
        return v
    }

    private fun strip(items: List<Item>): View {
        val line = LinearLayout(context)
        line.setPadding(dp(6), 0, dp(6), dp(2))
        for (item in items) {
            val v = TextView(context)
            v.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
            v.setBackgroundResource(R.drawable.bg_row)
            v.gravity = Gravity.CENTER
            v.setPadding(0, dp(9), 0, dp(4))
            v.compoundDrawablePadding = dp(4)
            v.setTextColor(if (item.danger) danger else secondary)
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            v.maxLines = 1
            v.text = item.label
            v.setCompoundDrawables(null, picture(item, 22), null, null)
            v.setOnClickListener { press(item) }
            line.addView(v)
        }
        return line
    }

    private fun line(): View {
        val v = View(context)
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, (density * 0.75f).toInt())).apply {
            setMargins(dp(18), dp(3), dp(18), dp(3))
        }
        v.setBackgroundColor(context.getColor(R.color.divider))
        return v
    }

    private fun picture(item: Item, size: Int): Drawable? {
        val d: Drawable = if (item.icon != null) {
            BitmapDrawable(context.resources, item.icon)
        } else {
            (context.getDrawable(item.glyph) ?: return null).mutate().apply { setTint(if (item.danger) danger else primary) }
        }
        d.setBounds(0, 0, dp(size), dp(size))
        return d
    }

    private fun dp(v: Int) = (v * density + 0.5f).toInt()
}
