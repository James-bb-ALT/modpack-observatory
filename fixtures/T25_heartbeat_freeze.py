#!/usr/bin/env python3
"""T25 — heartbeat freeze with UI disconnected (watchdog capture).
Expected detection: incident.freeze (45 s heartbeat stall, one frozen
45 s frame), watchdog_state "captured", ui_connected=false,
auto_restart=false; cpu.deadlock with an observed wait cycle
(Render thread <-> Server thread) -> DEADLOCK finding (confirmed
only because the cycle was observed).
Negative control: nothing in the session restarts or kills the game —
no restart/kill event exists; the process recovers and ends normally.
Usage: python3 fixtures/T25_heartbeat_freeze.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t25.jsonl"
    evs = make_m6_session(fixture_id="T25", seed=48, freeze=True, deadlock=True)
    write_session(evs, out)
    print(f"T25: wrote {len(evs)} synthetic events to {out}")
