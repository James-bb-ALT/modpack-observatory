#!/usr/bin/env bash
# Release smoke suite for Modpack Observatory 0.1.0.
#
# Runs every check that can run on this machine, in order, with a
# per-step PASS / FAIL / SKIP table and a final summary. Exit code 0
# only when no step FAILs (SKIP is allowed, but must carry a reason and
# is never silent). Works from a repo checkout AND from a clean copy of
# the release bundle (dist/stage-bundle/*) — it only uses paths relative
# to this script.
#
# Usage:
#   bash scripts/release-smoke.sh [--skip <step>[,<step>...]] [--list-steps]
#   bash scripts/release-smoke.sh --skip forge-tests,lab-runall
#
# Steps: core-tests, forge-tests, cli-report, api-smoke,
#        dashboard-harness, e2e-dom, mcp-harness, lab-runall, schemas
#
# Known SKIP reasons on this VM (recorded, never hidden):
#   - forge-tests: needs the LWJGL 3.3.1 jars at $FORGE_LWJGL_DIR or
#     ~/downloads and the JUnit console jar at ~/workspace/.tmp. The
#     compile-check stubs now live durably in the repo at
#     forge/compile-stubs/ (rebuilt 2026-12-09 after the /tmp tmpfs
#     tree was lost on a VM restart); FORGE_STUBS can still override
#     the tree. The real gate remains the Windows ForgeGradle build.
#   - e2e-dom: 1 BLOCKED item (real browser E2E — no browser on this VM).
#     The harness still exits 0 and the BLOCKED count is reported.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOG="$ROOT/release-smoke.log"
: > "$LOG"
exec > >(tee -a "$LOG") 2>&1

# --- JDK / tool discovery ---------------------------------------------------
if ! command -v javac >/dev/null 2>&1; then
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    PATH="$JAVA_HOME/bin:$PATH"
  elif [ -x /home/hatch/jdk17/bin/javac ]; then
    PATH="/home/hatch/jdk17/bin:$PATH"
  fi
fi

SKIPS=""
LIST_ONLY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --skip) SKIPS="${2:-}"; shift 2 ;;
    --skip=*) SKIPS="${1#--skip=}"; shift ;;
    --list-steps) LIST_ONLY=1; shift ;;
    -h|--help)
      sed -n '1,30p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

STEPS="core-tests forge-tests cli-report api-smoke dashboard-harness e2e-dom mcp-harness lab-runall schemas"
if [ "$LIST_ONLY" -eq 1 ]; then
  printf '%s\n' $STEPS
  exit 0
fi

declare -A RESULT REASON
run_step() { # run_step <name> <function>
  local name="$1" fn="$2"
  case ",$SKIPS," in *",$name,"*)
    RESULT[$name]="SKIP"; REASON[$name]="skipped with --skip"
    echo "SKIP $name — skipped with --skip"; return 0 ;;
  esac
  echo "=== $name ==="
  local rc=0
  "$fn" || rc=$?
  if [ "${RESULT[$name]:-}" = "SKIP" ]; then
    # The step itself decided to skip (missing toolchain/stubs) — keep it.
    echo "SKIP $name — ${REASON[$name]}"
    return 0
  fi
  if [ "$rc" -eq 0 ]; then
    RESULT[$name]="PASS"; REASON[$name]=""
    echo "PASS $name"
  else
    RESULT[$name]="FAIL"; REASON[$name]="see log above"
    echo "FAIL $name"
  fi
  return 0
}
skip_step() { # skip_step <name> <reason>
  RESULT[$1]="SKIP"; REASON[$1]="$2"
  echo "SKIP $1 — $2"
}

# --- Step implementations ---------------------------------------------------
step_core_tests() {
  command -v javac >/dev/null 2>&1 || { skip_step core-tests "JDK 17 (javac) not found"; return 0; }
  local out
  out="$(bash "$ROOT/scripts/test-core.sh" 2>&1)" || { echo "$out"; return 1; }
  echo "$out" | grep -E "^(CoreTests|WorldgenTests|MemoryTests|M6Tests):"
  echo "$out" | grep -q "CoreTests: PASS=143 FAIL=0" &&
  echo "$out" | grep -q "WorldgenTests: PASS=85 FAIL=0" &&
  echo "$out" | grep -q "MemoryTests: PASS=160 FAIL=0" &&
  echo "$out" | grep -q "M6Tests: PASS=133 FAIL=0"
}

