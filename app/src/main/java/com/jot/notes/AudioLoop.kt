package com.jot.notes

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import org.json.JSONObject
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Where audio comes from: the microphone, or (debug builds, for silent testing) a WAV file. */
interface AudioInput {
    /** Short description for transcript headers. */
    val description: String
    /** Blocking read of up to [len] samples. Returns the count, or -1 at the end of input. */
    fun read(buf: ShortArray, len: Int): Int
    fun close()
}

class MicInput : AudioInput {
    companion object {
        const val RATE = 16000
        // Tuned for speech recognition: no noise suppression or loudness tricks that confuse recognizers.
        private const val SOURCE = MediaRecorder.AudioSource.VOICE_RECOGNITION
    }

    override val description = "microphone (VOICE_RECOGNITION source), $RATE Hz mono 16-bit"

    @SuppressLint("MissingPermission") // checked before the service starts
    private val rec = AudioRecord(
        SOURCE, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE * 2),
    ).also {
        if (it.state != AudioRecord.STATE_INITIALIZED) { it.release(); throw IOException("Microphone unavailable") }
        it.startRecording()
    }

    override fun read(buf: ShortArray, len: Int): Int {
        val n = rec.read(buf, 0, len)
        if (n < 0) throw IOException("Microphone read error $n")
        return n
    }

    override fun close() {
        try { rec.stop() } catch (_: IllegalStateException) {}
        rec.release()
    }
}

/**
 * Reads a 16 kHz mono 16-bit WAV. With [realtime], delivers audio at speaking pace like a microphone;
 * otherwise as fast as the recognizer takes it (for speed measurements).
 */
class WavInput(private val file: File, private val realtime: Boolean) : AudioInput {
    private val raf = RandomAccessFile(file, "r").apply { seek(44) }
    private val startNs = System.nanoTime()
    private var delivered = 0L
    private val bytes = ByteArray(MicInput.RATE * 2)

    override val description = "test file ${file.name} (${if (realtime) "real-time" else "fast"}), 16000 Hz mono 16-bit"

    override fun read(buf: ShortArray, len: Int): Int {
        val got = raf.read(bytes, 0, len * 2)
        if (got <= 0) return -1
        val n = got / 2
        for (i in 0 until n) buf[i] = ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort()
        delivered += n
        if (realtime) {
            val dueNs = startNs + delivered * 1_000_000_000L / MicInput.RATE
            val waitMs = (dueNs - System.nanoTime()) / 1_000_000
            if (waitMs > 0) Thread.sleep(waitMs)
        }
        return n
    }

    override fun close() = raf.close()
}

/**
 * Feeds audio to the recognizer on its own thread. A queue sits between reading and recognizing, so a
 * recognizer that can't keep up shows as measured lag instead of audio silently lost by Android.
 * All [Listener] calls come from the recognizer thread.
 */
class AudioLoop(
    private val input: AudioInput,
    private val recognizer: Recognizer,
    private val listener: Listener,
    private val wantPartials: () -> Boolean,
) {
    interface Listener {
        /** A finished utterance (Vosk JSON with per-word times and confidence). */
        fun onResult(json: String)
        fun onPartial(text: String)
        /** Called after every 100 ms of audio is processed, with the audio time reached. */
        fun onAudioTime(sec: Double)
        fun onError(e: Exception)
        /** Input ended by itself (end of a test file). Not called after [stop]. */
        fun onInputEnded()
    }

    companion object {
        private const val CHUNK = MicInput.RATE / 10 // 100 ms
        private const val MAX_BACKLOG = 600 // 60 s of audio; beyond that the oldest audio is dropped
        private val END = ShortArray(0)
    }

    val meter = LevelMeter()
    /** Longest the recognizer fell behind live audio, in seconds. */
    @Volatile var maxLagSec = 0.0; private set
    /** Audio thrown away because the recognizer fell more than a minute behind. */
    @Volatile var droppedSec = 0.0; private set
    /** Wall-clock time of the first sample; word times are offsets from this. */
    val startedAtMs = System.currentTimeMillis()

    private val queue = LinkedBlockingQueue<ShortArray>()
    @Volatile private var running = true
    @Volatile private var stopRequested = false
    private var processedSamples = 0L

    private val reader = thread(name = "jot-audio", priority = Thread.MAX_PRIORITY) {
        try {
            while (running) {
                val buf = ShortArray(CHUNK)
                val n = input.read(buf, CHUNK)
                if (n < 0) break
                if (n == 0) continue
                meter.feed(buf, n)
                if (queue.size >= MAX_BACKLOG) { queue.poll(); droppedSec += 0.1 }
                queue.put(if (n == CHUNK) buf else buf.copyOf(n))
                val lag = queue.size * 0.1
                if (lag > maxLagSec) maxLagSec = lag
            }
        } catch (e: Exception) {
            if (running) listener.onError(e)
        } finally {
            try { input.close() } catch (_: Exception) {}
            queue.put(END)
        }
    }

    private val decoder = thread(name = "jot-asr") {
        var lastPartial = 0L
        try {
            while (true) {
                val b = queue.take()
                if (b === END) break
                if (recognizer.acceptWaveForm(b, b.size)) {
                    listener.onResult(recognizer.result)
                } else if (wantPartials()) {
                    val now = System.currentTimeMillis()
                    if (now - lastPartial > 300) {
                        lastPartial = now
                        listener.onPartial(JSONObject(recognizer.partialResult).optString("partial"))
                    }
                }
                processedSamples += b.size
                listener.onAudioTime(processedSamples.toDouble() / MicInput.RATE)
            }
            listener.onResult(recognizer.finalResult)
            if (!stopRequested) listener.onInputEnded()
        } catch (e: Exception) {
            Log.e("Jot", "recognizer", e)
            listener.onError(e)
        }
    }

    /** True when the recognizer has words in progress. Call only from [Listener] methods (recognizer thread). */
    fun speaking(): Boolean = JSONObject(recognizer.partialResult).optString("partial").isNotBlank()

    /** Stops reading, recognizes what is still queued, delivers the last words, then returns. Blocks. */
    fun stop() {
        stopRequested = true
        running = false
        reader.join()
        decoder.join()
    }
}

/** Parses a Vosk result into words. Empty for a result with no speech. */
fun parseWords(json: String): List<Word> {
    val arr = JSONObject(json).optJSONArray("result") ?: return emptyList()
    return (0 until arr.length()).map {
        val o = arr.getJSONObject(it)
        Word(o.getString("word"), o.getDouble("start"), o.getDouble("end"), o.optDouble("conf", 1.0))
    }
}
