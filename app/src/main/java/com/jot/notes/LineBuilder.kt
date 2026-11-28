package com.jot.notes

/** One recognised word. Times are seconds since listening started. [conf] is the recognizer's 0–1 confidence. */
data class Word(val text: String, val start: Double, val end: Double, val conf: Double)

/** One finished line for the transcript. [start] is seconds since listening started. */
data class Line(val start: Double, val text: String)

/**
 * Turns the recognizer's utterances into clean transcript lines: roughly one sentence each, never much
 * longer than [maxLineSec], and not broken in the middle of a phrase.
 *
 * - The recognizer ends an utterance after a short silence, which can fall mid-sentence. The last
 *   sentence of each utterance is therefore held back and punctuated again together with whatever comes
 *   next, so the punctuation model sees the whole sentence before a line break is decided.
 * - A silence longer than [pauseSec] always ends a line.
 * - A sentence longer than [maxLineSec] is split at its longest pause (a comma counts extra).
 * - A lone, short, low-confidence word after a silence (recognizer noise such as "june" or "huh") is
 *   left out. Callers keep it in the raw transcript; see [isStray].
 *
 * Pure Kotlin with no Android dependencies, so it is unit-tested. Not thread-safe: use from one thread.
 *
 * @param punctuate adds punctuation and capitals to space-separated words, keeping one token per word.
 *   When it returns a different number of tokens, sentence ends can't be located and text is kept whole.
 * @param tidy final clean-up of one line; the flag says the line continues a sentence split for length.
 */
