package com.ahmedgeek.quicklaunch.assist

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import com.ahmedgeek.quicklaunch.EntryActivity
import com.ahmedgeek.quicklaunch.QuickLaunchApp

/**
 * Quick Launch as a full digital assistant, not just an app the assistant button opens. The system keeps
 * the active assistant running, so the panel opens without a cold start; it hands over a picture of the
 * screen when the gesture is used, and lets it read apps' shortcuts.
 *
 * There is nothing to do here: being bound is the point. It listens to nothing and records nothing.
 */
class AssistService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, "assistant service ready")
    }
}

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

/** One press of the assistant button: open the panel, wait briefly for the picture of the screen, done. */
class AssistSession(context: Context) : VoiceInteractionSession(context) {
    private val app = QuickLaunchApp.get(context)
    private val handler = Handler(Looper.getMainLooper())
    private var shown = false

    /** The picture of the screen has come, or the news that there won't be one. */
    private var answered = false

    private val finish = Runnable {
        if (!answered) debug("assistant: no picture of the screen")
        try {
            app.prefs.screenWithheld = userDisabledShowContext and SHOW_WITH_SCREENSHOT != 0
            hide()
        } catch (e: RuntimeException) {
            // already gone
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(false) // the panel has its own window
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        debug("assistant shown, flags=$showFlags")
        shown = true
        if (!answered) app.screen.clear()
        if (app.overlay.canShow()) {
            app.overlay.show { shown -> if (!shown) EntryActivity.openActivityHost(app) }
        } else {
            EntryActivity.openActivityHost(app)
        }
        finishIn(if (!answered && showFlags and SHOW_WITH_SCREENSHOT != 0) 2_500L else 300L)
    }

    /**
     * After [onShow], or before it: Android 17 has its answer ready at once when it isn't to share the screen, which is
     * how it starts out. Hiding the session then would take back the showing that is still to come, and nothing would open.
     */
    override fun onHandleScreenshot(screenshot: Bitmap?) {
        debug("assistant: a picture of the screen, ${screenshot?.width} x ${screenshot?.height}")
        answered = true
        if (screenshot != null) app.screen.offer(screenshot)
        if (shown) finishIn(0)
    }

    override fun onHide() {
        super.onHide()
        handler.removeCallbacks(finish)
        shown = false
        answered = false
    }

    private fun finishIn(ms: Long) {
        handler.removeCallbacks(finish)
        handler.postDelayed(finish, ms)
    }

    private fun debug(what: String) {
        if (Log.isLoggable(QuickLaunchApp.TAG, Log.DEBUG)) Log.d(QuickLaunchApp.TAG, what)
    }
}

/**
 * Android insists that a digital assistant names a speech recognizer. This one is never chosen for
 * anything: it has no intent filter, and it turns down whoever asks.
 */
class NoRecognition : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        try {
            listener?.error(SpeechRecognizer.ERROR_CLIENT)
        } catch (e: android.os.RemoteException) {
            // the caller went away
        }
    }

    override fun onStopListening(listener: Callback?) {}

    override fun onCancel(listener: Callback?) {}
}
