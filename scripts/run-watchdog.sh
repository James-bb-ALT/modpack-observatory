#!/usr/bin/env sh
# Run the observatory watchdog against a game PID.
# Usage: ./scripts/run-watchdog.sh <pid> [heartbeat-file]
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PID="${1:?usage: run-watchdog.sh <pid> [heartbeat-file]}"
HB="${2:-}"
ARGS="--pid $PID --out-dir $ROOT/sessions"
if [ -n "$HB" ]; then ARGS="$ARGS --heartbeat $HB"; fi
# shellcheck disable=SC2086
exec python3 "$ROOT/watchdog/observatory_watchdog.py" $ARGS
