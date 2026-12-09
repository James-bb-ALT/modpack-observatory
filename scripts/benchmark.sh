#!/usr/bin/env sh
# Run a benchmark scenario: ./scripts/benchmark.sh <scenario.json> <baseline.jsonl> <candidate.jsonl> [out.json]
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCENARIO="${1:?usage: benchmark.sh <scenario.json> <baseline.jsonl> <candidate.jsonl> [out.json]}"
BASE="${2:?missing baseline session}"
CAND="${3:?missing candidate session}"
OUT="${4:-}"
if [ -n "$OUT" ]; then
  exec python3 "$ROOT/lab/runner.py" --scenario "$SCENARIO" --baseline "$BASE" --candidate "$CAND" --out "$OUT"
else
  exec python3 "$ROOT/lab/runner.py" --scenario "$SCENARIO" --baseline "$BASE" --candidate "$CAND"
fi
