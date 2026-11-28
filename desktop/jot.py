#!/usr/bin/env python3
"""
Jot for Windows and Linux: offline dictation into plain text files.

Listens to the microphone, turns speech into text on this computer (no internet), and writes one line per
sentence into timestamped .txt files, in the same format as the Jot Android app:

    [14:03:25] Text that was said.

Start it, minimise the window (or run it in the background), and press Ctrl+C to stop.

    python jot.py                       # listen and save to ~/Documents/Jot
    python jot.py --out D:\\Notes        # save somewhere else
    python jot.py --list-devices        # list microphones
    python jot.py --device 3            # use a particular microphone
    python jot.py --wav talk.wav        # transcribe a 16 kHz mono WAV file instead of the microphone
    python jot.py --stop                # stop a Jot started in the background (jot.sh / jot.bat)

Models are fetched once with fetch_models.py. The line, punctuation and file logic is a port of the Android
app's LineBuilder.kt, Punctuator.kt (Tidy) and NoteWriter.kt; keep them in step.
"""
from __future__ import annotations

import argparse
import json
import math
import os
import queue
import re
import signal
import sys
import threading
import time
import wave
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Callable

RATE = 16000
CHUNK = RATE // 10  # 100 ms
MAX_BACKLOG = 600  # 60 s of audio queued before the oldest is dropped
HERE = Path(__file__).resolve().parent
DEFAULT_MODELS = HERE / "models"
STOP_FILE = HERE / ".stop"  # created by "jot.py --stop" to end a background session cleanly


# ---------------------------------------------------------------- lines (port of LineBuilder.kt)

@dataclass
class Word:
    text: str
    start: float
    end: float
    conf: float


@dataclass
class Line:
    start: float
    text: str


NEVER_ENDS = {
    "the", "a", "an", "and", "or", "but", "nor", "because", "if", "so", "than", "that",
    "of", "to", "in", "on", "at", "by", "for", "with", "from", "into", "onto", "about", "very",
    "my", "your", "our", "their", "his", "her", "its", "this", "these", "those",
}
SENTENCE_PAUSE_SEC = 0.4


class LineBuilder:
    """Turns recognizer utterances into lines of about one sentence, never split mid-phrase.

    The last sentence of each utterance is held back and punctuated again with what follows, a silence
    longer than pause_sec always ends a line, long sentences are split at their longest pause, and a lone,
    short, low-confidence word after a silence is dropped as noise (it stays in the raw file).
    """

    def __init__(self, punctuate: Callable[[str], str], tidy: Callable[[str, bool], str], pause_sec=1.5,
                 max_line_sec=10.0, stray_conf=0.8, stray_max_letters=6):
        self.punctuate, self.tidy = punctuate, tidy
        self.pause_sec, self.max_line_sec = pause_sec, max_line_sec
        self.stray_conf, self.stray_max_letters = stray_conf, stray_max_letters
        self.pending: list[Word] = []
        self.last_speech_end = -math.inf
        self.pending_continues = False
        self.strays = 0

    @property
    def pending_end(self):
        return self.pending[-1].end if self.pending else None

    def is_stray(self, words):
        if len(words) != 1:
            return False
        w = words[0]
        prev = max(self.last_speech_end, self.pending[-1].end if self.pending else -math.inf)
        return w.conf < self.stray_conf and len(w.text) <= self.stray_max_letters and w.start - prev >= self.pause_sec

    def add(self, words):
        if not words:
            return []
        if self.is_stray(words):
            self.strays += 1
            return []
        out = []
        if self.pending and words[0].start - self.pending[-1].end > self.pause_sec:
            out += self.flush()
        self.pending += words
        self.last_speech_end = words[-1].end
        out += self._emit(final=False)
        return out

    def tick(self, audio_sec, speaking=lambda: False):
        end = self.pending_end
        if end is None:
            return []
        return self.flush() if audio_sec - end > self.pause_sec and not speaking() else []

    def flush(self):
        return self._emit(final=True) if self.pending else []

    def _emit(self, final):
        words = list(self.pending)
        tokens = [t for t in self.punctuate(" ".join(w.text for w in words)).split(" ") if t.strip()]
        out = []
        if len(tokens) != len(words):
            if not final and words[-1].end - words[0].start < self.max_line_sec:
                return out
            self.pending.clear()
            out.append(Line(words[0].start, self.tidy(" ".join(tokens), self.pending_continues)))
            self.pending_continues = False
            return out

        sentences, frm = [], 0
        for i, tok in enumerate(tokens):
            if tok[-1] not in ".?!":
                continue
            if i < len(tokens) - 1 and words[i].text.lower() in NEVER_ENDS:
                tokens[i] = tok.rstrip(".?!")
                tokens[i + 1] = tokens[i + 1][:1].lower() + tokens[i + 1][1:]
                continue
            sentences.append((frm, i))
            frm = i + 1
        if frm < len(tokens):
            sentences.append((frm, len(tokens) - 1))

        emit_count = len(sentences) if final else len(sentences) - 1
        for k, r in enumerate(sentences):
            pieces = self._split_long(words, tokens, r)
            last = k >= emit_count
            for p, (a, b) in enumerate(pieces):
                if last and p == len(pieces) - 1:
                    continue  # stays pending
                continues = (p > 0 and words[a].start - words[a - 1].end < SENTENCE_PAUSE_SEC) or \
                            (p == 0 and k == 0 and self.pending_continues)
                out.append(Line(words[a].start, self.tidy(" ".join(tokens[a:b + 1]), continues)))
            if last:
                tail = pieces[-1][0]
                if len(pieces) > 1:
                    self.pending_continues = words[tail].start - words[tail - 1].end < SENTENCE_PAUSE_SEC
                else:
                    self.pending_continues = k == 0 and self.pending_continues
                self.pending[:] = words[tail:]
                return out
        self.pending.clear()
        self.pending_continues = False
        return out

    def _split_long(self, words, tokens, r):
        a, b = r
        if words[b].end - words[a].start <= self.max_line_sec or b - a + 1 < 4:
            return [r]
        best, best_score = -1, -math.inf
        for i in range(a + 1, b - 1):
            score = words[i + 1].start - words[i].end + (0.3 if tokens[i].endswith(",") else 0.0)
            if score > best_score:
                best, best_score = i, score
        if best < 0:
            return [r]
        return self._split_long(words, tokens, (a, best)) + self._split_long(words, tokens, (best + 1, b))


