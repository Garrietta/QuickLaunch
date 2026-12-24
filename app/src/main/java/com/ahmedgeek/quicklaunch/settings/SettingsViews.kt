package com.ahmedgeek.quicklaunch.settings

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.ahmedgeek.quicklaunch.R

/** The pieces the settings list is made of: titled groups holding rows, switches, sliders and choices. */
class SettingsViews(private val activity: Activity, private val list: LinearLayout) {
    private val density = activity.resources.displayMetrics.density
    private var group: LinearLayout? = null

    fun px(v: Int) = (v * density + 0.5f).toInt()

    private fun color(id: Int) = activity.getColor(id)

    private fun words(text: CharSequence, size: Float, color: Int, bold: Boolean = false): TextView = TextView(activity).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** Starts a new group; rows added next go into it. */
    fun group(title: String?) {
        if (title != null) {
            val t = words(title, 14f, color(R.color.text_secondary), bold = true)
            t.setPadding(px(28), px(20), px(28), px(8))
            list.addView(t)
        } else {
            space(12)
        }
        val g = LinearLayout(activity)
        g.orientation = LinearLayout.VERTICAL
        g.setBackgroundResource(R.drawable.bg_settings_card)
        g.clipToOutline = true
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(px(14), 0, px(14), 0)
        list.addView(g, lp)
        group = g
    }

    fun note(text: CharSequence) {
        val t = words(text, 13f, color(R.color.text_secondary))
        t.setPadding(px(28), px(8), px(28), px(4))
        t.setLineSpacing(0f, 1.1f)
        list.addView(t)
    }

    fun space(h: Int) = list.addView(View(activity), LinearLayout.LayoutParams(1, px(h)))

