#!/usr/bin/env bash
# Package a Modpack Observatory 0.1.0 release.
#
# Builds two archives under dist/:
#   modpack-observatory-0.1.0-source.tar.gz   — source tree, no build products
#   modpack-observatory-0.1.0-bundle.tar.gz   — runnable bundle (source + core jar)
#
# Each archive contains SHA256SUMS (one line per file, sorted) and a
# manifest.json (version, build date UTC, git status — recorded honestly,
# tool versions, jar SHA-256, file count, total bytes).
#
# Determinism: file lists are sorted and tar metadata is normalised
# (--sort=name, owner/group 0, numeric owner). If SOURCE_DATE_EPOCH is
# set, it is used as the mtime for every archived file and the gzip
# header carries no timestamp, so two runs with the same epoch produce
# byte-identical archives. Without it, mtimes are build time and the
# manifest records that fact — the archives are then NOT claimed
# byte-reproducible.
#
# What is EXCLUDED from both archives (printed at the end):
#   .git/, dist/ itself, .gradle/, build/, core/build/, forge/build/,
#   *.class, __pycache__/, *.pyc, *.log, *.hprof, *.jfr,
#   sessions/, diagnostics/ (local runtime data — never shipped),
#   fixtures/out-* (generated fixture outputs, ~56 MB; regenerable with
#   the fixtures/T*.py generators), examples/benchmarks/ (generated soak
#   data, e.g. a 101 MB soak-60min.jsonl; regenerable via the lab),
#   examples/lab-runs files over 200 KB (none exist at 0.1.0 — the cap is
#   enforced and reported), .DS_Store, Thumbs.db, .idea/, *.iml
# What is NOT in any archive (see docs/RELEASE.md):
#   the Forge mod JAR (ForgeGradle cannot resolve on this VM; build it
#   on Windows with ./gradlew :forge:build), any real modpack, any real
#   session, any heap dump.
#
# Usage: ./scripts/package-release.sh [--skip-jar]
#   --skip-jar  do not build the core jar (bundle then equals source + a
#               manifest noting the jar as missing; used only when no JDK
#               is available — never the default).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="0.1.0"
NAME="modpack-observatory-${VERSION}"
DIST="$ROOT/dist"
SKIP_JAR=0
[ "${1:-}" = "--skip-jar" ] && SKIP_JAR=1

# --- JDK discovery (same order as scripts/release-smoke.sh) --------------
if ! command -v javac >/dev/null 2>&1; then
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    PATH="$JAVA_HOME/bin:$PATH"
  elif [ -x /home/hatch/jdk17/bin/javac ]; then
    PATH="/home/hatch/jdk17/bin:$PATH"
  fi
fi

# --- Build the core jar ----------------------------------------------------
JAR_SHA="null"
JAR_PATH=""
if [ "$SKIP_JAR" -eq 0 ]; then
  echo "Building core jar..."
  bash "$ROOT/scripts/build-core.sh"
  JAR_PATH="$ROOT/core/build/libs/observatory-core-0.1.0.jar"
  JAR_SHA="$(sha256sum "$JAR_PATH" | cut -d' ' -f1)"
  echo "core jar: $JAR_PATH"
  echo "core jar SHA-256: $JAR_SHA"
else
  echo "WARNING: --skip-jar — bundle will not contain the core jar."
fi

# --- Stage the source tree -------------------------------------------------
SRC_STAGE="$DIST/stage-source/$NAME"
BUNDLE_STAGE="$DIST/stage-bundle/$NAME"
rm -rf "$DIST/stage-source" "$DIST/stage-bundle"
mkdir -p "$SRC_STAGE" "$BUNDLE_STAGE"

# Copy the tree, then prune. (rsync is not assumed; tar with excludes
# avoids copying dist/ into itself and preserves no ownership.)
tar --exclude=./.git --exclude=./dist --exclude=./.gradle \
    --exclude=./build --exclude=./core/build --exclude=./forge/build \
    --exclude=./.idea --exclude=./sessions --exclude=./diagnostics \
    --exclude=./examples/benchmarks \
    -cf - -C "$ROOT" . | tar --no-same-owner -xf - -C "$SRC_STAGE"
