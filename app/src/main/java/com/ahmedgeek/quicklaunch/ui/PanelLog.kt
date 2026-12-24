package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.util.Log
import com.ahmedgeek.quicklaunch.actions.FlowState
import com.ahmedgeek.quicklaunch.results.Layout
import com.ahmedgeek.quicklaunch.results.Section
import java.io.File
import java.io.IOException

/** Debugging only (adb shell setprop log.tag.QL DEBUG): writes down what the panel shows, for checks without a screen. */
object PanelLog {
    fun write(context: Context, raw: String, flow: FlowState?, sections: List<Section>) {
        val sb = StringBuilder("rows for '").append(raw).append("'")
        flow?.let { sb.append(" in ").append(it.chipText()) }
        for (sec in sections) {
            if (sec.results.isEmpty()) continue
            sb.append("\n  [").append(sec.layout.name.lowercase())
            sec.title?.let { sb.append(' ').append(it) }
            sec.lead?.let { sb.append(' ').append(it) }
            sb.append(']')
            if (sec.layout != Layout.ROWS) {
                sb.append(' ').append(sec.results.joinToString(" | ") { it.title })
                continue
            }
            for (r in sec.results) {
                sb.append("\n    ").append(r.title)
                r.subtitle?.let { sb.append(" — ").append(it) }
                r.badge?.let { sb.append(" (").append(it).append(')') }
                if (r.buttons.isNotEmpty()) sb.append(" {").append(r.buttons.joinToString { it.description }).append('}')
                if (!r.enabled) sb.append(" [hint]")
            }
        }
        Log.d("QL", sb.toString())
        try {
            File(context.cacheDir, "rows.txt").writeText(sb.toString())
        } catch (e: IOException) {
            // debug aid only
        }
    }
}
