package com.ahmedgeek.quicklaunch.web

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Small HTTP GETs. Responses are always read to the end and the connection is left open afterwards, so the
 * next request to the same server skips the TLS handshake: that is most of the wait while typing.
 */
object Net {
    /** What a browser on Android sends; Google's suggestion service answers oddly to unknown clients. */
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android ${android.os.Build.VERSION.RELEASE}) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36 QuickLaunch"

    /** Any background thread. Null on any failure, including a status other than 2xx. */
    fun bytes(url: String, timeoutMs: Int = 4000, max: Int = 2_000_000): ByteArray? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
            conn.setRequestProperty("User-Agent", USER_AGENT)
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.errorStream?.use { it.readBytes() }
                return null
            }
            if (conn.contentLengthLong > max) {
                conn.disconnect()
                return null
            }
            return conn.inputStream.use { it.readBytes() }
        } catch (e: IOException) {
            conn?.disconnect()
            return null
        } catch (e: RuntimeException) {
            Log.w("QL", "request failed", e)
            conn?.disconnect()
            return null
        }
    }

    fun text(url: String, timeoutMs: Int = 4000): String? = bytes(url, timeoutMs)?.toString(Charsets.UTF_8)

    /** Open a connection ahead of time, so the first real request finds it ready. */
    fun warm(url: String) {
        bytes(url, 3000)
    }
}
