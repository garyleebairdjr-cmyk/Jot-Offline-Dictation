# Jot: discreet, offline note-taking by voice

**Jot turns your phone (or your Windows or Linux computer) into a quiet note-taker.** It listens to
a lecture, class, meeting or conversation and writes down everything it hears, as plain text files
in a folder. Later you hand those files to another app, an AI assistant or a bot to summarise them,
make study notes, answer questions about them or turn them into flashcards.

**It works with no internet connection.** Speech recognition runs on the device itself. Nothing is
uploaded, there is no account and no cloud service, and the Android app doesn't even have
permission to use the network. It works the same in airplane mode, in a basement lecture hall or
anywhere without signal.

Jot is built for people who benefit from a note-taking aid: students and anyone with a hearing,
memory, attention, processing, motor or learning disability. It's designed to be used **without
drawing attention**: a plain name and icon, a dark screen that just says "On" or "Off", a silent
notification, and controls that work without opening the app or with the phone in a pocket.

<p align="center">
  <img src="docs/screenshots/main-screen.png" width="260" alt="Jot main screen, Off, with a large Start button and settings">
  &nbsp;
  <img src="docs/screenshots/listening.png" width="260" alt="Jot listening, showing optional live text">
  &nbsp;
  <img src="docs/screenshots/setup-prompt.png" width="260" alt="First-run question: where should notes be saved?">
