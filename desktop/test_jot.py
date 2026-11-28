"""Unit tests for the desktop port; they mirror app/src/test (LineBuilderTest.kt, TidyTest.kt). Run: python -m unittest"""
import unittest

from jot import LevelMeter, LineBuilder, Word, tidy


def words(text, t0=0.0, gap=1.0, conf=1.0):
    t, out = t0, []
    for tok in text.split(" "):
        if tok == "|":
            t += gap
            continue
        out.append(Word(tok, t, t + 0.25, conf))
        t += 0.3
    return out


def fake_punct(*ends):
    return lambda s: " ".join(w + "." if w in ends else w for w in s.split(" "))


def builder(*ends, pause=1.5):
    return LineBuilder(fake_punct(*ends), tidy, pause)


def texts(lines):
    return [l.text for l in lines]


class LineBuilderTest(unittest.TestCase):
    def test_splits_at_sentence_ends_and_holds_the_last(self):
        b = builder("everyone", "today")
        self.assertEqual(texts(b.add(words("good morning everyone thanks for coming in early today"))), ["Good morning everyone."])
        self.assertEqual(texts(b.flush()), ["Thanks for coming in early today."])

    def test_sentence_cut_by_recognizer_is_joined(self):
        b = builder("again")
        first = words("the coffee machine in the")
        self.assertEqual(b.add(first), [])
        b.add(words("kitchen is broken again", t0=first[-1].end + 0.6))
        self.assertEqual(texts(b.flush()), ["The coffee machine in the kitchen is broken again."])

    def test_sentence_end_on_dangling_word_is_ignored(self):
        b = builder("the", "again")
        b.add(words("one more thing the coffee machine and the kitchen is broken again"))
        self.assertEqual(texts(b.flush()), ["One more thing the coffee machine and the kitchen is broken again."])

    def test_long_pause_starts_new_line(self):
        b = builder()
        b.add(words("so we will see"))
        self.assertEqual(texts(b.add(words("what happens next", t0=5.0))), ["So we will see."])

    def test_tick_flushes_after_pause(self):
        b = builder()
        b.add(words("is anyone there"))
        self.assertEqual(b.tick(1.5), [])
        self.assertEqual(texts(b.tick(3.0)), ["Is anyone there?"])

    def test_no_flush_while_speaking(self):
        b = builder()
        b.add(words("one more thing the coffee machine in the"))
        self.assertEqual(b.tick(10.0, lambda: True), [])
        b.add(words("kitchen is broken again", t0=2.6))
        self.assertEqual(texts(b.flush()), ["One more thing the coffee machine in the kitchen is broken again."])

    def test_long_sentence_split_at_longest_pause(self):
        text = " ".join(["alpha"] * 20) + " | " + " ".join(["beta"] * 20)
        b = LineBuilder(fake_punct(), tidy, 1.5)
        lines = b.add(words(text, gap=0.3)) + b.flush()
        self.assertEqual(len(lines), 2)
        self.assertTrue(lines[0].text.startswith("Alpha") and "beta" not in lines[0].text)
        self.assertTrue(lines[1].text.startswith("beta"))

    def test_split_at_real_pause_starts_new_sentence(self):
        text = " ".join(["alpha"] * 20) + " | " + " ".join(["beta"] * 20)
        b = LineBuilder(fake_punct(), tidy, 1.5)
        lines = b.add(words(text, gap=0.5)) + b.flush()
        self.assertTrue(lines[1].text.startswith("Beta"))

    def test_stray_word_dropped(self):
        b = builder("questions")
        b.add(words("does anyone have questions"))
        b.flush()
        self.assertEqual(b.add(words("june", t0=30.0, conf=0.45)), [])
        self.assertEqual(b.flush(), [])
        self.assertEqual(b.strays, 1)

    def test_confident_short_reply_kept(self):
        b = builder()
        b.add(words("yes", t0=30.0))
        self.assertEqual(texts(b.flush()), ["Yes."])

    def test_low_confidence_word_inside_speech_kept(self):
        b = builder()
        b.add(words("we need"))
        b.add(words("budget", t0=0.9, conf=0.4))
        self.assertEqual(texts(b.flush()), ["We need budget."])

    def test_mismatched_punctuation_keeps_text_whole(self):
        b = LineBuilder(lambda s: "Can't line, this up.", lambda s, c: s, 1.5)
        b.add(words("can not line this up"))
        self.assertEqual(texts(b.flush()), ["Can't line, this up."])


class TidyTest(unittest.TestCase):
    def test_capitals_and_full_stop(self):
        self.assertEqual(tidy("i think so"), "I think so.")

    def test_question(self):
        self.assertEqual(tidy("can someone book the room."), "Can someone book the room?")

    def test_days(self):
        self.assertEqual(tidy("see you on monday"), "See you on Monday.")

    def test_dangling_left_open(self):
        self.assertEqual(tidy("and the"), "And the")

    def test_continues_lower_case(self):
        self.assertEqual(tidy("then we left", True), "then we left.")


class LevelMeterTest(unittest.TestCase):
    def test_levels(self):
        m = LevelMeter()
        quiet = [10 if i % 2 == 0 else -10 for i in range(1600)]
        loud = [3277 if i % 2 == 0 else -3277 for i in range(1600)]
        for _ in range(80):
            m.feed(quiet)
        for _ in range(20):
            m.feed(loud)
        self.assertIn("speech -20 dBFS, background -70 dBFS", m.summary())
        self.assertTrue(m.summary().endswith("(ok)"))

    def test_clipping(self):
        m = LevelMeter()
        m.feed([32767] * 1600)
        self.assertIn("too loud, clipping", m.summary())


if __name__ == "__main__":
    unittest.main()
