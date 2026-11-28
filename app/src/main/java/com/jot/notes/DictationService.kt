package com.jot.notes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.service.quicksettings.TileService
import android.util.Log
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.Executors

/**
 * Listens through the microphone and writes everything recognised to text files.
 * Runs as a foreground service so it keeps going with the screen off or in a pocket.
 * Its notification is silent, minimal, and hidden from the lock screen.
 *
 * Threads: audio is read and recognised on [AudioLoop]'s threads; lines are built on the recognizer
 * thread; all file writes happen in order on [io].
 */
class DictationService : Service(), AudioLoop.Listener {

    companion object {
        private const val TAG = "Jot"
        const val ACTION_START = "com.jot.notes.START"
        const val ACTION_STOP = "com.jot.notes.STOP"
        private const val CHANNEL = "jot_quiet"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 16000f
        /** The recognizer ends an utterance after this much silence; [LineBuilder] decides line breaks. */
        private const val UTTERANCE_END_SEC = 0.5f
        private const val UTTERANCE_MAX_SEC = 20f

        // Debug builds only: run the whole pipeline on a WAV file instead of the mic, for silent testing.
        const val EXTRA_TEST_WAV = "test_wav"
        const val EXTRA_TEST_FAST = "test_fast"
        const val EXTRA_TEST_MODEL = "test_model"
        const val EXTRA_TEST_PAUSE = "test_pause"

        /** Only call while the app is on screen. Android blocks the microphone for services started from the background. */
        fun start(ctx: Context, extras: Bundle? = null) {
            val i = Intent(ctx, DictationService::class.java).setAction(ACTION_START)
            if (BuildConfig.DEBUG && extras != null) i.putExtras(extras)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            if (Live.state == Live.State.IDLE || Live.state == Live.State.ERROR) return
            try {
                ctx.startService(Intent(ctx, DictationService::class.java).setAction(ACTION_STOP))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "stop", e)
            }
        }

        val isActive get() = Live.state == Live.State.LOADING || Live.state == Live.State.LISTENING
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private var wakeLock: PowerManager.WakeLock? = null
    /** Main thread only. */
    private var running = false

