#!/usr/bin/env python3
"""T08 — bounded cache plateau (vs unbounded-like fixture with hard cap).

Expected detection: NEITHER file fires HEAP_RETENTION — the post-GC
live set plateaus after warmup in both cases (the "unbounded-like"
fixture has a hard cap, so it plateaus too; the difference is only in
the histogram growth of fixture.CacheEntry, which is bounded).
Negative control: a genuine leak would show a post-GC slope
> 5 MB/min (see the memory example session) — T08 stays flat.
Usage: python3 fixtures/T08_bounded_cache.py [out.jsonl] [out-unbounded.jsonl]
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_memory_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t08.jsonl"
    out2 = Path(sys.argv[2]) if len(sys.argv) > 2 else Path(__file__).parent / "out-t08-unbounded.jsonl"
    evs = make_memory_session(fixture_id="T08", seed=42, bounded_cache=True)
    write_session(evs, out)
    evs2 = make_memory_session(fixture_id="T08", seed=43, unbounded_cache=True)
    write_session(evs2, out2)
    print(f"T08: wrote {len(evs)} synthetic events to {out}")
    print(f"T08: wrote {len(evs2)} synthetic events to {out2} (unbounded-like, hard cap)")
