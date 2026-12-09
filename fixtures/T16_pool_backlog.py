#!/usr/bin/env python3
"""T16 — worker pool backlog (worldgen queue saturation).
Expected detection: POOL_SATURATION — queue depth grows 4 -> 49 while all
8/8 workers are active and throughput falls 6.0 -> 3.3 chunks/s.
Negative control: a session with a flat, shallow queue and idle workers
must NOT fire POOL_SATURATION (see the T12 baseline queue, which has no
worldgen.queue events at all — absence is reported, not a backlog).
Usage: python3 fixtures/T16_pool_backlog.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_worldgen_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t16.jsonl"
    evs = make_worldgen_session(fixture_id="T16", seed=23, pool_backlog=True)
    write_session(evs, out)
    print(f"T16: wrote {len(evs)} synthetic events to {out}")
