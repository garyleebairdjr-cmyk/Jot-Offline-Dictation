package com.jot.notes

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Measures microphone input level in 100 ms frames, so each transcript can say how loud the speech
 * was compared with the background. Quiet or clipped input explains most bad transcripts.
 * Levels are dBFS: 0 is the loudest possible signal, -100 is silence. Pure Kotlin, thread-safe.
 */
class LevelMeter {
    private val hist = IntArray(101) // frame RMS in 1 dB bins, -100..0 dBFS
    private var frames = 0L
    private var samples = 0L
    private var clipped = 0L
    private var peak = 0

    data class Level(val speechDb: Int, val noiseDb: Int, val peakDb: Int, val clippedPct: Double) {
        /** Plain-language verdict on whether the input level was usable. */
        val verdict: String
            get() = when {
                clippedPct > 0.1 -> "too loud, clipping"
                speechDb < -50 -> "very quiet: speech too far from the mic?"
                speechDb - noiseDb < 12 -> "speech barely above background noise"
                speechDb < -40 -> "quiet"
                else -> "ok"
            }

        override fun toString() =
            "speech $speechDb dBFS, background $noiseDb dBFS, peak $peakDb dBFS, clipped ${"%.2f".format(clippedPct)}% ($verdict)"
    }

    @Synchronized
    fun feed(buf: ShortArray, n: Int) {
        if (n <= 0) return
        var sum = 0.0
        for (i in 0 until n) {
            val v = buf[i].toInt()
            val a = abs(v)
            if (a > peak) peak = a
            if (a >= 32700) clipped++
            sum += v.toDouble() * v
        }
        samples += n
        frames++
        hist[db(sum / n).coerceIn(-100, 0) + 100]++
    }

    /** Speech level is the 90th percentile of frames, background the 10th. Null before any audio. */
    @Synchronized
    fun snapshot(): Level? {
        if (frames == 0L) return null
        return Level(
            speechDb = percentile(0.90),
            noiseDb = percentile(0.10),
            peakDb = if (peak == 0) -100 else (20 * log10(peak / 32768.0)).roundToInt(),
            clippedPct = clipped * 100.0 / samples,
        )
    }

    private fun percentile(p: Double): Int {
        val target = (frames * p).toLong()
        var seen = 0L
        for (i in hist.indices) {
            seen += hist[i]
            if (seen > target) return i - 100
        }
        return 0
    }

    private fun db(meanSquare: Double): Int =
        if (meanSquare <= 0.0) -100 else (10 * log10(meanSquare / (32768.0 * 32768.0))).roundToInt()
}
