#!/usr/bin/env python3
"""T01 — 80 ms render-thread delay (sleep, not CPU busy).
Expected detection: FRAME_SPIKE finding on the Render thread, one frame
~80 ms; CPU time for that frame stays low (sleep, not busy-work).
Negative control: baseline session without the fault has no FRAME_SPIKE.
Usage: python3 fixtures/T01_render_delay.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t01.jsonl"
    evs = make_session(fixture_id="T01", seed=11, fault={
        "kind": "render_delay", "at_s": 10.0, "duration_ms": 80.0,
        "thread": "Render thread"})
    write_session(evs, out)
    print(f"T01: wrote {len(evs)} synthetic events to {out}")
