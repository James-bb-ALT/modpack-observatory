#!/usr/bin/env python3
"""T34 — comparison artefact: baseline vs candidate with a real regression.

Baseline: plain synthetic session (seed 1337). Candidate: the same
session with every frame duration scaled x1.25 and every tick x1.20
(a genuine ~25% frametime regression). The B03 lab run must FAIL on
the frametime gate and the comparison artefact must record the
regression (change_pct > tolerance, verdict FAIL).

Negative control: baseline vs an identical copy must PASS — the gate
must not fire on identical runs (see T29).

Usage: python3 fixtures/T34_comparison_regression.py [out.json]
Writes out-t34.json to fixtures/ by default.
"""
import json
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
import importlib.util

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path = [p for p in sys.path if Path(p).resolve() != REPO_ROOT / "lab"] if sys.path else sys.path
sys.path.insert(0, str(REPO_ROOT / "cli"))
from gen_synthetic import make_session, write_session
_spec = importlib.util.spec_from_file_location("obs_lab_runner", REPO_ROOT / "lab" / "runner.py")
runner = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(runner)


def scale_events(events, frame_factor=1.25, tick_factor=1.20):
    out = []
    for ev in events:
        ev = dict(ev)
        if ev.get("event_type") == "frame" and ev.get("duration_ns"):
            ev["duration_ns"] = int(ev["duration_ns"] * frame_factor)
            attrs = dict(ev.get("attributes") or {})
            if "cpu_ms" in attrs:
                attrs["cpu_ms"] = round(attrs["cpu_ms"] * frame_factor, 2)
            ev["attributes"] = attrs
        if ev.get("event_type") == "tick" and ev.get("duration_ns"):
            ev["duration_ns"] = int(ev["duration_ns"] * tick_factor)
        out.append(ev)
    return out


if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t34.json"
    d = Path(__file__).parent
    base_evs = make_session(session_id="t30-base", seed=1337, fixture_id="T34")
    reg_evs = scale_events(make_session(session_id="t30-cand", seed=1337, fixture_id="T34"))
    base = d / "out-t34-base.jsonl"
    cand = d / "out-t34-cand.jsonl"
    write_session(base_evs, base)
    write_session(reg_evs, cand)
    report = d / "out-t34-report.json"
    rc = runner.main(["--scenario", str(REPO_ROOT / "scenarios" / "B03.json"),
                      "--baseline", str(base), "--candidate", str(cand),
                      "--out", str(report), "--json"])
    rep = json.loads(report.read_text(encoding="utf-8"))
    frame_gate = next(g for g in rep["gates"] if g["metric"] == "frame_median_ms")
    regression_detected = (rc == 3 and rep["overall"].startswith("FAIL")
                           and frame_gate["passed"] is False
                           and (frame_gate["change_pct"] or 0) > 5.0)
    # Negative control: identical copy must PASS.
    ctrl = d / "out-t34-control.jsonl"
    write_session(base_evs, ctrl)
    ctrl_report = d / "out-t34-control-report.json"
    rc_ctrl = runner.main(["--scenario", str(REPO_ROOT / "scenarios" / "B03.json"),
                           "--baseline", str(base), "--candidate", str(ctrl),
                           "--out", str(ctrl_report), "--json"])
    control_pass = rc_ctrl == 0
    result = {"fixture": "T34", "synthetic": True,
              "frame_median_change_pct": frame_gate["change_pct"],
              "frame_gate_passed": frame_gate["passed"],
              "overall": rep["overall"],
              "regression_detected": regression_detected,
              "control_identical_pair_passes": control_pass,
              "artefact": str(report),
              "verdict": "PASS" if regression_detected and control_pass else "FAIL"}
    out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if result["verdict"] == "PASS" else 3)
