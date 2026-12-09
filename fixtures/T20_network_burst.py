#!/usr/bin/env python3
"""T20 — known network packet burst (payload-free).
Expected detection: NETWORK_SPAM for channel fixture:spam
(minecraft:custom_payload, 200 packets/s, 100 kB/s) while the player
is idle; correct channel and rate, and NO payload anywhere in the
output — the smoke test asserts no "payload" value, chat text,
credential or address appears in the report.
Negative control: login-phase handshake traffic (5 s window) and the
normal play channels (30/s, 20/s) must NOT be flagged.
Usage: python3 fixtures/T20_network_burst.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t20.jsonl"
    evs = make_m6_session(fixture_id="T20", seed=43, network_burst=True)
    write_session(evs, out)
    print(f"T20: wrote {len(evs)} synthetic events to {out}")
