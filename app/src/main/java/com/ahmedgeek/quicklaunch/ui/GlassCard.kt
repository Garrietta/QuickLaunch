package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import com.ahmedgeek.quicklaunch.R

/**
 * The search card. Three layers, back to front: the blur, a solid tinted shape with a lit rim, and the
 * content. That is how One UI 9 Home builds a widget's glass, and keeping them separate matters:
 * Samsung's blur replaces the background of the view it is set on, so a tint on the same view is lost.
 *
 * It holds one content child and is as tall as that child; the layers follow its size.
 */
class GlassCard @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    /** The view One UI's blur is set on. Nothing else may touch its background. */
    val blurLayer = View(context)
    private val radius = resources.getDimension(R.dimen.card_radius)
    private val shape = GlassShape(radius, resources.displayMetrics.density)
    private val shapeLayer = View(context).apply { background = shape }

    val cornerRadius: Float get() = radius

    init {
        addView(blurLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(shapeLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        clipToOutline = true
    }

    /**
     * [fill] is the solid shape's color, alpha included. A see-through fill gets no shadow: it would
     * show through the glass as a dark smudge.
     */
    fun setSurface(fill: Int, rimTop: Int, rimBottom: Int, shadow: Boolean) {
        shape.set(fill, rimTop, rimBottom)
        elevation = if (shadow) resources.getDimension(R.dimen.card_elevation) else 0f
    }

    private val content: View? get() = if (childCount > 2) getChildAt(2) else null

    /** What is left of the card when it is folded up: this part of the content. */
    var foldedTo: View? = null

    /** 0 is folded up, 1 all there. In between the content stays as it is and the card shows part of it. */
    var unfolded = 1f
        set(v) {
            if (field == v) return
            field = v
            requestLayout()
        }

    /** Unfold from the bottom edge upwards, for a search box that sits under its results. */
    var unfoldsUp = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val c = content
        var w = MeasureSpec.getSize(widthMeasureSpec)
        var h = 0
        if (c != null) {
            measureChild(c, widthMeasureSpec, heightMeasureSpec)
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) w = c.measuredWidth
            h = c.measuredHeight
            val least = foldedTo?.measuredHeight ?: h
            if (unfolded < 1f && least < h) h = least + ((h - least) * unfolded).toInt()
        }
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) h = MeasureSpec.getSize(heightMeasureSpec)
        val ws = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val hs = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        blurLayer.measure(ws, hs)
        shapeLayer.measure(ws, hs)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val y = if (unfoldsUp && c === content) b - t - c.measuredHeight else 0
            c.layout(0, y, c.measuredWidth, y + c.measuredHeight)
        }
        if (changed) invalidateOutline()
    }

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams = LayoutParams(context, attrs)
}

/** A rounded rectangle with a hairline rim that is brightest at the top edge, where light would catch it. */
class GlassShape(private val radius: Float, private val rim: Float) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rim
    }
    private val box = RectF()
    private var rimTop = 0
    private var rimBottom = 0

    fun set(fill: Int, rimTop: Int, rimBottom: Int) {
        fillPaint.color = fill
        this.rimTop = rimTop
        this.rimBottom = rimBottom
        shade()
        invalidateSelf()
    }

    private fun shade() {
        rimPaint.shader = LinearGradient(
            0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat().coerceAtLeast(bounds.top + 1f),
            intArrayOf(rimTop, rimBottom, rimBottom), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP,
        )
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) = shade()

    override fun draw(canvas: Canvas) {
        box.set(bounds)
        canvas.drawRoundRect(box, radius, radius, fillPaint)
        box.inset(rim / 2f, rim / 2f)
        canvas.drawRoundRect(box, radius - rim / 2f, radius - rim / 2f, rimPaint)
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius)

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
