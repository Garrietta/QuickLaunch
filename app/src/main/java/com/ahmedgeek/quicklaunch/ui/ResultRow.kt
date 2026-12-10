package com.ahmedgeek.quicklaunch.ui

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.results.Result
import com.ahmedgeek.quicklaunch.results.Trailing

/** View holder over row_result.xml. Binding does only setText/setImage*; never decodes or draws. */
class ResultRow(val view: View, private val placeholder: Drawable) {
    private val icon: ImageView = view.findViewById(R.id.icon)
    private val label: TextView = view.findViewById(R.id.label)
    private val subtitle: TextView = view.findViewById(R.id.subtitle)
    private val badge: TextView = view.findViewById(R.id.badge)
    private val enter: View = view.findViewById(R.id.enter)
    /** Trailing button: pin toggle on the selected app row, "fill the search box" arrow on suggestions. */
    val trailing: ImageView = view.findViewById(R.id.pin)
    private val pinFilled: Drawable = ContextCompat.getDrawable(view.context, R.drawable.ic_pin)!!
    private val pinOutline: Drawable = ContextCompat.getDrawable(view.context, R.drawable.ic_pin_outline)!!
    private val fill: Drawable = ContextCompat.getDrawable(view.context, R.drawable.ic_fill)!!
    private var selected = false

    private val glyphPadding = (view.resources.displayMetrics.density * 9f + 0.5f).toInt()
    private val glyphTint = ColorStateList.valueOf(ContextCompat.getColor(view.context, R.color.text_secondary))

    var result: Result? = null
        private set

    /** Icon cache key for this row: the app key, or the result key for everything else. */
    val iconKey: String? get() = view.tag as? String

    fun bind(r: Result, bitmap: Bitmap?) {
        result = r
        view.tag = r.key
        label.text = r.title
        val disabled = !r.enabled
        val paused = r.entry?.paused == true
        label.alpha = if (paused || disabled) 0.55f else 1f
        if (r.subtitle.isNullOrEmpty()) {
            subtitle.visibility = View.GONE
        } else {
            subtitle.text = r.subtitle
            subtitle.visibility = View.VISIBLE
        }
        if (r.badge.isNullOrEmpty()) {
            badge.visibility = View.GONE
        } else {
            badge.text = r.badge
            badge.visibility = View.VISIBLE
        }
        setIcon(bitmap)
        applyTrailing()
        view.visibility = View.VISIBLE
    }

    fun setIcon(bitmap: Bitmap?) {
        val r = result
        if (bitmap != null) {
            setGlyphMode(false)
            icon.setImageBitmap(bitmap)
        } else {
            when (val spec = r?.icon) {
                is IconSpec.App, null -> {
                    setGlyphMode(false)
                    icon.setImageDrawable(placeholder)
                }
                is IconSpec.Glyph -> glyph(spec.res)
                is IconSpec.Package -> glyph(spec.fallback)
                is IconSpec.Favicon -> glyph(R.drawable.ic_globe)
                is IconSpec.Person -> glyph(R.drawable.ic_person)
                is IconSpec.LinkHandler -> glyph(R.drawable.ic_link)
            }
        }
        icon.alpha = if (r?.entry?.paused == true) 0.45f else 1f
    }

    private fun glyph(res: Int) {
        setGlyphMode(true)
        icon.setImageResource(res)
    }

    /**
     * The pin lives on the selected app row only; the fill arrow on every suggestion row. The button is
     * never hidden via visibility, so the layout is stable; alpha and clickability flip together.
     */
    private fun applyTrailing() {
        val r = result
        when (r?.trailing) {
            Trailing.PIN -> {
                val e = r.entry
                val show = e != null && selected
                trailing.alpha = if (show) 1f else 0f
                trailing.isClickable = show // idle rows: taps fall through to the row and launch it
                if (e != null) {
                    val pinned = e.pinOrder >= 0
                    trailing.setImageDrawable(if (pinned) pinFilled else pinOutline)
                    trailing.contentDescription = view.resources.getText(if (pinned) R.string.unpin else R.string.pin)
                }
            }
            Trailing.FILL -> {
                trailing.alpha = 0.8f
                trailing.isClickable = true
                trailing.setImageDrawable(fill)
                trailing.contentDescription = view.resources.getText(R.string.fill_query)
            }
            else -> {
                trailing.alpha = 0f
                trailing.isClickable = false
            }
        }
    }

    /** App icons are full-bleed bitmaps; glyphs sit tinted inside the placeholder tile like the setup rows. */
    private fun setGlyphMode(glyph: Boolean) {
        if (glyph) {
            icon.background = placeholder
            icon.imageTintList = glyphTint
            icon.setPadding(glyphPadding, glyphPadding, glyphPadding, glyphPadding)
        } else if (icon.background != null) {
            icon.background = null
            icon.imageTintList = null
            icon.setPadding(0, 0, 0, 0)
        }
    }

    fun unbind() {
        result = null
        view.tag = null
        view.isSelected = false
        selected = false
        enter.visibility = View.INVISIBLE
        applyTrailing()
    }

    fun setSelected(selected: Boolean) {
        this.selected = selected
        view.isSelected = selected
        enter.visibility = if (selected) View.VISIBLE else View.INVISIBLE
        applyTrailing()
    }
}
