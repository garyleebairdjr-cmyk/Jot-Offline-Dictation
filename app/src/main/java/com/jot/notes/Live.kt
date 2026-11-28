package com.jot.notes

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/** In-process state shared by the service, the screen and the quick-settings tile. */
object Live {
    enum class State { IDLE, LOADING, LISTENING, ERROR }

    @Volatile var state = State.IDLE; private set
    @Volatile var partial = ""; private set
    @Volatile var lastLine = ""; private set
    @Volatile var linesSaved = 0; private set
    @Volatile var currentFile: String? = null; private set
    @Volatile var error: String? = null; private set

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private fun changed() = main.post { listeners.forEach { it() } }

    fun setState(s: State, err: String? = null) {
        state = s
        error = err
        if (s == State.LOADING) { linesSaved = 0; lastLine = ""; partial = ""; currentFile = null }
        if (s != State.LISTENING) partial = ""
        changed()
    }

    fun setPartial(p: String) { partial = p; changed() }

    fun lineSaved(line: String, file: String?) {
        lastLine = line
        partial = ""
        linesSaved++
        currentFile = file
        changed()
    }
}
