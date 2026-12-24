package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.view.View
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.settings.Prefs

/**
 * Decides what the card and the screen behind it look like, from the settings and from what this phone
 * can do, and applies it. Used by the panel itself and by the live preview in settings.
 *
 * On One UI: a light blur behind the card and a solid tinted shape over it, the glass One UI 9 gives
 * widgets. With a blurred background chosen, the card needs no blur of its own (two different blurs side
 * by side look like a mistake), so it is just the tinted shape on the blurred screen.
 * Elsewhere: Android's own blur behind the window when there is one, otherwise a solid card.
 */
class PanelGlass(
    private val prefs: Prefs,
    private val card: GlassCard,
    /** Full-window view behind everything, for the blurred background. */
    private val backdrop: View,
) {
    /** Darkening of the screen behind, 0..1; the host's window applies it. */
    var dim = 0.3f
        private set

    /** Android's own blur covers the whole screen behind the window, so there is one amount for both. */
    val systemBlurRadius: Int
        get() {
            val dp = when (prefs.backdrop) {
                Prefs.Backdrop.CLEAR, Prefs.Backdrop.SOFT -> prefs.glassBlurDp
                Prefs.Backdrop.ONE_UI -> 24
                Prefs.Backdrop.STRONG -> 40
            }
            return (dp * card.resources.displayMetrics.density).toInt()
        }

    /** Whether the blur comes from One UI, so the host doesn't ask Android for one as well. */
    var usesOneUi = false
        private set

    /** [systemBlur]: Android's cross-window blur is on and the host has asked for it. */
    fun apply(systemBlur: Boolean) {
        val context = card.context
        val dark = OneUiBlur.isDark(context)
        val density = context.resources.displayMetrics.density
        val radiusPx = (prefs.glassBlurDp * density).toInt()
        val corner = card.cornerRadius
        val wanted = prefs.backdrop
        val frosted = prefs.glassFrosted

        var behind = false
        var cardBlur = false
        var materialCard = false
        usesOneUi = OneUiBlur.usable(context)
        if (usesOneUi) {
            behind = when (wanted) {
                Prefs.Backdrop.CLEAR -> false
                Prefs.Backdrop.SOFT -> OneUiBlur.plain(backdrop, maxOf(radiusPx, 1), 0f, "background")
                Prefs.Backdrop.ONE_UI -> OneUiBlur.material(backdrop, OneUiBlur.Level.MEDIUM, 0f, "background")
                Prefs.Backdrop.STRONG -> OneUiBlur.material(backdrop, OneUiBlur.Level.HIGH, 0f, "background")
            }
            if (!behind) OneUiBlur.clear(backdrop)
            if (frosted) {
                materialCard = OneUiBlur.material(card.blurLayer, OneUiBlur.Level.HIGH, corner, "card")
                cardBlur = materialCard
            }
            if (!cardBlur && !behind) {
                cardBlur = radiusPx > 0 && OneUiBlur.plain(card.blurLayer, radiusPx, corner, "card")
                if (!cardBlur && radiusPx > 0) {
                    // No radius blur on this version: One UI's thinnest material, with less tint on top.
                    materialCard = OneUiBlur.material(card.blurLayer, OneUiBlur.Level.LOW, corner, "card")
                    cardBlur = materialCard
                }
            }
            if (!cardBlur) OneUiBlur.clear(card.blurLayer)
            usesOneUi = cardBlur || behind || radiusPx == 0
        }

        val tintPct = when {
            usesOneUi && materialCard -> if (frosted) 0 else prefs.glassTint / 3
            usesOneUi || systemBlur -> if (frosted) 80 else prefs.glassTint
            else -> 97
        }
        val see = tintPct < 90
        val res = context.resources
        card.setSurface(
            fill = testFill(context) ?: withAlpha(context.getColor(R.color.glass_base), tintPct),
            rimTop = context.getColor(R.color.glass_rim_top),
            rimBottom = context.getColor(R.color.glass_rim_bottom),
            shadow = !see,
        )

        val chosen = prefs.dimPercent
        dim = when {
            chosen >= 0 -> chosen / 100f
            behind && wanted != Prefs.Backdrop.SOFT -> 0f // One UI's materials carry their own tint
            usesOneUi -> if (dark) 0.28f else 0.12f
            systemBlur -> if (dark) 0.25f else 0.15f
            else -> res.getInteger(R.integer.solid_dim) / 100f
        }
    }

    /** Take the blur away while the panel is invisible: it doesn't follow a view's transparency. */
    fun clear() {
        if (!usesOneUi) return
        OneUiBlur.clear(backdrop)
        OneUiBlur.clear(card.blurLayer)
    }

    /** Debug builds only: a fixed card color, so screenshots can be taken apart into text and glass. */
    private fun testFill(context: Context): Int? {
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        return prefs.sp.getInt("test_fill", 0).takeIf { it != 0 }
    }

    companion object {
        fun withAlpha(color: Int, percent: Int): Int =
            (color and 0x00FFFFFF) or ((percent.coerceIn(0, 100) * 255 / 100) shl 24)

        /** Whether this phone can show any glass at all, for the settings text. */
        fun available(context: Context): Boolean = OneUiBlur.usable(context)
    }
}
