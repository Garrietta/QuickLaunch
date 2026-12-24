package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.results.Look
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.RowButton

/** Something in the results that shows a [Result] and can be selected with a keyboard. */
abstract class ResultHolder(val view: View) {
    var result: Result? = null
        protected set

    /** Icon cache key this holder is waiting for or showing. */
    var iconKey: String? = null
        protected set

    abstract fun setIcon(bitmap: Bitmap?)

    fun setSelected(selected: Boolean) {
        view.isSelected = selected
    }

    open fun unbind() {
        result = null
        iconKey = null
        view.isSelected = false
    }
}

/** View holder over row_result.xml. Binding does only setText/setImage*; never decodes or draws. */
class ResultRow(view: View) : ResultHolder(view) {
    private val icon: ImageView = view.findViewById(R.id.icon)
    private val label: TextView = view.findViewById(R.id.label)
    private val texts: View = label.parent as View
    private val subtitle: TextView = view.findViewById(R.id.subtitle)
    private val badge: TextView = view.findViewById(R.id.badge)
    private val buttons = arrayOf<ImageView>(view.findViewById(R.id.button_one), view.findViewById(R.id.button_two))

    private val res = view.resources
    private val density = res.displayMetrics.density
    private val tint = ColorStateList.valueOf(view.context.getColor(R.color.text_primary))
    private val quietTint = ColorStateList.valueOf(view.context.getColor(R.color.text_secondary))
    private var look: Look? = null

    /** Tap on one of the row's own buttons. */
    var onButton: ((Result, RowButton, View) -> Unit)? = null

    init {
        for ((i, b) in buttons.withIndex()) {
            b.setOnClickListener { v ->
                val r = result ?: return@setOnClickListener
                r.buttons.getOrNull(i)?.let { onButton?.invoke(r, it, v) }
            }
        }
    }

    fun bind(r: Result, bitmap: Bitmap?) {
        result = r
        iconKey = r.icon.key
        shape(r.look)
        label.text = r.title
        label.alpha = if (r.entry?.paused == true || !r.enabled) 0.6f else 1f
        text(subtitle, r.subtitle)
        text(badge, r.badge)
        for ((i, view) in buttons.withIndex()) {
            val b = r.buttons.getOrNull(i)
            if (b == null) {
                view.visibility = View.GONE
            } else {
                view.visibility = View.VISIBLE
                view.setImageResource(b.glyph)
                view.contentDescription = b.description
                view.setBackgroundResource(if (b.filled) R.drawable.bg_round_filled else R.drawable.bg_round)
                view.imageTintList = if (b.filled) tint else quietTint
            }
        }
        setIcon(bitmap)
    }

    private fun text(v: TextView, s: CharSequence?) {
        if (s.isNullOrEmpty()) {
            v.visibility = View.GONE
        } else {
            v.text = s
            v.visibility = View.VISIBLE
        }
    }

    /** Sizes for this kind of row. The best match's icon is larger, but labels still start at the same place. */
    private fun shape(l: Look) {
        if (l == look) return
        look = l
        view.layoutParams = view.layoutParams.apply {
            height = res.getDimensionPixelSize(
                when (l) {
                    Look.TOP -> R.dimen.row_top_height
                    Look.ROW -> R.dimen.row_height
                    Look.COMPACT -> R.dimen.row_compact_height
                    Look.ANSWER -> R.dimen.row_answer_height
                },
            )
        }
        val top = l == Look.TOP
        val iconSize = if (top) dp(46f) else res.getDimensionPixelSize(R.dimen.icon_row)
        icon.layoutParams = icon.layoutParams.apply {
            width = iconSize
            height = iconSize
        }
        view.setPaddingRelative(dp(if (top) 6f else 10f), 0, view.paddingEnd, 0)
        texts.layoutParams = (texts.layoutParams as ViewGroup.MarginLayoutParams).apply { marginStart = dp(if (top) 9f else 13f) }
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, when (l) { Look.TOP -> 18f; Look.ANSWER -> 24f; else -> 16f })
        label.typeface = if (l == Look.TOP || l == Look.ANSWER) MEDIUM else Typeface.DEFAULT
    }

    override fun setIcon(bitmap: Bitmap?) {
        val spec = result?.icon
        val glyph = if (bitmap == null) spec?.placeholder ?: 0 else 0
        when {
            bitmap != null -> {
                tile(0, 0, null)
                icon.setImageBitmap(bitmap)
            }
            glyph == 0 -> {
                tile(R.drawable.bg_icon_placeholder, 0, null)
                icon.setImageDrawable(null)
            }
            else -> {
                // One-line rows show a bare glyph; taller ones put it on a tile the size of an app icon.
                if (look == Look.COMPACT) tile(0, dp(8.5f), quietTint) else tile(R.drawable.bg_tile, dp(if (look == Look.TOP) 12f else 9f), tint)
                icon.setImageResource(glyph)
            }
        }
        icon.alpha = if (result?.entry?.paused == true) 0.45f else 1f
    }

    private fun tile(background: Int, padding: Int, tintList: ColorStateList?) {
        if (background == 0) icon.background = null else icon.setBackgroundResource(background)
        icon.imageTintList = tintList
        icon.setPadding(padding, padding, padding, padding)
    }

    private fun dp(v: Float) = (v * density + 0.5f).toInt()

    private companion object {
        val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}