class LineBuilder(
    private val punctuate: (String) -> String,
    private val tidy: (String, Boolean) -> String,
    var pauseSec: Double = 1.5,
    private val maxLineSec: Double = 10.0,
    private val strayConf: Double = 0.8,
    private val strayMaxLetters: Int = 6,
) {
    private val pending = mutableListOf<Word>()
    private var lastSpeechEnd = Double.NEGATIVE_INFINITY
    /** The held-back words continue a sentence whose start was already written (split for length). */
    private var pendingContinues = false

    /** Number of words dropped by the stray-word filter so far. */
    var strays = 0; private set

    /** End time of held-back speech, or null when nothing is held. */
    val pendingEnd: Double? get() = pending.lastOrNull()?.end

    /** True for a lone short word with low confidence that follows a silence. */
    fun isStray(words: List<Word>): Boolean {
        val w = words.singleOrNull() ?: return false
        return w.conf < strayConf &&
            w.text.length <= strayMaxLetters &&
            w.start - maxOf(lastSpeechEnd, pending.lastOrNull()?.end ?: Double.NEGATIVE_INFINITY) >= pauseSec
    }

    /** Adds one recognizer utterance. Returns the lines that are now complete. */
    fun add(words: List<Word>): List<Line> {
        if (words.isEmpty()) return emptyList()
        if (isStray(words)) { strays++; return emptyList() }
        val out = mutableListOf<Line>()
        if (pending.isNotEmpty() && words.first().start - pending.last().end > pauseSec) out += flush()
        pending += words
        lastSpeechEnd = words.last().end
        out += emit(final = false)
        return out
    }

    /**
     * Call as audio time passes; flushes held-back speech once the silence after it exceeds the pause.
     * [speaking] says whether words are being recognised right now but aren't finished yet; it is only
     * asked when a flush is due, because the recognizer's finished words lag behind live speech.
     */
    fun tick(audioSec: Double, speaking: () -> Boolean = { false }): List<Line> {
        val end = pendingEnd ?: return emptyList()
        return if (audioSec - end > pauseSec && !speaking()) flush() else emptyList()
    }

    /** Emits everything held back. Call when listening stops. */
    fun flush(): List<Line> = if (pending.isEmpty()) emptyList() else emit(final = true)

    private fun emit(final: Boolean): List<Line> {
        val words = pending.toList()
        val tokens = punctuate(words.joinToString(" ") { it.text }).split(' ').filter { it.isNotBlank() }.toMutableList()
        val out = mutableListOf<Line>()
        if (tokens.size != words.size) {
            // Can't line tokens up with words: keep the text whole rather than guess where sentences end.
            if (!final && duration(words, words.indices) < maxLineSec) return out
            pending.clear()
            out += Line(words.first().start, tidy(tokens.joinToString(" "), pendingContinues))
            pendingContinues = false
            return out
        }

        // Sentence ranges, split wherever a token ends a sentence. A "sentence end" on a word that can't end
        // one ("the", "and", "of"...) is a punctuation-model mistake: drop it and join with what follows.
        val sentences = mutableListOf<IntRange>()
        var from = 0
        for (i in tokens.indices) {
            if (tokens[i].last() !in ".?!") continue
            if (i < tokens.lastIndex && words[i].text.lowercase() in NEVER_ENDS) {
                tokens[i] = tokens[i].trimEnd('.', '?', '!')
                tokens[i + 1] = tokens[i + 1].replaceFirstChar(Char::lowercaseChar)
                continue
            }
            sentences += from..i; from = i + 1
        }
        if (from < tokens.size) sentences += from until tokens.size

        // Hold back the last sentence until more speech or a long enough silence shows it is finished.
        val emitCount = if (final) sentences.size else sentences.size - 1
        for ((k, r) in sentences.withIndex()) {
            val pieces = splitLong(words, tokens, r)
            val last = k >= emitCount
            pieces.forEachIndexed { p, piece ->
                if (last && p == pieces.lastIndex) return@forEachIndexed // stays pending
                // A piece split off at a real pause is usually a new sentence the model missed.
                val continues = (p > 0 && words[piece.first].start - words[piece.first - 1].end < SENTENCE_PAUSE_SEC) ||
                    (p == 0 && k == 0 && pendingContinues)
                out += Line(words[piece.first].start, tidy(piece.joinToString(" ") { tokens[it] }, continues))
            }
            if (last) {
                // Keep only the unfinished tail.
                val keepFrom = pieces.last().first
                val kept = words.subList(keepFrom, words.size).toList()
                val tail = pieces.last()
                pendingContinues = if (pieces.size > 1) {
                    words[tail.first].start - words[tail.first - 1].end < SENTENCE_PAUSE_SEC
                } else {
                    k == 0 && pendingContinues
                }
                pending.clear(); pending += kept
                return out
            }
        }
        pending.clear()
        pendingContinues = false
        return out
    }

    companion object {
        /** A split for length at a pause at least this long starts a new sentence. */
        const val SENTENCE_PAUSE_SEC = 0.4

        /** Words a sentence (practically) never ends on. */
        val NEVER_ENDS = setOf(
            "the", "a", "an", "and", "or", "but", "nor", "because", "if", "so", "than", "that",
            "of", "to", "in", "on", "at", "by", "for", "with", "from", "into", "onto", "about", "very",
            "my", "your", "our", "their", "his", "her", "its", "this", "these", "those",
        )
    }

    private fun duration(words: List<Word>, r: IntRange) = words[r.last].end - words[r.first].start

    /** Splits [r] into pieces no longer than [maxLineSec], at the longest pause (commas preferred). */
    private fun splitLong(words: List<Word>, tokens: List<String>, r: IntRange): List<IntRange> {
        if (duration(words, r) <= maxLineSec || r.count() < 4) return listOf(r)
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        // Split after word i; leave at least two words on each side.
        for (i in r.first + 1 until r.last - 1) {
            val gap = words[i + 1].start - words[i].end
            val score = gap + (if (tokens[i].endsWith(",")) 0.3 else 0.0)
            if (score > bestScore) { bestScore = score; best = i }
        }
        if (best < 0) return listOf(r)
        return splitLong(words, tokens, r.first..best) + splitLong(words, tokens, best + 1..r.last)
    }
}
