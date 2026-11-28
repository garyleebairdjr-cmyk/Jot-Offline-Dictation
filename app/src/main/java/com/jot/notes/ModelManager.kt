package com.jot.notes

import android.content.Context
import android.net.Uri
import org.vosk.Model
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Finds, installs and loads the offline speech model.
 * Sources, in order: a model already installed on the phone, then one bundled in the app's assets.
 * The user can also import a model .zip from storage, so no internet is ever needed.
 */
object ModelManager {
    private const val ASSET_DIR = "model"

    @Volatile private var cached: Model? = null

    private fun installDir(ctx: Context) = File(ctx.filesDir, "model")

    /** A Vosk model folder contains `am/` and `conf/`. Zips often wrap it in one extra folder. */
    private fun findRoot(dir: File, depth: Int = 0): File? {
        if (!dir.isDirectory) return null
        if (File(dir, "am").isDirectory && File(dir, "conf").isDirectory) return dir
        if (depth >= 2) return null
        return dir.listFiles()?.firstNotNullOfOrNull { findRoot(it, depth + 1) }
    }

    private fun bundled(ctx: Context) = !ctx.assets.list(ASSET_DIR).isNullOrEmpty()

    /** Name of the model inside the APK (from model-name.txt), or null if none is bundled. */
    private fun bundledName(ctx: Context): String? = try {
        ctx.assets.open("$ASSET_DIR/model-name.txt").bufferedReader().use { it.readText().trim() }
    } catch (e: IOException) {
        if (bundled(ctx)) "bundled" else null
    }

    /** Marker written next to a model the user imported; such a model is never replaced by the bundled one. */
    private const val IMPORTED = "imported.txt"

    /**
     * True when the installed model came from an APK (this one or an older version) that bundled a different
     * model, so an app update that ships a new model actually starts using it.
     */
    private fun bundledChanged(ctx: Context, root: File): Boolean {
        if (File(root, IMPORTED).exists()) return false
        val want = bundledName(ctx) ?: return false
        val have = File(root, "model-name.txt").takeIf(File::exists)?.readText()?.trim()
        return have != want
    }

    fun isAvailable(ctx: Context) = findRoot(installDir(ctx)) != null || bundled(ctx)

    fun describe(ctx: Context): String {
        val root = findRoot(installDir(ctx))
        val name = root?.let { File(it, "model-name.txt").takeIf(File::exists)?.readText()?.trim() ?: it.name }
        return when {
            name != null -> "Installed ($name)"
            bundled(ctx) -> "Bundled, installs on first use"
            else -> "Missing. Import a model .zip"
        }
    }

    /** Loads the model, copying it out of the app's assets the first time. Slow: call off the main thread. */
    /** Name of the installed model for transcript headers. */
    fun name(ctx: Context): String {
        override?.let { return File(it, "model-name.txt").takeIf(File::exists)?.readText()?.trim() ?: it.name }
        val root = findRoot(installDir(ctx)) ?: return bundledName(ctx) ?: "none"
        return File(root, "model-name.txt").takeIf(File::exists)?.readText()?.trim() ?: root.name
    }

    /** Debug builds only: a model folder to use instead of the installed one (for comparing models). */
    @Volatile private var override: File? = null

    @Synchronized
    fun useOverride(dir: File?) {
        if (dir?.absolutePath == override?.absolutePath) return
        override = dir
        cached?.close()
        cached = null
    }

    @Synchronized
    fun load(ctx: Context): Model {
        cached?.let { return it }
        override?.let { o ->
            val root = findRoot(o) ?: throw IOException("No Vosk model in $o")
            return Model(root.absolutePath).also { cached = it }
        }
        val dir = installDir(ctx)
        var root = findRoot(dir)
        if (root != null && bundledChanged(ctx, root)) root = null
        if (root == null && bundled(ctx)) {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val tmp = File(ctx.filesDir, "model_tmp").apply { deleteRecursively() }
            copyAssets(ctx, ASSET_DIR, tmp)
            File(tmp, "model-name.txt").takeIf { !it.exists() }?.writeText(bundledName(ctx).orEmpty())
            dir.deleteRecursively()
            if (!tmp.renameTo(dir)) throw IOException("Could not install the speech model")
            root = findRoot(dir)
            android.util.Log.i("Jot", "timing: copied bundled model in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        }
        root ?: throw IOException("No speech model installed")
        return Model(root.absolutePath).also { cached = it }
    }

    private fun copyAssets(ctx: Context, path: String, dest: File) {
        val children = ctx.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            ctx.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            dest.mkdirs()
            children.forEach { copyAssets(ctx, "$path/$it", File(dest, it)) }
        }
    }

    /** Unzips a model picked by the user and replaces the current one. Slow: call off the main thread. */
    @Synchronized
    fun importZip(ctx: Context, uri: Uri) {
        val tmp = File(ctx.filesDir, "model_import").apply { deleteRecursively(); mkdirs() }
        val base = tmp.canonicalPath + File.separator
        try {
            val stream = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Can't open file")
            ZipInputStream(stream.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val out = File(tmp, e.name)
                    if (!out.canonicalPath.startsWith(base)) throw IOException("Bad zip entry: ${e.name}")
                    if (e.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
            val root = findRoot(tmp) ?: throw IOException("That zip isn't a Vosk speech model")
            File(root, "model-name.txt").takeIf { !it.exists() }?.writeText(root.name)
            File(root, IMPORTED).writeText("imported by the user\n")
            cached?.close()
            cached = null
            val dir = installDir(ctx)
            dir.deleteRecursively()
            if (!root.renameTo(dir)) throw IOException("Could not install the speech model")
        } finally {
            tmp.deleteRecursively()
        }
    }
}
