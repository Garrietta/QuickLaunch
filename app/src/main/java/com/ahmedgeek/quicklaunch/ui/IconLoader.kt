package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.actions.Contact
import com.ahmedgeek.quicklaunch.index.AppEntry
import com.ahmedgeek.quicklaunch.index.AppIndex
import com.ahmedgeek.quicklaunch.launch.Shortcuts
import com.ahmedgeek.quicklaunch.results.IconSpec
import com.ahmedgeek.quicklaunch.web.Net
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Icons are rasterized once to a fixed-size bitmap off the main thread and cached in memory and on disk.
 * The main thread only ever calls [peek] (a cache hit) or [request] (enqueue); it never decodes.
 */
class IconLoader(context: Context, private val index: AppIndex, private val shortcuts: Shortcuts) {

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val iconPx = appContext.resources.getDimensionPixelSize(R.dimen.icon_size)
    private val dir = File(appContext.cacheDir, "icons-$iconPx")
    private val siteDir = File(appContext.cacheDir, "sites-$iconPx")

    private val memory = object : LruCache<String, Bitmap>(180 * iconPx * iconPx * 4) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    /** Who is waiting for each key being loaded. Main thread only. */
    private val waiting = HashMap<String, ArrayList<(String, Bitmap) -> Unit>>()

    /** Keys that failed, and when, so a site without an icon isn't asked again on every keystroke. */
    private val failed = HashMap<String, Long>()

    init {
        Bg.icons.execute {
            // Earlier versions kept other sizes under these names.
            for (old in arrayOf("icons", "favicons")) File(appContext.cacheDir, old).deleteRecursively()
        }
    }

    fun peek(key: String): Bitmap? = memory.get(key)

