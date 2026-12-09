#!/usr/bin/env python3
"""T11 — known GPU workload / timer queries.

Expected detection: real GPU durations from delayed, non-blocking
timer queries (query_age_frames=3, one query per 2nd frame, coverage
~= 0.5), GPU p95 above the 16.67 ms budget while CPU submit stays low
-> GPU_BOTTLENECK (probable). No glFinish-style blocking anywhere.
Negative control: a session with no gpu.query events reports GPU as
"not measured" (see T01) instead of inventing a GPU time.
Usage: python3 fixtures/T11_gpu_queries.py [out.jsonl]
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_memory_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t11.jsonl"
    evs = make_memory_session(fixture_id="T11", seed=46, gpu_queries=True,
                              gpu_mean_ms=19.0)
    write_session(evs, out)
    print(f"T11: wrote {len(evs)} synthetic events to {out}")
