package com.ahmedgeek.quicklaunch

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Log
import com.ahmedgeek.quicklaunch.actions.ActionRunner

/**
 * Searching by voice, for the microphone in Samsung's Finder bar: the phone's own speech recognition asks and
 * listens, with its own window and its own permission, and what it heard goes into the search box. All this
 * activity does is wait for the answer.
 */
class VoiceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // asked already
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(question(this), 1)
        } catch (e: RuntimeException) { // not there, or not for us
            Log.w(QuickLaunchApp.TAG, "no speech recognition", e)
            search(null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val heard = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull { it.isNotBlank() }
        if (resultCode == RESULT_OK && heard != null) search(heard) else finish()
    }

    private fun search(text: String?) {
        startActivity(Intent(this, EntryActivity::class.java).putExtra(EntryActivity.EXTRA_QUERY, text))
        finish()
    }

    companion object {
        /**
         * With several apps that can listen, Android would ask every time which one to use. The user's own choice
         * comes first, then the Google app, which is what the microphone uses on a Galaxy phone anyway.
         */
        private fun question(context: Context): Intent {
            val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            val pm = context.packageManager
            val able = pm.queryIntentActivities(ask, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
            val chosen = pm.resolveActivity(ask, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            if (able.size > 1 && chosen !in able) ask.setPackage(able.firstOrNull { it == ActionRunner.GOOGLE_APP } ?: able[0])
            return ask
        }

        /** Whether the phone has speech recognition to ask. */
        fun isPossible(context: Context): Boolean = question(context).resolveActivity(context.packageManager) != null

        /** Returns whether it is on its way. */
        fun open(context: Context): Boolean = try {
            context.startActivity(Intent(context, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            true
        } catch (e: RuntimeException) {
            Log.w(QuickLaunchApp.TAG, "voice search didn't open", e)
            false
        }
    }
}
