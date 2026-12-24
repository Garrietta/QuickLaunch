package com.ahmedgeek.quicklaunch

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.ahmedgeek.quicklaunch.ui.KeyboardUtil
import com.ahmedgeek.quicklaunch.ui.LauncherPanel
import com.ahmedgeek.quicklaunch.ui.OneUiBlur
import java.util.function.Consumer

/**
 * Fallback host for [LauncherPanel] when the overlay permission is not granted, or the app in front hides
 * overlays. The system applies its own ~330 ms fade to this window; the overlay path avoids that.
 */
class LaunchActivity : Activity(), LauncherPanel.Host {

    private lateinit var panel: LauncherPanel
    private lateinit var root: View
    private var imeShownOnce = false
    private var blurListener: Consumer<Boolean>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val w = window
        WindowCompat.setDecorFitsSystemWindows(w, false)
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        setContentView(R.layout.activity_launch)
        root = findViewById(R.id.root)
        current = this
        panel = LauncherPanel(QuickLaunchApp.get(this), root, this)
        var blur = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !OneUiBlur.usable(this)) {
            window.attributes = window.attributes.apply { blurBehindRadius = panel.systemBlurRadius }
            blur = windowManager.isCrossWindowBlurEnabled
            val listener = Consumer<Boolean> { enabled -> panel.applyGlass(enabled) }
            blurListener = listener
            windowManager.addCrossWindowBlurEnabledListener(listener)
        }
        panel.applyGlass(blur)
        panel.onShown(intent?.getStringExtra(EntryActivity.EXTRA_QUERY))
    }

    override fun setDim(amount: Float) {
        val lp = window.attributes
        if (lp.dimAmount == amount) return
        lp.dimAmount = amount
        window.attributes = lp
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        imeShownOnce = false
        panel.onShown(intent?.getStringExtra(EntryActivity.EXTRA_QUERY))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        panel.onWindowFocusGained()
        if (imeShownOnce) return
        imeShownOnce = true
        if (!KeyboardUtil.hasHardwareKeyboard(resources.configuration)) KeyboardUtil.showImeInstantly(panel.input)
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && root.alpha > 0f) dismiss()
    }

    override fun onDestroy() {
        if (current === this) current = null
        panel.onHidden()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurListener?.let { windowManager.removeCrossWindowBlurEnabledListener(it) }
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = panel.handleKey(event) || super.dispatchKeyEvent(event)

    override fun onDragStarted() {
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        root.alpha = 0f
    }

    override fun onDragCancelled() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        root.alpha = 1f
    }

    override fun dismiss() {
        if (isFinishing) return
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private var current: LaunchActivity? = null

        /** The overlay is up after all: never leave this one open underneath it. */
        fun closeIfOpen() {
            current?.dismiss()
        }
    }
}
