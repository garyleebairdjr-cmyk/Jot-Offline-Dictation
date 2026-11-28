package com.jot.notes

import android.content.Context
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes transcripts as plain text, one line per sentence or utterance:
 *
 *     [14:03:25] Text that was said.
 *
 * Files are named by start time (2026-11-27_14-03-22.txt) and created only once there is something to
 * write. A long session is split into a new file every [Prefs.rolloverMinutes] minutes. Every line is
 * flushed at once, so nothing is lost if the phone dies.
 *
 * With [withRaw], the exact recognizer output (every word, nothing filtered) also goes to a matching
 * 2026-11-27_14-03-22.raw.txt. Headers name the model, audio source and mic level so a bad transcript
 * can be traced; a footer added when the file closes gives the level and recognizer lag for the session.
 */
class NoteWriter(
    private val ctx: Context,
    private val prefs: Prefs,
    private val withRaw: Boolean,
    /** Header lines describing the setup, without the leading "# ". */
    private val describe: () -> List<String>,
    /** Footer lines added when a file closes, without the leading "# ". */
    private val summarize: () -> List<String>,
) {
    private var out: OutputStream? = null
    private var rawOut: OutputStream? = null
    private var openedAt = 0L
    private var baseName: String? = null
    var fileName: String? = null; private set

    private val nameFmt = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Writes a line to the main transcript. [atMs] is when it was said. */
    fun line(atMs: Long, text: String) {
        ensureOpen()
        write(out, "[${timeFmt.format(Date(atMs))}] $text\n")
    }

    /** Writes the unedited recognizer text to the .raw.txt file (no-op without [withRaw]). */
    fun raw(atMs: Long, text: String) {
        if (!withRaw) return
        ensureOpen()
        if (rawOut == null) openRaw()
        write(rawOut, "[${timeFmt.format(Date(atMs))}] $text\n")
    }

    fun close() {
        if (out != null) {
            val footer = "\n" + (listOf("ended: ${isoFmt.format(Date())}") + summarize()).joinToString("") { "# $it\n" }
            try { write(out, footer); write(rawOut, footer) } catch (_: IOException) {}
        }
        for (o in listOf(out, rawOut)) try { o?.close() } catch (_: IOException) {}
        out = null
        rawOut = null
    }

    private fun ensureOpen() {
        val now = System.currentTimeMillis()
        val roll = prefs.rolloverMinutes
        if (out == null || (roll > 0 && now - openedAt >= roll * 60_000L)) open(now)
    }

    private fun write(o: OutputStream?, s: String) {
        o ?: return
        o.write(s.toByteArray(Charsets.UTF_8))
        o.flush()
    }

    private fun open(now: Long) {
        close()
        val base = nameFmt.format(Date(now))
        out = Storage.create(ctx, prefs, "$base.txt")
        openedAt = now
        baseName = base
        fileName = "$base.txt"
        val lines = mutableListOf("Jot transcript", "started: ${isoFmt.format(Date(now))}")
        lines += describe()
        if (withRaw) lines += "exact recognizer output, nothing filtered: $base.raw.txt"
        write(out, lines.joinToString("") { "# $it\n" } + "\n")
    }

    private fun openRaw() {
        val base = baseName ?: return
        rawOut = Storage.create(ctx, prefs, "$base.raw.txt")
        val lines = listOf(
            "Jot raw transcript (exactly as recognized: no punctuation, nothing filtered)",
            "started: ${isoFmt.format(Date(openedAt))}",
        ) + describe() + "clean version: $base.txt"
        write(rawOut, lines.joinToString("") { "# $it\n" } + "\n")
    }
}
