package com.ahmedgeek.quicklaunch.assist

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.ahmedgeek.quicklaunch.Bg
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The screen as it was when the assistant gesture opened Quick Launch, so it can be handed to an AI app
 * ("Ask Claude about this screen"). Android takes the picture for the active assistant only, and only if
 * the user leaves that on in the assistant settings. It stays in memory until the panel closes; a file is
 * written only when it is actually being shared, and the next one replaces it.
 */
class ScreenContext(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "screen")

    var picture: Bitmap? = null
        private set

    /** Main thread: a picture just arrived (it follows the panel by a moment). */
    var onChanged: (() -> Unit)? = null

    fun offer(b: Bitmap) {
        picture = b
        onChanged?.invoke()
    }

    fun clear() {
        picture = null
    }

    /** Main thread. Write the picture where another app can read it; [onReady] runs on main. */
    fun share(onReady: (Uri?) -> Unit) {
        val b = picture
        if (b == null) {
            onReady(null)
            return
        }
        Bg.icons.execute {
            val uri = try {
                dir.mkdirs()
                dir.listFiles()?.forEach { it.delete() }
                val f = File(dir, "Screen ${System.currentTimeMillis() / 1000}.jpg")
                // Screens come from the compositor, which plain drawing code can't read directly.
                val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
                FileOutputStream(f).use { soft.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                FileProvider.getUriForFile(app, app.packageName + ".files", f)
            } catch (e: IOException) {
                Log.w("QL", "screen picture failed", e)
                null
            } catch (e: RuntimeException) {
                Log.w("QL", "screen picture failed", e)
                null
            }
            Bg.main.post { onReady(uri) }
        }
    }
}
