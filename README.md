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

## Output format

One file per session, split every 60 minutes by default (you can change this in the app):

```
2026-11-27_14-03-22.txt
```
```
# Jot transcript
# started: 2026-11-27T14:03:22-07:00
# offline on-device speech recognition; one line per utterance as [HH:mm:ss] text

[14:03:25] can we move the meeting to thursday
[14:03:31] yes thursday at ten works
```

The small English model writes lowercase text with no punctuation. That's normal, and an AI
reading the transcript handles it fine.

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
| Haptics | One short buzz means started, two mean stopped, and a long buzz means an error. You can turn this off. |
| Live text | Off by default, so the screen shows only "On" or "Off". |

Android always shows its own green microphone dot while any app is listening. Jot can't hide
it and doesn't try.

## Build

Requirements: JDK 17+, Android SDK (compileSdk 37). Do this once on a computer with internet:

```bash
scripts/fetch-model.sh                 # small English model, ~40 MB download (68 MB unpacked)
./gradlew assembleDebug                # -> app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For better accuracy, use a larger model (`scripts/fetch-model.sh vosk-model-en-us-0.22-lgraph`).
Other languages are listed at https://alphacephei.com/vosk/models.

You can also build without bundling a model and install one later: download a model `.zip`,
copy it to the phone, and use **Import speech model (.zip)** in the app.

## Code map

| File | Role |
|---|---|
| `DictationService.kt` | Foreground mic service: runs Vosk, writes results, sends the silent notification and haptics |
| `NoteWriter.kt` | Timestamped append-only text files, file rollover, folder picked by the user or a fallback |
| `ModelManager.kt` | Installs the model from assets or an imported zip, and loads it once |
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