</p>
<p align="center"><sub>Left to right: ready to start; listening with the optional live text turned on (it's off by default); the one-time question about where to save notes.</sub></p>

## What you get

- **100% offline.** No internet needed, ever, after setup. The [Vosk](https://alphacephei.com/vosk/)
  speech recognizer and a small punctuation model run on the device.
- **Plain text files** with a timestamp on every line, one sentence per line, with punctuation and
  capitals. They're easy for people, other apps and AI to read.
- **Discreet.** Start and stop from a quick-settings tile, the app icon's long-press menu or the
  notification. An optional buzz confirms start and stop, so you don't need to look.
- **Keeps going** with the screen off and the phone in a pocket or bag.
- **Nothing lost.** Every line is saved the moment it's written. A separate `.raw.txt` keeps exactly
  what the recognizer heard, before any clean-up.
- **Android, Windows and Linux.** Same file format everywhere.
- **Free and open source** ([MIT licence](LICENSE)).

## How to use it

### On an Android phone

#### Your first five minutes

1. **Install Jot** (see [Install the APK](#install-the-apk) below). The speech model is inside the
   app, so the phone never downloads anything.
2. **Open Jot.** It asks once where to save notes. Tap **Documents/Jot (recommended)**: notes stay
   there even if Jot is uninstalled, and file managers and sync apps can see them.
3. **Tap Start.** Android asks two questions. Answer **While using the app** for the microphone
   (Jot keeps listening with the screen off anyway) and **Allow** for notifications (Jot's is silent
   and hidden on the lock screen, and gives you a **Stop** button). The first start takes about
   2 seconds while the speech model unpacks; after that, about 0.2 s.

   <p>
     <img src="docs/screenshots/setup-prompt.png" width="200" alt="Where should notes be saved?">
     &nbsp;
     <img src="docs/screenshots/permission-microphone.png" width="200" alt="Allow Jot to record audio? While using the app">
     &nbsp;
     <img src="docs/screenshots/permission-notifications.png" width="200" alt="Allow Jot to send you notifications? Allow">
   </p>

4. **Try it.** Say a few sentences, wait a couple of seconds, then tap **Stop**. Open the **Files**
   app → **Documents** → **Jot**: your first transcript is there, one sentence per line.
5. **Add the quick-settings tile** so you never need to open the app in class: swipe down twice from
   the top of the screen, tap the pencil (or ⋮ → **Edit**), drag the **Jot** tile into your tiles and
   tap **Done**. You can also long-press the Jot icon for **Start** and **Stop** shortcuts.

#### Everyday use

1. **Start Jot** when the class or meeting begins: the tile, the long-press shortcut or the big
   **Start** button. With **Buzz on start / stop** on, one short buzz means it's listening, two mean
   it stopped and one long buzz means something went wrong (open Jot to see what).
2. **Put the phone away.** Screen off, face down or in a pocket is fine; Jot keeps listening and
   stopping works even while the phone is locked. Closer to the speaker is better: on a desk in front
   of you works well; deep in a bag doesn't. If a transcript's header says "very quiet", move the
   phone closer next time.
3. **Stop Jot** afterwards the same way. Your transcript is in `Documents/Jot/`.

Jot's main screen has a short **Your notes** section that repeats where files are and how to share
them, and the [wiki](https://github.com/garyleebairdjr-cmyk/Jot-Offline-Dictation/wiki) has a full
guide.

#### Install the APK

1. On the phone, open the [latest release](https://github.com/garyleebairdjr-cmyk/Jot-Offline-Dictation/releases/latest)
   and download `Jot-1.1.apk` (81 MB). This is the only step that needs internet.
2. Optional, to make sure the file is genuine: download `Jot-1.1.apk.sha256` too and compare on a
   computer, with `sha256sum -c Jot-1.1.apk.sha256` (Linux) or `certutil -hashfile Jot-1.1.apk SHA256`
   (Windows). The APK is signed with Jot's release certificate, SHA-256 fingerprint
   `66:e5:ae:11:8c:6b:47:c3:91:a4:ea:30:c1:06:b7:dc:b6:69:c1:be:f4:88:72:fc:8f:d4:d0:a2:1f:9a:0b:6c`
   (check with `apksigner verify --print-certs Jot-1.1.apk`).
3. Open the downloaded file. Android asks you to allow installing apps from your browser or file
   manager ("Install unknown apps"); allow it for that app, then tap **Install**.
4. Open Jot and continue with step 2 of [Your first five minutes](#your-first-five-minutes).

Jot needs Android 10 or newer. If you built and installed Jot yourself before, uninstall that copy
first (Android won't replace an app signed with a different key). Uninstalling deletes notes kept in
the app folder, so move them to Documents/Jot first with **Choose save folder**. Notes already in
Documents/Jot are kept.

#### Settings on the main screen

| Setting | What it does |
|---|---|
| Show live text on screen | Off by default, so the screen gives nothing away. Turn on to watch the words appear. |
| Buzz on start / stop | Confirms by vibration without looking at the screen. |
| Add punctuation and capitals | On by default. Off writes the recognizer's plain lower-case words. |
| New line after a pause of | How long a silence starts a new line (default 1.5 s). Raise it if you pause mid-sentence a lot. |
| New file every | Splits long sessions into files: 2, 15, 30, 60 (default) or 120 minutes, or one file per session. **2 min** suits long lectures and meetings when another app or AI tool should pick up the notes while the session is still going. |
| Choose save folder | Documents/Jot, any folder you pick, or the app's private folder. |
| Import speech model (.zip) | Use another language or a larger model (see [Other languages](#other-languages-and-larger-models)). |

Android always shows its own small green microphone dot while any app is listening. Jot can't
hide it and doesn't try.

### On Windows or Linux

The desktop version is a single Python script in [`desktop/`](desktop/) and writes the same files as
the phone. You need Python 3.9 or newer
([python.org](https://www.python.org/downloads/) on Windows; already installed on most Linux systems).

**One-time setup (needs internet once, to download the models):**

```bash
cd desktop
python -m venv .venv
# Windows:  .venv\Scripts\activate        Linux:  source .venv/bin/activate
pip install -r requirements.txt
python fetch_models.py          # speech model (40 MB) + punctuation model (7.5 MB)
```

On Linux you may also need PortAudio for the microphone: `sudo apt install libportaudio2`.

**Every time after that, fully offline:**

```bash
python jot.py                   # listen and save to Documents/Jot in your home folder; Ctrl+C to stop
python jot.py --show            # also print each line as it is written
python jot.py --out "D:\Class notes\Biology"     # save somewhere else
python jot.py --list-devices    # list microphones; then: python jot.py --device 2
```

**Run it in the background, with no window:**

| | Start | Stop |
|---|---|---|
| Windows | double-click `jot.bat` (or run `jot.bat`) | `jot.bat --stop` |
| Linux | `./jot.sh` | `./jot.sh --stop` |

Stopping this way finishes the current line and closes the file properly.

**Transcribe a recording you already have** (16 kHz mono WAV; convert other formats with
`ffmpeg -i lecture.mp3 -ar 16000 -ac 1 lecture.wav`):

```bash
python jot.py --wav lecture.wav --fast
```

Short files during a long lecture, for an AI tool that reads them as they appear: `python jot.py --rollover 2`.
More options: `python jot.py --help`. The Windows version has been written for Windows but so far
tested on Linux only. Please [open an issue](../../issues) if anything doesn't work.

#### Optional: higher accuracy for recordings, with Whisper

If you also have an audio recording (a lecture recorded with a voice-recorder app, a meeting
recording), `retranscribe.py` transcribes it with OpenAI's Whisper speech model, running **offline on
your computer** through [faster-whisper](https://github.com/SYSTRAN/faster-whisper). It's slower
than live Jot but more accurate (98.8% vs 97.0% on the test passage), and it reads mp3, m4a, wav and
most other formats. Live dictation still uses Vosk; this is an extra step for existing recordings.
The phone app doesn't change and doesn't keep audio.

```bash
pip install -r requirements-whisper.txt         # once
python fetch_models.py --whisper base.en         # once: tiny.en (75 MB), base.en (141 MB) or small.en (464 MB)
python retranscribe.py lecture.mp3               # -> lecture.whisper.txt, times from 00:00:00
python retranscribe.py lecture.mp3 --start "2026-11-27 14:03"   # times as clock time
```

On the test laptop, base.en took 4.5 s for 51 s of audio: about 5 minutes per hour of recording.

## Using your notes with an AI, app or bot

This is what Jot is for: it records the words, and other tools turn them into something useful.
Jot's files are plain UTF-8 text, so anything can read them.

**Getting the files off the phone:** the `Documents/Jot` folder can be:
- synced to your computer with [Syncthing](https://syncthing.net/) over local Wi-Fi (no cloud involved);
- synced by a cloud-drive app (Google Drive, OneDrive, Dropbox) if you're happy for notes to leave the device;
- used as part of an Obsidian or Logseq vault;
- copied over USB, or shared from a file manager into any app.

**Ideas for what to do with them:**
- Paste or upload a lecture transcript into an AI assistant and ask: *"Summarise this lecture as
  study notes with headings. List any dates, deadlines, assignments or exam topics the lecturer
  mentioned. Then write ten review questions."*
- Have a script or bot watch the folder and file each class's notes automatically.
- Search a semester of transcripts for the day a topic came up: every line has the time it was said.
- Turn the notes into flashcards, or read them back with a screen reader.

**Tips for AI tools:** the `#` lines at the top and bottom of each file describe the recording (time,
model, microphone level); tell the AI to ignore them or use them as context. The transcript is
machine-recognised speech, so expect some misheard words; asking the AI to "correct obvious speech
recognition errors from context" helps. If the clean file looks wrong, the `.raw.txt` beside it has
the unedited version.

## What a transcript looks like

Real output from the phone (`2026-11-27_21-43-07.txt`). This test fed a recorded passage in place of
the microphone; a live session says `audio: microphone ...` instead.

```
# Jot transcript
# started: 2026-11-27T21:43:07-07:00
# speech model: vosk-model-small-en-us-0.15 (Vosk); punctuation: sherpa-onnx-online-punct-en-2024-08-06 (int8)
# audio: test file passage16.wav (real-time), 16000 Hz mono 16-bit
# mic level at start of file: speech -10 dBFS, background -100 dBFS, peak 0 dBFS, clipped 0.00% (ok)
# lines: about one sentence each (10 s at most) as [HH:mm:ss] text; a pause over 1.5 s starts a new line; stray single words dropped (kept in .raw.txt)
# exact recognizer output, nothing filtered: 2026-11-27_21-43-07.raw.txt

[21:43:06] Good morning, everyone.
[21:43:07] Thanks for coming in early today.
[21:43:10] I want to go over the plan for next week.
[21:43:12] Before we start on Monday, we will meet with a new client attend in the morning.
[21:43:16] Please bring the updated budget and the list of open questions.
[21:43:19] Can someone book the small conference room on the second floor?
[21:43:23] The large room is already taken by the sales team on Tuesday.
...
[21:43:52] Thank you all for your hard work this month.
[21:43:55] Let's make next week a good one.

# ended: 2026-11-27T21:43:57-07:00
# mic level for the session: speech -12 dBFS, background -85 dBFS, peak 0 dBFS, clipped 0.00% (ok)
# recognizer lag: max 0.2 s; audio dropped: 0.0 s
# stray words left out of this file: 0
```

- Files are named by start time; each `.txt` has a `.raw.txt` twin with the unedited words.
- The timestamp is when the first word of the line was spoken.
- The header and footer say how the transcript was made. If one comes out badly, they usually show
  why: microphone too quiet ("very quiet"), too much background noise, or the device too slow for
  the model ("audio dropped").
- Lone noise words (a cough recognised as "huh") are left out of the clean file and kept in the raw one.

## How accurate is it?

On a 169-word test passage, offline:

| Where | Word accuracy | Speed |
|---|---|---|
| Phone (Galaxy A16), recorded passage fed directly | 96.4% | 0.15 × real time |
| Linux laptop, same passage | 97.0% | 0.12 × real time |
| Linux laptop, Whisper base.en on the same passage (`retranscribe.py`) | 98.8% | 0.09 × real time |
| Phone, passage played through laptop speakers into the phone's mic | 87–92% | real time |

Expect lower accuracy with distance, echo, background noise, several people talking or unusual
vocabulary. Put the device near the person speaking. The common mistakes are similar-sounding
phrases ("attend" for "at ten"). An AI reading the notes usually fixes these from context, and for
recordings the optional Whisper step above gets them right. Full measurements and method:
[docs/TESTING.md](docs/TESTING.md).

## Privacy

- Everything stays on your device. Jot has no servers, accounts, analytics or ads, and the Android
  app's manifest removes the internet permission so it *cannot* send anything.
- No audio is kept: only the text is saved.
- Transcripts are ordinary files. Anyone with access to your phone or computer can read them, and
  so can any sync app you point at the folder. Choose the save location with that in mind.

## Recording people: know the rules where you are

Jot writes down everything it hears, including other people. In many places it's lawful to record
a conversation you take part in. But some US states (for example California, Florida, Illinois,
Washington and Pennsylvania) and several countries require **everyone's** consent. Schools,
universities, workplaces, courts and medical settings often have their own rules, and some
lecturers don't allow recording.

If you have a disability, a recording or note-taking aid is often available as a formal
accommodation (in the US, through your school's disability services office under the ADA or
Section 504). An agreed accommodation means you can use Jot openly where needed and discreetly
everywhere else. Know the rules where you use it, and treat the transcripts as private.

## Build from source

### Android app

Requirements: JDK 17+, Android SDK (compileSdk 37). Once, on a computer with internet:

```bash
scripts/fetch-model.sh                 # small English speech model, ~40 MB download
scripts/fetch-punctuation.sh           # punctuation library + model, checksums verified
./gradlew assembleDebug                # -> app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest            # unit tests
```

A release build (`./gradlew assembleRelease`) needs your own signing key. Create one with `keytool`,
keep it **outside** the repository, and point Gradle at a properties file holding `storeFile`,
`storePassword`, `keyAlias` and `keyPassword` by adding
`jotSigningProperties=/path/to/keystore.properties` to `~/.gradle/gradle.properties`. Without it the
release build stops with an error rather than sign with a development key. The finished app needs
no internet.

### Other languages and larger models

Vosk has offline models for 20+ languages at https://alphacephei.com/vosk/models.
- **Phone:** download a model `.zip` and use **Import speech model (.zip)**, or bundle it with
  `scripts/fetch-model.sh <model-name>`.
- **Desktop:** `python fetch_models.py --model <model-name>`, or `--large` for the more accurate
  English model (128 MB, needs about 2 GB of RAM).

The punctuation model is English-only. For other languages, turn punctuation off (`--no-punct` on
desktop).

## Project layout

| Path | What |
|---|---|
| `app/` | Android app (Kotlin, no third-party UI libraries) |
| `desktop/` | Windows/Linux version (`jot.py`), optional Whisper step (`retranscribe.py`), model fetcher, launchers, tests |
| `scripts/` | Model download scripts for the Android build |
| `docs/TESTING.md` | How lines are built, test method and results, code map |

## Contributing

Issues and pull requests are welcome, especially:
- test reports from real classrooms, lecture halls and different phones;
- Windows testing of the desktop version;
- languages other than English;
- accessibility feedback from people who use note-taking aids.

Please don't include real transcripts of other people in issues.

## Licence

Jot is released under the [MIT licence](LICENSE). It uses [Vosk](https://github.com/alphacep/vosk-api)
and [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (both Apache 2.0), and optionally
[faster-whisper](https://github.com/SYSTRAN/faster-whisper) (MIT) with OpenAI's Whisper models (MIT). The speech and
punctuation models are downloaded separately and keep their own licences.
