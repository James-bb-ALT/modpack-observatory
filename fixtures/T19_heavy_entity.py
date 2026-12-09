#!/usr/bin/env python3
"""T19 — heavy entity / block entity (aggregate vs per-instance).
Expected detection: ENTITY_HOT for both, with the distinction made
explicit — `minecraft:zombie` is aggregate-hot (120 x 0.8 ms = 96 ms)
while `minecraft:villager` is per-instance-hot (3 x 15 ms = 45 ms), and
`fixture:heavy_machine` is a single block entity at 18 ms/instance.
Negative control: `minecraft:furnace` (40 x 0.5 ms) must NOT be flagged.
Usage: python3 fixtures/T19_heavy_entity.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_worldgen_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t19.jsonl"
    evs = make_worldgen_session(fixture_id="T19", seed=24, heavy_entity=True, lod=True)
    write_session(evs, out)
    print(f"T19: wrote {len(evs)} synthetic events to {out}")
