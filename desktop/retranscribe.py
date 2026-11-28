#!/usr/bin/env python3
"""
Optional: transcribe an existing recording with Whisper, offline, for higher accuracy than live Vosk.

    python retranscribe.py lecture.mp3                        # -> lecture.whisper.txt next to it
    python retranscribe.py lecture.m4a --start "2026-11-27 14:03"   # timestamps as clock time
    python retranscribe.py *.wav --model tiny.en              # faster, a little less accurate

Reads mp3, m4a, wav, ogg, flac and most other audio/video formats (no ffmpeg needed). Writes the same
"[HH:MM:SS] sentence" lines as Jot. Without --start, times count from 00:00:00 at the start of the file.

One-time setup (needs internet once):
    pip install -r requirements-whisper.txt
    python fetch_models.py --whisper base.en

Whisper is slower than Vosk (it reads 30-second windows, so it can't stream live): on a typical laptop
an hour of audio takes several minutes with base.en. Live dictation stays with jot.py.
"""
from __future__ import annotations

import os

# Never reach for the internet: models come only from the local models folder.
os.environ["HF_HUB_OFFLINE"] = "1"
os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"

import argparse
import sys
import time
from datetime import datetime, timedelta
from pathlib import Path

from jot import DEFAULT_MODELS, LineBuilder, Word, _iso, tidy

MODELS = ("tiny.en", "base.en", "small.en", "tiny", "base", "small", "medium.en", "medium")


def model_dir(name: str) -> Path:
    d = DEFAULT_MODELS / f"whisper-{name}"
    if not (d / "model.bin").exists():
        sys.exit(f"No Whisper model in {d}. Run once: python fetch_models.py --whisper {name}")
    return d


def hms(sec: float) -> str:
    s = int(sec)
    return f"{s // 3600:02d}:{s % 3600 // 60:02d}:{s % 60:02d}"


def transcribe(path: Path, model, model_name: str, start: datetime | None, out_dir: Path | None, pause: float):
    t0 = time.monotonic()
    segments, info = model.transcribe(str(path), language="en" if model_name.endswith(".en") else None,
                                      beam_size=5, word_timestamps=True, vad_filter=True,
                                      condition_on_previous_text=False)
    words = []
    for seg in segments:  # a generator: transcription happens while iterating
        for w in seg.words or []:
            text = w.word.strip()
            if text:
                words.append(Word(text, w.start, w.end, w.probability))
        print(f"\r  {hms(seg.end)} / {hms(info.duration)}", end="", flush=True)
    took = time.monotonic() - t0
    print()

    # Whisper already punctuates; LineBuilder makes sentence-sized lines (split at long pauses, 10 s max)
    # and tidy() applies the same clean-up as Jot. No stray-word filter: Whisper doesn't emit noise words.
    b = LineBuilder(lambda s: s, tidy, pause, stray_conf=0.0)
    lines = b.add(words) + b.flush()

    def stamp(sec):
        return (start + timedelta(seconds=sec)).strftime("%H:%M:%S") if start else hms(sec)

    dest = (out_dir or path.parent) / f"{path.stem}.whisper.txt"
    header = [
        "Jot transcript (Whisper re-transcription of a recording)",
        f"source: {path.name} ({hms(info.duration)} long)",
        f"made: {_iso(time.time())}",
        f"speech model: faster-whisper {model_name} (int8, offline)",
        "times: " + (f"clock time, recording started {start:%Y-%m-%d %H:%M:%S}" if start
                     else "from the start of the recording (00:00:00)"),
        f"lines: about one sentence each (10 s at most) as [HH:mm:ss] text; a pause over {pause} s starts a new line",
    ]
    footer = [f"processing: {took:.1f} s for {info.duration:.1f} s of audio (real-time factor {took / max(info.duration, 0.01):.2f})"]
    dest.parent.mkdir(parents=True, exist_ok=True)
    with open(dest, "w", encoding="utf-8") as f:
        f.write("".join(f"# {h}\n" for h in header) + "\n")
        for ln in lines:
            if ln.text:
                f.write(f"[{stamp(ln.start)}] {ln.text}\n")
        f.write("\n" + "".join(f"# {x}\n" for x in footer))
    print(f"  {len(lines)} lines -> {dest}  ({footer[0].split(': ', 1)[1]})")


def main():
    p = argparse.ArgumentParser(description="Transcribe recordings with Whisper, offline (optional Jot step).")
    p.add_argument("files", nargs="+", help="audio or video files")
    p.add_argument("--model", default="base.en", choices=MODELS, help="Whisper model (default base.en)")
    p.add_argument("--start", help='when the recording started, e.g. "2026-11-27 14:03", to show clock times')
    p.add_argument("--out", help="folder for the .whisper.txt files (default: next to each recording)")
    p.add_argument("--pause", type=float, default=1.5, help="seconds of silence that start a new line (default 1.5)")
    p.add_argument("--threads", type=int, default=0, help="CPU threads (default: all)")
    a = p.parse_args()

    start = None
    if a.start:
        for fmt in ("%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M", "%Y-%m-%d_%H-%M-%S"):
            try:
                start = datetime.strptime(a.start, fmt)
                break
            except ValueError:
                pass
        else:
            sys.exit('--start: use "YYYY-MM-DD HH:MM" or "YYYY-MM-DD HH:MM:SS"')

    try:
        from faster_whisper import WhisperModel
    except ImportError:
        sys.exit("Whisper isn't installed. Run once: pip install -r requirements-whisper.txt")
    model = WhisperModel(str(model_dir(a.model)), device="cpu", compute_type="int8", cpu_threads=a.threads)
    for f in a.files:
        path = Path(f)
        if not path.is_file():
            print(f"Skipping {f}: not found", file=sys.stderr)
            continue
        print(f"{path.name}:")
        transcribe(path, model, a.model, start, Path(a.out) if a.out else None, a.pause)


if __name__ == "__main__":
    main()
