#!/usr/bin/env python3
"""T03 — slow server tick >50 ms.
Expected detection: tick outlier with tick ID and stage; client frame
series stays separate (no FRAME_SPIKE attributed to the tick).
Usage: python3 fixtures/T03_slow_tick.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t03.jsonl"
    evs = make_session(fixture_id="T03", seed=14, fault={
        "kind": "slow_tick", "at_s": 10.0, "duration_ms": 80.0})
    write_session(evs, out)
    print(f"T03: wrote {len(evs)} synthetic events to {out}")