find "$SRC_STAGE" -name '__pycache__' -type d -prune -exec rm -rf {} +
find "$SRC_STAGE" \( -name '*.class' -o -name '*.pyc' -o -name '*.log' \
  -o -name '*.hprof' -o -name '*.jfr' -o -name '.DS_Store' \
  -o -name 'Thumbs.db' -o -name '*.iml' \) -delete
# Generated fixture outputs are regenerable (~56 MB) — never shipped.
rm -f "$SRC_STAGE/fixtures"/out-*
# Lab-run artefacts over the 200 KB cap are excluded (counted below).
OVERSIZE="$(find "$SRC_STAGE/examples/lab-runs" -type f -size +200k 2>/dev/null | wc -l)"
find "$SRC_STAGE/examples/lab-runs" -type f -size +200k -delete 2>/dev/null || true

tar -cf - -C "$SRC_STAGE" . | tar --no-same-owner -xf - -C "$BUNDLE_STAGE"

# --- Runnable bundle additions ---------------------------------------------
if [ "$SKIP_JAR" -eq 0 ]; then
  cp "$JAR_PATH" "$BUNDLE_STAGE/core/observatory-core-0.1.0.jar"
fi
cat > "$BUNDLE_STAGE/README-RELEASE.txt" <<EOF
Modpack Observatory $VERSION — runnable bundle
================================================

What is inside:
  cli/            observatory CLI (python3 cli/observatory.py)
  core/           Java 17 core (observatory-core-0.1.0.jar, stdlib only)
  dashboard/      offline dashboard + loopback API server
  docs/           audit, architecture, user guide, security, limitations,
                  test plan, troubleshooting, release notes
  examples/       synthetic example sessions + comparison artefacts
  fixtures/       synthetic fixture generators (T01-T36)
  forge/          Forge 1.20.1 mod SOURCE (no JAR in this bundle)
  lab/            benchmark lab, bisect, read-only MCP server
  schemas/        event schema + OpenAPI contract
  scenarios/      benchmark scenario manifests (B01-B18)
  watchdog/       external watchdog (PID + start-time tracking)
  LICENSE, README.md, FINAL_REPORT.md

How to run (each piece is local/offline, loopback only):
  python3 cli/observatory.py doctor
  python3 cli/observatory.py report examples/session-synthetic-incidents.jsonl
  OBSERVATORY_SESSIONS_DIR=./examples python3 dashboard/api_server.py
  ./scripts/serve-dashboard.sh        (dashboard on 127.0.0.1:8080)
  python3 lab/mcp_server.py           (read-only MCP server over stdio)
  bash scripts/release-smoke.sh       (full release smoke suite)
  bash scripts/test-core.sh           (core tests; needs JDK 17)

What needs a real game (NOT in this bundle):
  The Forge mod JAR — build it on Windows with JDK 17 + internet:
  ./gradlew :forge:build   (see docs/RELEASE.md for the full steps)
  A real modpack, real sessions, a GPU, and a browser for real E2E.

Version: $VERSION. Licence: MIT (see LICENSE). No telemetry, no uploads.
EOF

# --- SHA256SUMS + manifest --------------------------------------------------
python3 - "$SRC_STAGE" "$BUNDLE_STAGE" "$VERSION" "$JAR_SHA" "$OVERSIZE" <<'PY'
import hashlib, json, os, subprocess, sys
from datetime import datetime, timezone

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()

def write_sums(stage):
    lines, total, count = [], 0, 0
    for dirpath, dirnames, filenames in os.walk(stage):
        dirnames.sort()
        for fn in sorted(filenames):
            if fn in ("SHA256SUMS", "manifest.json"):
                continue
            p = os.path.join(dirpath, fn)
            rel = os.path.relpath(p, stage)
            lines.append(f"{sha256(p)}  {rel}")
            total += os.path.getsize(p)
            count += 1
    with open(os.path.join(stage, "SHA256SUMS"), "w") as f:
        f.write("\n".join(lines) + "\n")
    return count, total

def git_status(root):
    head = None
    r = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"],
                       capture_output=True, text=True)
    if r.returncode == 0:
        head = r.stdout.strip()
    dirty = subprocess.run(["git", "-C", root, "status", "--porcelain"],
                           capture_output=True, text=True).stdout.strip()
    return head, dirty

