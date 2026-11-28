package com.jot.notes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import kotlin.concurrent.thread

/**
 * A deliberately plain, dark screen: one large button, a status line, and a few settings.
 * Nothing on it suggests recording; live text is hidden unless turned on.
 */
class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var liveText: TextView
    private lateinit var toggle: Button
    private lateinit var folderLabel: TextView
    private lateinit var modelLabel: TextView
    private lateinit var rolloverBtn: Button
    private lateinit var pauseBtn: Button

    private val fg = Color.parseColor("#C9D3DD")
    private val dim = Color.parseColor("#6E7781")
    private val accent = Color.parseColor("#2A3B4D")

    private val stateListener = { render() }

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasMic()) startNow() else toast("Microphone permission is needed")
    }

    /** The save-location question while it is on screen, so it is never shown twice. */
    private var whereDialog: android.app.AlertDialog? = null
    /** True while the system folder picker is open; the first-run question waits for its answer. */
    private var picking = false

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        picking = false
        if (uri == null) {
            // Backed out of the picker: on first run the question still needs an answer, so ask again (once).
            if (prefs.target == null) askWhereToSave(firstRun = true)
            return@registerForActivityResult
        }
        contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs.folderUri = uri
        setTarget(Storage.Target.PICKED)
    }

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(buildUi())
    }

    override fun onStart() {
        super.onStart()
        Live.addListener(stateListener)
        render()
        renderSettings()
        if (prefs.target == null && !picking) askWhereToSave(firstRun = true)
    }

    override fun onDestroy() {
        whereDialog?.dismiss()
        super.onDestroy()
    }

    override fun onStop() {
        Live.removeListener(stateListener)
        super.onStop()
    }

    // --- Actions ---

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun onToggle() {
        if (DictationService.isActive) {
            DictationService.stop(this)
            return
        }
        if (!ModelManager.isAvailable(this)) {
            toast("Import a speech model first")
            return
        }
        if (!hasMic()) {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
            askPermissions.launch(perms.toTypedArray())
            return
        }
        startNow()
    }

    private fun startNow() = DictationService.start(this)

    private fun importModel(uri: Uri) {
        if (DictationService.isActive) { toast("Stop first"); return }
        modelLabel.text = "Importing… (this can take a minute)"
        thread {
            val err = try { ModelManager.importZip(this, uri); null } catch (e: Exception) { e.message ?: "Import failed" }
            runOnUiThread {
                renderSettings()
                toast(err ?: "Model installed")
            }
        }
    }

    /** One-time setup question (and the "Save folder" button). */
    private fun askWhereToSave(firstRun: Boolean) {
        if (whereDialog?.isShowing == true || picking) return
        val options = arrayOf(
            "Documents/Jot (recommended)\nKept if Jot is uninstalled; sync tools can find it",
            "Choose another folder…",
            "App folder only\nDeleted if Jot is uninstalled",
        )
        whereDialog = android.app.AlertDialog.Builder(this)
            .setTitle(if (firstRun) "Where should notes be saved?" else "Save notes to")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> setTarget(Storage.Target.DOCUMENTS)
                    1 -> { picking = true; pickFolder.launch(null) }
                    else -> setTarget(Storage.Target.APP)
                }
            }
            .setOnCancelListener { if (prefs.target == null) setTarget(Storage.Target.DOCUMENTS) }
            .setOnDismissListener { whereDialog = null }
            .show()
    }

    /** Saves the choice, then moves any notes still in the app folder there (verified before deleting). */
    private fun setTarget(t: Storage.Target) {
        prefs.target = t
        renderSettings()
        if (t == Storage.Target.APP) return
        if (DictationService.isActive) { toast("Older notes will move after you stop"); return }
        thread {
            val m = Storage.migrateAppFolder(this, prefs)
            runOnUiThread {
                when {
                    m.failed.isNotEmpty() -> toast("Moved ${m.copied} notes; ${m.failed.size} stay in the app folder")
                    m.copied > 0 -> toast("Moved ${m.copied} older notes")
                }
            }
        }
    }

    private fun cyclePause() {
        val options = Prefs.PAUSE_OPTIONS
        val i = options.indexOf(prefs.pauseSec)
        prefs.pauseSec = options[(i + 1) % options.size]
        renderSettings()
    }

    private fun cycleRollover() {
        val options = listOf(2, 15, 30, 60, 120, 0) // 2 min: short files an AI tool can pick up during a long lecture
        val i = options.indexOf(prefs.rolloverMinutes)
        prefs.rolloverMinutes = options[(i + 1) % options.size]
        renderSettings()
    }

    // --- Rendering ---

    private var lastState: Live.State? = null

    private fun render() {
        val s = Live.state
        // The first start unpacks the speech model; refresh its label once listening begins.
        if (s != lastState) { lastState = s; if (s == Live.State.LISTENING) modelLabel.text = "Speech model: ${ModelManager.describe(this)}" }
        status.text = when (s) {
            Live.State.IDLE -> "Off"
            Live.State.LOADING -> "Starting…"
            Live.State.LISTENING -> "On"
            Live.State.ERROR -> "Stopped"
        }
        toggle.text = if (DictationService.isActive) "Stop" else "Start"
        detail.text = when {
            s == Live.State.ERROR -> Live.error.orEmpty()
            Live.currentFile != null -> "${Live.linesSaved} lines · ${Live.currentFile}"
            s == Live.State.LISTENING -> "Nothing saved yet"
            else -> ""
        }
        liveText.visibility = if (prefs.showLiveText) View.VISIBLE else View.GONE
        if (prefs.showLiveText) {
            liveText.text = Live.partial.ifEmpty { Live.lastLine }
        }
    }

    private fun renderSettings() {
        folderLabel.text = "Saving to: " + Storage.describe(this, prefs)
        pauseBtn.text = "New line after a pause of: ${prefs.pauseSec} s" +
            if (prefs.pauseSec == Prefs.DEFAULT_PAUSE) " (default)" else ""
        modelLabel.text = "Speech model: ${ModelManager.describe(this)}"
        rolloverBtn.text = "New file every: " + if (prefs.rolloverMinutes == 0) "session" else "${prefs.rolloverMinutes} min"
    }

    // --- Layout (built in code to keep the app tiny) ---

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        status = text(28f, fg).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
        detail = text(13f, dim)
        col.addView(status)
        col.addView(detail)

        toggle = Button(this).apply {
            textSize = 20f
            setTextColor(fg)
            isAllCaps = false
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(accent) }
            setOnClickListener { onToggle() }
        }
        col.addView(toggle, LinearLayout.LayoutParams(MATCH_PARENT, dp(120)).apply { topMargin = dp(24) })

        liveText = text(15f, fg).apply { setPadding(0, dp(16), 0, 0); minLines = 3 }
        col.addView(liveText)

        col.addView(header("Settings"))

        col.addView(switch("Show live text on screen", prefs.showLiveText) { prefs.showLiveText = it; render() })
        col.addView(switch("Buzz on start / stop", prefs.haptics) { prefs.haptics = it })
        col.addView(switch("Add punctuation and capitals (raw copy kept in .raw.txt)", prefs.punctuate) { prefs.punctuate = it })

        pauseBtn = flatButton("") { cyclePause() }
        col.addView(pauseBtn)
        rolloverBtn = flatButton("") { cycleRollover() }
        col.addView(rolloverBtn)

        folderLabel = text(13f, dim).apply { setPadding(0, dp(12), 0, 0) }
        col.addView(folderLabel)
        col.addView(flatButton("Choose save folder") { askWhereToSave(firstRun = false) })

        modelLabel = text(13f, dim).apply { setPadding(0, dp(12), 0, 0) }
        col.addView(modelLabel)
        col.addView(flatButton("Import speech model (.zip)") {
            pickModel.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        })

        col.addView(header("Your notes"))
        col.addView(text(13f, dim).apply {
            text = "• Each session is saved as a plain text file named by date and time, one sentence per line " +
                "with the time it was said. The matching .raw.txt has the unedited words.\n" +
                "• Find them in the Files app under the folder shown in \"Saving to\" above " +
                "(normally Documents › Jot).\n" +
                "• To use them with an AI assistant or another app, open a file and tap Share, or copy the " +
                "folder to your computer with a sync app or a USB cable.\n\n" +
                "Guides: github.com/garyleebairdjr-cmyk/Jot-Offline-Dictation/wiki"
        })

        col.addView(header("Discreet controls"))
        col.addView(text(13f, dim).apply {
            text = "• Quick settings: add the Jot tile and tap it to start or stop.\n" +
                "• Long-press the app icon for Start / Stop.\n" +
                "• Works with the screen off and the phone in a pocket.\n" +
                "• Android still shows its own small microphone dot while listening.\n\n" +
                "Everything stays on this phone. The app has no internet permission."
        })

        val scroll = ScrollView(this).apply { addView(col); isFillViewport = true }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        return scroll
    }

    private fun text(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
    }

    private fun header(label: String) = text(12f, dim).apply {
        text = label.uppercase()
        letterSpacing = 0.1f
        setPadding(0, dp(32), 0, dp(4))
    }

    private fun flatButton(label: String, onClick: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = label
        isAllCaps = false
        setTextColor(fg)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, 0)
        setOnClickListener { onClick() }
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun switch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        setTextColor(fg)
        isChecked = checked
        setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener { _, v -> onChange(v) }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
