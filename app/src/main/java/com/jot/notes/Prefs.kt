package com.jot.notes

import android.content.Context
import android.net.Uri

/** Small wrapper around the app's settings. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("jot", Context.MODE_PRIVATE)

    /** Folder the user picked with the system folder picker (a document-tree URI), used with [Storage.Target.PICKED]. */
    var folderUri: Uri?
        get() = sp.getString("folder", null)?.let(Uri::parse)
        set(v) = sp.edit().putString("folder", v?.toString()).apply()

    /** Where notes are saved. Null until the one-time setup question is answered. */
    var target: Storage.Target?
        get() = sp.getString("target", null)?.let { runCatching { Storage.Target.valueOf(it) }.getOrNull() }
            ?: if (folderUri != null) Storage.Target.PICKED else null // picked before this setting existed
        set(v) = sp.edit().putString("target", v?.name).apply()

    /** Start a new file after this many minutes of one session. 0 = one file per session. */
    var rolloverMinutes: Int
        get() = sp.getInt("rollover", 60)
        set(v) = sp.edit().putInt("rollover", v).apply()

    /** A silence longer than this (seconds) always starts a new line. */
    var pauseSec: Float
        get() = sp.getFloat("pause", DEFAULT_PAUSE)
        set(v) = sp.edit().putFloat("pause", v).apply()

    /** A short buzz on start (one) and stop (two), so you know it worked without looking. */
    var haptics: Boolean
        get() = sp.getBoolean("haptics", true)
        set(v) = sp.edit().putBoolean("haptics", v).apply()

    /**
     * Add punctuation and capitals on the phone before writing each line. The exact recognizer output is
     * still kept, in a matching .raw.txt file next to each transcript.
     */
    var punctuate: Boolean
        get() = sp.getBoolean("punctuate", true)
        set(v) = sp.edit().putBoolean("punctuate", v).apply()

    /** Show what's being heard on screen. Off by default, so a glance at the phone shows nothing. */
    var showLiveText: Boolean
        get() = sp.getBoolean("live", false)
        set(v) = sp.edit().putBoolean("live", v).apply()

    companion object {
        const val DEFAULT_PAUSE = 1.5f
        val PAUSE_OPTIONS = listOf(0.8f, 1.0f, 1.5f, 2.0f, 3.0f)
    }
}
