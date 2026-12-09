#!/usr/bin/env python3
"""T28 — repeated world/resource unloads with the observatory only.

Expected detection: NO leak suspects and NO HEAP_RETENTION — the
profiler's own memory stabilises across 5 unload cycles (post-GC live
set flat, lifecycle events all released=true). This is the
profiler-does-not-leak control (prompt §8.2 T28).
Negative control: T07 in the same generator family DOES produce a
leak suspect when a sentinel is retained.
Usage: python3 fixtures/T28_repeated_unloads.py [out.jsonl]
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_memory_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t28.jsonl"
    evs = make_memory_session(fixture_id="T28", seed=47, unload_cycles=5)
    write_session(evs, out)
    print(f"T28: wrote {len(evs)} synthetic events to {out}")
