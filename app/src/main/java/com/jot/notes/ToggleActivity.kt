package com.jot.notes

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/**
 * Invisible screen that starts or stops listening and closes straight away.
 * Android only lets an app use the microphone if it was on screen when it started,
 * so the tile and launcher shortcuts come through here.
 */
class ToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wantStart = when (intent?.action) {
            DictationService.ACTION_START -> true
            DictationService.ACTION_STOP -> false
            else -> !DictationService.isActive
        }
        if (wantStart) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
                !ModelManager.isAvailable(this)
            ) {
                // Setup isn't finished: open the app instead.
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else if (!DictationService.isActive) {
                DictationService.start(this, intent?.extras) // extras are only honoured in debug builds
            }
        } else {
            DictationService.stop(this)
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
