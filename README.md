# Jot: quiet offline dictation for Android

Jot listens through the phone's microphone and writes everything it understands to plain-text
files in a folder you choose. It is meant as an assistive tool (memory, hearing, processing or
attention support) that doesn't draw attention: a neutral name and icon, a dark plain screen, a
silent notification hidden from the lock screen, and controls you can use without opening the app.
An AI assistant can read the saved files later.

- **Fully offline.** Speech recognition runs on the phone ([Vosk](https://alphacephei.com/vosk/)).
  The app's manifest removes the `INTERNET` permission, so it cannot send anything anywhere.
- **Keeps running** with the screen off or in a pocket.
- **Saves as it goes.** Every line is flushed to disk right away.
- **Readable text.** A small on-device model adds punctuation and capital letters, lines are about
  one sentence each, and stray noise words are left out. The exact recognizer output is kept beside
  it, so nothing is lost.

## Output format

One file per session, split every 60 minutes by default (**New file every** in the app). With
punctuation on (the default), each transcript has a matching `.raw.txt`:

```
2026-11-27_14-03-22.txt        clean: punctuated, one sentence per line, stray words left out
2026-11-27_14-03-22.raw.txt    exactly what the recognizer produced, every word, one line per utterance
```

Real output from the phone, from a silent test run that fed the passage from a file (excerpt; a
microphone session says `audio: microphone (VOICE_RECOGNITION source), 16000 Hz mono 16-bit`):

```
# Jot transcript
# started: 2026-11-27T20:07:09-07:00
# speech model: vosk-model-small-en-us-0.15 (Vosk); punctuation: sherpa-onnx-online-punct-en-2024-08-06 (int8)
# audio: test file passage16.wav (real-time), 16000 Hz mono 16-bit
# mic level at start of file: speech -10 dBFS, background -100 dBFS, peak 0 dBFS, clipped 0.00% (ok)
# lines: about one sentence each (10 s at most) as [HH:mm:ss] text; a pause over 1.5 s starts a new line; stray single words dropped (kept in .raw.txt)
# exact recognizer output, nothing filtered: 2026-11-27_20-07-09.raw.txt

[20:07:18] Please bring the updated budget and the list of open questions.
[20:07:21] Can someone book the small conference room on the second floor?
[20:07:42] One more thing, the coffee machine and the kitchen is broken.

# ended: 2026-11-27T20:07:58-07:00
# mic level for the session: speech -12 dBFS, background -85 dBFS, peak 0 dBFS, clipped 0.00% (ok)
# recognizer lag: max 0.3 s; audio dropped: 0.0 s
# stray words left out of this file: 0
```

**The header makes every transcript traceable:** which speech and punctuation models made it, the
audio source, and the microphone level. Speech around -20 to -35 dBFS with background 20 dB or
more below it is healthy. The verdict in brackets flags input that was too quiet, too noisy, or
clipping. The footer adds the level for the whole session and how far the recognizer fell behind;
"audio dropped" above 0 means the phone was too slow for the chosen model.

**Timestamps** are when the first word of the line was said, not when recognition finished.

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

### Where files go

On first launch Jot asks once:

- **Documents/Jot (recommended).** Shared storage, written through Android's MediaStore, no
  permission needed. Kept if Jot is uninstalled, and visible to file managers and sync tools
  (Syncthing over local Wi-Fi, a cloud-drive app, an Obsidian vault...). That's how the files get
  to your AI.
- **Choose another folder…** Any folder, through the system folder picker.
- **App folder only.** `Android/data/com.jot.notes/files/Notes/`. Deleted if Jot is uninstalled.

You can change this later with **Choose save folder**. When you pick Documents/Jot or another
folder, notes still in the app folder are moved there. Each copy is read back and compared byte for
byte (SHA-256) before the original is deleted, and anything that doesn't match stays where it was.
If the chosen folder ever can't be written, Jot falls back to the app folder rather than lose text.

## Discreet controls

| How | What |
|---|---|
| Quick-settings tile | Pull down the shade, edit tiles, add **Jot**. Tap it to start or stop. |
| Launcher shortcut | Long-press the app icon, then **Start** / **Stop**. |
| Notification | Tap **Stop**. |
| Haptics | One short buzz means started, two mean stopped, and a long buzz means an error. You can turn this off. They are sent as accessibility vibrations, so turning off touch vibration doesn't silence them. |
| Live text | Off by default, so the screen shows only "On" or "Off". |

Android always shows its own green microphone dot while any app is listening. Jot can't hide
it and doesn't try.

## Build

Requirements: JDK 17+, Android SDK (compileSdk 37). Do this once on a computer with internet:

```bash
scripts/fetch-model.sh                 # small English model, ~40 MB download (68 MB unpacked)
scripts/fetch-punctuation.sh           # punctuation library + model, ~70 MB download, checksums verified
./gradlew assembleDebug                # -> app/build/outputs/apk/debug/app-debug.apk (~94 MB)
./gradlew assembleRelease              # -> app-release.apk (~81 MB; signed with the debug key, see build.gradle.kts)
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest            # unit tests: line building, stray filter, clean-up rules, level meter
```

**Which speech model?** Ship the small one (`vosk-model-small-en-us-0.15`): on the test file it is
as accurate as the larger `vosk-model-en-us-0.22-lgraph` (96.4% vs 95.3% on the phone), 3.7 times
faster, and 140 MB smaller. lgraph's bad results on Nov 27 were not the model's fault. See
[Test results](#test-results). Other languages are listed at https://alphacephei.com/vosk/models;
import one as a `.zip` in the app.

When an app update bundles a different model, Jot replaces the copy it unpacked earlier. A model
you imported yourself is never replaced.

### Testing without sound (debug builds only)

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

## Code map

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

### Proposed next step: Whisper re-transcription (not built yet)

Keep Vosk small for live transcription (cheap, streams as you speak), and when each file closes,
re-transcribe that stretch of audio in the background with Whisper base.en q5_1 (whisper.cpp,
60 MB) into a third file, `....whisper.txt`. At 0.38 × real time on this phone, an hour of speech
takes about 23 minutes of background work. This needs the audio of the current file kept,
temporarily and privately, until Whisper has run. That, and the APK growing from 81 MB to about
145 MB, is a decision for the owner, so it isn't built yet. tiny.en (32 MB) is the lighter option if
microphone tests show it holds up.

### Not tested yet

- Accuracy through a real microphone with the new pipeline (the speaker-based tests are paused).
- The stray-word filter on real room noise; the 0.8 confidence threshold is a starting point.
- The first-run save-location question, migration and "kept after uninstall" on the phone screen
  (the Documents/Jot write path itself was tested from the debug hook).

## Recording other people: check your local law

Jot writes down everything it hears, including other people. In many places it's lawful to
record a conversation you take part in. But some US states (for example California, Florida,
Illinois, Washington and Pennsylvania) and several countries require **everyone's** consent.
Workplaces, schools, courts and medical settings often have their own rules too. Disability
accommodations can cover recording or note-taking aids, but usually only once they've been
arranged with the institution. Know the rules where you use it, and treat the transcripts as
private data.
