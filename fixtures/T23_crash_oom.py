#!/usr/bin/env python3
"""T23 — deliberate Java exception / isolated OOM / native-log fixture.
Expected detection: incident.crash with a nested cause chain
(RuntimeException caused by NullPointerException) + one suppressed
exception, confidence "probable" (direct chain, crash report present);
incident.oom with PARTIAL evidence only, confidence "suspected"
(heap samples stop, no heap dump, no hs_err — OOM killer NOT asserted).
Negative control: no finding may claim "confirmed" cause, and no
.hprof is included in any bundle by default.
Usage: python3 fixtures/T23_crash_oom.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t23.jsonl"
    evs = make_m6_session(fixture_id="T23", seed=46, crash=True, oom=True)
    write_session(evs, out)
    print(f"T23: wrote {len(evs)} synthetic events to {out}")
