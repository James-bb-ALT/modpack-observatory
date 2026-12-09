#!/usr/bin/env python3
"""T10 — GL texture/buffer create/delete + intentionally retained fixture.

Expected detection: 3 GL_RESOURCE_LEAK suspects (gl-program-5,
gl-texture-6, gl-buffer-7) — created, never deleted, still live after
a shader reload. The 5 deleted resources are NOT flagged.
Headless note: GPU duration is NOT measured in this fixture (no
gpu.query events) — only the GL ledger is exercised. Timer-query
coverage is tested by T11.
Usage: python3 fixtures/T10_gl_ledger.py [out.jsonl]
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_memory_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t10.jsonl"
    evs = make_memory_session(fixture_id="T10", seed=45, gl_total=8, gl_orphans=3)
    write_session(evs, out)
    print(f"T10: wrote {len(evs)} synthetic events to {out}")
