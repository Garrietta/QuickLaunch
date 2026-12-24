package com.ahmedgeek.quicklaunch.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.results.Layout
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.RowButton
import com.ahmedgeek.quicklaunch.results.Section
import com.ahmedgeek.quicklaunch.results.Target

/**
 * The results: groups of rows, app grids and lines of chips, built from small pools with no adapter and
 * no animations. Views are re-bound in place on every keystroke; children are only re-added when the
 * sequence of groups changes shape. Everything tappable is also in one ordered list, which is what a
 * keyboard's arrows and Enter move through.
 */
class ResultsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val inflater = LayoutInflater.from(context)
    private val rowPool = ArrayList<ResultRow>()
    private val gridPool = ArrayList<AppGrid>()
    private val stripPool = ArrayList<ChipStrip>()
    private val headerPool = ArrayList<View>()
    private val gapPool = ArrayList<View>()
    private val desired = ArrayList<View>()

    /** Everything tappable, in reading order, and the visual line each one is on. */
    private val holders = ArrayList<ResultHolder>()
    private val lineOf = ArrayList<Int>()
    private var selectedIndex = -1

    /** How many app icons fit side by side. */
    var columns = 5

    var iconLoader: IconLoader? = null
    var onClick: ((Result) -> Unit)? = null

    /** Tap on a row's own button, or a header's action; the view is passed for haptic feedback. */
    var onTarget: ((Target, View) -> Unit)? = null

    /** Long press fired, finger still down: show the context menu. */
    var onLongPress: ((Result, View) -> Unit)? = null

    /** Moved after the long press while still held: return true if a drag was started. */
    var onDrag: ((Result, View) -> Boolean)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    val count: Int get() = holders.size

    fun resultAt(index: Int): Result? = holders.getOrNull(index)?.result

    init {
        orientation = VERTICAL
    }

    // ---- Pools ---------------------------------------------------------------------------------

    private fun row(i: Int): ResultRow {
        while (rowPool.size <= i) {
            val row = ResultRow(inflater.inflate(R.layout.row_result, this, false))
            row.onButton = { _, b: RowButton, v -> onTarget?.invoke(b.target, v) }
            listen(row)
            rowPool.add(row)
        }
        return rowPool[i]
    }

    private fun grid(i: Int): AppGrid {
        while (gridPool.size <= i) gridPool.add(AppGrid(context))
        return gridPool[i]
    }

    private fun strip(i: Int): ChipStrip {
        while (stripPool.size <= i) stripPool.add(ChipStrip(context))
        return stripPool[i]
    }

    private fun header(i: Int): View {
        while (headerPool.size <= i) headerPool.add(inflater.inflate(R.layout.section_header, this, false))
        return headerPool[i]
    }

    private fun gap(i: Int): View {
        while (gapPool.size <= i) {
            val v = View(context)
            v.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, resources.getDimensionPixelSize(R.dimen.group_gap))
            gapPool.add(v)
        }
        return gapPool[i]
    }

    // ---- Touch ---------------------------------------------------------------------------------

    /**
     * Tap, long press, and "long press then move". The long press opens the context menu at once and
     * stays armed while the finger is down; move past the touch slop from there and an app starts a
     * system drag (split screen).
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun listen(holder: ResultHolder) {
        val v = holder.view
        var armed = false
        var downX = 0f
        var downY = 0f
        v.setOnClickListener { holder.result?.let { r -> if (r.enabled) onClick?.invoke(r) } }
        v.setOnLongClickListener {
            val r = holder.result ?: return@setOnLongClickListener false
            armed = true
            v.parent?.requestDisallowInterceptTouchEvent(true)
            onLongPress?.invoke(r, v)
            true
        }
        v.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    armed = false
                    downX = ev.x
                    downY = ev.y
                }
                MotionEvent.ACTION_MOVE -> if (armed && (Math.abs(ev.x - downX) > touchSlop || Math.abs(ev.y - downY) > touchSlop)) {
                    armed = false
                    holder.result?.let { r -> if (r.entry != null) onDrag?.invoke(r, v) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> armed = false
            }
            false
        }
    }

    // ---- Binding -------------------------------------------------------------------------------

    fun bind(sections: List<Section>, onIcon: (String, Bitmap) -> Unit) {
        if (selectedIndex in holders.indices) holders[selectedIndex].setSelected(false)
        for (h in holders) h.unbind()
        holders.clear()
        lineOf.clear()
        desired.clear()
        var rows = 0
        var grids = 0
        var strips = 0
        var headers = 0
        var gaps = 0
        var line = 0
        var first = true
        for (sec in sections) {
            if (sec.results.isEmpty()) continue
            if (sec.title != null) {
                val h = header(headers++)
                h.findViewById<TextView>(R.id.section_title).text = sec.title
                val action = h.findViewById<TextView>(R.id.section_action)
                val a = sec.action
                action.visibility = if (a == null) View.GONE else View.VISIBLE
                action.text = a?.first
                action.setOnClickListener { v -> a?.let { onTarget?.invoke(it.second, v) } }
                desired.add(h)
            } else if (!first) {
                desired.add(gap(gaps++))
            }
            first = false
            when (sec.layout) {
                Layout.ROWS -> for (r in sec.results) {
                    val row = row(rows++)
                    row.bind(r, icon(r, onIcon))
                    add(row, line++)
                    desired.add(row.view)
                }
                Layout.GRID -> {
                    val g = grid(grids++)
                    val shown = sec.results.take(columns * sec.maxLines)
                    g.bind(shown, columns) { icon(it, onIcon) }
                    for ((i, cell) in g.shown.withIndex()) add(cell, line + i / columns)
                    line += (shown.size + columns - 1) / columns
                    desired.add(g)
                }
                Layout.CHIPS -> {
                    val s = strip(strips++)
                    s.bind(sec.lead, sec.results) { icon(it, onIcon) }
                    for (chip in s.shown) add(chip, line)
                    line++
                    desired.add(s)
                }
            }
        }
        // What is in place already stays: a list that only got longer doesn't move, not even under a finger.
        var same = 0
        while (same < childCount && same < desired.size && getChildAt(same) === desired[same]) same++
        if (same < childCount) removeViews(same, childCount - same)
        for (i in same until desired.size) addView(desired[i])
        selectedIndex = -1
    }

    private fun add(h: ResultHolder, line: Int) {
        holders.add(h)
        lineOf.add(line)
    }

    /** The cached icon, or null after asking for it to be loaded. */
    private fun icon(r: Result, onIcon: (String, Bitmap) -> Unit): Bitmap? {
        val key = r.icon.key ?: return null
        val loader = iconLoader ?: return null
        loader.peek(key)?.let { return it }
        loader.request(r.icon, key, onIcon)
        return null
    }

    /** Called on main when an icon finishes loading; applies to everything still showing that key. */
    fun onIconLoaded(key: String, bitmap: Bitmap) {
        for (h in holders) if (h.iconKey == key) h.setIcon(bitmap)
    }

    // ---- Selection -----------------------------------------------------------------------------

    /** Highlight one result. [reveal] also scrolls it into view; leave it off when only the list changed. */
    fun setSelected(index: Int, reveal: Boolean) {
        if (selectedIndex in holders.indices) holders[selectedIndex].setSelected(false)
        selectedIndex = index
        val h = holders.getOrNull(index) ?: return
        h.setSelected(true)
        if (!reveal) return
        (h.view.parent?.parent as? HorizontalScrollView)?.let { strip ->
            strip.post { strip.smoothScrollTo((h.view.left - strip.width / 3).coerceAtLeast(0), 0) }
        }
        (parent as? ResultsScroll)?.reveal(h.view, first = lineOf[index] == 0)
    }

    /** The result one line up or down from [index], in the nearest column. */
    fun vertical(index: Int, delta: Int): Int {
        if (holders.isEmpty()) return -1
        if (index !in holders.indices) return if (delta > 0) 0 else holders.size - 1
        val target = lineOf[index] + delta
        val here = center(holders[index].view)
        var best = -1
        var bestDistance = Int.MAX_VALUE
        for (i in holders.indices) {
            if (lineOf[i] != target) continue
            val d = Math.abs(center(holders[i].view) - here)
            // Coming from a full-width row, go to the first item of the line rather than its middle one.
            val score = if (holders[index].view is LinearLayout && holders[index] is ResultRow) i else d
            if (score < bestDistance) {
                bestDistance = score
                best = i
            }
        }
        return if (best >= 0) best else index
    }

    /** Whether the result shares its line with others, so left and right mean something. */
    fun sideways(index: Int, delta: Int): Int {
        val next = index + delta
        return if (index in holders.indices && next in holders.indices && lineOf[next] == lineOf[index]) next else index
    }

    private fun center(v: View): Int {
        var x = v.width / 2
        var p: View = v
        while (p !== this) {
            x += p.left - p.scrollX
            p = p.parent as? View ?: break
        }
        return x
    }

    // ---- Groups --------------------------------------------------------------------------------

    /** App icons in equal columns. */
    private inner class AppGrid(context: Context) : ViewGroup(context) {
        private val pool = ArrayList<AppCell>()
        val shown = ArrayList<AppCell>()
        private var cols = 1
        private val cellHeight = AppCell.height(context)

        init {
            val side = resources.getDimensionPixelSize(R.dimen.card_padding)
            setPadding(side, 0, side, 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        fun bind(results: List<Result>, columns: Int, icon: (Result) -> Bitmap?) {
            shown.clear()
            cols = columns
            for ((i, r) in results.withIndex()) {
                while (pool.size <= i) {
                    val cell = AppCell(this)
                    listen(cell)
                    addView(cell.view)
                    pool.add(cell)
                }
                val cell = pool[i]
                cell.bind(r, icon(r))
                cell.view.visibility = View.VISIBLE
                shown.add(cell)
            }
            for (i in results.size until pool.size) {
                pool[i].unbind()
                pool[i].view.visibility = View.GONE
            }
            requestLayout()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val cell = MeasureSpec.makeMeasureSpec((w - paddingLeft - paddingRight) / cols, MeasureSpec.EXACTLY)
            val h = MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY)
            for (c in shown) c.view.measure(cell, h)
            setMeasuredDimension(w, cellHeight * ((shown.size + cols - 1) / cols))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val width = (r - l - paddingLeft - paddingRight) / cols
            val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
            for ((i, c) in shown.withIndex()) {
                val col = i % cols
                val x = paddingLeft + (if (rtl) cols - 1 - col else col) * width
                val y = (i / cols) * cellHeight
                c.view.layout(x, y, x + width, y + cellHeight)
            }
        }
    }

    /** Chips on one line, scrolling sideways when they don't fit. */
    private inner class ChipStrip(context: Context) : HorizontalScrollView(context) {
        private val line = LinearLayout(context)
        private val leadView = TextView(context)
        private val pool = ArrayList<ChipHolder>()
        val shown = ArrayList<ChipHolder>()
        private val chipHeight = resources.getDimensionPixelSize(R.dimen.chip_height)
        private val d = resources.displayMetrics.density

        init {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((18 * d).toInt())
            overScrollMode = OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, resources.getDimensionPixelSize(R.dimen.chip_strip_height))
            line.gravity = Gravity.CENTER_VERTICAL
            line.setPadding((16 * d).toInt(), 0, (8 * d).toInt(), 0)
            addView(line, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            leadView.setTextColor(context.getColor(R.color.text_secondary))
            leadView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = (4 * d).toInt()
            lp.marginEnd = (10 * d).toInt()
            line.addView(leadView, lp)
        }

        fun bind(lead: CharSequence?, results: List<Result>, icon: (Result) -> Bitmap?) {
            val sameAsBefore = shown.size == results.size && shown.indices.all { shown[it].result?.key == results[it].key }
            shown.clear()
            leadView.text = lead
            leadView.visibility = if (lead == null) View.GONE else View.VISIBLE
            for ((i, r) in results.withIndex()) {
                while (pool.size <= i) {
                    val chip = ChipHolder(line)
                    listen(chip)
                    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, chipHeight)
                    lp.marginEnd = (8 * d).toInt()
                    line.addView(chip.view, lp)
                    pool.add(chip)
                }
                val chip = pool[i]
                chip.bind(r, icon(r))
                chip.view.visibility = View.VISIBLE
                shown.add(chip)
            }
            for (i in results.size until pool.size) {
                pool[i].unbind()
                pool[i].view.visibility = View.GONE
            }
            if (!sameAsBefore) scrollTo(0, 0)
        }
    }
}
