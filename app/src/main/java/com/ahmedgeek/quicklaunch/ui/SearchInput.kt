package com.ahmedgeek.quicklaunch.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.widget.EditText

/**
 * The search box. Up to Android 12 the back gesture is a key that the keyboard gets first and uses to put
 * itself away, so it is caught on the way there; newer versions report it through [BackGesture].
 */
@SuppressLint("AppCompatCustomView")
class SearchInput @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : EditText(context, attrs) {
    var onBack: (() -> Unit)? = null
    private var pressed = false

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        val action = onBack
        if (keyCode != KeyEvent.KEYCODE_BACK || action == null) return super.onKeyPreIme(keyCode, event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            pressed = true
        } else if (event.action == KeyEvent.ACTION_UP && pressed) {
            pressed = false
            if (!event.isCanceled) action()
        }
        return true
    }
}