# ---------------------------------------------------------------- clean-up (port of Tidy in Punctuator.kt)

QUESTION_STARTERS = {
    "who", "what", "when", "where", "why", "how", "which", "whose", "whom",
    "is", "are", "am", "was", "were", "do", "does", "did", "can", "could", "will", "would",
    "should", "shall", "may", "might", "have", "has", "had",
    "isn't", "aren't", "wasn't", "weren't", "don't", "doesn't", "didn't", "can't", "couldn't",
    "won't", "wouldn't", "shouldn't", "haven't", "hasn't",
}
AUX_QUESTION_STARTERS = {
    "is", "are", "am", "was", "were", "do", "does", "did", "can", "could", "will", "would",
    "should", "shall", "have", "has", "isn't", "aren't", "wasn't", "weren't", "don't", "doesn't",
    "didn't", "can't", "couldn't", "won't", "wouldn't", "shouldn't", "haven't", "hasn't",
}
I_FORMS = {"i", "i'm", "i'll", "i've", "i'd"}
PROPER = {w: w.capitalize() for w in (
    "monday tuesday wednesday thursday friday saturday sunday "
    "january february april june july august september october november december").split()}
DANGLING = {"the", "a", "an", "and", "or", "but", "because", "if", "very", "my", "your", "our", "their", "his", "her", "its"}
END = ".?!"
STRIP = ",.?!;:"


def tidy(text: str, continues_previous: bool = False) -> str:
    """Cleans up one line: capitals, "I", day and month names, final full stop or question mark."""
    s = re.sub(r"\s+", " ", text.strip())
    s = re.sub(r" +([,.?!;:])", r"\1", s).rstrip(",;: ")
    if not s:
        return s
    tokens = s.split(" ")
    sentence_start, last_first = True, ""
    for i, tok in enumerate(tokens):
        core = tok.rstrip(STRIP).lower()
        if core in I_FORMS:
            fixed = "I" + tok[1:]
        elif core in PROPER:
            fixed = PROPER[core] + tok[len(core):]
        else:
            fixed = tok
        if sentence_start:
            keep_lower = i == 0 and continues_previous and core not in I_FORMS and core not in PROPER
            fixed = (fixed[:1].lower() if keep_lower else fixed[:1].upper()) + fixed[1:]
            last_first = "" if keep_lower else core
        tokens[i] = fixed
        sentence_start = bool(fixed) and fixed[-1] in END
    s = " ".join(tokens)
    if s.split(" ")[-1].rstrip(STRIP).lower() in DANGLING:
        return s.rstrip(",.;:")
    if s[-1] not in END:
        s += "?" if last_first in QUESTION_STARTERS else "."
    elif s[-1] == "." and last_first in AUX_QUESTION_STARTERS:
        s = s[:-1] + "?"
    return s


