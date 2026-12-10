package com.ahmedgeek.quicklaunch.widget

import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.EntryActivity
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.ui.OneUiBlur

/**
 * A Home screen search bar that opens Quick Launch: put it where One UI's Finder bar was.
 * The sparkle on the right opens straight into "Ask …" for the AI assistants.
 *
 * Its surface is painted to look like One UI's frosted search bar over your wallpaper ([Frost]), in
 * light or dark to match the system, and repainted when the wallpaper or dark mode changes (checked
 * whenever Quick Launch opens).
 */
class SearchBarWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val looks = Looks.current(context)
        for (id in ids) update(context, manager, id, looks)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        update(context, manager, id, Looks.current(context))
    }

    /** What the surface depends on; widgets are repainted only when it changes. */
    private data class Looks(val backdrop: Int, val accent: Int, val dark: Boolean) {
        companion object {
            fun current(context: Context): Looks {
                val dark = OneUiBlur.isDark(context)
                val colors = try {
                    WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                } catch (e: RuntimeException) {
                    null
                }
                val fallback = if (dark) 0xFF1C1C1E.toInt() else 0xFFD9DEE3.toInt()
                val primary = colors?.primaryColor?.toArgb() ?: fallback
                val secondary = colors?.secondaryColor?.toArgb() ?: primary
                return Looks(primary, secondary, dark)
            }
        }
    }

    companion object {
        private const val ACTION_ASK = "com.ahmedgeek.quicklaunch.ASK"
        private const val PREF_LOOKS = "widget_looks"

        /** Repaint every placed bar if the wallpaper or dark mode changed. Safe on any thread; works off-main. */
        fun refreshIfChanged(context: Context) {
            val app = context.applicationContext
            Bg.bg.post {
                try {
                    val manager = AppWidgetManager.getInstance(app) ?: return@post
                    val ids = manager.getAppWidgetIds(ComponentName(app, SearchBarWidget::class.java))
                    if (ids.isEmpty()) return@post
                    val looks = Looks.current(app)
                    val sp = app.getSharedPreferences("ql", Context.MODE_PRIVATE)
                    if (sp.getString(PREF_LOOKS, null) == looks.toString()) return@post
                    for (id in ids) update(app, manager, id, looks)
                    sp.edit().putString(PREF_LOOKS, looks.toString()).apply()
                } catch (e: RuntimeException) {
                    Log.w("QL", "widget refresh failed", e)
                }
            }
        }

        private fun update(context: Context, manager: AppWidgetManager, id: Int, looks: Looks) {
            val views = RemoteViews(context.packageName, R.layout.widget_search_bar)
            views.setOnClickPendingIntent(R.id.widget_bar, open(context, 0, null))
            views.setOnClickPendingIntent(R.id.widget_ai, open(context, 1, "ask "))

            // Frosted surface: a soft left-to-right drift between the wallpaper's two main colors, as its
            // blur would show, through One UI's color curve and tint.
            val left = Frost.surface(looks.backdrop, looks.dark)
            val right = Frost.surface(Frost.mix(looks.backdrop, looks.accent, 0.35f), looks.dark)
            val bmp = Bitmap.createBitmap(96, 24, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 96f, 0f, left, right, Shader.TileMode.CLAMP)
            Canvas(bmp).drawRect(0f, 0f, 96f, 24f, paint)
            views.setImageViewBitmap(R.id.widget_bg, bmp)

            val lightSurface = Frost.isLight(Frost.mix(left, right, 0.5f))
            val ink = if (lightSurface) 0xFF4A4D52.toInt() else 0xFFE6E9EC.toInt()
            val hint = if (lightSurface) 0xB34A4D52.toInt() else 0xB3E6E9EC.toInt()
            views.setTextColor(R.id.widget_hint, hint)
            views.setInt(R.id.widget_search_icon, "setColorFilter", ink)
            manager.updateAppWidget(id, views)
        }

        private fun open(context: Context, code: Int, query: String?): PendingIntent {
            val i = Intent(context, EntryActivity::class.java)
                .setAction(if (query == null) Intent.ACTION_MAIN else ACTION_ASK)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (query != null) i.putExtra(EntryActivity.EXTRA_QUERY, query)
            return PendingIntent.getActivity(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