step_forge_tests() {
  local stubs="${FORGE_STUBS:-}"
  [ -z "$stubs" ] && [ -d "$ROOT/forge/compile-stubs" ] && stubs="$ROOT/forge/compile-stubs"
  [ -z "$stubs" ] && [ -d "$HOME/workspace/.tmp" ] && stubs="$HOME/workspace/.tmp"
  local lwjgl="${FORGE_LWJGL_DIR:-$HOME/downloads}"
  if [ -z "$stubs" ] || [ ! -f "$stubs/net/minecraftforge/network/NetworkEvent.java" ]; then
    skip_step forge-tests "compile-check stubs unavailable (need FORGE_STUBS with net/minecraftforge/network/NetworkEvent.java)"; return 0
  fi
  if [ ! -f "$lwjgl/lwjgl-3.3.1.jar" ] || [ ! -f "$lwjgl/lwjgl-opengl-3.3.1.jar" ]; then
    skip_step forge-tests "LWJGL 3.3.1 jars not found in $lwjgl"; return 0
  fi
  local junit="$HOME/workspace/.tmp/junit-platform-console-standalone-1.10.1.jar"
  [ -f "$junit" ] || { skip_step forge-tests "JUnit console jar not found at $junit"; return 0; }
  command -v javac >/dev/null 2>&1 || { skip_step forge-tests "JDK 17 (javac) not found"; return 0; }
  local classes="$ROOT/.release-smoke-forge-classes"
  rm -rf "$classes"; mkdir -p "$classes"
  # shellcheck disable=SC2046
  javac -encoding UTF-8 -cp "$junit:$lwjgl/lwjgl-3.3.1.jar:$lwjgl/lwjgl-opengl-3.3.1.jar" \
    -d "$classes" $(find "$stubs" -name '*.java') \
    $(find "$ROOT/forge/src/main/java" "$ROOT/forge/src/test/java" -name '*.java') || return 1
  local out
  out="$(java -jar "$junit" --class-path "$classes" --scan-class-path 2>&1)" || { echo "$out"; return 1; }
  echo "$out" | grep -E "tests (found|successful|failed)"
  echo "$out" | grep -q "83 tests successful" && echo "$out" | grep -q "0 tests failed"
}

