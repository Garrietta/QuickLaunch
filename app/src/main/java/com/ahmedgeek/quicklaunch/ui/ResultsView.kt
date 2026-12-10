package com.ahmedgeek.quicklaunch.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.Section

/**
 * The result list: section headers and rows from small pools, no adapter, no animations. Rows are
 * re-bound in place on every keystroke; children are only re-added when the sequence of headers and
 * rows changes shape. Selection is an index over the rows (headers are not selectable).
 */
class ResultsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val inflater = LayoutInflater.from(context)
    private val placeholder = ContextCompat.getDrawable(context, R.drawable.bg_icon_placeholder)!!
    private val rowPool = ArrayList<ResultRow>()
    private val headerPool = ArrayList<TextView>()
    /** Rows currently bound, in display order. */
    private val bound = ArrayList<ResultRow>()
    private val desired = ArrayList<View>()
    private var selectedIndex = -1

    var iconLoader: IconLoader? = null
    var onRowClick: ((Result) -> Unit)? = null
    /** Long press fired, finger still down: show the row's context menu. */
    var onRowLongPress: ((Result, View) -> Unit)? = null
    /** Moved after the long press while still held: return true if a drag was started. */
    var onRowDrag: ((Result, View) -> Boolean)? = null
    /** Tap on a row's trailing button (pin or fill); the view is passed for haptic feedback. */
    var onTrailingClick: ((Result, View) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    val rowCount: Int get() = bound.size

    fun resultAt(index: Int): Result? = bound.getOrNull(index)?.result

    init {
        orientation = VERTICAL
    }

    private fun row(i: Int): ResultRow {
        while (rowPool.size <= i) {
            val v = inflater.inflate(R.layout.row_result, this, false)
            val row = ResultRow(v, placeholder)
            v.setOnClickListener { row.result?.let { r -> if (r.enabled) onRowClick?.invoke(r) } }
            installLongPress(v, row)
            row.trailing.setOnClickListener { row.result?.let { r -> onTrailingClick?.invoke(r, row.trailing) } }
            rowPool.add(row)
        }
        return rowPool[i]
    }

    private fun header(i: Int): TextView {
        while (headerPool.size <= i) headerPool.add(inflater.inflate(R.layout.section_header, this, false) as TextView)
        return headerPool[i]
    }

    /**
     * The long press opens the context menu at once and keeps the row armed while the finger is down.
     * Move past the touch slop from there and an app row starts a system drag (split screen).
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun installLongPress(v: View, row: ResultRow) {
        var armed = false
        var downX = 0f
        var downY = 0f
        v.setOnLongClickListener {
            val r = row.result ?: return@setOnLongClickListener false
            armed = true
            v.parent?.requestDisallowInterceptTouchEvent(true)
            onRowLongPress?.invoke(r, v)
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
                    row.result?.let { r -> if (r.entry != null) onRowDrag?.invoke(r, v) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> armed = false
            }
            false
        }
    }

    fun bind(sections: List<Section>, selected: Int, onIcon: (String, Bitmap) -> Unit) {
        if (selectedIndex in bound.indices) bound[selectedIndex].setSelected(false)
        for (r in bound) r.unbind()
        bound.clear()
        desired.clear()
        var rows = 0
        var headers = 0
        val loader = iconLoader
        for (sec in sections) {
            if (sec.results.isEmpty()) continue
            sec.title?.let { t ->
                val h = header(headers++)
                h.text = t
                desired.add(h)
            }
            for (r in sec.results) {
                val row = row(rows++)
                val key = iconKey(r)
                val cached = key?.let { loader?.peek(it) }
                row.bind(r, cached)
                if (key != null) row.view.tag = key
                if (cached == null && loader != null && key != null) {
                    when (val spec = r.icon) {
                        is IconSpec.App -> loader.request(spec.entry, onIcon)
                        is IconSpec.Glyph -> {}
                        else -> loader.requestSpec(spec, key, onIcon)
                    }
                }
                bound.add(row)
                desired.add(row.view)
            }
        }
        if (!sameChildren()) {
            removeAllViews()
            for (v in desired) addView(v)
        }
        selectedIndex = -1
        setSelected(selected)
    }

    private fun sameChildren(): Boolean {
        if (childCount != desired.size) return false
        for (i in desired.indices) if (getChildAt(i) !== desired[i]) return false
        return true
    }

    /** Icon cache key: apps by entry key, other apps' icons by package, sites by host, people by id. */
    private fun iconKey(r: Result): String? = when (val s = r.icon) {
        is IconSpec.App -> s.entry.key
        is IconSpec.Package -> "pkg|" + s.packageName
        is IconSpec.Favicon -> "fav|" + s.host
        is IconSpec.Person -> s.contact.key
        is IconSpec.LinkHandler -> "link|" + s.url
        is IconSpec.Glyph -> null
    }

    fun setSelected(index: Int) {
        if (index == selectedIndex) return
        if (selectedIndex in bound.indices) bound[selectedIndex].setSelected(false)
        selectedIndex = index
        if (index in bound.indices) {
            bound[index].setSelected(true)
            (parent as? ResultsScroll)?.reveal(bound[index].view, first = index == 0)
        }
    }

    /** Called on main when an icon finishes loading; applies to every row still showing that key. */
    fun onIconLoaded(key: String, bitmap: Bitmap) {
        for (row in bound) if (row.iconKey == key) row.setIcon(bitmap)
    }
}
