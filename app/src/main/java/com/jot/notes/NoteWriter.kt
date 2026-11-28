package com.jot.notes

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Appends recognised speech to plain-text files, one line per utterance:
 *
 *     [14:03:25] text that was said
 *
 * Files are named by start time (2026-11-27_14-03-22.txt) and only created once there is something
 * to write. A long session is split into a new file every [rolloverMinutes] minutes.
 * Every line is flushed at once, so nothing is lost if the phone dies.
 *
 * When lines are punctuated on the phone, the exact recognizer output goes to a matching
 * 2026-11-27_14-03-22.raw.txt with the same timestamps, so nothing the recognizer heard is lost.
 */
class NoteWriter(private val ctx: Context, private val prefs: Prefs) {
    private var out: OutputStream? = null
    private var rawOut: OutputStream? = null
    private var openedAt = 0L
    private var baseName: String? = null
    var fileName: String? = null; private set

    private val nameFmt = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    /**
     * Writes one utterance. [raw] is the unedited recognizer text when [text] was punctuated on the phone;
     * it goes to the matching .raw.txt file. Pass null when [text] is already the raw text.
     */
    fun append(text: String, raw: String? = null) {
        val now = System.currentTimeMillis()
        val roll = prefs.rolloverMinutes
        if (out == null || (roll > 0 && now - openedAt >= roll * 60_000L)) open(now, punctuated = raw != null)
        val stamp = "[${timeFmt.format(Date(now))}] "
        write(out, "$stamp$text\n")
        if (raw != null) {
            if (rawOut == null) openRaw()
            write(rawOut, "$stamp$raw\n")
        }
    }

    fun close() {
        for (o in listOf(out, rawOut)) try { o?.close() } catch (_: IOException) {}
        out = null
        rawOut = null
    }

    private fun write(o: OutputStream?, s: String) {
        o ?: return
        o.write(s.toByteArray(Charsets.UTF_8))
        o.flush()
    }

    private fun open(now: Long, punctuated: Boolean) {
        close()
        val base = nameFmt.format(Date(now))
        val name = "$base.txt"
        out = openFile(name)
        openedAt = now
        baseName = base
        fileName = name
        write(
            out,
            "# Jot transcript\n" +
                "# started: ${isoFmt.format(Date(now))}\n" +
                "# offline on-device speech recognition; one line per utterance as [HH:mm:ss] text\n" +
                (if (punctuated) "# punctuation and capitals added on the phone; exact recognizer output: $base.raw.txt\n" else "") +
                "\n"
        )
    }

    private fun openRaw() {
        val base = baseName ?: return
        rawOut = openFile("$base.raw.txt")
        write(
            rawOut,
            "# Jot raw transcript (exactly as recognized, no punctuation added)\n" +
                "# started: ${isoFmt.format(Date(openedAt))}\n" +
                "# punctuated version: $base.txt\n\n"
        )
    }

    private fun openFile(name: String): OutputStream = openInPickedFolder(name) ?: openInAppFolder(name)

    private fun openInPickedFolder(name: String): OutputStream? {
        val tree = prefs.folderUri ?: return null
        return try {
            val dir = DocumentFile.fromTreeUri(ctx, tree)?.takeIf { it.canWrite() } ?: return null
            val doc = dir.createFile("text/plain", name) ?: return null
            ctx.contentResolver.openOutputStream(doc.uri, "wa")
        } catch (e: Exception) {
            null // Folder was removed or access revoked; fall back to the app's own folder.
        }
    }

    private fun openInAppFolder(name: String): OutputStream {
        val dir = appFolder(ctx).apply { mkdirs() }
        return FileOutputStream(File(dir, name), true)
    }

    companion object {
        /** Fallback location: Android/data/com.jot.notes/files/Notes (reachable over USB). */
        fun appFolder(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "Notes")
    }
}
