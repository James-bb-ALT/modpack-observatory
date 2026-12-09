#!/usr/bin/env python3
"""T13 — duplicate task/feature request (same task executed twice).
Expected detection: DUPLICATE_WORLDGEN finding for task-dup-1 executed
twice with the same (dimension, chunk, stage) identity.
Negative control: coalesced/cancelled requests (status != executed)
must NOT be flagged.
Usage: python3 fixtures/T13_duplicate_task.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t13.jsonl"
    evs = make_session(fixture_id="T13", seed=17, fault={
        "kind": "duplicate_task", "at_s": 10.0})
    write_session(evs, out)
    print(f"T13: wrote {len(evs)} synthetic events to {out}")
