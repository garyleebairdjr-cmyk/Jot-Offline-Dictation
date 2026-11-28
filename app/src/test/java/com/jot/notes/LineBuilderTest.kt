package com.jot.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineBuilderTest {
    /** Words spaced 0.3 s apart from [t0]; "|" in the text inserts a [gap]-second pause. */
    private fun words(text: String, t0: Double = 0.0, gap: Double = 1.0, conf: Double = 1.0): List<Word> {
        var t = t0
        val out = mutableListOf<Word>()
        for (tok in text.split(' ')) {
            if (tok == "|") { t += gap; continue }
            out += Word(tok, t, t + 0.25, conf)
            t += 0.3
        }
        return out
    }

    /** Stand-in punctuation model: a full stop after the words listed in [ends]. */
    private fun fakePunct(vararg ends: String): (String) -> String = { s ->
        s.split(' ').joinToString(" ") { if (it in ends) "$it." else it }
    }

    private fun builder(vararg ends: String, pause: Double = 1.5) =
        LineBuilder(fakePunct(*ends), { s, cont -> Tidy.tidy(s, cont) }, pause)

    @Test fun splitsAtSentenceEndsAndHoldsTheLastSentence() {
        val b = builder("everyone", "today")
        val out = b.add(words("good morning everyone thanks for coming in early today"))
        assertEquals(listOf("Good morning everyone."), out.map { it.text })
        assertEquals(listOf("Thanks for coming in early today."), b.flush().map { it.text })
    }

    @Test fun sentenceCutByTheRecognizerIsJoinedWithTheNextUtterance() {
        // The recognizer ended an utterance mid-phrase: "the coffee machine in the" / "kitchen is broken again".
        val b = builder("again")
        val first = words("the coffee machine in the")
        assertTrue(b.add(first).isEmpty())
        val second = words("kitchen is broken again", t0 = first.last().end + 0.6)
        b.add(second)
        assertEquals(listOf("The coffee machine in the kitchen is broken again."), b.flush().map { it.text })
    }

    @Test fun sentenceEndOnADanglingWordIsIgnored() {
        // Seen on the phone: the model put a full stop after "the" even with the next words in view.
        val b = builder("the", "again")
        b.add(words("one more thing the coffee machine and the kitchen is broken again"))
        assertEquals(listOf("One more thing the coffee machine and the kitchen is broken again."), b.flush().map { it.text })
    }

    @Test fun longPauseAlwaysStartsANewLine() {
        val b = builder()
        b.add(words("so we will see"))
        val out = b.add(words("what happens next", t0 = 5.0))
        assertEquals(listOf("So we will see."), out.map { it.text })
    }

    @Test fun tickFlushesAfterTheSilenceExceedsThePause() {
        val b = builder()
        b.add(words("is anyone there"))
        assertTrue(b.tick(1.5).isEmpty())
        assertEquals(listOf("Is anyone there?"), b.tick(3.0).map { it.text })
        assertTrue(b.pendingEnd == null)
    }

    @Test fun noPauseFlushWhileWordsAreStillBeingRecognised() {
        // Seen on the phone: the next words were being spoken but not finished, so the "silence" was not real.
        val b = builder()
        b.add(words("one more thing the coffee machine in the"))
        assertTrue(b.tick(10.0) { true }.isEmpty())
        b.add(words("kitchen is broken again", t0 = 2.6))
        assertEquals(listOf("One more thing the coffee machine in the kitchen is broken again."), b.flush().map { it.text })
    }

    @Test fun longSentenceIsSplitAtItsLongestPause() {
        // 40 words at 0.3 s = 12 s with no full stop; one short (0.35 s) pause after word 20.
        val text = (1..20).joinToString(" ") { "alpha" } + " | " + (1..20).joinToString(" ") { "beta" }
        val b = LineBuilder(fakePunct(), { s, cont -> Tidy.tidy(s, cont) }, pauseSec = 1.5)
        // The first piece is written straight away; only the unfinished tail waits.
        val lines = b.add(words(text, gap = 0.3)) + b.flush()
        assertEquals(2, lines.size)
        assertTrue(lines[0].text.startsWith("Alpha") && !lines[0].text.contains("beta"))
        assertTrue(lines[1].text.startsWith("beta")) // continues the sentence: lower case
    }

    @Test fun splitAtARealPauseStartsANewSentence() {
        // Seen on the phone: no full stop from the model, but a clear pause where the sentence ended.
        val text = (1..20).joinToString(" ") { "alpha" } + " | " + (1..20).joinToString(" ") { "beta" }
        val b = LineBuilder(fakePunct(), { s, cont -> Tidy.tidy(s, cont) }, pauseSec = 1.5)
        val lines = b.add(words(text, gap = 0.5)) + b.flush()
        assertEquals(2, lines.size)
        assertTrue(lines[1].text.startsWith("Beta"))
    }

    @Test fun loneLowConfidenceWordAfterSilenceIsStray() {
        val b = builder("questions")
        b.add(words("does anyone have questions"))
        b.flush()
        assertTrue(b.add(words("june", t0 = 30.0, conf = 0.45)).isEmpty())
        assertTrue(b.flush().isEmpty())
        assertEquals(1, b.strays)
    }

    @Test fun confidentShortReplyIsKept() {
        val b = builder()
        b.add(words("yes", t0 = 30.0, conf = 1.0))
        assertEquals(listOf("Yes."), b.flush().map { it.text })
        assertEquals(0, b.strays)
    }

    @Test fun lowConfidenceWordInsideSpeechIsKept() {
        val b = builder()
        b.add(words("we need", conf = 1.0))
        val w = words("budget", t0 = 0.9, conf = 0.4) // follows speech closely: not isolated
        b.add(w)
        assertEquals(listOf("We need budget."), b.flush().map { it.text })
    }

    @Test fun lineTimestampIsWhenItsFirstWordWasSaid() {
        val b = builder("one")
        val out = b.add(words("this is one and two", t0 = 7.0))
        assertEquals(7.0, out.single().start, 1e-9)
    }

    @Test fun mismatchedPunctuationKeepsTextWhole() {
        val b = LineBuilder({ "Can't line, this up." }, { s, _ -> s }, 1.5)
        b.add(words("can not line this up"))
        assertEquals(listOf("Can't line, this up."), b.flush().map { it.text })
    }
}

class LevelMeterTest {
    @Test fun reportsSpeechAndBackgroundLevels() {
        val m = LevelMeter()
        val quiet = ShortArray(1600) { if (it % 2 == 0) 10 else -10 } // about -70 dBFS
        val loud = ShortArray(1600) { if (it % 2 == 0) 3277 else -3277 } // about -20 dBFS
        repeat(80) { m.feed(quiet, quiet.size) }
        repeat(20) { m.feed(loud, loud.size) }
        val l = m.snapshot()!!
        assertEquals(-70, l.noiseDb)
        assertEquals(-20, l.speechDb)
        assertEquals("ok", l.verdict)
    }

    @Test fun flagsClipping() {
        val m = LevelMeter()
        m.feed(ShortArray(1600) { Short.MAX_VALUE }, 1600)
        assertEquals("too loud, clipping", m.snapshot()!!.verdict)
    }
}
