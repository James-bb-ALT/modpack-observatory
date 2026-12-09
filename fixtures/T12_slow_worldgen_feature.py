#!/usr/bin/env python3
"""T12 — slow worldgen feature (registry ID fixture:slow_tree).
Expected detection: WORLDGEN_HOT finding with phase FEATURES + feature
attribution; baseline stage invariant (other stages unchanged).
Usage: python3 fixtures/T12_slow_worldgen_feature.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t12.jsonl"
    evs = make_session(fixture_id="T12", seed=16, fault={
        "kind": "worldgen_feature", "at_s": 10.0, "duration_ms": 120.0,
        "feature": "fixture:slow_tree"})
    write_session(evs, out)
    print(f"T12: wrote {len(evs)} synthetic events to {out}")
