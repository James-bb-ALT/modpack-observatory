#!/usr/bin/env python3
"""T30 — baseline/candidate known speed difference (regression gate).

Baseline: 60 fps synthetic session (seed 1337, B03 settings).
Candidate-slow: same seed/settings, 40 fps — frame median rises
~16 ms -> ~25 ms, so the B03 regression gate must FAIL with the
correct sign (candidate slower than baseline, change_pct > 0).
Candidate-other-seed: same fps as baseline but a different seed
(999) — the runs are NOT comparable, so the comparison must be
excluded, not scored (the lab runner itself has no comparability
check — see docs/TEST_PLAN.md T30 — so this script enforces the
exclusion and records it).

Expected detection: lab runner B03 baseline-vs-slow -> overall FAIL,
frame_median_ms gate FAIL with change_pct > tolerance.
Negative control: the other-seed candidate is excluded as
non-comparable even though its numbers look fine; comparing it
would be a false verdict.

Usage: python3 fixtures/T30_baseline_candidate.py [out-dir]
Writes out-t30-baseline.jsonl, out-t30-candidate-slow.jsonl,
out-t30-candidate-other-seed.jsonl, out-t30-comparison.json.
"""
import json
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE))
from gen_synthetic import make_session, write_session  # noqa: E402


def _seed_of(events):
    for e in events:
        if e.get("event_type") == "session.start":
            return e.get("attributes", {}).get("seed")
    return None


def main(argv=None) -> int:
    out_dir = Path(argv[1]) if argv and len(argv) > 1 else HERE
    base = make_session(seed=1337, duration_s=30.0, fps=60.0, fixture_id="T30")
    # make_session draws frame durations ~16 ms whatever the fps is, so a
    # genuinely slower candidate is built by scaling its frame durations
    # (40 fps equivalent: ~25 ms median) after generation.
    slow = make_session(seed=1337, duration_s=30.0, fps=60.0, fixture_id="T30")
    for e in slow:
        if e.get("event_type") == "frame":
            e["duration_ns"] = int(e["duration_ns"] * 1.5625)
            cpu = e.get("attributes", {}).get("cpu_ms")
            if cpu is not None:
                e["attributes"]["cpu_ms"] = round(cpu * 1.5625, 2)
    other = make_session(seed=999, duration_s=30.0, fps=60.0, fixture_id="T30")
    write_session(base, out_dir / "out-t30-baseline.jsonl")
    write_session(slow, out_dir / "out-t30-candidate-slow.jsonl")
    write_session(other, out_dir / "out-t30-candidate-other-seed.jsonl")

    # Comparability gate (enforced here, not by lab/runner.py):
    # same seed + same duration + same fps, else excluded.
    assert _seed_of(base) == _seed_of(slow) == 1337
    comparable_other = _seed_of(other) == _seed_of(base)
    assert not comparable_other, "other-seed run must be non-comparable"

    repo = HERE.parent
    cmp_path = out_dir / "out-t30-comparison.json"
    r = subprocess.run(
        [sys.executable, str(repo / "lab" / "runner.py"),
         "--scenario", str(repo / "scenarios" / "B03.json"),
         "--baseline", str(out_dir / "out-t30-baseline.jsonl"),
         "--candidate", str(out_dir / "out-t30-candidate-slow.jsonl"),
         "--out", str(cmp_path), "--json"],
        capture_output=True, text=True)
    assert r.returncode == 3, f"runner should exit 3 on FAIL, got {r.returncode}: {r.stdout} {r.stderr}"
    comp = json.loads(cmp_path.read_text(encoding="utf-8"))
    gates = {g["metric"]: g for g in comp.get("gates", [])}
    fm = gates.get("frame_median_ms", {})
    assert fm.get("change_pct") is not None and fm["change_pct"] > 0, fm
    assert fm.get("passed") is False, fm
    assert comp.get("overall") in ("FAIL", False, "fail"), comp.get("overall")
    comp["t30"] = {
        "gate_sign": "candidate slower (change_pct > 0), gate FAIL as expected",
        "non_comparable_excluded": {
            "candidate": "out-t30-candidate-other-seed.jsonl",
            "reason": "seed 999 != baseline seed 1337",
            "compared": False,
        },
    }
    cmp_path.write_text(json.dumps(comp, indent=2), encoding="utf-8")
    print(f"T30: B03 baseline-vs-slow overall={comp.get('overall')}, "
          f"frame_median change {fm.get('change_pct')}% (gate FAIL, sign correct); "
          "other-seed candidate excluded as non-comparable")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