# ---------------------------------------------------------------- mic level (port of LevelMeter.kt)

class LevelMeter:
    """Loudness of each 100 ms of audio in a 1 dB histogram, so long sessions cost nothing."""

    def __init__(self):
        self.hist = [0] * 101  # index = dBFS + 100
        self.frames = self.samples = self.clipped = self.peak = 0

    def feed(self, samples):
        n = len(samples)
        if not n:
            return
        sq = 0.0
        for v in samples:
            sq += v * v
            a = abs(v)
            if a > self.peak:
                self.peak = a
            if a >= 32700:
                self.clipped += 1
        self.samples += n
        self.frames += 1
        ms = sq / n
        db = -100 if ms <= 0 else round(10 * math.log10(ms / (32768.0 * 32768.0)))
        self.hist[max(-100, min(0, db)) + 100] += 1

    def _pct(self, p):
        target, seen = int(self.frames * p), 0
        for i, c in enumerate(self.hist):
            seen += c
            if seen > target:
                return i - 100
        return 0

    def summary(self):
        if not self.frames:
            return None
        speech, noise = self._pct(0.9), self._pct(0.1)
        peak = -100 if self.peak == 0 else round(20 * math.log10(self.peak / 32768))
        clip = 100.0 * self.clipped / self.samples
        if clip > 0.1:
            verdict = "too loud, clipping"
        elif speech < -50:
            verdict = "very quiet: speech too far from the mic?"
        elif speech - noise < 12:
            verdict = "speech barely above background noise"
        elif speech < -40:
            verdict = "quiet"
        else:
            verdict = "ok"
        return f"speech {speech} dBFS, background {noise} dBFS, peak {peak} dBFS, clipped {clip:.2f}% ({verdict})"


# ---------------------------------------------------------------- files (port of NoteWriter.kt)

class NoteWriter:
    def __init__(self, folder: Path, with_raw: bool, rollover_min: int, describe, summarize):
        self.folder, self.with_raw, self.rollover_min = folder, with_raw, rollover_min
        self.describe, self.summarize = describe, summarize
        self.out = self.raw_out = None
        self.opened_at = 0.0
        self.base = None
        self.lines = 0

    def line(self, at: float, text: str):
        self._ensure_open()
        self._write(self.out, f"[{_hms(at)}] {text}\n")
        self.lines += 1

    def raw(self, at: float, text: str):
        if not self.with_raw:
            return
        self._ensure_open()
        if self.raw_out is None:
            self.raw_out = open(self.folder / f"{self.base}.raw.txt", "a", encoding="utf-8")
            hdr = ["Jot raw transcript (exactly as recognized: no punctuation, nothing filtered)",
                   f"started: {_iso(self.opened_at)}"] + self.describe() + [f"clean version: {self.base}.txt"]
            self._write(self.raw_out, "".join(f"# {h}\n" for h in hdr) + "\n")
        self._write(self.raw_out, f"[{_hms(at)}] {text}\n")

    def close(self):
        if self.out:
            footer = "\n" + "".join(f"# {f}\n" for f in [f"ended: {_iso(time.time())}"] + self.summarize())
            self._write(self.out, footer)
            self._write(self.raw_out, footer)
        for f in (self.out, self.raw_out):
            if f:
                f.close()
        self.out = self.raw_out = None

    def _ensure_open(self):
        now = time.time()
        if self.out is None or (self.rollover_min > 0 and now - self.opened_at >= self.rollover_min * 60):
            self.close()
            self.folder.mkdir(parents=True, exist_ok=True)
            self.base = datetime.fromtimestamp(now).strftime("%Y-%m-%d_%H-%M-%S")
            self.opened_at = now
            self.out = open(self.folder / f"{self.base}.txt", "a", encoding="utf-8")
            hdr = ["Jot transcript", f"started: {_iso(now)}"] + self.describe()
            if self.with_raw:
                hdr.append(f"exact recognizer output, nothing filtered: {self.base}.raw.txt")
            self._write(self.out, "".join(f"# {h}\n" for h in hdr) + "\n")

    @staticmethod
    def _write(f, s):
        if f:
            f.write(s)
            f.flush()  # every line reaches the disk at once: nothing lost if the computer dies


def _hms(t):
    return datetime.fromtimestamp(t).strftime("%H:%M:%S")


def _iso(t):
    return datetime.fromtimestamp(t).astimezone().isoformat(timespec="seconds")


# ---------------------------------------------------------------- audio