/** An app in the grid: icon with its name underneath. */
class AppCell(parent: ViewGroup) : ResultHolder(create(parent)) {
    private val icon = (view as ViewGroup).getChildAt(0) as ImageView
    private val label = (view as ViewGroup).getChildAt(1) as TextView

    fun bind(r: Result, bitmap: Bitmap?) {
        result = r
        iconKey = r.icon.key
        label.text = r.title
        label.alpha = if (r.entry?.paused == true) 0.6f else 1f
        view.contentDescription = r.title
        setIcon(bitmap)
    }

    override fun setIcon(bitmap: Bitmap?) {
        if (bitmap != null) {
            icon.background = null
            icon.setImageBitmap(bitmap)
        } else {
            icon.setBackgroundResource(R.drawable.bg_icon_placeholder)
            icon.setImageDrawable(null)
        }
        icon.alpha = if (result?.entry?.paused == true) 0.45f else 1f
    }

    companion object {
        private const val LABEL_SP = 12f

        /** Icon and name with a little air around them, whatever the text size is set to. */
        fun height(c: Context): Int {
            val m = c.resources.displayMetrics
            val text = Paint().apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, LABEL_SP, m) }.fontMetricsInt
            return c.resources.getDimensionPixelSize(R.dimen.icon_size) + text.descent - text.ascent + (15 * m.density).toInt()
        }

        private fun create(parent: ViewGroup): View {
            val c = parent.context
            val d = c.resources.displayMetrics.density
            val box = android.widget.LinearLayout(c)
            box.orientation = android.widget.LinearLayout.VERTICAL
            box.gravity = android.view.Gravity.CENTER_HORIZONTAL
            box.setPadding((2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt(), 0)
            box.setBackgroundResource(R.drawable.bg_row)
            box.isClickable = true
            val icon = ImageView(c)
            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            val size = c.resources.getDimensionPixelSize(R.dimen.icon_size)
            box.addView(icon, android.widget.LinearLayout.LayoutParams(size, size))
            val label = TextView(c)
            label.setTextColor(c.getColor(R.color.text_primary))
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_SP)
            label.maxLines = 1
            label.ellipsize = android.text.TextUtils.TruncateAt.END
            label.gravity = android.view.Gravity.CENTER_HORIZONTAL
            label.includeFontPadding = false
            val lp = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = (5 * d).toInt()
            box.addView(label, lp)
            return box
        }
    }
}

/** A chip: small icon and a word or two. */
class ChipHolder(parent: ViewGroup) : ResultHolder(create(parent)) {
    private val icon = (view as ViewGroup).getChildAt(0) as ImageView
    private val label = (view as ViewGroup).getChildAt(1) as TextView
    private val tint = ColorStateList.valueOf(view.context.getColor(R.color.text_secondary))

    fun bind(r: Result, bitmap: Bitmap?) {
        result = r
        iconKey = r.icon.key
        label.text = r.title
        setIcon(bitmap)
    }

    override fun setIcon(bitmap: Bitmap?) {
        val glyph = result?.icon?.placeholder ?: 0
        if (bitmap != null) {
            icon.imageTintList = null
            icon.setImageBitmap(bitmap)
        } else {
            icon.imageTintList = tint
            if (glyph != 0) icon.setImageResource(glyph) else icon.setImageDrawable(null)
        }
        icon.visibility = if (result?.icon is IconSpec.App || glyph != 0 || bitmap != null) View.VISIBLE else View.GONE
    }

    private companion object {
        fun create(parent: ViewGroup): View {
            val c = parent.context
            val d = c.resources.displayMetrics.density
            val box = android.widget.LinearLayout(c)
            box.gravity = android.view.Gravity.CENTER_VERTICAL
            box.setBackgroundResource(R.drawable.bg_chip)
            box.isClickable = true
            box.setPadding((10 * d).toInt(), 0, (14 * d).toInt(), 0)
            val icon = ImageView(c)
            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            box.addView(icon, android.widget.LinearLayout.LayoutParams((19 * d).toInt(), (19 * d).toInt()))
            val label = TextView(c)
            label.setTextColor(c.getColor(R.color.text_primary))
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            label.maxLines = 1
            label.maxWidth = (190 * d).toInt()
            label.ellipsize = android.text.TextUtils.TruncateAt.END
            val lp = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginStart = (7 * d).toInt()
            box.addView(label, lp)
            return box
        }
    }
}
