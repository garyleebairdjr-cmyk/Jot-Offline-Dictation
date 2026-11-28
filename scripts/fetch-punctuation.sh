#!/usr/bin/env bash
# Downloads the offline punctuation-and-capitals model and the library that runs it.
# Run once on your computer before building. The phone never needs internet.
#
#   scripts/fetch-punctuation.sh
#
# - Library: sherpa-onnx (Apache-2.0), Android AAR with ONNX Runtime linked in.
# - Model: a small English CNN-BiLSTM that adds punctuation and capital letters (int8, ~7.5 MB).
# Both downloads are checked against the SHA-256 published in their GitHub releases.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="2.0.1"
AAR="sherpa-onnx-static-link-onnxruntime-$VERSION.aar"
AAR_SHA="07e042d97f3a6bd5b7fe74d4eef0513dc01a714b16c15a903250095aba43a575"
MODEL="sherpa-onnx-online-punct-en-2024-08-06"
MODEL_SHA="9f5e5a72c7d2829635bd074fce92b6bbd5b78da8a52e7ad8ed1be933f366b99d"
BASE="https://github.com/k2-fsa/sherpa-onnx/releases/download"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

fetch() { # url file sha
  echo "Downloading $(basename "$2") ..."
  curl -fL --progress-bar -o "$2" "$1"
  echo "$3  $2" | sha256sum -c --quiet || { echo "Checksum mismatch for $2" >&2; exit 1; }
}

mkdir -p "$ROOT/app/libs"
fetch "$BASE/v$VERSION/$AAR" "$WORK/$AAR" "$AAR_SHA"
rm -f "$ROOT"/app/libs/sherpa-onnx-*.aar
cp "$WORK/$AAR" "$ROOT/app/libs/"

fetch "$BASE/punctuation-models/$MODEL.tar.bz2" "$WORK/model.tar.bz2" "$MODEL_SHA"
tar -xjf "$WORK/model.tar.bz2" -C "$WORK"
DEST="$ROOT/app/src/main/assets/punct"
rm -rf "$DEST"
mkdir -p "$DEST"
cp "$WORK/$MODEL/model.int8.onnx" "$WORK/$MODEL/bpe.vocab" "$DEST/"
echo "$MODEL (int8)" > "$DEST/model-name.txt"
echo "Punctuation model installed in $DEST and library in app/libs/"
