package com.jot.notes

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OnlinePunctuation
import com.k2fsa.sherpa.onnx.OnlinePunctuationConfig
import com.k2fsa.sherpa.onnx.OnlinePunctuationModelConfig

/**
 * Adds punctuation and capital letters to each recognised utterance, entirely on the phone.
 *
 * A small English model (sherpa-onnx CNN-BiLSTM, ~7.5 MB, bundled in assets/punct) adds punctuation;
 * [LineBuilder] uses its sentence ends to break lines and [Tidy] cleans up each line. Without the model,
 * [Tidy] alone still capitalises sentences and "I" and ends each line with a full stop or question mark.
 */
object Punctuator {
    private const val DIR = "punct"
    private const val MODEL = "$DIR/model.int8.onnx"
    private const val VOCAB = "$DIR/bpe.vocab"

    @Volatile private var model: OnlinePunctuation? = null

    fun isBundled(ctx: Context) = ctx.assets.list(DIR)?.contains("model.int8.onnx") == true

    /** Model name for transcript headers, or null when no model is bundled. */
    fun name(ctx: Context): String? = try {
        ctx.assets.open("$DIR/model-name.txt").bufferedReader().use { it.readText().trim() }
    } catch (e: Exception) {
        if (isBundled(ctx)) "bundled" else null
    }

    /** Loads the model once per process. Slow-ish (a few hundred ms): call off the main thread. */
    @Synchronized
    fun load(ctx: Context): Boolean {
        if (model != null) return true
        if (!isBundled(ctx)) return false
        return try {
            val t0 = android.os.SystemClock.elapsedRealtime()
            model = OnlinePunctuation(
                ctx.assets,
                OnlinePunctuationConfig(OnlinePunctuationModelConfig(cnnBilstm = MODEL, bpeVocab = VOCAB, numThreads = 1)),
            )
            Log.i("Jot", "timing: punctuation model ready in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
            true
        } catch (t: Throwable) { // includes UnsatisfiedLinkError from the native library
            Log.e("Jot", "punctuation model", t)
            false
        }
    }

    /** True once [load] succeeded. */
    val ready get() = model != null

    /**
     * Punctuation and capitals from the model, one output token per input word. Returns [raw] unchanged
     * if the model isn't loaded or fails, so callers can always split the result on spaces.
     */
    fun addPunctuation(raw: String): String = model?.let {
        try { it.addPunctuation(raw) } catch (t: Throwable) { Log.e("Jot", "punctuate", t); null }
    } ?: raw
}

/** Plain-Kotlin clean-up rules for punctuated text. No Android dependencies, so they are unit-tested. */
object Tidy {
    private val QUESTION_STARTERS = setOf(
        "who", "what", "when", "where", "why", "how", "which", "whose", "whom",
        "is", "are", "am", "was", "were", "do", "does", "did", "can", "could", "will", "would",
        "should", "shall", "may", "might", "have", "has", "had",
        "isn't", "aren't", "wasn't", "weren't", "don't", "doesn't", "didn't", "can't", "couldn't",
        "won't", "wouldn't", "shouldn't", "haven't", "hasn't",
    )
    /**
     * Auxiliary verbs that, first in a sentence, make it a question ("Can someone book the room").
     * Question words such as "what" or "how" are left out: they often start statements ("What I mean is").
     */
    private val AUX_QUESTION_STARTERS = setOf(
        "is", "are", "am", "was", "were", "do", "does", "did", "can", "could", "will", "would",
        "should", "shall", "have", "has", "isn't", "aren't", "wasn't", "weren't", "don't", "doesn't",
        "didn't", "can't", "couldn't", "won't", "wouldn't", "shouldn't", "haven't", "hasn't",
    )
    private val I_FORMS = setOf("i", "i'm", "i'll", "i've", "i'd")

    // "may" and "march" are left out: far more often ordinary words than months.
    private val PROPER = listOf(
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "april", "june", "july", "august", "september", "october", "november", "december",
    ).associateWith { it.replaceFirstChar(Char::uppercaseChar) }

    /** Words a sentence almost never ends on; a line ending in one was cut off by the recognizer. */
    private val DANGLING = setOf(
        "the", "a", "an", "and", "or", "but", "because", "if", "very",
        "my", "your", "our", "their", "his", "her", "its",
    )

    private const val END = ".?!"

    private fun lastWord(s: String) = s.substringAfterLast(' ').trimEnd(*",.?!;:".toCharArray()).lowercase()

    /** True when [tidied] (output of [tidy]) stops mid-sentence. */
    fun endsOpen(tidied: String) = tidied.isNotEmpty() && tidied.last() !in END

    /**
     * Cleans up one line. [continuesPrevious] means the previous line was cut off mid-sentence,
     * so this one starts in lower case.
     */
    fun tidy(input: String, continuesPrevious: Boolean = false): String {
        var s = input.trim().replace(Regex("\\s+"), " ")
        s = s.replace(Regex(" +([,.?!;:])"), "$1") // no space before punctuation
        s = s.trimEnd(',', ';', ':', ' ')
        if (s.isEmpty()) return s

        val tokens = s.split(' ').toMutableList()
        var sentenceStart = true
        var lastSentenceFirstWord = ""
        for (i in tokens.indices) {
            val tok = tokens[i]
            val core = tok.trimEnd(*",.?!;:".toCharArray()).lowercase()
            var fixed = when {
                core in I_FORMS -> "I" + tok.substring(1)
                core in PROPER -> PROPER.getValue(core) + tok.substring(core.length)
                else -> tok
            }
            if (sentenceStart) {
                val keepLower = i == 0 && continuesPrevious && core !in I_FORMS && core !in PROPER
                fixed = if (keepLower) fixed.replaceFirstChar(Char::lowercaseChar) else fixed.replaceFirstChar(Char::uppercaseChar)
                lastSentenceFirstWord = if (keepLower) "" else core
            }
            tokens[i] = fixed
            sentenceStart = fixed.lastOrNull()?.let { it in END } == true
        }
        s = tokens.joinToString(" ")
        if (lastWord(s) in DANGLING) return s.trimEnd(*",.;:".toCharArray()) // cut off: leave it open
        if (s.last() !in END) s += if (lastSentenceFirstWord in QUESTION_STARTERS) "?" else "."
        else if (s.last() == '.' && lastSentenceFirstWord in AUX_QUESTION_STARTERS) s = s.dropLast(1) + "?"
        return s
    }
}
