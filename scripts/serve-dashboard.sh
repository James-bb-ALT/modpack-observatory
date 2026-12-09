#!/usr/bin/env sh
# Serve the static offline dashboard (no build step, no npm).
# Usage: ./scripts/serve-dashboard.sh [port]
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${1:-8080}"
cd "$ROOT/dashboard"
echo "Dashboard: http://127.0.0.1:$PORT/ (loopback only)"
echo "Load a session with the file picker, or start the API:"
echo "  OBSERVATORY_SESSIONS_DIR=$ROOT/examples python3 dashboard/api_server.py"
exec python3 -m http.server "$PORT" --bind 127.0.0.1