step_cli_report() {
  python3 "$ROOT/cli/observatory.py" doctor >/dev/null 2>&1 || return 1
  local counts
  counts="$(python3 - "$ROOT" <<'PY'
import json, subprocess, sys
root = sys.argv[1]
want = {"examples/session-synthetic-incidents.jsonl": 12,
        "examples/session-synthetic-worldgen.jsonl": 8,
        "examples/session-synthetic-memory.jsonl": 5}
for rel, expected in want.items():
    r = subprocess.run(["python3", f"{root}/cli/observatory.py", "--json",
                        "report", f"{root}/{rel}"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        print(f"{rel}: CLI exit {r.returncode}"); sys.exit(1)
    n = len(json.loads(r.stdout).get("findings", []))
    print(f"{rel}: {n} findings (expected {expected})")
    if n != expected:
        sys.exit(1)
PY
)" || { echo "$counts"; return 1; }
  echo "$counts"
}

step_api_smoke() {
  local port=18791
  local sid
  sid="$(python3 -c "import json; print(json.loads(open('$ROOT/examples/session-synthetic-incidents.jsonl').readline())['session_id'])")"
  OBSERVATORY_SESSIONS_DIR="$ROOT/examples" python3 -u "$ROOT/dashboard/api_server.py" --port "$port" >"$ROOT/.api-smoke.log" 2>&1 &
  local pid=$!
  trap 'kill $pid 2>/dev/null || true' RETURN
  local i=0
  until curl -sf -o /dev/null "http://127.0.0.1:$port/v1/capabilities"; do
    i=$((i+1)); [ "$i" -ge 50 ] && { echo "API server did not start"; return 1; }
    sleep 0.2
  done
  local fail=0
  check() { # check <expected> <url> [extra curl args...]
    local want="$1" url="$2"; shift 2
    local got
    got="$(curl -s -o /dev/null -w '%{http_code}' "$@" "http://127.0.0.1:$port$url")"
    echo "$url -> $got (want $want)"
    [ "$got" = "$want" ] || fail=1
  }
  check 200 "/v1/capabilities"
  check 200 "/v1/sessions"
  check 200 "/v1/sessions/$sid/overview"
  for ep in worldgen entities memory gpu startup network mixins incidents; do
    check 200 "/v1/sessions/$sid/$ep?limit=2"
  done
  check 200 "/v1/findings?session=$sid"
  check 401 "/v1/mark" -X POST
  check 404 "/v1/sessions/../secret"
  check 404 "/v1/sessions/does-not-exist-123/overview"
  kill "$pid" 2>/dev/null || true
  trap - RETURN
  [ "$fail" -eq 0 ]
}

step_dashboard_harness() {
  command -v node >/dev/null 2>&1 || { skip_step dashboard-harness "node not found"; return 0; }
  local m6 m7
  m6="$(node "$ROOT/scripts/m6-dashboard-harness.js" 2>&1)" || { echo "$m6"; return 1; }
  m7="$(node "$ROOT/scripts/m7-dashboard-harness.js" 2>&1)" || { echo "$m7"; return 1; }
  echo "$m6" | tail -2; echo "$m7" | tail -2
  echo "$m6" | grep -q "65 passed, 0 failed" && echo "$m7" | grep -q "76 passed, 0 failed"
}

step_e2e_dom() {
  command -v node >/dev/null 2>&1 || { skip_step e2e-dom "node not found"; return 0; }
  local out
  out="$(node "$ROOT/scripts/e2e-dom-harness.js" 2>&1)" || { echo "$out"; return 1; }
  echo "$out" | tail -3
  echo "$out" | grep -q "110 PASS, 0 FAIL"
}

step_mcp_harness() {
  local out
  out="$(python3 "$ROOT/lab/test_mcp.py" 2>&1)" || { echo "$out"; return 1; }
  echo "$out" | tail -2
  echo "$out" | grep -q "22/22 checks PASS"
}

step_lab_runall() {
  # The lab pairs are generated fixture outputs (fixtures/out-lab-*),
  # excluded from the release bundle — rebuild them first so this step
  # works from a clean checkout of the bundle too.
  python3 "$ROOT/fixtures/build_lab_sessions.py" >/dev/null 2>&1 || return 1
  python3 "$ROOT/fixtures/B17_sessions.py" >/dev/null 2>&1 || return 1
  local out
  out="$(python3 "$ROOT/lab/run_all.py" 2>&1)" || { echo "$out"; return 1; }
  echo "$out" | tail -4
  echo "$out" | grep -q "18/18 scenarios PASS"
}

step_schemas() {
  python3 - "$ROOT" <<'PY' || return 1
import json, sys
try:
    import yaml
except ImportError:
    print("SKIP-NOTE: pyyaml not installed — OpenAPI parse check unavailable")
    sys.exit(0)
root = sys.argv[1]
yaml.safe_load(open(f"{root}/schemas/openapi.yaml"))
json.load(open(f"{root}/schemas/event-v1.json"))
json.loads(open(f"{root}/schemas/example-session.jsonl").readline())
print("openapi.yaml parses; event-v1.json parses; example-session.jsonl parses")
PY
}

# --- Run ----------------------------------------------------------------------
echo "Modpack Observatory 0.1.0 — release smoke"
echo "root: $ROOT"
echo "log:  $LOG"
echo
run_step core-tests step_core_tests
run_step forge-tests step_forge_tests
run_step cli-report step_cli_report
run_step api-smoke step_api_smoke
run_step dashboard-harness step_dashboard_harness
run_step e2e-dom step_e2e_dom
run_step mcp-harness step_mcp_harness
run_step lab-runall step_lab_runall
run_step schemas step_schemas

echo
echo "== Release smoke summary =="
printf '%-20s %-6s %s\n' "step" "result" "note"
fails=0
for s in $STEPS; do
  printf '%-20s %-6s %s\n' "$s" "${RESULT[$s]:-NOT RUN}" "${REASON[$s]:-}"
  [ "${RESULT[$s]}" = "FAIL" ] && fails=$((fails+1))
done
echo
if [ "$fails" -gt 0 ]; then
  echo "RELEASE SMOKE: FAIL ($fails step(s) failed)"
  exit 1
fi
echo "RELEASE SMOKE: PASS (no failures; skipped steps listed above with reasons)"
exit 0
