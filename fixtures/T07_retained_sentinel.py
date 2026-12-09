#!/usr/bin/env python3
"""T07 — retain a released world/chunk sentinel.

Expected detection: one HEAP_RETENTION leak suspect for the retained
chunk sentinel (weak ref alive 5 GC cycles after a world unload +
grace period, confidence "suspected" — never confirmed without a heap
path to a GC root).
Negative control: a second sentinel released on the same unload emits
a lifecycle event with released=true and NO leak-suspect event.
Usage: python3 fixtures/T07_retained_sentinel.py [out.jsonl]
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_memory_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t07.jsonl"
    evs = make_memory_session(fixture_id="T07", seed=41,
                              retained_sentinel=True, released_sentinel=True,
                              retained_import=True)
    write_session(evs, out)
    print(f"T07: wrote {len(evs)} synthetic events to {out}")
