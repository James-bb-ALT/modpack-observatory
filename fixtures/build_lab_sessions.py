#!/usr/bin/env python3
"""Build the synthetic baseline/candidate session pairs for lab/run_all.py.

Every pair is deterministic (fixed seeds, fixed session ids) so two
runs of the same scenario produce identical gate verdicts (see T29).
All output is labelled synthetic. Pairs:

- B01 cold vs warm M6 session (startup phases, no faults)
- B02/B03/B09/B18 plain sessions, same seed (identical workload)
- B04/B05/B06/B07/B11 clean worldgen sessions, same seed
- B08 worldgen session with heavy block-entity samples
- B10 DH off (clean worldgen) vs DH on (lod=True, 4 LOD chunks)
- B12 clean memory session; B13/B14 3 unload cycles; B15 2 unload cycles
- B16 clean M6 session (baseline packet channels, login separate)
- B17 reuses fixtures/out-b17-{baseline,candidate}.jsonl (built by
  fixtures/B17_sessions.py) — not rebuilt here.

Usage: python3 fixtures/build_lab_sessions.py [out-dir]
Default out-dir: fixtures/ (files out-lab-bXX-{base,cand}.jsonl)
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import (make_session, make_worldgen_session,
                           make_memory_session, make_m6_session,
                           write_session)

OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent

PAIRS = {}


def pair(scenario, base_evs, cand_evs):
    b = OUT / f"out-lab-{scenario.lower()}-base.jsonl"
    c = OUT / f"out-lab-{scenario.lower()}-cand.jsonl"
    write_session(base_evs, b)
    write_session(cand_evs, c)
    PAIRS[scenario] = (str(b), str(c))
    print(f"{scenario}: baseline {len(base_evs)} events, candidate {len(cand_evs)} events")


def main():
    # B01 — cold vs warm startup (M6, no faults)
    pair("B01",
         make_m6_session(session_id="lab-b01-base", seed=41, cold=True, fixture_id="B01"),
         make_m6_session(session_id="lab-b01-cand", seed=41, cold=False, fixture_id="B01"))
    # B02/B03/B09/B18 — identical plain sessions
    for sc in ("B02", "B03", "B09", "B18"):
        pair(sc,
             make_session(session_id=f"lab-{sc.lower()}-base", seed=1337, fixture_id=sc),
             make_session(session_id=f"lab-{sc.lower()}-cand", seed=1337, fixture_id=sc))
    # B04/B05/B06/B07/B11 — identical clean worldgen sessions
    for sc in ("B04", "B05", "B06", "B07", "B11"):
        pair(sc,
             make_worldgen_session(session_id=f"lab-{sc.lower()}-base", seed=21, fixture_id=sc),
             make_worldgen_session(session_id=f"lab-{sc.lower()}-cand", seed=21, fixture_id=sc))
    # B08 — worldgen with heavy block-entity samples
    pair("B08",
         make_worldgen_session(session_id="lab-b08-base", seed=21, fixture_id="B08",
                               heavy_entity=True),
         make_worldgen_session(session_id="lab-b08-cand", seed=21, fixture_id="B08",
                               heavy_entity=True))
    # B10 — DH off (clean) vs DH on (LOD steps + 4 LOD chunks)
    pair("B10",
         make_worldgen_session(session_id="lab-b10-base", seed=21, fixture_id="B10"),
         make_worldgen_session(session_id="lab-b10-cand", seed=21, fixture_id="B10",
                               lod=True, lod_chunks=4))
    # B12 — clean memory session
    pair("B12",
         make_memory_session(session_id="lab-b12-base", seed=31, fixture_id="B12"),
         make_memory_session(session_id="lab-b12-cand", seed=31, fixture_id="B12"))
    # B13/B14 — 3 unload cycles, all sentinels released
    for sc in ("B13", "B14"):
        pair(sc,
             make_memory_session(session_id=f"lab-{sc.lower()}-base", seed=31, fixture_id=sc,
                                 unload_cycles=3),
             make_memory_session(session_id=f"lab-{sc.lower()}-cand", seed=31, fixture_id=sc,
                                 unload_cycles=3))
    # B15 — 2 unload cycles, no GL orphans
    pair("B15",
         make_memory_session(session_id="lab-b15-base", seed=31, fixture_id="B15",
                             unload_cycles=2),
         make_memory_session(session_id="lab-b15-cand", seed=31, fixture_id="B15",
                             unload_cycles=2))
    # B16 — clean M6 session (baseline packet channels, login separate)
    pair("B16",
         make_m6_session(session_id="lab-b16-base", seed=41, fixture_id="B16"),
         make_m6_session(session_id="lab-b16-cand", seed=41, fixture_id="B16"))
    print(f"built {len(PAIRS)} pairs in {OUT}")


if __name__ == "__main__":
    main()
