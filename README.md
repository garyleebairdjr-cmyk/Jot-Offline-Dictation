# Jot: quiet offline dictation for Android

Jot listens through the phone's microphone and writes everything it understands to plain-text
files in a folder you choose. It is meant as an assistive tool (memory, hearing, processing or
attention support) that doesn't draw attention: a neutral name and icon, a dark plain screen, a
silent notification hidden from the lock screen, and controls you can use without opening the app.
An AI assistant can read the saved files later.

- **Fully offline.** Speech recognition runs on the phone ([Vosk](https://alphacephei.com/vosk/)).
  The app's manifest removes the `INTERNET` permission, so it cannot send anything anywhere.
- **Keeps running** with the screen off or in a pocket.
- **Saves as it goes.** Every utterance is flushed to disk right away.
- **Readable text.** A small on-device model adds punctuation and capital letters. The exact
  recognizer output is kept beside it, so nothing is lost.

## Output format

One file per session, split every 60 minutes by default (you can change this in the app). With
punctuation on (the default), each transcript has a matching `.raw.txt`:

```
2026-11-27_14-03-22.txt        punctuated and capitalised
2026-11-27_14-03-22.raw.txt    exactly what the recognizer produced, same timestamps
```
```
# Jot transcript
# started: 2026-11-27T14:03:22-07:00
# offline on-device speech recognition; one line per utterance as [HH:mm:ss] text
# punctuation and capitals added on the phone; exact recognizer output: 2026-11-27_14-03-22.raw.txt

[14:03:25] Can we move the meeting to Thursday?
[14:03:31] Yes, Thursday at ten works.
```

### Punctuation and capitals (offline)

The speech recognizer writes lowercase words with no punctuation. Before each line is saved, Jot
runs it through a small English punctuation-and-casing model
([sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) CNN-BiLSTM, int8, 7.5 MB) on the phone, then
applies a few clean-up rules: a capital at each sentence start, "I", days and months, a full stop
or question mark at the end, and no full stop when the recognizer cut a sentence in half (the next
line then carries on in lower case). It adds about 0.2 s to start-up and nothing noticeable per line.

Real sample from the phone test (same audio, same run):

```
raw:         [19:21:24] i want to go over the plan for next week before we start on monday we will meet with a new client attending in the morning
punctuated:  [19:21:24] I want to go over the plan for next week. Before we start on Monday, we will meet with a new client attending in the morning.

raw:         ... does anyone have questions about the schedule so for one more thing the coffee machine the
             [19:21:53] kitchen is broken again
punctuated:  ... Does anyone have questions about the schedule? So for one more thing, the coffee machine, the
             [19:21:53] kitchen is broken again.
```

It is good, not perfect: it sometimes puts a sentence break or comma in the wrong place, and it
can't fix words the recognizer misheard. Turn it off with **Add punctuation and capitals** in
Settings; then only the raw text is written, to the `.txt` file.

**Where files go:**
- By default: `Android/data/com.jot.notes/files/Notes/` (you can reach it over USB).
- Better: tap **Choose save folder** and pick something like `Documents/Jot`. Any folder that a
  sync tool watches works, for example Syncthing over local Wi-Fi, a cloud-drive folder, or an
  Obsidian vault. That's how the files get to your AI.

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
./gradlew assembleDebug                # -> app/build/outputs/apk/debug/app-debug.apk (~93 MB)
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest            # unit tests for the punctuation clean-up rules
```

**Which speech model?** Ship the small one. On a mid-range phone (Galaxy A16, Helio G99) the larger
`vosk-model-en-us-0.22-lgraph` can't keep up with live speech: it falls behind, drops audio, and
scored 10-18% word accuracy against 86-90% for the small model (see [Test results](#test-results)).
It may suit a fast phone; you can try it there without rebuilding by importing its `.zip`.
Other languages are listed at https://alphacephei.com/vosk/models.

When an app update bundles a different model, Jot replaces the copy it unpacked earlier. A model
you imported yourself is never replaced.

You can also build without bundling a model and install one later: download a model `.zip`,
copy it to the phone, and use **Import speech model (.zip)** in the app.

## Code map

| File | Role |
|---|---|
| `DictationService.kt` | Foreground mic service: runs Vosk, punctuates and writes results, sends the silent notification and haptics |
| `NoteWriter.kt` | Timestamped append-only text files (plus `.raw.txt`), file rollover, folder picked by the user or a fallback |
| `ModelManager.kt` | Installs the model from assets or an imported zip, replaces an outdated bundled one, and loads it once |
| `Punctuator.kt` | Offline punctuation and capitals: the sherpa-onnx model plus `Tidy` clean-up rules (unit-tested) |
| `ToggleActivity.kt` | Invisible screen used by the tile and shortcuts. Android only grants the mic to an app that is on screen when listening starts |
| `QuickTile.kt` | Quick-settings tile |
| `MainActivity.kt` | Plain settings and start screen |

## Recording other people: check your local law

Jot writes down everything it hears, including other people. In many places it's lawful to
record a conversation you take part in. But some US states (for example California, Florida,
Illinois, Washington and Pennsylvania) and several countries require **everyone's** consent.
Workplaces, schools, courts and medical settings often have their own rules too. Disability
accommodations can cover recording or note-taking aids, but usually only once they've been
arranged with the institution. Know the rules where you use it, and treat the transcripts as
private data.