    /** Main thread. [callback] runs on main when the picture is ready, and never if there is none. */
    fun request(spec: IconSpec, key: String, callback: (String, Bitmap) -> Unit) {
        if (memory.get(key) != null) return
        waiting[key]?.let {
            if (callback !in it) it.add(callback)
            return
        }
        failed[key]?.let { if (SystemClock.elapsedRealtime() - it < RETRY_MS) return }
        waiting[key] = arrayListOf(callback)
        val pool = if (spec is IconSpec.Favicon || spec is IconSpec.Picture) Bg.downloads else Bg.icons
        pool.execute {
            val bitmap = try {
                load(spec)
            } catch (e: PackageManager.NameNotFoundException) {
                null
            } catch (e: RuntimeException) {
                Log.w(TAG, "icon failed for $key", e)
                null
            }
            Bg.main.post {
                val callbacks = waiting.remove(key).orEmpty()
                if (bitmap != null) {
                    failed.remove(key)
                    memory.put(key, bitmap)
                    for (cb in callbacks) cb(key, bitmap)
                } else {
                    failed[key] = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    /** Warm the memory cache for what the empty panel shows and what a short query is likely to surface. */
    fun prewarm(entries: List<AppEntry>, callback: (String, Bitmap) -> Unit) {
        for (e in entries) request(IconSpec.App(e), e.key, callback)
    }

    /** Called on any thread when a package changed: drop its icons everywhere. */
    fun invalidatePackage(packageName: String) {
        Bg.main.post {
            for (k in memory.snapshot().keys) {
                if (k.contains("|$packageName/") || k == "pkg|$packageName" || k.startsWith("shortcut|$packageName|")) memory.remove(k)
            }
        }
        Bg.icons.execute {
            dir.listFiles()?.forEach { f -> if (f.name.contains("_${sanitize(packageName)}_")) f.delete() }
        }
    }

    // ---- Background --------------------------------------------------------------------------

    private fun load(spec: IconSpec): Bitmap? = when (spec) {
        is IconSpec.App -> loadFromDisk(spec.entry) ?: render(spec.entry)
        is IconSpec.Package -> rasterize(pm.getApplicationIcon(spec.packageName))
        is IconSpec.Favicon -> site(spec.host)
        is IconSpec.Person -> person(spec.contact)
        is IconSpec.LinkHandler -> linkHandler(spec.url)
        is IconSpec.Picture -> Net.bytes(spec.url, max = 600_000)?.let { decode(it) }?.let { rounded(it) }
        is IconSpec.Shortcut -> shortcuts.icon(spec.shortcut)?.let { rasterize(it) }
        is IconSpec.Glyph -> null
    }

    private fun decode(bytes: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    /**
     * A site's icon as a rounded tile like an app icon: edge to edge when it is a full square of its own,
     * on white when it is a small mark. From Google's icon service, kept on disk for two weeks.
     */
    private fun site(host: String): Bitmap? {
        val f = File(siteDir, sanitize(host) + ".png")
        if (f.isFile && System.currentTimeMillis() - f.lastModified() < 14L * 24 * 60 * 60 * 1000) {
            BitmapFactory.decodeFile(f.path)?.let { return it }
        }
        val url = "https://t1.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&size=128&url=http://" +
            java.net.URLEncoder.encode(host, "UTF-8")
        val raw = Net.bytes(url)?.let { decode(it) } ?: return null
        val tile = if (raw.width >= 96 && fillsSquare(raw)) {
            rounded(raw)
        } else {
            val out = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            paint.color = Color.WHITE
            val r = iconPx * CORNER
            canvas.drawRoundRect(0f, 0f, iconPx.toFloat(), iconPx.toFloat(), r, r, paint)
            val inner = (iconPx * 0.6f).toInt()
            val off = (iconPx - inner) / 2
            canvas.drawBitmap(raw, null, Rect(off, off, off + inner, off + inner), paint)
            out
        }
        try {
            if (siteDir.isDirectory || siteDir.mkdirs()) {
                FileOutputStream(f).use { out -> tile.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
        } catch (e: IOException) {
            Log.w(TAG, "site icon cache write failed", e)
        }
        return tile
    }

    private fun fillsSquare(b: Bitmap): Boolean {
        val m = b.width / 10
        return listOf(m to m, b.width - 1 - m to m, m to b.height - 1 - m, b.width - 1 - m to b.height - 1 - m)
            .all { (x, y) -> Color.alpha(b.getPixel(x, y)) > 240 }
    }

    /** Center-cropped to a rounded square. */
    private fun rounded(src: Bitmap): Bitmap = masked(src) { canvas, paint ->
        val r = iconPx * CORNER
        canvas.drawRoundRect(0f, 0f, iconPx.toFloat(), iconPx.toFloat(), r, r, paint)
    }

    private fun masked(src: Bitmap, draw: (Canvas, Paint) -> Unit): Bitmap {
        val out = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = iconPx.toFloat() / minOf(src.width, src.height)
        val m = Matrix()
        m.setScale(scale, scale)
        m.postTranslate((iconPx - src.width * scale) / 2f, (iconPx - src.height * scale) / 2f)
        shader.setLocalMatrix(m)
        paint.shader = shader
        draw(Canvas(out), paint)
        return out
    }

    /** Contact photo cropped to a circle, or the first letter of the name on a colored circle. */
    private fun person(c: Contact): Bitmap {
        val half = iconPx / 2f
        val photo: Bitmap? = c.photoUri?.let { uri ->
            try {
                appContext.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
        }
        if (photo != null) return masked(photo) { canvas, paint -> canvas.drawCircle(half, half, half, paint) }
        val out = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = AVATAR_COLORS[Math.floorMod(c.name.hashCode(), AVATAR_COLORS.size)]
        canvas.drawCircle(half, half, half, paint)
        val letter = c.name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
        paint.color = Color.WHITE
        paint.textSize = iconPx * 0.45f
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        canvas.drawText(letter, half, half - (paint.descent() + paint.ascent()) / 2f, paint)
        return out
    }

    private fun file(entry: AppEntry): File =
        File(dir, "${entry.userSerial}_${sanitize(entry.component.packageName)}_${sanitize(entry.component.className)}.png")

    private fun loadFromDisk(entry: AppEntry): Bitmap? {
        val f = file(entry)
        if (!f.isFile) return null
        // Re-render stale icons occasionally; app updates while our process was dead are otherwise invisible.
        if (System.currentTimeMillis() - f.lastModified() > MAX_AGE_MS) return null
        return try {
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun render(entry: AppEntry): Bitmap? {
        val info = index.findActivity(entry) ?: return null
        val drawable: Drawable = try {
            val raw = info.getIcon(0)
            if (entry.isWork) pm.getUserBadgedIcon(raw, info.user) else raw
        } catch (e: RuntimeException) {
            Log.w(TAG, "icon load failed for ${entry.key}", e)
            return null
        }
        val bitmap = rasterize(drawable)
        writeToDisk(entry, bitmap)
        return bitmap
    }

    /**
     * The app that will open [url] (the default browser for most links). None when there is no single
     * default handler; the row keeps its link glyph then.
     */
    private fun linkHandler(url: String): Bitmap? {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        val pkg = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName ?: return null
        // "android" is the system chooser: several browsers, none chosen as default.
        return if (pkg == "android") null else rasterize(pm.getApplicationIcon(pkg))
    }

    private fun rasterize(drawable: Drawable): Bitmap {
        val bitmap = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, iconPx, iconPx)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    private fun writeToDisk(entry: AppEntry, bitmap: Bitmap) {
        try {
            if (!dir.isDirectory && !dir.mkdirs()) return
            val target = file(entry)
            val tmp = File(dir, target.name + ".tmp")
            FileOutputStream(tmp).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            if (!tmp.renameTo(target)) tmp.delete()
        } catch (e: IOException) {
            Log.w(TAG, "icon cache write failed", e)
        }
    }

    private fun sanitize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(if (c.isLetterOrDigit() || c == '.' || c == '-') c else '_')
        return sb.toString()
    }

    private companion object {
        const val TAG = "QL"
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        const val RETRY_MS = 5L * 60 * 1000
        const val CORNER = 0.26f
        val AVATAR_COLORS = intArrayOf(
            0xFF5B8DEF.toInt(), 0xFF34A853.toInt(), 0xFFE8710A.toInt(), 0xFFD93025.toInt(),
            0xFF9334E6.toInt(), 0xFF129EAF.toInt(), 0xFFB06000.toInt(), 0xFF5F6368.toInt(),
        )
    }
}
