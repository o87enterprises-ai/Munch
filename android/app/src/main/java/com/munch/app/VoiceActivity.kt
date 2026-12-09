package com.munch.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent

/** Hands text from the system speech recognizer to the keyboard. */
object Voice {
    /** Text heard while the keyboard was hidden; the keyboard types it when it returns. */
    @Volatile var pending: String? = null
}

/**
 * Invisible screen that shows the system's own speech dialog. The system handles the microphone, so Munch
 * needs no audio permission of its own.
 */
@Suppress("DEPRECATION")
class VoiceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val listen = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        try {
            startActivityForResult(listen, 1)
        } catch (_: ActivityNotFoundException) {
            finish() // no speech service on this phone
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK) {
            Voice.pending = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        }
        finish()
    }
}