class MicInput:
    def __init__(self, device=None):
        import sounddevice as sd
        self.q: queue.Queue = queue.Queue()
        self.stream = sd.RawInputStream(samplerate=RATE, blocksize=CHUNK, dtype="int16", channels=1,
                                        device=device, callback=lambda data, n, t, st: self.q.put(bytes(data)))
        name = sd.query_devices(device if device is not None else sd.default.device[0])["name"]
        self.description = f"microphone ({name}), {RATE} Hz mono 16-bit"
        self.stream.start()

    def read(self):
        return self.q.get()

    def close(self):
        self.stream.stop()
        self.stream.close()
        self.q.put(b"")


class WavInput:
    def __init__(self, path, realtime):
        self.w = wave.open(str(path), "rb")
        if (self.w.getframerate(), self.w.getnchannels(), self.w.getsampwidth()) != (RATE, 1, 2):
            sys.exit(f"{path}: needs 16 kHz mono 16-bit WAV (convert with: ffmpeg -i in.mp3 -ar 16000 -ac 1 out.wav)")
        self.realtime, self.t0, self.sent = realtime, time.monotonic(), 0
        self.description = f"file {Path(path).name} ({'real-time' if realtime else 'fast'}), {RATE} Hz mono 16-bit"

    def read(self):
        data = self.w.readframes(CHUNK)
        self.sent += len(data) // 2
        if self.realtime:
            wait = self.t0 + self.sent / RATE - time.monotonic()
            if wait > 0:
                time.sleep(wait)
        return data

    def close(self):
        self.w.close()


# ---------------------------------------------------------------- models

def find_vosk_model(arg):
    if arg:
        return Path(arg)
    base = DEFAULT_MODELS / "vosk"
    if (base / "am").is_dir() or (base / "final.mdl").exists():
        return base
    sys.exit(f"No speech model in {base}. Run: python fetch_models.py")


class Punctuator:
    def __init__(self, folder: Path | None):
        self.model, self.name = None, None
        if folder is None or not (folder / "model.int8.onnx").exists():
            return
        try:
            import sherpa_onnx
            cfg = sherpa_onnx.OnlinePunctuationConfig(model_config=sherpa_onnx.OnlinePunctuationModelConfig(
                cnn_bilstm=str(folder / "model.int8.onnx"), bpe_vocab=str(folder / "bpe.vocab"), num_threads=1))
            self.model = sherpa_onnx.OnlinePunctuation(cfg)
            nm = folder / "model-name.txt"
            self.name = nm.read_text().strip() if nm.exists() else folder.name
        except Exception as e:  # missing package or broken model: carry on without punctuation
            print(f"Punctuation off ({e}).", file=sys.stderr)

    def __call__(self, raw: str) -> str:
        if not self.model:
            return raw
        try:
            return self.model.add_punctuation_with_case(raw)
        except Exception:
            return raw


# ---------------------------------------------------------------- main loop

def default_folder():
    docs = Path.home() / "Documents"
    return (docs if docs.is_dir() else Path.home()) / "Jot"


