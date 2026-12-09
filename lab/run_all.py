#!/usr/bin/env python3
"""Run every benchmark scenario (B01–B18) against its synthetic lab pair.

Validates each manifest against lab/manifest-schema.json (jsonschema,
stdlib fallback: required-field + invariant-kind check), runs
lab/runner.py on the pair, writes one comparison artefact per scenario
to examples/lab-runs/BXX.json, prints a per-scenario table and exits
non-zero if any scenario FAILs. "not measured" invariants never fail a
run — they are reported as such.

Pairs live in fixtures/out-lab-bXX-{base,cand}.jsonl (built by
fixtures/build_lab_sessions.py); B17 reuses fixtures/out-b17-*.jsonl.

Usage: python3 lab/run_all.py [--scenarios B03,B05] [--out-dir DIR]
       python3 lab/run_all.py --build   # rebuild lab pairs first
"""
from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
# lab/bisect.py shadows the stdlib `bisect` module: drop lab/ from
# sys.path (the script directory) before importing anything that pulls
# in `statistics` (see runner.py for the same guard).
sys.path = [p for p in sys.path
            if Path(p).resolve() != Path(__file__).resolve().parent] if sys.path else sys.path
sys.path.insert(0, str(REPO_ROOT / "cli"))
import observatory as cli  # noqa: E402
# Load lab/runner.py by path: lab/bisect.py shadows the stdlib `bisect`
# module, so lab/ must never be on sys.path when `statistics` is imported.
import importlib.util as _ilu
_spec = _ilu.spec_from_file_location("obs_lab_runner", REPO_ROOT / "lab" / "runner.py")
runner = _ilu.module_from_spec(_spec)
_spec.loader.exec_module(runner)

try:
    import jsonschema  # type: ignore
    HAS_JSONSCHEMA = True
except ImportError:
    HAS_JSONSCHEMA = False

SCHEMA = json.loads((REPO_ROOT / "lab" / "manifest-schema.json").read_text())
KNOWN_KINDS = set(SCHEMA["properties"]["invariants"]["items"]
                  ["properties"]["kind"]["enum"])
REQUIRED = SCHEMA["required"]

PAIRS = {
    "B17": (REPO_ROOT / "fixtures" / "out-b17-baseline.jsonl",
            REPO_ROOT / "fixtures" / "out-b17-candidate.jsonl"),
}
for n in range(1, 19):
    sc = f"B{n:02d}"
    if sc == "B17":
        continue
    PAIRS[sc] = (REPO_ROOT / "fixtures" / f"out-lab-{sc.lower()}-base.jsonl",
                 REPO_ROOT / "fixtures" / f"out-lab-{sc.lower()}-cand.jsonl")


def validate_manifest(path: Path) -> list[str]:
    data = json.loads(path.read_text(encoding="utf-8"))
    errors = []
    if HAS_JSONSCHEMA:
        for err in sorted(jsonschema.Draft7Validator(SCHEMA).iter_errors(data),
                          key=lambda e: list(e.path)):
            errors.append(f"{'/'.join(str(p) for p in err.path)}: {err.message}")
    else:
        for k in REQUIRED:
            if k not in data:
                errors.append(f"missing required field: {k}")
        for inv in data.get("invariants", []):
            if inv.get("kind") not in KNOWN_KINDS:
                errors.append(f"unknown invariant kind: {inv.get('kind')}")
    return errors


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="lab-run-all",
                                 description="Run all benchmark scenarios on synthetic lab pairs.")
    ap.add_argument("--scenarios", default=None,
                    help="comma-separated subset, e.g. B03,B05 (default: all B01-B18)")
    ap.add_argument("--out-dir", default=str(REPO_ROOT / "examples" / "lab-runs"),
                    help="comparison artefacts directory")
    ap.add_argument("--build", action="store_true",
                    help="rebuild lab session pairs first")
    args = ap.parse_args(argv)

    if args.build:
        r = subprocess.run([sys.executable, str(REPO_ROOT / "fixtures" / "build_lab_sessions.py")],
                           capture_output=True, text=True)
        print(r.stdout, end="")
        if r.returncode != 0:
            print(r.stderr, file=sys.stderr)
            return r.returncode
        r = subprocess.run([sys.executable, str(REPO_ROOT / "fixtures" / "B17_sessions.py")],
                           capture_output=True, text=True)
        print(r.stdout, end="")
        if r.returncode != 0:
            print(r.stderr, file=sys.stderr)
            return r.returncode

    wanted = None
    if args.scenarios:
        wanted = {s.strip().upper() for s in args.scenarios.split(",") if s.strip()}
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    rows = []
    failures = []
    for sc in sorted(PAIRS):
        if wanted and sc not in wanted:
            continue
        manifest_path = REPO_ROOT / "scenarios" / f"{sc}.json"
        if not manifest_path.exists():
            rows.append((sc, "MISSING", "no manifest", None))
            failures.append(sc)
            continue
        errors = validate_manifest(manifest_path)
        if errors:
            rows.append((sc, "INVALID", "; ".join(errors), None))
            failures.append(sc)
            continue
        base, cand = PAIRS[sc]
        if not base.exists() or not cand.exists():
            rows.append((sc, "MISSING", f"lab pair not built: {base.name}", None))
            failures.append(sc)
            continue
        out = out_dir / f"{sc}.json"
        rc = runner.main(["--scenario", str(manifest_path),
                          "--baseline", str(base), "--candidate", str(cand),
                          "--out", str(out), "--json"])
        # runner.main returns 0 on PASS (even with unmeasured notes), 3 on FAIL.
        try:
            report = json.loads(out.read_text(encoding="utf-8"))
            overall = report.get("overall", "?")
        except (OSError, json.JSONDecodeError):
            overall, report = "NO ARTEFACT", None
        failed_gates = [g["metric"] for g in (report or {}).get("gates", [])
                        if g.get("passed") is False]
        failed_inv = [i["invariant"] for i in (report or {}).get("invariants", [])
                      if i.get("passed") is False]
        unmeasured = [i["invariant"] for i in (report or {}).get("invariants", [])
                      if i.get("passed") is None]
        detail = ""
        if failed_gates:
            detail += f"gates FAIL: {', '.join(failed_gates)}; "
        if failed_inv:
            detail += f"invariants FAIL: {', '.join(failed_inv)}; "
        if unmeasured:
            detail += f"not measured: {', '.join(unmeasured)}"
        status = "PASS" if rc == 0 and overall.startswith("PASS") else "FAIL"
        if status == "FAIL":
            failures.append(sc)
        rows.append((sc, status, detail.strip() or "all gates + invariants pass",
                     str(out)))

    print(f"{'scenario':<10}{'result':<8}detail")
    for sc, status, detail, _ in rows:
        print(f"{sc:<10}{status:<8}{detail}")
    print(f"\n{len(rows) - len(failures)}/{len(rows)} scenarios PASS"
          + (f"; FAIL: {', '.join(failures)}" if failures else ""))
    return 0 if not failures else 3


if __name__ == "__main__":
    raise SystemExit(main())
