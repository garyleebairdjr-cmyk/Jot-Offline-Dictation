#!/usr/bin/env sh
# Starts Jot in the background on Linux. Stop it with: ./jot.sh --stop
cd "$(dirname "$0")" || exit 1
PY=python3; [ -x .venv/bin/python ] && PY=.venv/bin/python
if [ "$1" = "--stop" ]; then exec "$PY" jot.py --stop; fi
nohup "$PY" jot.py --quiet "$@" >/dev/null 2>&1 &
echo "Jot is listening in the background. Stop with: ./jot.sh --stop"
