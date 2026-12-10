package com.ahmedgeek.quicklaunch.widget

/**
 * The color of One UI's frosted search bar over a given (blurred) backdrop. A home screen widget can't
 * blur the wallpaper behind it (the launcher draws it, and only One UI Home's own bars get its blur),
 * so the widget paints what that blur produces: the wallpaper's own colors, desaturated the way
 * One UI's color curve does, then veiled with its light or dark tint.
 *
 * Calibrated against One UI 9's Home screen search bar: over a #1A3B37 backdrop in light mode it
 * renders about #435459. Pure Kotlin (ARGB ints), unit-tested.
 */
object Frost {
    private const val DESATURATE = 0.4f
    private const val LIGHT_TINT = 0xEBF2FF
    private const val LIGHT_ALPHA = 0.16f
    private const val DARK_TINT = 0x101014
    private const val DARK_ALPHA = 0.32f

    fun surface(backdrop: Int, dark: Boolean): Int {
        val r = (backdrop shr 16) and 0xFF
        val g = (backdrop shr 8) and 0xFF
        val b = backdrop and 0xFF
        val lum = 0.299f * r + 0.587f * g + 0.114f * b
        val tint = if (dark) DARK_TINT else LIGHT_TINT
        val a = if (dark) DARK_ALPHA else LIGHT_ALPHA
        fun channel(c: Int, t: Int): Int {
            val desat = c + DESATURATE * (lum - c)
            return (desat * (1 - a) + t * a).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or
            (channel(r, (tint shr 16) and 0xFF) shl 16) or
            (channel(g, (tint shr 8) and 0xFF) shl 8) or
            channel(b, tint and 0xFF)
    }

    /** Linear mix of two colors, [t] = 0 gives [a]. */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = ((((a shr shift) and 0xFF) * (1 - t)) + (((b shr shift) and 0xFF) * t)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Whether dark text reads better than light text on [color]. */
    fun isLight(color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return 0.299 * r + 0.587 * g + 0.114 * b > 150
    }
}
