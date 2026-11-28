package com.jot.notes

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Where transcripts are saved.
 *
 * - [Target.DOCUMENTS]: the shared Documents/Jot folder, written through MediaStore. Needs no permission,
 *   survives uninstalling Jot, and sync tools or file managers can see it. The default.
 * - [Target.PICKED]: any folder the user chose with the system folder picker.
 * - [Target.APP]: Android/data/com.jot.notes/files/Notes. Private-ish, and deleted with the app.
 *
 * If the chosen place can't be written, files go to the app folder so nothing is lost.
 */
object Storage {
    enum class Target { DOCUMENTS, PICKED, APP }

    const val DOCUMENTS_DIR = "Documents/Jot"
    private const val TAG = "Jot"

    fun appFolder(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "Notes")

    /** Human-readable location for the settings screen and logs. */
    fun describe(ctx: Context, prefs: Prefs): String = when (prefs.target) {
        Target.DOCUMENTS -> "$DOCUMENTS_DIR (kept if Jot is uninstalled)"
        Target.PICKED -> prefs.folderUri?.let(::treeName) ?: "chosen folder"
        Target.APP -> "App folder (deleted if Jot is uninstalled): ${appFolder(ctx).absolutePath}"
        null -> "Not set up yet"
    }

    private fun treeName(uri: Uri): String = try {
        android.provider.DocumentsContract.getTreeDocumentId(uri).substringAfter(':').ifEmpty { "/" }
    } catch (e: Exception) {
        uri.toString()
    }

    /** Opens a new file for appending. Never fails: falls back to the app folder. */
    fun create(ctx: Context, prefs: Prefs, name: String): OutputStream {
        val out = try {
            when (prefs.target) {
                Target.DOCUMENTS -> createInDocuments(ctx, name)
                Target.PICKED -> createInPicked(ctx, prefs, name)
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "can't write $name to ${prefs.target}; using app folder", e)
            null
        }
        return out ?: FileOutputStream(File(appFolder(ctx).apply { mkdirs() }, name), true)
    }

    private fun createInDocuments(ctx: Context, name: String): OutputStream? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/Jot/")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return null
        return ctx.contentResolver.openOutputStream(uri, "wa")
    }

    private fun createInPicked(ctx: Context, prefs: Prefs, name: String): OutputStream? {
        val tree = prefs.folderUri ?: return null
        val dir = DocumentFile.fromTreeUri(ctx, tree)?.takeIf { it.canWrite() } ?: return null
        val doc = dir.createFile("text/plain", name) ?: return null
        return ctx.contentResolver.openOutputStream(doc.uri, "wa")
    }

    /** Uri of a file just written to the current target, to read it back. */
    private fun findWritten(ctx: Context, prefs: Prefs, name: String): Uri? = when (prefs.target) {
        Target.DOCUMENTS -> ctx.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf("${Environment.DIRECTORY_DOCUMENTS}/Jot/", name), null,
        )?.use { c ->
            if (c.moveToFirst()) android.content.ContentUris.withAppendedId(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), c.getLong(0)
            ) else null
        }
        Target.PICKED -> prefs.folderUri?.let { DocumentFile.fromTreeUri(ctx, it)?.findFile(name)?.uri }
        else -> null
    }

    data class Migration(val copied: Int, val failed: List<String>)

    /**
     * Copies notes from the app folder to the current target. Each copy is read back and compared
     * byte for byte (SHA-256) before the original is deleted; anything that doesn't verify stays put.
     * Files already present at the target with identical content are not copied twice.
     */
    fun migrateAppFolder(ctx: Context, prefs: Prefs): Migration {
        if (prefs.target == Target.APP || prefs.target == null) return Migration(0, emptyList())
        val files = appFolder(ctx).listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedBy { it.name }.orEmpty()
        var copied = 0
        val failed = mutableListOf<String>()
        for (f in files) {
            try {
                val want = sha256(f.inputStream())
                val existing = findWritten(ctx, prefs, f.name)
                val ok = if (existing != null && ctx.contentResolver.openInputStream(existing)?.let(::sha256) == want) {
                    true
                } else {
                    val out = when (prefs.target) {
                        Target.DOCUMENTS -> createInDocuments(ctx, f.name)
                        else -> createInPicked(ctx, prefs, f.name)
                    } ?: throw java.io.IOException("can't create")
                    out.use { o -> f.inputStream().use { it.copyTo(o) } }
                    val back = findWritten(ctx, prefs, f.name) ?: throw java.io.IOException("copy not found")
                    ctx.contentResolver.openInputStream(back)?.let(::sha256) == want
                }
                if (ok && f.delete()) copied++ else failed += f.name
            } catch (e: Exception) {
                Log.w(TAG, "migrate ${f.name}", e)
                failed += f.name
            }
        }
        Log.i(TAG, "migration to ${prefs.target}: copied+verified $copied, kept ${failed.size} originals $failed")
        return Migration(copied, failed)
    }

    private fun sha256(input: InputStream): String = input.use {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        while (true) { val n = it.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        md.digest().joinToString("") { b -> "%02x".format(b) }
    }
}