def run(args):
    from vosk import KaldiRecognizer, Model, SetLogLevel
    SetLogLevel(-1)
    model_dir = find_vosk_model(args.model)
    model_name = (model_dir / "model-name.txt").read_text().strip() if (model_dir / "model-name.txt").exists() else model_dir.name
    rec = KaldiRecognizer(Model(str(model_dir)), RATE)
    rec.SetWords(True)

    punct = Punctuator(None if args.no_punct else Path(args.punct) if args.punct else DEFAULT_MODELS / "punct")
    use_punct = punct.model is not None
    builder = (LineBuilder(punct, tidy, args.pause) if use_punct
               else LineBuilder(lambda s: s, lambda s, c: s, args.pause, stray_conf=0.0))

    src = WavInput(args.wav, not args.fast) if args.wav else MicInput(args.device)
    meter = LevelMeter()
    started = time.time()
    lag = {"max": 0.0, "dropped": 0.0}
    folder = Path(args.out).expanduser() if args.out else default_folder()

    def describe():
        d = [f"speech model: {model_name} (Vosk); punctuation: {punct.name if use_punct else 'off'}",
             f"audio: {src.description}"]
        lvl = meter.summary()
        if lvl:
            d.append(f"mic level at start of file: {lvl}")
        d.append(f"lines: about one sentence each (10 s at most) as [HH:mm:ss] text; a pause over {args.pause} s "
                 f"starts a new line" + ("; stray single words dropped (kept in .raw.txt)" if use_punct else ""))
        return d

    def summarize():
        return [f"mic level for the session: {meter.summary() or 'no audio'}",
                f"recognizer lag: max {lag['max']:.1f} s; audio dropped: {lag['dropped']:.1f} s",
                *([f"stray words left out of this file: {builder.strays}"] if use_punct else [])]

    writer = NoteWriter(folder, use_punct, args.rollover, describe, summarize)

    def write(lines):
        for ln in lines:
            if ln.text:
                writer.line(started + ln.start, ln.text)
                if not args.quiet:
                    print(f"[{_hms(started + ln.start)}] {ln.text}" if args.show else f"\r{writer.lines} lines", end="\n" if args.show else "", flush=True)

    # Reader thread -> queue -> recognizer, so a slow moment shows as lag instead of lost audio.
    q: queue.Queue = queue.Queue()
    stop = threading.Event()

    def reader():
        try:
            while not stop.is_set():
                data = src.read()
                if not data:
                    break
                samples = memoryview(data).cast("h")
                meter.feed(samples)
                if q.qsize() >= MAX_BACKLOG:
                    q.get_nowait()
                    lag["dropped"] += 0.1
                q.put(data)
                lag["max"] = max(lag["max"], q.qsize() * 0.1)
        except Exception:  # input closed while reading (stopping)
            pass
        finally:
            q.put(None)

    STOP_FILE.unlink(missing_ok=True)

    def watch_stop():
        while not stop.is_set():
            if STOP_FILE.exists():
                STOP_FILE.unlink(missing_ok=True)
                interrupt()
            time.sleep(0.5)
    threading.Thread(target=watch_stop, daemon=True).start()

    t = threading.Thread(target=reader, daemon=True)
    t.start()
    if not args.quiet:
        print(f"Jot is listening. Saving to {folder}. Press Ctrl+C to stop.", flush=True)

    def interrupt(*_):
        stop.set()
        try:
            src.close()
        except Exception:
            pass
    signal.signal(signal.SIGINT, interrupt)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, interrupt)

    processed = 0
    t_start = time.monotonic()

    def handle(result_json):
        r = json.loads(result_json)
        words = [Word(w["word"], w["start"], w["end"], w.get("conf", 1.0)) for w in r.get("result", [])]
        if words:
            writer.raw(started + words[0].start, " ".join(w.text for w in words))
            write(builder.add(words))

    while True:
        data = q.get()
        if data is None:
            break
        if rec.AcceptWaveform(data):
            handle(rec.Result())
        processed += len(data) // 2
        audio_sec = processed / RATE
        if builder.pending_end is not None and audio_sec - builder.pending_end > builder.pause_sec:
            write(builder.tick(audio_sec, lambda: bool(json.loads(rec.PartialResult()).get("partial"))))
    handle(rec.FinalResult())
    write(builder.flush())
    writer.close()
    took = time.monotonic() - t_start
    if not args.quiet:
        print(f"\nStopped. {writer.lines} lines saved in {folder}.")
        if args.wav:
            print(f"{processed / RATE:.1f} s of audio in {took:.1f} s (real-time factor {took / max(processed / RATE, 0.01):.2f})")


def main():
    p = argparse.ArgumentParser(description="Offline dictation into timestamped text files (Jot for Windows/Linux).")
    p.add_argument("--out", help="folder for transcripts (default: Documents/Jot in your home folder)")
    p.add_argument("--device", type=lambda s: int(s) if s.isdigit() else s, help="microphone number or name (see --list-devices)")
    p.add_argument("--stop", action="store_true", help="stop a Jot running in the background, then exit")
    p.add_argument("--list-devices", action="store_true", help="list microphones and exit")
    p.add_argument("--pause", type=float, default=1.5, help="seconds of silence that start a new line (default 1.5)")
    p.add_argument("--rollover", type=int, default=60, help="start a new file every N minutes, e.g. 2 for short files an AI tool can pick up during a long lecture; 0 = one file per session (default 60)")
    p.add_argument("--model", help="Vosk model folder (default: models/vosk next to this script)")
    p.add_argument("--punct", help="punctuation model folder (default: models/punct next to this script)")
    p.add_argument("--no-punct", action="store_true", help="write the recognizer's words as they are")
    p.add_argument("--show", action="store_true", help="print each line as it is written (default: only a line count)")
    p.add_argument("--quiet", action="store_true", help="print nothing")
    p.add_argument("--wav", help="transcribe a 16 kHz mono 16-bit WAV file instead of the microphone")
    p.add_argument("--fast", action="store_true", help="with --wav: as fast as possible instead of real time")
    args = p.parse_args()
    if args.stop:
        STOP_FILE.touch()
        print("Asked Jot to stop; it finishes the current line and closes its files.")
        return
    if args.list_devices:
        import sounddevice as sd
        print(sd.query_devices())
        return
    run(args)


if __name__ == "__main__":
    main()
