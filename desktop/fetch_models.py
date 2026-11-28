#!/usr/bin/env python3
"""
Downloads the offline models Jot needs into desktop/models. Run once; after that Jot never uses the internet.

    python fetch_models.py                 # small English speech model (40 MB) + punctuation (7.5 MB)
    python fetch_models.py --large         # more accurate speech model (128 MB, needs ~2 GB RAM)
    python fetch_models.py --model vosk-model-fr-0.22   # another language, see https://alphacephei.com/vosk/models
    python fetch_models.py --whisper base.en  # only the optional Whisper model for retranscribe.py
"""
import argparse
import hashlib
import shutil
import sys
import tarfile
import tempfile
import urllib.request
import zipfile
from pathlib import Path

MODELS = Path(__file__).resolve().parent / "models"
VOSK_URL = "https://alphacephei.com/vosk/models/{}.zip"
PUNCT = "sherpa-onnx-online-punct-en-2024-08-06"
PUNCT_URL = f"https://github.com/k2-fsa/sherpa-onnx/releases/download/punctuation-models/{PUNCT}.tar.bz2"
PUNCT_SHA = "9f5e5a72c7d2829635bd074fce92b6bbd5b78da8a52e7ad8ed1be933f366b99d"


def download(url, dest):
    print(f"Downloading {url.rsplit('/', 1)[-1]} ...", flush=True)
    with urllib.request.urlopen(url) as r, open(dest, "wb") as f:
        total = int(r.headers.get("Content-Length") or 0)
        got = 0
        while chunk := r.read(1 << 20):
            f.write(chunk)
            got += len(chunk)
            if total:
                print(f"\r  {got >> 20} / {total >> 20} MB", end="", flush=True)
    print()


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while chunk := f.read(1 << 20):
            h.update(chunk)
    return h.hexdigest()


def fetch_vosk(name, work):
    z = work / "vosk.zip"
    download(VOSK_URL.format(name), z)
    with zipfile.ZipFile(z) as zf:
        zf.extractall(work / "vosk")
    src = next(p for p in (work / "vosk").iterdir() if p.is_dir())
    dest = MODELS / "vosk"
    shutil.rmtree(dest, ignore_errors=True)
    shutil.copytree(src, dest)
    (dest / "model-name.txt").write_text(name + "\n")
    print(f"Speech model installed in {dest}")


def fetch_punct(work):
    t = work / "punct.tar.bz2"
    download(PUNCT_URL, t)
    if sha256(t) != PUNCT_SHA:
        sys.exit("Checksum mismatch for the punctuation model; not installed.")
    with tarfile.open(t) as tf:
        tf.extractall(work, filter="data") if sys.version_info >= (3, 12) else tf.extractall(work)
    dest = MODELS / "punct"
    shutil.rmtree(dest, ignore_errors=True)
    dest.mkdir(parents=True)
    for f in ("model.int8.onnx", "bpe.vocab"):
        shutil.copy(work / PUNCT / f, dest / f)
    (dest / "model-name.txt").write_text(f"{PUNCT} (int8)\n")
    print(f"Punctuation model installed in {dest}")


def fetch_whisper(name):
    try:
        from faster_whisper import download_model
    except ImportError:
        sys.exit("Install Whisper support first: pip install -r requirements-whisper.txt")
    dest = MODELS / f"whisper-{name}"
    print(f"Downloading Whisper {name} ...", flush=True)
    download_model(name, output_dir=str(dest))
    print(f"Whisper model installed in {dest}")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--large", action="store_true", help="use vosk-model-en-us-0.22-lgraph (more accurate)")
    p.add_argument("--model", help="any Vosk model name from https://alphacephei.com/vosk/models")
    p.add_argument("--no-punct", action="store_true", help="skip the punctuation model (English only)")
    p.add_argument("--whisper", metavar="NAME", help="also fetch a Whisper model (tiny.en, base.en, small.en) for retranscribe.py")
    a = p.parse_args()
    MODELS.mkdir(exist_ok=True)
    if a.whisper:
        fetch_whisper(a.whisper)
        if not (a.large or a.model):
            return
    name = a.model or ("vosk-model-en-us-0.22-lgraph" if a.large else "vosk-model-small-en-us-0.15")
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        fetch_vosk(name, work)
        if not a.no_punct:
            fetch_punct(work)


if __name__ == "__main__":
    main()
