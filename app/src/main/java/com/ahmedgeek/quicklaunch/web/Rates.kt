package com.ahmedgeek.quicklaunch.web

import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import java.io.File
import java.io.IOException

/**
 * Exchange rates, published once a day by open.er-api.com (free, no key; they ask to be named where the
 * numbers are shown). Fetched the first time a currency is typed, kept for the day.
 */
class Rates(cacheDir: File) {
    private val file = File(cacheDir, "rates.json")

    /** Units of each currency per US dollar. */
    @Volatile
    private var perDollar: Map<String, Double> = emptyMap()

    /** When the service published them, in ms. */
    @Volatile
    var publishedAt = 0L
        private set
    private var checkedAt = 0L
    private var busy = false

    fun convert(amount: Double, from: String, to: String): Double? {
        val r = perDollar
        val a = r[from] ?: return null
        val b = r[to] ?: return null
        return amount / a * b
    }

    /** Main thread. [onChanged] runs on main when there are new rates. */
    fun refresh(onChanged: () -> Unit) {
        val now = System.currentTimeMillis()
        if (busy || now - checkedAt < RETRY_MS || (perDollar.isNotEmpty() && now - publishedAt < MAX_AGE_MS)) return
        busy = true
        checkedAt = now
        Bg.downloads.execute {
            var changed = perDollar.isEmpty() && use(readFile())
            if (perDollar.isEmpty() || now - publishedAt > MAX_AGE_MS) {
                val body = Net.text("https://open.er-api.com/v6/latest/USD", 6000)
                if (use(body)) {
                    changed = true
                    try {
                        file.writeText(body!!)
                    } catch (e: IOException) {
                        Log.w("QL", "rates cache write failed", e)
                    }
                }
            }
            Bg.main.post {
                busy = false
                if (changed) onChanged()
            }
        }
    }

    private fun readFile(): String? = try {
        if (file.isFile) file.readText() else null
    } catch (e: IOException) {
        null
    }

    private fun use(body: String?): Boolean {
        if (body == null) return false
        val root = try {
            MiniJson.parse(body) as? Map<*, *>
        } catch (e: MiniJson.ParseException) {
            null
        } ?: return false
        val rates = root["rates"] as? Map<*, *> ?: return false
        val out = HashMap<String, Double>(rates.size * 2)
        for ((k, v) in rates) if (k is String && v is Double && v > 0) out[k] = v
        if (out.size < 20) return false
        publishedAt = ((root["time_last_update_unix"] as? Double) ?: 0.0).toLong() * 1000
        perDollar = out
        return true
    }

    private companion object {
        const val MAX_AGE_MS = 26L * 60 * 60 * 1000
        const val RETRY_MS = 20_000L
    }
}
