package com.ahmedgeek.quicklaunch.actions

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.QuickLaunchApp
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.search.Match
import com.ahmedgeek.quicklaunch.shortcut.AutoSendService
import com.ahmedgeek.quicklaunch.shortcut.KeyboardShortcutService

/** Things the phone itself does on one tap: flashlight, music, volume, lock, screenshot. */
class DeviceActions(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val camera = app.getSystemService(CameraManager::class.java)

    /** [detail] is read each time the row is shown; [available] hides what this phone can't do right now. */
    inner class Entry(
        val id: String,
        val title: String,
        val glyph: Int,
        vararg aliases: String,
        val detail: () -> String? = { null },
        val available: () -> Boolean = { true },
        val run: () -> Boolean,
    ) {
        val targets: Array<Match.Target> = (listOf(title) + aliases).map { Match.Target(it) }.toTypedArray()
    }

    // ---- Flashlight ----------------------------------------------------------------------------

    private val hasTorch = app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)

    /** The camera the light belongs to. Finding out means waiting for the camera service, so [watchTorch] does it early. */
    private val torchCamera: String? by lazy {
        try {
            camera?.cameraIdList?.firstOrNull { id ->
                val c = camera.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
        } catch (e: Exception) {
            null
        }
    }
    private var torchOn = false
    private var watchingTorch = false

    /** Main thread. Keep track of the light, which other apps and quick settings turn on and off too. */
    private fun watchTorch() {
        if (watchingTorch) return
        watchingTorch = true
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId != torchCamera || torchOn == enabled) return
                torchOn = enabled
                QuickLaunchApp.get(app).refresh?.invoke()
            }
        }
        Bg.bg.post { if (torchCamera != null) camera?.registerTorchCallback(callback, Bg.main) }
    }

    private fun setTorch(on: Boolean): Boolean = try {
        camera!!.setTorchMode(torchCamera!!, on)
        torchOn = on
        true
    } catch (e: Exception) {
        Log.w(TAG, "flashlight failed", e)
        false
    }

    // ---- Sound ---------------------------------------------------------------------------------

    private fun media(code: Int): Boolean {
        val a = audio ?: return false
        val t = SystemClock.uptimeMillis()
        a.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        a.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        return true
    }

    private fun volume(percent: Int): Boolean = try {
        val max = audio!!.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * percent.coerceIn(0, 100) / 100f), AudioManager.FLAG_SHOW_UI)
        true
    } catch (e: RuntimeException) {
        false // Do not disturb can forbid it
    }

    // ---- System buttons, through an accessibility service when one of ours is on ------------------

    private val service: AccessibilityService? get() = AutoSendService.instance ?: KeyboardShortcutService.instance

    /** Pressed a moment later, once the panel is gone. */
    private fun press(action: Int): Boolean {
        val s = service ?: return false
        Bg.main.postDelayed({ s.performGlobalAction(action) }, 350)
        return true
    }

    val all: List<Entry> = listOf(
        Entry(
            "torch", "Flashlight", R.drawable.ic_flashlight, "torch", "flash light", "turn on flashlight", "turn off flashlight",
            detail = { if (torchOn) "On · tap to turn off" else "Tap to turn on" },
            available = { hasTorch },
        ) { setTorch(!torchOn) },
        Entry("play", "Play or pause", R.drawable.ic_play, "pause", "play music", "pause music", "resume music", detail = { "Whatever is playing" }) {
            media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        },
        Entry("next", "Next track", R.drawable.ic_next, "skip song", "next song", "skip") { media(KeyEvent.KEYCODE_MEDIA_NEXT) },
        Entry("previous", "Previous track", R.drawable.ic_previous, "previous song", "last song") { media(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
        Entry("mute", "Mute media", R.drawable.ic_mute, "unmute", "silence media", "volume off") { volume(0) },
        Entry("lock", "Lock screen", R.drawable.ic_lock, "lock phone", "turn off screen", available = { service != null && Build.VERSION.SDK_INT >= 28 }) {
            press(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        },
        Entry("screenshot", "Take a screenshot", R.drawable.ic_screenshot, "screenshot", "capture screen", available = { service != null && Build.VERSION.SDK_INT >= 28 }) {
            press(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        },
        Entry("power", "Power menu", R.drawable.ic_power, "restart", "reboot", "power off", "shut down", available = { service != null }) {
            press(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
        },
    )

    /** Actions whose name matches, with their match score. */
    fun search(q: String): List<Pair<Int, Entry>> {
        val out = ArrayList<Pair<Int, Entry>>(2)
        for (e in all) {
            val s = Match.best(e.targets, q)
            if (s < Match.WORD_PREFIX - 200 || !e.available()) continue
            if (e.id == "torch") watchTorch()
            out.add(s to e)
        }
        return out
    }

    /** "volume 40", "volume 40%". */
    fun volumeAsk(raw: String): Int? = VOLUME.matchEntire(raw.trim().lowercase())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 }

    fun setVolume(percent: Int): Boolean = volume(percent)

    private companion object {
        const val TAG = "QL"
        val VOLUME = Regex("""^(?:set )?(?:media )?volume (?:to )?(\d{1,3}) ?%?$""")
    }
}