    private fun put(v: View) {
        val g = group ?: return
        if (g.childCount > 0) {
            val line = View(activity)
            line.setBackgroundColor(color(R.color.divider))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, (density * 0.6f).toInt()))
            lp.setMargins(px(20), 0, px(20), 0)
            g.addView(line, lp)
        }
        g.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun frame(icon: Int): LinearLayout {
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = px(62)
        row.setPadding(px(20), px(11), px(18), px(11))
        if (icon != 0) {
            val i = ImageView(activity)
            i.setImageResource(icon)
            i.imageTintList = ColorStateList.valueOf(color(R.color.text_secondary))
            val lp = LinearLayout.LayoutParams(px(24), px(24))
            lp.marginEnd = px(16)
            row.addView(i, lp)
        }
        return row
    }

    private fun texts(row: LinearLayout, title: String, detail: CharSequence?): TextView {
        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.addView(words(title, 16.5f, color(R.color.text_primary)))
        val sub = words(detail ?: "", 13.5f, color(R.color.text_secondary))
        sub.setPadding(0, px(2), 0, 0)
        sub.visibility = if (detail.isNullOrEmpty()) View.GONE else View.VISIBLE
        box.addView(sub)
        row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return sub
    }

    /** [value] is shown in the accent color on the right; [done] shows a check mark there instead. */
    fun row(title: String, detail: CharSequence? = null, value: String? = null, icon: Int = 0, done: Boolean = false, onClick: (() -> Unit)? = null) {
        val row = frame(icon)
        texts(row, title, detail)
        if (done) {
            val i = ImageView(activity)
            i.setImageResource(R.drawable.ic_check)
            i.imageTintList = ColorStateList.valueOf(color(R.color.good))
            i.contentDescription = "On"
            val lp = LinearLayout.LayoutParams(px(22), px(22))
            lp.marginStart = px(12)
            row.addView(i, lp)
        } else if (value != null) {
            val v = words(value, 14.5f, color(R.color.accent), bold = true)
            v.setPadding(px(12), 0, 0, 0)
            row.addView(v)
        }
        if (onClick != null) {
            row.setBackgroundResource(R.drawable.bg_settings_row)
            row.setOnClickListener { onClick() }
        }
        put(row)
    }

    fun toggle(title: String, detail: CharSequence? = null, value: Boolean, icon: Int = 0, onChange: (Boolean) -> Unit) {
        val row = frame(icon)
        texts(row, title, detail)
        val sw = Switch(activity)
        sw.isChecked = value
        sw.contentDescription = title
        sw.setPadding(px(12), 0, 0, 0)
        sw.setOnCheckedChangeListener { _, on -> onChange(on) }
        row.addView(sw)
        row.setBackgroundResource(R.drawable.bg_settings_row)
        row.setOnClickListener { sw.toggle() }
        put(row)
    }

    /** A line of chips, one of them chosen. Returns a function that moves the choice. */
    fun choices(title: String, detail: CharSequence?, options: List<String>, chosen: Int, onChoose: (Int) -> Unit): (Int) -> Unit {
        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, px(13), 0, px(13))
        val t = words(title, 16.5f, color(R.color.text_primary))
        t.setPadding(px(20), 0, px(20), 0)
        box.addView(t)
        if (detail != null) {
            val d = words(detail, 13.5f, color(R.color.text_secondary))
            d.setPadding(px(20), px(2), px(20), 0)
            box.addView(d)
        }
        val scroll = HorizontalScrollView(activity)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.clipToPadding = false
        scroll.setPadding(px(20), px(10), px(12), 0)
        val line = LinearLayout(activity)
        val chips = ArrayList<TextView>(options.size)
        fun mark(index: Int) {
            for ((i, c) in chips.withIndex()) {
                val on = i == index
                c.isSelected = on
                c.setTextColor(color(if (on) R.color.accent_text else R.color.text_primary))
                c.setBackgroundResource(if (on) R.drawable.bg_chip_chosen else R.drawable.bg_chip)
            }
        }
        for ((i, o) in options.withIndex()) {
            val c = words(o, 14.5f, color(R.color.text_primary), bold = true)
            c.gravity = Gravity.CENTER
            c.setPadding(px(16), 0, px(16), 0)
            c.setOnClickListener {
                mark(i)
                onChoose(i)
            }
            chips.add(c)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(36))
            lp.marginEnd = px(8)
            line.addView(c, lp)
        }
        mark(chosen)
        scroll.addView(line)
        box.addView(scroll)
        put(box)
        return ::mark
    }

    class Slider(val bar: SeekBar, private val value: TextView, private val show: (Int) -> String) {
        fun set(v: Int) {
            bar.progress = v
            if (bar.isEnabled) value.text = show(v)
        }

        /** Greyed out while it has no effect, with [reason] in place of the value. */
        fun setUsed(used: Boolean, reason: String) {
            bar.isEnabled = used
            bar.alpha = if (used) 1f else 0.35f
            value.text = if (used) show(bar.progress) else reason
        }
    }

    fun slider(title: String, max: Int, value: Int, show: (Int) -> String, onChange: (Int) -> Unit): Slider {
        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(px(20), px(12), px(20), px(10))
        val head = LinearLayout(activity)
        head.addView(words(title, 16.5f, color(R.color.text_primary)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = words(show(value), 14.5f, color(R.color.accent), bold = true)
        head.addView(v)
        box.addView(head)
        val bar = SeekBar(activity)
        bar.max = max
        bar.progress = value
        bar.contentDescription = title
        bar.progressTintList = ColorStateList.valueOf(color(R.color.accent))
        bar.thumbTintList = ColorStateList.valueOf(color(R.color.accent))
        bar.setPadding(px(8), px(8), px(8), px(6))
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) {
                v.text = show(p)
                if (fromUser) onChange(p)
            }

            override fun onStartTrackingTouch(b: SeekBar) {
                b.parent?.requestDisallowInterceptTouchEvent(true)
            }

            override fun onStopTrackingTouch(b: SeekBar) {}
        })
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        put(box)
        return Slider(bar, v, show)
    }

    fun title(text: String, detail: String) {
        val t = words(text, 30f, color(R.color.text_primary), bold = true)
        t.setPadding(px(28), px(22), px(28), 0)
        list.addView(t)
        val d = words(detail, 14.5f, color(R.color.text_secondary))
        d.setPadding(px(28), px(2), px(28), px(2))
        list.addView(d)
    }
}
