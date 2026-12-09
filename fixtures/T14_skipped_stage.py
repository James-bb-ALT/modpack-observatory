#!/usr/bin/env python3
"""T14 — skipped expected generation stage (completeness failure).
Writes three sessions:
  out-t14-baseline.jsonl  — all chunks complete (all stages, all features)
  out-t14-candidate.jsonl — 12/64 chunks missing FEATURES (policy FULL)
  out-t14-lod.jsonl       — same omission, but declared as an LOD
                            approximation (policy LOD_APPROXIMATION)
Expected detection: `observatory worldgen --session candidate
--baseline baseline` FAILs completeness (12 chunks missing FEATURES);
the LOD control with --policy lod PASSES (omission declared).
Usage: python3 fixtures/T14_skipped_stage.py"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_worldgen_session, write_session

HERE = Path(__file__).parent

if __name__ == "__main__":
    base = make_worldgen_session(fixture_id="T14-baseline", seed=21, policy="FULL")
    cand = make_worldgen_session(fixture_id="T14", seed=21, policy="FULL",
                                 skipped_stage="FEATURES", skipped_chunks=12)
    lod = make_worldgen_session(fixture_id="T14-lod", seed=21,
                                policy="LOD_APPROXIMATION",
                                skipped_stage="FEATURES", skipped_chunks=12)
    for name, evs in (("out-t14-baseline.jsonl", base),
                      ("out-t14-candidate.jsonl", cand),
                      ("out-t14-lod.jsonl", lod)):
        write_session(evs, HERE / name)
        print(f"T14: wrote {len(evs)} synthetic events to {HERE / name}")
