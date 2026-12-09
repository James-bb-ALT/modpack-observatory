#!/usr/bin/env python3
"""T02 — 80 ms CPU busy-work vs 80 ms sleep (two sessions).
Expected detection: similar wall time (~80 ms) but distinct CPU time;
attribution must separate busy-work (high CPU) from sleep (low CPU).
Usage: python3 fixtures/T02_cpu_busy_vs_sleep.py [out-dir]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_session, write_session

if __name__ == "__main__":
    outdir = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent
    # Busy session: frame CPU time ~= wall time. Sleep session: CPU << wall.
    busy = make_session(fixture_id="T02-busy", seed=12, fault={
        "kind": "render_delay", "at_s": 10.0, "duration_ms": 80.0})
    for ev in busy:
        if ev["event_type"] == "frame" and ev.get("duration_ns", 0) > 50_000_000:
            ev["attributes"]["cpu_ms"] = round(ev["duration_ns"] / 1e6 * 0.98, 2)
            ev["attributes"]["busy"] = True
    sleep = make_session(fixture_id="T02-sleep", seed=13, fault={
        "kind": "render_delay", "at_s": 10.0, "duration_ms": 80.0})
    for ev in sleep:
        if ev["event_type"] == "frame" and ev.get("duration_ns", 0) > 50_000_000:
            ev["attributes"]["cpu_ms"] = 1.5
            ev["attributes"]["busy"] = False
    write_session(busy, outdir / "out-t02-busy.jsonl")
    write_session(sleep, outdir / "out-t02-sleep.jsonl")
    print("T02: wrote out-t02-busy.jsonl and out-t02-sleep.jsonl (synthetic)")
