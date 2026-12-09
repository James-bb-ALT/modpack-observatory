#!/usr/bin/env python3
"""T06 — bounded allocation burst.
Expected detection: ALLOCATION_CHURN finding (alloc rate spike + GC
pressure) and NO persistent HEAP_RETENTION finding (heap returns to
baseline after the burst — bounded, not a leak).
Usage: python3 fixtures/T06_alloc_burst.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t06.jsonl"
    evs = make_session(fixture_id="T06", seed=15, fault={
        "kind": "alloc_burst", "at_s": 10.0, "alloc_mb_s": 800.0})
    write_session(evs, out)
    print(f"T06: wrote {len(evs)} synthetic events to {out}")
