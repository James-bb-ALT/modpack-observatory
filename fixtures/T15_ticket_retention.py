#!/usr/bin/env python3
"""T15 — intentional chunk-ticket retention.
Expected detection: CHUNK_TICKET_LEAK suspect for ticket
`tick-retained-1` (modded, age 900 s, still active).
Negative controls: the spawn ticket (`tick-spawn-1`, same age, protected
type) must NOT be flagged; the 30 s-old active ticket and the expired
ticket must NOT be flagged.
Usage: python3 fixtures/T15_ticket_retention.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_worldgen_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t15.jsonl"
    evs = make_worldgen_session(fixture_id="T15", seed=22, ticket_retention=True)
    write_session(evs, out)
    print(f"T15: wrote {len(evs)} synthetic events to {out}")
