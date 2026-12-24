package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.View
import java.lang.reflect.Constructor
import java.lang.reflect.Method

/**
 * Samsung's own realtime blur, the material One UI draws its widgets, dialogs and panels with.
 *
 * One UI does not do Android's cross-window blur (FLAG_BLUR_BEHIND does nothing there), so on Galaxy
 * devices this goes through Samsung's SemBlurInfo by reflection, and quietly reports "not applied"
 * anywhere else. Three things about it shape the code around it:
 *
 *  - Setting a blur installs a drawable as the view's *background*, replacing whatever was there. So a
 *    blur always gets a view of its own ([GlassCard.blurLayer]) with the tint drawn by another one.
 *  - It only blurs what is behind the *window*. Things in the same window (rows under a menu) never blur.
 *  - Without a color curve of its own, a blur takes over whichever curve the compositor used last (the
 *    dark one after the notification shade was open), so a neutral curve is always set.
 *
 * Method names differ between One UI versions: Samsung's own library calls "hidden_setRadius", One UI 9
 * also has plain "setRadius". Every call is looked up under all known names, and [report] says what was
 * found, for the settings screen.
 */
object OneUiBlur {
    /** One UI's own materials: the thickness its panels (LOW), menus (MEDIUM) and dialogs (HIGH) use. */
    enum class Level { LOW, MEDIUM, HIGH }

    private const val TAG = "QL"
    private const val INFO = "android.view.SemBlurInfo"
    private const val BLUR_MODE_WINDOW = 0

    // One UI color-curve presets, as used by Samsung's SESL widgets.
    private const val LOW_LIGHT = 105
    private const val MEDIUM_LIGHT = 110
    private const val HIGH_LIGHT = 115
    private const val LOW_DARK = 120
    private const val MEDIUM_DARK = 125
    private const val HIGH_DARK = 130

    /** Saturation, contrast curve, and the input and output ranges that leave colors as they are. */
    private val NEUTRAL_CURVE = arrayOf<Any>(0f, 0f, 0f, 255f, 0f, 255f)

    /** One UI exposes its platform version as Build.VERSION.SEM_PLATFORM_INT (100000 and up). */
    private val platform: Int by lazy {
        try {
            val f = Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT")
            f.isAccessible = true
            f.get(null) as? Int ?: 0
        } catch (e: Exception) {
            0
        }
    }

    val isOneUi: Boolean get() = platform >= 100000

    /** Everything found by reflection. [set] and [build] are required, the rest is used when present. */
    private class Api(
        val create: Constructor<*>,
        val set: Method,
        val build: Method,
        val radius: Method?,
        val color: Method?,
        val corner: Method?,
        val curve: Method?,
        val preset: Method?,
    )

    private val api: Api? by lazy { if (isOneUi && Build.VERSION.SDK_INT >= 31) resolve() else null }
    private var resolveError: String? = null
    private var builderMethods: String = ""
    /** Last outcome per use ("card", "background"), newest last. */
    private val outcomes = LinkedHashMap<String, String>()

    private fun resolve(): Api? = try {
        val info = Class.forName(INFO)
        val builder = Class.forName("$INFO\$Builder")
        builderMethods = builder.declaredMethods.map { it.name }.distinct().sorted().joinToString(" ")
        val int = Int::class.javaPrimitiveType!!
        val float = Float::class.javaPrimitiveType!!
        val create = builder.getDeclaredConstructor(int).apply { isAccessible = true }
        val set = find(View::class.java, arrayOf(info), "hidden_semSetBlurInfo", "semSetBlurInfo")
        val build = find(builder, emptyArray(), "hidden_build", "build")
        if (set == null || build == null) {
            resolveError = "missing " + (if (set == null) "semSetBlurInfo " else "") + (if (build == null) "build" else "")
            null
        } else {
            Api(
                create, set, build,
                radius = find(builder, arrayOf(int), "hidden_setRadius", "setRadius", "hidden_setBlurRadius", "setBlurRadius"),
                color = find(builder, arrayOf(int), "hidden_setBackgroundColor", "setBackgroundColor"),
                corner = find(builder, arrayOf(float), "hidden_setBackgroundCornerRadius", "setBackgroundCornerRadius"),
                curve = find(builder, Array(6) { float }, "hidden_setColorCurve", "setColorCurve"),
                preset = find(builder, arrayOf(int), "setColorCurvePreset", "hidden_setColorCurvePreset"),
            )
        }
    } catch (e: Throwable) {
        resolveError = e.toString()
        Log.i(TAG, "One UI blur unavailable: $e")
        null
    }

