#!/usr/bin/env python3
"""T21 — slow disk read/write on the critical path.
Expected detection: IO_STALL for the 1200 ms region read
(critical_path=true) with the correlated blocked server tick
(1250 ms at the same timestamp).
Negative control: the 900 ms async shader-cache read
(critical_path=false, no blocked thread) must NOT be blamed.
Usage: python3 fixtures/T21_slow_disk_io.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t21.jsonl"
    evs = make_m6_session(fixture_id="T21", seed=44, slow_io=True)
    write_session(evs, out)
    print(f"T21: wrote {len(evs)} synthetic events to {out}")