src_stage, bundle_stage, version, jar_sha, oversize = sys.argv[1:6]
# src_stage is <root>/dist/stage-source/<name>; repo root is three levels up.
root = os.path.abspath(os.path.join(src_stage, "..", "..", ".."))
head, dirty = git_status(root)
epoch = os.environ.get("SOURCE_DATE_EPOCH", "")
# With SOURCE_DATE_EPOCH set, the build date derives from the epoch so the
# manifest (and therefore the archive) is deterministic. Without it, the
# manifest records the wall-clock build time and the archive is not
# claimed byte-reproducible.
if epoch:
    now = datetime.fromtimestamp(int(epoch), tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
else:
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

def versions():
    out = {}
    for cmd in (["java", "-version"], ["python3", "--version"], ["node", "--version"]):
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=10)
            out[cmd[0]] = (r.stdout + r.stderr).strip().splitlines()[0] if (r.stdout + r.stderr).strip() else "not found"
        except Exception:
            out[cmd[0]] = "not found"
    try:
        out["javac"] = subprocess.run(["javac", "-version"], capture_output=True,
                                      text=True, timeout=10).stderr.strip()
    except Exception:
        out["javac"] = "not found"
    return out

def manifest(stage, kind, jar):
    count, total = write_sums(stage)
    m = {
        "name": "modpack-observatory",
        "version": version,
        "kind": kind,
        "build_date_utc": now,
        "source_date_epoch": epoch if epoch else None,
        "byte_reproducible": bool(epoch),
        "git": {
            "head": head if head else None,
            "status": "uncommitted — no commits yet" if not head else ("clean" if not dirty else "dirty"),
            "uncommitted_files": len(dirty.splitlines()) if dirty else 0,
        },
        "tool_versions": versions(),
        "core_jar_sha256": jar if jar != "null" else None,
        "files": count,
        "total_bytes": total,
        "excluded_lab_runs_over_200k": int(oversize),
        "excluded": [".git", "dist", ".gradle", "build", "core/build", "forge/build",
                     "*.class", "__pycache__", "*.pyc", "*.log", "*.hprof", "*.jfr",
                     "sessions", "diagnostics", "fixtures/out-*",
                     "examples/benchmarks (generated soak data)",
                     "examples/lab-runs files over 200 KB"],
        "not_included": ["Forge mod JAR (build on Windows: ./gradlew :forge:build)",
                         "real modpack", "real sessions", "heap dumps"],
    }
    with open(os.path.join(stage, "manifest.json"), "w") as f:
        json.dump(m, f, indent=2, sort_keys=True)
        f.write("\n")
    return count, total

sc, st = manifest(src_stage, "source", None)
bc, bt = manifest(bundle_stage, "bundle", jar_sha if jar_sha != "null" else None)
print(f"source: {sc} files, {st} bytes")
print(f"bundle: {bc} files, {bt} bytes")
PY

# --- Archives (deterministic when SOURCE_DATE_EPOCH is set) ------------------
EPOCH="${SOURCE_DATE_EPOCH:-}"
MTIME="${EPOCH:-$(date +%s)}"
for kind in source bundle; do
  stage_dir="$DIST/stage-$kind"
  archive="$DIST/modpack-observatory-${VERSION}-${kind}.tar.gz"
  tar --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$MTIME" \
      -cf - -C "$stage_dir" "$NAME" | gzip -n > "$archive"
  echo "$kind archive: $archive"
  echo "$kind SHA-256: $(sha256sum "$archive" | cut -d' ' -f1)"
  echo "$kind size: $(du -h "$archive" | cut -f1) ($(stat -c%s "$archive") bytes)"
done

echo
echo "Excluded from the release (see manifest.json \"excluded\"):"
echo "  .git, dist, .gradle, build, core/build, forge/build, *.class,"
echo "  __pycache__, *.pyc, *.log, *.hprof, *.jfr, sessions, diagnostics,"
echo "  fixtures/out-* (generated, regenerable), examples/benchmarks"
echo "  (generated soak data), lab-runs files > 200 KB ($OVERSIZE excluded)."
echo "NOT in the release: Forge mod JAR, real modpack, real sessions, heap dumps."
echo "Done. dist/ contents:"
ls -la "$DIST"