    private fun find(owner: Class<*>, args: Array<Class<*>>, vararg names: String): Method? {
        for (name in names) {
            try {
                return owner.getDeclaredMethod(name, *args).apply { isAccessible = true }
            } catch (e: Throwable) {
                // not under this name on this version
            }
        }
        return null
    }

    fun isDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Why blur is off right now although the phone has it, or null when it can be used. */
    fun blockedBy(context: Context): String? {
        val cr = context.contentResolver
        if (Settings.System.getString(cr, "current_sec_active_themepackage") != null) return "a Galaxy Theme is applied"
        val key = try {
            val m = Settings.System::class.java.getDeclaredMethod("hidden_SEM_ACCESSIBILITY_REDUCE_TRANSPARENCY")
            m.isAccessible = true
            m.invoke(null) as? String
        } catch (e: Exception) {
            null
        }
        if (key != null && Settings.System.getInt(cr, key, 0) == 1) return "Reduce transparency and blur is on"
        return null
    }

    /** The phone has One UI's blur and nothing turns it off. */
    fun usable(context: Context): Boolean = api != null && blockedBy(context) == null

    /**
     * Blur what is behind [view] by [radiusPx], colors untouched, clipped to [corner]. This is what
     * One UI 9 Home puts behind a widget: the picture softened but still recognizable. The tint on top
     * is the caller's. Returns whether it took.
     */
    fun plain(view: View, radiusPx: Int, corner: Float, use: String): Boolean {
        val a = api ?: return false
        val radius = a.radius
        if (radius == null) {
            outcomes[use] = "no radius method"
            return false
        }
        return apply(a, view, use, "radius $radiusPx") { b ->
            radius.invoke(b, radiusPx)
            a.color?.invoke(b, 0)
            a.curve?.invoke(b, *NEUTRAL_CURVE)
            if (corner > 0f) a.corner?.invoke(b, corner)
        }
    }

    /** Blur what is behind [view] with one of One UI's own materials, light or dark to match the system. */
    fun material(view: View, level: Level, corner: Float, use: String): Boolean {
        val a = api ?: return false
        val preset = a.preset
        if (preset == null || Build.VERSION.SDK_INT < 35) {
            outcomes[use] = "no presets"
            return false
        }
        val dark = isDark(view.context)
        val id = when (level) {
            Level.LOW -> if (dark) LOW_DARK else LOW_LIGHT
            Level.MEDIUM -> if (dark) MEDIUM_DARK else MEDIUM_LIGHT
            Level.HIGH -> if (dark) HIGH_DARK else HIGH_LIGHT
        }
        return apply(a, view, use, "preset $id") { b ->
            preset.invoke(b, id)
            if (corner > 0f) a.corner?.invoke(b, corner)
        }
    }

    private inline fun apply(a: Api, view: View, use: String, what: String, configure: (Any) -> Unit): Boolean = try {
        val builder = a.create.newInstance(BLUR_MODE_WINDOW)
        configure(builder)
        a.set.invoke(view, a.build.invoke(builder))
        outcomes[use] = what + " → " + (view.background?.javaClass?.simpleName ?: "no drawable") + if (view.isAttachedToWindow) "" else " (before attach)"
        true
    } catch (e: Throwable) {
        val cause = e.cause ?: e
        outcomes[use] = "$what failed: $cause"
        Log.i(TAG, "One UI blur ($use, $what) failed: $cause")
        false
    }

    fun clear(view: View) {
        val a = api ?: return
        try {
            a.set.invoke(view, null)
        } catch (e: Throwable) {
            // nothing was applied
        }
        view.background = null
    }

    /** What was found and what happened, short enough to paste into a message. */
    fun report(context: Context): String {
        val sb = StringBuilder()
        sb.append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE).append(" (").append(Build.VERSION.SDK_INT).append(")")
        if (!isOneUi) return sb.append(", not One UI").toString()
        sb.append(", One UI platform ").append(platform)
        val a = api
        if (a == null) {
            sb.append("\nBlur calls: ").append(resolveError ?: "not found")
        } else {
            sb.append("\nBlur calls: ")
            for ((k, m) in listOf("set" to a.set, "build" to a.build, "radius" to a.radius, "color" to a.color, "corner" to a.corner, "curve" to a.curve, "preset" to a.preset)) {
                sb.append(k).append('=').append(m?.name ?: "none").append(' ')
            }
        }
        blockedBy(context)?.let { sb.append("\nTurned off: ").append(it) }
        for ((use, what) in outcomes) sb.append('\n').append(use).append(": ").append(what)
        if (a == null || a.radius == null || a.curve == null) sb.append("\nBuilder has: ").append(builderMethods)
        return sb.toString()
    }
}