    // Session objects: created and closed on [io].
    @Volatile private var loop: AudioLoop? = null
    @Volatile private var recognizer: Recognizer? = null
    @Volatile private var writer: NoteWriter? = null
    @Volatile private var builder: LineBuilder? = null
    @Volatile private var punctuate = false
    @Volatile private var audioSec = 0.0
    private var loopStartedAt = 0L

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> shutdown(Live.State.IDLE)
            else -> startListening(intent?.extras)
        }
        // If Android kills the service it must not restart on its own: it would have no microphone access.
        return START_NOT_STICKY
    }

    private fun startListening(extras: Bundle?) {
        goForeground()
        if (running) return
        running = true
        Live.setState(Live.State.LOADING)
        refreshTile()
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jot:listen")
            .apply { setReferenceCounted(false); acquire() }

        val test = if (BuildConfig.DEBUG) extras else null
        val testWav = test?.getString(EXTRA_TEST_WAV)?.let(::File)
        val fast = test?.getBoolean(EXTRA_TEST_FAST) == true
        val pause = test?.getFloat(EXTRA_TEST_PAUSE, 0f)?.takeIf { it > 0f } ?: prefs.pauseSec
        val t0 = SystemClock.elapsedRealtime()

        io.execute {
            try {
                ModelManager.useOverride(test?.getString(EXTRA_TEST_MODEL)?.let(::File))
                val model = ModelManager.load(this)
                punctuate = prefs.punctuate
                if (punctuate && !Punctuator.load(this)) Log.w(TAG, "punctuation model unavailable; using simple rules only")
                Log.i(TAG, "timing: models ready after ${SystemClock.elapsedRealtime() - t0} ms (${ModelManager.name(this)})")

                val rec = Recognizer(model, SAMPLE_RATE).apply {
                    setWords(true)
                    setEndpointerDelays(5f, UTTERANCE_END_SEC, UTTERANCE_MAX_SEC)
                }
                val input = testWav?.let { WavInput(it, realtime = !fast) } ?: MicInput()
                val lb = if (punctuate) {
                    LineBuilder(Punctuator::addPunctuation, Tidy::tidy, pause.toDouble())
                } else {
                    // Plain mode: lines break on pauses only and nothing is filtered (there is no raw copy).
                    LineBuilder({ it }, { s, _ -> s }, pause.toDouble(), strayConf = 0.0)
                }
                val modelLine = "speech model: ${ModelManager.name(this)} (Vosk)" +
                    if (punctuate) "; punctuation: ${Punctuator.name(this) ?: "rules only"}" else ""
                var l: AudioLoop? = null
                val w = NoteWriter(
                    this, prefs, withRaw = punctuate,
                    describe = {
                        listOf(
                            modelLine,
                            "audio: ${input.description}",
                            "mic level at start of file: ${l?.meter?.snapshot() ?: "not measured yet"}",
                            "lines: about one sentence each (10 s at most) as [HH:mm:ss] text; " +
                                "a pause over $pause s starts a new line" +
                                if (punctuate) "; stray single words dropped (kept in .raw.txt)" else "",
                        )
                    },
                    summarize = {
                        listOfNotNull(
                            "mic level for the session: ${l?.meter?.snapshot() ?: "none"}",
                            l?.let { "recognizer lag: max ${"%.1f".format(it.maxLagSec)} s; audio dropped: ${"%.1f".format(it.droppedSec)} s" },
                            if (punctuate) "stray words left out of this file: ${builder?.strays ?: 0}" else null,
                        )
                    },
                )
                recognizer = rec
                builder = lb
                writer = w
                audioSec = 0.0
                loopStartedAt = SystemClock.elapsedRealtime()
                l = AudioLoop(input, rec, this, wantPartials = { prefs.showLiveText })
                loop = l
                Log.i(TAG, "timing: listening after ${SystemClock.elapsedRealtime() - t0} ms; input ${input.description}; pause $pause s")
                main.post {
                    if (!running) return@post // stopped while loading; shutdown() cleans up
                    Live.setState(Live.State.LISTENING)
                    refreshTile()
                    buzz("start", longArrayOf(0, 40))
                }
            } catch (e: Exception) {
                Log.e(TAG, "start", e)
                main.post { shutdown(Live.State.ERROR, e.message ?: "Could not start") }
            }
        }
    }

    /** Stops listening, writes the last words, closes files. Safe to call from any thread, more than once. */
    private fun shutdown(state: Live.State, err: String? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { shutdown(state, err) }; return }
        if (!running) return
        running = false
        val wasListening = Live.state == Live.State.LISTENING
        io.execute {
            // Waits for the recognizer to finish what is queued; its last results are queued on io behind us.
            try { loop?.stop() } catch (e: Exception) { Log.w(TAG, "stop", e) }
            io.execute {
                builder?.flush()?.forEach(::writeLine)
                writer?.close()
                recognizer?.close()
                loop = null; recognizer = null; writer = null; builder = null
                main.post {
                    if (state == Live.State.ERROR) buzz("error", longArrayOf(0, 200))
                    else if (wasListening) buzz("stop", longArrayOf(0, 40, 90, 40))
                    finish(state, err)
                }
            }
        }
    }

    private fun finish(state: Live.State, err: String? = null) {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        Live.setState(state, err)
        refreshTile()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (running) {
            // Killed by the system: save what we can.
            running = false
            val l = loop
            io.execute {
                try {
                    l?.stop()
                    builder?.flush()?.forEach(::writeLine)
                    writer?.close()
                    recognizer?.close()
                } catch (_: Exception) {}
            }
            Live.setState(Live.State.IDLE)
            refreshTile()
        }
        wakeLock?.takeIf { it.isHeld }?.release()
        io.shutdown()
        super.onDestroy()
    }

    // --- AudioLoop callbacks (recognizer thread) ---

    override fun onResult(json: String) {
        val words = parseWords(json)
        if (words.isEmpty()) return
        val lb = builder ?: return
        val raw = words.joinToString(" ") { it.text }
        if (BuildConfig.DEBUG) Log.d(TAG, "utterance ${"%.2f".format(words.first().start)}-${"%.2f".format(words.last().end)} s (audio at ${"%.2f".format(audioSec)}): $raw")
        if (lb.isStray(words) && punctuate) {
            Log.i(TAG, "stray word left out of clean file: ${words[0].text} (conf ${"%.2f".format(words[0].conf)})")
        }
        val lines = lb.add(words)
        val at = atMs(words.first().start)
        io.execute {
            try {
                writer?.raw(at, raw)
                lines.forEach(::writeLine)
            } catch (e: Exception) {
                Log.e(TAG, "write", e)
                shutdown(Live.State.ERROR, "Could not save: ${e.message}")
            }
        }
    }

    override fun onAudioTime(sec: Double) {
        audioSec = sec
        val l = loop
        val lines = builder?.tick(sec) { l?.speaking() == true }.orEmpty()
        if (lines.isNotEmpty()) {
            if (BuildConfig.DEBUG) Log.d(TAG, "pause flush at ${"%.2f".format(sec)} s: ${lines.map { it.text }}")
            io.execute { lines.forEach(::writeLine) }
        }
    }

    override fun onPartial(text: String) {
        if (text != Live.partial) Live.setPartial(text)
    }

    override fun onError(e: Exception) {
        Log.e(TAG, "audio", e)
        shutdown(Live.State.ERROR, e.message ?: "Microphone error")
    }

    override fun onInputEnded() {
        val took = (SystemClock.elapsedRealtime() - loopStartedAt) / 1000.0
        Log.i(TAG, "bench: ${"%.1f".format(audioSec)} s of audio processed in ${"%.1f".format(took)} s " +
            "(real-time factor ${"%.2f".format(took / audioSec)}), max lag ${"%.1f".format(loop?.maxLagSec ?: 0.0)} s")
        shutdown(Live.State.IDLE)
    }

    /** Runs on [io]. */
    private fun writeLine(line: Line) {
        val w = writer ?: return
        w.line(atMs(line.start), line.text)
        Live.lineSaved(line.text, w.fileName)
    }

    private fun atMs(sec: Double) = (loop?.startedAtMs ?: System.currentTimeMillis()) + (sec * 1000).toLong()

    // --- Discreet feedback ---

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Status", NotificationManager.IMPORTANCE_MIN).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                }
            )
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DictationService::class.java).setAction(ACTION_STOP), flags
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_dot)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("On")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun buzz(kind: String, pattern: LongArray) {
        Log.i(TAG, "buzz $kind pattern=${pattern.joinToString(",")} enabled=${prefs.haptics}")
        if (!prefs.haptics) return
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        }
        val effect = VibrationEffect.createWaveform(pattern, -1)
        // Say what the buzz is for. Without this Android guesses (the start buzz was treated as a touch
        // effect, which "touch vibration off" silences). These buzzes are an accessibility signal.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            v?.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ACCESSIBILITY))
        } else {
            @Suppress("DEPRECATION")
            v?.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).build())
        }
    }

    private fun refreshTile() {
        TileService.requestListeningState(this, ComponentName(this, QuickTile::class.java))
    }
}
