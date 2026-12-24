package com.ahmedgeek.quicklaunch.ui

import android.os.Build
import android.view.View
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi

/**
 * The back gesture for a window that is only a view. Current Android versions no longer send it as
 * KEYCODE_BACK to apps targeting them, so the window has to register for it; older ones still send the
 * key and ignore this.
 *
 * Registered above the keyboard, which would otherwise take the gesture to put itself away: one swipe
 * then closes the panel, and the keyboard's own hide button only hides the keyboard.
 */
class BackGesture(private val onBack: () -> Unit) {
    private var registered: Any? = null

    fun register(v: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && registered == null) registered = Impl.register(v, onBack)
    }

    fun unregister(v: View) {
        val r = registered ?: return
        registered = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Impl.unregister(v, r)
    }

    /** Kept apart so older versions never load the classes. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Impl {
        private class Registration(val dispatcher: OnBackInvokedDispatcher, val callback: OnBackInvokedCallback)

        fun register(v: View, onBack: () -> Unit): Any? {
            val dispatcher = v.findOnBackInvokedDispatcher() ?: return null
            val callback = OnBackInvokedCallback { onBack() }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
            return Registration(dispatcher, callback)
        }

        fun unregister(@Suppress("UNUSED_PARAMETER") v: View, r: Any) {
            r as Registration
            r.dispatcher.unregisterOnBackInvokedCallback(r.callback)
        }
    }
}
