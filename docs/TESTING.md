# Jot: how it works and test results

Details behind the [README](../README.md): how lines are built, the test method and the measurements.

## How lines are built

### Lines

- About one sentence per line, at most about 10 seconds. A longer sentence is split at its longest
  pause (a comma counts extra).
- Lines aren't broken mid-phrase: the recognizer ends an utterance after half a second of silence,
  which can fall inside a sentence, so the last sentence of each utterance is held back and
  re-punctuated together with what comes next. A sentence end on "the", "and", "of" and similar is
  always treated as a mistake.
- A silence longer than **New line after a pause of** (default 1.5 s; 0.8–3 s in Settings) always
  starts a new line. Raise it if you pause mid-sentence a lot; lower it for more, shorter lines.
  On the test passage, 1.5 s and 3 s gave the same result; 0.8 s gave the punctuation model too
  little context and it misplaced two sentence breaks.

### Stray words

A lone short word (6 letters or fewer) recognised with confidence under 0.8, after a silence at
least as long as the pause setting, is usually noise turned into a word: "june", "image", "huh" in
the Nov 27 tests. Such words are left out of the clean `.txt` and logged; the `.raw.txt` keeps them.
A clearly spoken "yes" (high confidence) is kept.

### Punctuation and capitals (offline)

The speech recognizer writes lowercase words with no punctuation. Jot runs the text through a small
English punctuation-and-casing model
([sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) CNN-BiLSTM, int8, 7.5 MB) on the phone, splits
lines at its sentence ends, then applies a few clean-up rules: a capital at each sentence start,
"I", days and months, a question mark for "Can / Will / Does / Is ..." sentences, and no full stop on
a line split off mid-sentence. It adds about 0.2 s to start-up and nothing noticeable per line.

It is good, not perfect: it sometimes puts a sentence break or comma in the wrong place, and it
can't fix words the recognizer misheard. Turn it off with **Add punctuation and capitals** in
Settings; then only the raw text is written, to the `.txt` file, with lines broken on pauses only
and nothing filtered.

## Test results

Phone: Samsung Galaxy A16 (MediaTek Helio G99: 2 × 2.2 GHz + 6 × 2.0 GHz). Reference: a 169-word,
51-second meeting passage. "Word accuracy" is 1 − word error rate after lower-casing and removing
punctuation.

### Why the 19:10 and 19:11 sessions were gibberish

| Session (Nov 27) | Model | Word accuracy |
|---|---|---|
| 19:03, 19:05 | small | 86.4%, 87.6% |
| **19:10, 19:11** | **lgraph** | **17.8%, 9.5%** |
| 19:18 – 19:35 (7 runs, incl. 2 with screen off and the phone in forced deep sleep) | small + punctuation | 87.6 – 92.3% |
| 19:40, 19:41 | small | partial: those runs were cut off when the test sessions were stopped |

