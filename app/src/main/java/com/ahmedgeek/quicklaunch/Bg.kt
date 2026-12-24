package com.ahmedgeek.quicklaunch

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Threading primitives. One background looper for index/frecency I/O, tiny pools for icons and pictures. */
object Bg {
    val main: Handler = Handler(Looper.getMainLooper())

    private val thread = HandlerThread("ql-bg", Process.THREAD_PRIORITY_DEFAULT).apply { start() }

    /** Serial background handler: all index and frecency reads/writes happen here, so no locking is needed. */
    val bg: Handler = Handler(thread.looper)

    /** Drawing icons that are already on the phone. */
    val icons: ExecutorService = pool(2, "ql-icon")

    /** Downloads (site icons, pictures, rates): kept apart so a slow network never holds up app icons. */
    val downloads: ExecutorService = pool(3, "ql-download")

    private fun pool(size: Int, name: String): ExecutorService = Executors.newFixedThreadPool(size) { r ->
        Thread(r, name).apply {
            priority = Thread.NORM_PRIORITY - 1
            isDaemon = true
        }
    }

    fun isMain(): Boolean = Looper.myLooper() === Looper.getMainLooper()

    fun isBg(): Boolean = Looper.myLooper() === thread.looper
}
