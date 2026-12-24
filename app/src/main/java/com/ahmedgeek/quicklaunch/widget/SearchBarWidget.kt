package com.ahmedgeek.quicklaunch.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import com.ahmedgeek.quicklaunch.EntryActivity
import com.ahmedgeek.quicklaunch.R

/**
 * A Home screen search bar that opens Quick Launch: put it where One UI's Finder bar was.
 * The sparkle on the right opens straight into "Ask …" for the AI assistants.
 *
 * Made to get One UI Home's own glass: its description says widgetStyle="colorful", and its root view is
 * called @android:id/background and has a see-through color, which Home then draws over a blur of the
 * wallpaper. Colors are resources with light and dark variants, so the launcher switches them itself.
 */
class SearchBarWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, views(context))
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        manager.updateAppWidget(id, views(context))
    }

    private fun views(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_search_bar)
        views.setOnClickPendingIntent(android.R.id.background, open(context, 0, null))
        views.setOnClickPendingIntent(R.id.widget_ai, open(context, 1, "ask "))
        return views
    }

    private fun open(context: Context, code: Int, query: String?): PendingIntent {
        val i = Intent(context, EntryActivity::class.java)
            .setAction(if (query == null) Intent.ACTION_MAIN else ACTION_ASK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (query != null) i.putExtra(EntryActivity.EXTRA_QUERY, query)
        return PendingIntent.getActivity(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private companion object {
        const val ACTION_ASK = "com.ahmedgeek.quicklaunch.ASK"
    }
}
