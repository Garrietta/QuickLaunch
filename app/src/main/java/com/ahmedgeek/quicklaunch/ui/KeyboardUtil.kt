package com.ahmedgeek.quicklaunch.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Insets
import android.os.Build
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimationControlListener
import android.view.WindowInsetsAnimationController
import android.view.inputmethod.InputMethodManager
import androidx.annotation.RequiresApi
import com.ahmedgeek.quicklaunch.QuickLaunchApp

object KeyboardUtil {
    /** Debug builds: an emulator always claims to have a keyboard. */
    var touchOnly = false

    /**
     * Debug builds: the way it often goes on One UI 9, which emulators don't show. The keyboard is reported as there
     * (1), or there and gone again (2), and only then slides in.
     */
    var reportedFirst = 0

    @RequiresApi(Build.VERSION_CODES.R)
    private fun showReportedFirst(view: View) {
        val root = view.rootView
        if (!root.isAttachedToWindow) return
        if (!root.hasWindowFocus()) { // nobody would hear it being asked for
            root.postDelayed({ showReportedFirst(view) }, 20)
            return
        }
        fun report(height: Int) {
            val now = root.rootWindowInsets ?: return
            val ime = WindowInsets.Type.ime()
            root.dispatchApplyWindowInsets(WindowInsets.Builder(now).setInsets(ime, Insets.of(0, 0, 0, height)).setVisible(ime, height > 0).build())
        }
        Log.d(QuickLaunchApp.TAG, "keyboard reported")
        report((root.height * 0.44f).toInt())
        if (reportedFirst > 1) root.postDelayed({ report(0) }, 30)
        root.postDelayed({ showIme(view) }, 60)
    }

    /** True when a physical keyboard is attached and usable, so the IME should stay out of the way. */
    fun hasHardwareKeyboard(config: Configuration): Boolean =
        !touchOnly && config.keyboard != Configuration.KEYBOARD_NOKEYS &&
            config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO

    fun hideIme(view: View) {
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    fun showIme(view: View) {
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    /**
     * Show the soft keyboard without the system's 275 ms slide-in animation.
     * On API 30+ we take control of the IME insets animation and jump straight to the shown state.
     * Falls back to a plain showSoftInput if control is refused.
     */
    fun showImeInstantly(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            showIme(view)
            return
        }
        if (reportedFirst > 0) return showReportedFirst(view)
        val controller = view.windowInsetsController
        if (controller == null) {
            showIme(view)
            return
        }
        controller.controlWindowInsetsAnimation(
            WindowInsets.Type.ime(),
            0L,
            null,
            null,
            object : WindowInsetsAnimationControlListener {
                override fun onReady(animationController: WindowInsetsAnimationController, types: Int) {
                    animationController.setInsetsAndAlpha(animationController.shownStateInsets, 1f, 1f)
                    animationController.finish(true)
                }

                override fun onFinished(animationController: WindowInsetsAnimationController) {}

                override fun onCancelled(animationController: WindowInsetsAnimationController?) {
                    showIme(view)
                }
            },
        )
    }
}
