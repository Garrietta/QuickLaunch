package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.View

/**
 * Samsung's own realtime blur, the material One UI draws its dialogs, menus and panels with.
 *
 * One UI does not support Android's cross-window blur (FLAG_BLUR_BEHIND does nothing there), so on
 * Galaxy devices this goes through Samsung's SemBlurInfo instead, the same calls Samsung's SESL
 * library makes: a SemBlurInfo.Builder in window mode with one of One UI's color-curve presets,
 * set on the view whose bounds should show the blurred screen behind. Everything is reflection and
 * fails quietly to "not applied" anywhere else.
 *
 * Presets are One UI's: dialogs use HIGH ultra-thick, popup menus MEDIUM (light and dark variants).
 */
object OneUiBlur {
    enum class Level { OFF, LOW, MEDIUM, HIGH }

    private const val TAG = "QL"
    private const val BLUR_MODE_WINDOW = 0

    // One UI color-curve presets (SemBlurInfo), as used by Samsung's SESL widgets.
    private const val LOW_LIGHT = 105
    private const val MEDIUM_LIGHT = 110
    private const val HIGH_LIGHT = 115
    private const val LOW_DARK = 120
    private const val MEDIUM_DARK = 125
    private const val HIGH_DARK = 130

    private const val BUILDER = "android.view.SemBlurInfo\$Builder"

    /** One UI exposes its platform version as Build.VERSION.SEM_PLATFORM_INT (100000+). */
    val isOneUi: Boolean by lazy {
        try {
            val f = Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT")
            f.isAccessible = true
            (f.get(null) as? Int ?: 0) >= 100000
        } catch (e: Exception) {
            false
        }
    }

    /** Color-curve presets need One UI 7 (Android 15) or newer; a plain radius blur works from Android 12. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 35 && isOneUi
    private val radiusSupported: Boolean get() = Build.VERSION.SDK_INT >= 31 && isOneUi

    fun isDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** One UI turns blur off for "Reduce transparency and blur" and while a Galaxy Theme is applied. */
    fun allowed(context: Context): Boolean {
        if (!radiusSupported) return false
        val cr = context.contentResolver
        if (Settings.System.getString(cr, "current_sec_active_themepackage") != null) return false
        val key = try {
            val m = Settings.System::class.java.getDeclaredMethod("hidden_SEM_ACCESSIBILITY_REDUCE_TRANSPARENCY")
            m.isAccessible = true
            m.invoke(null) as? String
        } catch (e: Exception) {
            null
        }
        if (key != null && Settings.System.getInt(cr, key, 0) == 1) return false
        return true
    }

    private fun preset(level: Level, dark: Boolean): Int = when (level) {
        Level.LOW -> if (dark) LOW_DARK else LOW_LIGHT
        Level.MEDIUM, Level.OFF -> if (dark) MEDIUM_DARK else MEDIUM_LIGHT
        Level.HIGH -> if (dark) HIGH_DARK else HIGH_LIGHT
    }

    /**
     * Blur the screen behind [view]'s bounds with One UI's [level] material for the current light/dark
     * mode, clipped to [cornerRadius]. Returns false (and changes nothing) when not available.
     */
    fun apply(view: View, level: Level, cornerRadius: Float? = null): Boolean {
        if (level == Level.OFF || !supported || !allowed(view.context)) return false
        return try {
            val builderClass = Class.forName(BUILDER)
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(BLUR_MODE_WINDOW)
            builderClass.getDeclaredMethod("setColorCurvePreset", Int::class.javaPrimitiveType).apply { isAccessible = true }
                .invoke(builder, preset(level, isDark(view.context)))
            if (cornerRadius != null) {
                builderClass.getDeclaredMethod("hidden_setBackgroundCornerRadius", Float::class.javaPrimitiveType).apply { isAccessible = true }
                    .invoke(builder, cornerRadius)
            }
            val info = builderClass.getDeclaredMethod("hidden_build").apply { isAccessible = true }.invoke(builder)
            setInfo(view, info)
            true
        } catch (e: Throwable) {
            Log.i(TAG, "One UI blur unavailable: $e")
            false
        }
    }

    /**
     * Blur the screen behind [view] by [radiusPx] with no tint of Samsung's own (the view's background
     * supplies it), clipped to [cornerRadius]. This is the look One UI 9 Home gives a widget's solid
     * background shape: the wallpaper blurred but still recognizable, under a tinted glass shape.
     */
    fun applyRadius(view: View, radiusPx: Int, cornerRadius: Float? = null): Boolean {
        if (!allowed(view.context)) return false
        return try {
            val builderClass = Class.forName(BUILDER)
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(BLUR_MODE_WINDOW)
            builderClass.getDeclaredMethod("hidden_setRadius", Int::class.javaPrimitiveType).apply { isAccessible = true }
                .invoke(builder, radiusPx)
            builderClass.getDeclaredMethod("hidden_setBackgroundColor", Int::class.javaPrimitiveType).apply { isAccessible = true }
                .invoke(builder, 0)
            if (cornerRadius != null) {
                builderClass.getDeclaredMethod("hidden_setBackgroundCornerRadius", Float::class.javaPrimitiveType).apply { isAccessible = true }
                    .invoke(builder, cornerRadius)
            }
            val info = builderClass.getDeclaredMethod("hidden_build").apply { isAccessible = true }.invoke(builder)
            setInfo(view, info)
            true
        } catch (e: Throwable) {
            Log.i(TAG, "One UI radius blur unavailable: $e")
            false
        }
    }

    fun clear(view: View) {
        if (!radiusSupported) return
        try {
            setInfo(view, null)
        } catch (e: Throwable) {
            // nothing applied
        }
    }

    private fun setInfo(view: View, info: Any?) {
        val m = View::class.java.getDeclaredMethod("hidden_semSetBlurInfo", Class.forName("android.view.SemBlurInfo"))
        m.isAccessible = true
        m.invoke(view, info)
    }
}
