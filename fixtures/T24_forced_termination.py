#!/usr/bin/env python3
"""T24 — external forced termination of a disposable JVM.
Expected detection: durable trace recovered (frames/ticks up to 48 s),
session.end exit "abnormal", reason "unknown", last 2 s gap flagged
explicitly. NO incident event claims a cause.
Negative control: no CRASH_CAUSE finding may be derived from this
session — "unknown" stays unknown.
Usage: python3 fixtures/T24_forced_termination.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t24.jsonl"
    evs = make_m6_session(fixture_id="T24", seed=47, terminated=True)
    write_session(evs, out)
    print(f"T24: wrote {len(evs)} synthetic events to {out}")
