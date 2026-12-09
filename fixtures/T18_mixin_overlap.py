#!/usr/bin/env python3
"""T18 — two mixins on the same method (overlap observed).
Expected detection: overlap listed for LevelChunk.getBlockState
(@Inject + @Redirect, same priority) — classified "compatible", NOT a
confirmed conflict. A second pair (two @Redirects on
MinecraftServer.tick) IS listed as "investigate", and an @Overwrite
that failed to apply is listed as "apply failure".
Negative control: the compatible pair must never produce a MIXIN_OVERLAP
finding and must never be called a confirmed conflict.
Usage: python3 fixtures/T18_mixin_overlap.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t18.jsonl"
    evs = make_m6_session(fixture_id="T18", seed=42, mixin_overlap=True,
                          mixin_conflict=True)
    write_session(evs, out)
    print(f"T18: wrote {len(evs)} synthetic events to {out}")
