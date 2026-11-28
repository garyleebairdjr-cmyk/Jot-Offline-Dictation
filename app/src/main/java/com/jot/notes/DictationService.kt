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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.service.quicksettings.TileService
import android.util.Log
import org.json.JSONObject
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.util.concurrent.Executors

/**
 * Listens through the microphone and writes everything recognised to text files.
 * Runs as a foreground service so it keeps going with the screen off or in a pocket.
 * Its notification is silent, minimal, and hidden from the lock screen.
 */
class DictationService : Service(), RecognitionListener {

    companion object {
        private const val TAG = "Jot"
        const val ACTION_START = "com.jot.notes.START"
        const val ACTION_STOP = "com.jot.notes.STOP"
        private const val CHANNEL = "jot_quiet"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 16000f

        /** Only call while the app is on screen. Android blocks the microphone for services started from the background. */
        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, DictationService::class.java).setAction(ACTION_START))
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
    private lateinit var writer: NoteWriter
    private var speech: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var running = false
    /** Read once per session, so a session's files never mix punctuated and raw lines. */
    @Volatile private var punctuate = false

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        writer = NoteWriter(this, prefs)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopListening()
            else -> startListening()
        }
        // If Android kills the service it must not restart on its own: it would have no microphone access.
        return START_NOT_STICKY
    }

    private fun startListening() {
        goForeground()
        if (running) return
        running = true
        punctuate = prefs.punctuate
        Punctuator.reset()
        Live.setState(Live.State.LOADING)
        refreshTile()
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jot:listen")
            .apply { setReferenceCounted(false); acquire() }

        val t0 = android.os.SystemClock.elapsedRealtime()
        io.execute {
            try {
                val model = ModelManager.load(this)
                Log.i(TAG, "timing: model ready after ${android.os.SystemClock.elapsedRealtime() - t0} ms (${ModelManager.describe(this)})")
                if (punctuate && !Punctuator.load(this)) Log.w(TAG, "punctuation model unavailable; using simple rules only")
                val rec = Recognizer(model, SAMPLE_RATE)
                val svc = SpeechService(rec, SAMPLE_RATE)
                main.post {
                    if (!running) { svc.shutdown(); rec.close(); return@post }
                    recognizer = rec
                    speech = svc
                    svc.startListening(this)
                    Live.setState(Live.State.LISTENING)
                    refreshTile()
                    Log.i(TAG, "timing: listening after ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                    buzz("start", longArrayOf(0, 40))
                }
            } catch (e: Exception) {
                Log.e(TAG, "start", e)
                main.post { fail(e.message ?: "Could not start") }
            }
        }
    }

    private fun stopListening() {
        val wasListening = speech != null
        running = false
        // stop() joins the audio thread; its last words are then posted to the main thread,
        // so close files only after that post has run.
        speech?.stop()
        speech?.shutdown()
        speech = null
        main.post {
            recognizer?.close()
            recognizer = null
            io.execute { writer.close() }
            if (wasListening) buzz("stop", longArrayOf(0, 40, 90, 40))
            finish(Live.State.IDLE)
        }
    }

    private fun fail(msg: String) {
        running = false
        speech?.shutdown()
        speech = null
        recognizer?.close()
        recognizer = null
        io.execute { writer.close() }
        buzz("error", longArrayOf(0, 200))
        finish(Live.State.ERROR, msg)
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
            running = false
            speech?.shutdown()
            recognizer?.close()
            Live.setState(Live.State.IDLE)
            refreshTile()
        }
        wakeLock?.takeIf { it.isHeld }?.release()
        io.execute { writer.close() }
        io.shutdown()
        super.onDestroy()
    }

    // --- Recognition callbacks (main thread) ---

    override fun onPartialResult(hypothesis: String?) {
        if (!prefs.showLiveText) return
        val p = hypothesis?.let { JSONObject(it).optString("partial") }.orEmpty()
        if (p != Live.partial) Live.setPartial(p)
    }

    override fun onResult(hypothesis: String?) = save(hypothesis)

    override fun onFinalResult(hypothesis: String?) = save(hypothesis)

    private fun save(hypothesis: String?) {
        val text = hypothesis?.let { JSONObject(it).optString("text") }?.trim().orEmpty()
        if (text.isEmpty()) return
        val tidy = punctuate
        io.execute {
            try {
                val line = if (tidy) Punctuator.format(text) else text
                writer.append(line, raw = if (tidy) text else null)
                Live.lineSaved(line, writer.fileName)
            } catch (e: Exception) {
                Log.e(TAG, "write", e)
                main.post { fail("Could not save: ${e.message}") }
            }
        }
    }

    override fun onError(exception: Exception?) {
        Log.e(TAG, "recognizer", exception)
        fail(exception?.message ?: "Microphone error")
    }

    override fun onTimeout() = stopListening()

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
