#!/usr/bin/env bash
# Downloads an offline speech model and places it where the build bundles it into the app.
# Run once on your computer before building. The phone never needs internet.
#
#   scripts/fetch-model.sh                 # small English model (~40 MB, good for phones)
#   scripts/fetch-model.sh vosk-model-en-us-0.22-lgraph   # larger, more accurate (~128 MB)
#
# Other languages: https://alphacephei.com/vosk/models
set -euo pipefail
NAME="${1:-vosk-model-small-en-us-0.15}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/app/src/main/assets/model"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

echo "Downloading $NAME ..."
curl -fL --progress-bar -o "$WORK/model.zip" "https://alphacephei.com/vosk/models/$NAME.zip"
unzip -q "$WORK/model.zip" -d "$WORK/x"

# The zip holds one top-level folder; bundle its contents.
SRC="$(find "$WORK/x" -mindepth 1 -maxdepth 1 -type d | head -1)"
rm -rf "$DEST"
mkdir -p "$DEST"
cp -r "$SRC"/. "$DEST"/
echo "$NAME" > "$DEST/model-name.txt"
echo "Model installed in $DEST"