Same audio, same phone, so not volume, distance or sample rate (16 kHz throughout). The model was the
difference, but not its accuracy: fed the passage directly from a file, lgraph scores 95.3%. The cause
was Vosk's built-in recorder (`SpeechService`), which the app used then. It reads audio and runs the
recognizer on one thread with only 0.2 s of buffer. lgraph's decoding comes in bursts: measured at
real-time pace on the phone, it falls up to **3.9 s behind**. With a 0.2 s buffer, Android throws that
audio away, so whole phrases vanished (the 19:10 transcript jumps from "go over" to "you can stop
reading"). The small model peaks at 0.2–0.3 s behind, right at the old limit, so it may also have lost
the odd fragment.

Fix: `AudioLoop` puts a 60 s queue between the microphone and the recognizer. Nothing is dropped
unless the recognizer falls a full minute behind, and every transcript footer reports the lag and
any dropped audio. Model name, audio source and mic level are now in every header.

### Recognizer comparison (all offline, on the phone, same passage from a file)

| Model | Word accuracy | Real-time factor | CPU time per audio second | Size |
|---|---|---|---|---|
| Vosk small-en-us-0.15 (current) | 96.4% | 0.15 | ~0.15 s (1 thread) | 68 MB |
| Vosk en-us-0.22-lgraph | 95.3% | 0.55 | ~0.55 s (1 thread) | 205 MB |
| Whisper tiny.en q5_1 (whisper.cpp) | 98.8% | 0.23 | 0.74 s (4 threads) | 32 MB |
| Whisper base.en q5_1 | 98.8% | 0.38 | 1.33 s | 60 MB |
| Whisper base.en | 98.8% | 0.49 | 1.74 s | 148 MB |
| Whisper small.en q5_1 | 98.8% | 1.26 | 4.7 s | 190 MB |
| Whisper small.en | 98.8% | 1.77 | 6.7 s | 488 MB |

Real-time factor = processing time ÷ audio length (below 1 keeps up). Whisper's two "errors" are
"10" for "ten" and "a new client" for "the new client"; it got all three typical Vosk errors right
("at 10" not "attend", "send it to me" not "said to me", "a good one" not "the good one"). Whisper
runs on 30-second windows, so it can't stream live words the way Vosk does; small.en can't keep up
on this phone at all.

Caveats: this is clean audio fed from a file, so all models look better than through a microphone
(the Nov 27 runs through the laptop speakers and phone mic scored 4–10 points lower for the small
model). Clean audio doesn't separate the Whisper sizes; noisy microphone audio will. Battery drain
wasn't measured: the phone was on USB power. CPU time is the best proxy: Whisper base.en q5_1 uses
about 9 times the CPU of Vosk small per second of audio.

### Desktop version (Linux)

`desktop/jot.py` with the same small Vosk model and punctuation model, same passage from a file, on a
Linux laptop: **97.0% word accuracy**, real-time factor 0.12, and the same 16 lines as the phone
(only "Wednesday is" vs the phone's "Wednesday as" differs). It was also run inside a Linux network
namespace with no network at all (`unshare -rn`; a test connection failed with "Network is
unreachable") and transcribed the whole passage normally: nothing in Jot needs the internet after
the one-time model download.

### Whisper on the desktop (`desktop/retranscribe.py`)

Same passage, faster-whisper 1.2.1 (CTranslate2, int8, beam 5, VAD on), Linux laptop with 12 CPU
threads, run with networking disabled (`unshare -rn`):

| Model | Word accuracy | Real-time factor | Download |
|---|---|---|---|
| tiny.en | 98.8% | 0.07 | 75 MB |
| base.en (default) | 98.8% | 0.09 | 141 MB |
| small.en | 98.8% | 0.23 | 464 MB |

The two remaining differences are "10" for "ten" and "a new client" for "the new client"; all three
typical Vosk errors are right ("at 10", "send it to me", "a good one"). An mp3 of the passage gave
the same result. Clean audio doesn't separate the model sizes; base.en is the default as a margin for
noisier recordings. PyAV 16 and later break faster-whisper 1.2.1's audio reading, so
`requirements-whisper.txt` pins `av<16`.

The phone app does not use Whisper: it would need the audio kept and a much larger app (see the
recognizer comparison above for phone speeds).

### Release build 1.1 on the phone (Galaxy A16, Android 16)

| Check | Result |
|---|---|
| First run | One "Where should notes be saved?" question. Backing out of the folder picker asks again once; relaunching Jot while the picker is open no longer stacks two questions; backing out of the question picks Documents/Jot. |
| First Start | Microphone question (*While using the app*), then notifications (*Allow*). Bundled model unpacked in 1.0 s; listening 2.4 s after Start. Later starts: 0.14–0.2 s. |
| Notification | Ongoing, silent, lock-screen visibility SECRET, one **Stop** action. |
| Controls | Quick-settings tile starts and stops; launcher **Start** / **Stop** shortcuts work, **Stop** also while the phone is locked. Buzz: one short on start, two on stop. |
| Screen off | 2 minutes with the screen off: service running, microphone active and not silenced throughout. |
| Room noise | Two lone "yeah"s (confidence 0.71, 0.74) left out of the clean file, kept in `.raw.txt`; header flagged "very quiet: speech too far from the mic?" (speech -62 dBFS). |

Known minor issue: when everything in a file is filtered as stray, the clean `.txt` is still created
(header and footer only), because the `.raw.txt` beside it has content.

### Not tested yet

- Accuracy through a real microphone with the new pipeline, and the stray-word threshold on more
  real room noise (audio improvements are the next round).
- Battery drain over a full lecture.
- "Kept after uninstall" for Documents/Jot (the migration and restore of existing notes were checked).
- The desktop version on Windows (written to be cross-platform, tested on Linux only) and through a
  desktop microphone.

## Testing without sound (Android debug builds)

Debug builds can run the whole pipeline (recognizer, line building, punctuation, files) on a
16 kHz mono 16-bit WAV instead of the microphone, so tests don't need speakers:

```bash
B=/sdcard/Android/data/com.jot.notes/files/bench
adb push passage16.wav $B/
adb shell am start -n com.jot.notes/.ToggleActivity -a com.jot.notes.START \
    --es test_wav $B/passage16.wav [--ez test_fast true] [--ef test_pause 1.5] [--es test_model $B/<vosk-model-dir>]
adb logcat -s Jot     # "bench: ... real-time factor ..., max lag ..." when the file ends
```

Without `test_fast` the file is fed at speaking pace, like a microphone. Release builds ignore
these extras.


The desktop version takes a WAV file the same way: `python desktop/jot.py --wav passage16.wav [--fast]`.

## Code map (Android app, `app/src/main/java/com/jot/notes/`)

| File | Role |
|---|---|
| `DictationService.kt` | Foreground service: wires audio, recognizer, line building and files together; silent notification, haptics |
| `AudioLoop.kt` | Mic (or test WAV) reader thread, 60 s queue, recognizer thread; measures lag and dropped audio |
| `LineBuilder.kt` | Sentence-sized lines, hold-back and re-punctuation, pause rule, 10 s limit, stray-word filter (unit-tested) |
| `LevelMeter.kt` | Mic level in dBFS: speech, background, peak, clipping (unit-tested) |
| `NoteWriter.kt` | Append-only `.txt` and `.raw.txt`, traceable headers and footers, file rollover |
| `Storage.kt` | Documents/Jot via MediaStore, picked folder, app folder; verified migration |
| `ModelManager.kt` | Installs the model from assets or an imported zip, replaces an outdated bundled one, and loads it once |
| `Punctuator.kt` | Offline punctuation model wrapper plus `Tidy` clean-up rules (unit-tested) |
| `ToggleActivity.kt` | Invisible screen used by the tile and shortcuts. Android only grants the mic to an app that is on screen when listening starts |
| `QuickTile.kt` | Quick-settings tile |
| `MainActivity.kt` | Plain settings and start screen, first-run save-location question |

| `desktop/jot.py` | Windows/Linux version: a Python port of `LineBuilder`, `Tidy`, `LevelMeter` and `NoteWriter` (tests in `desktop/test_jot.py`) |
