#!/usr/bin/env python3
"""T09 — direct buffer allocation/release.

Expected detection: native/direct memory rises ~400 MB while buffers
are held (10–40 s) and returns to baseline after release — NO
NATIVE_GROWTH finding (first->last growth ~0%), no leak suspect.
Negative control: a buffer leak would keep native_mb elevated to the
end of the session.
Usage: python3 fixtures/T09_direct_buffer.py [out.jsonl]
"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_memory_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t09.jsonl"
    evs = make_memory_session(fixture_id="T09", seed=44, direct_buffers=True)
    write_session(evs, out)
    print(f"T09: wrote {len(evs)} synthetic events to {out}")
