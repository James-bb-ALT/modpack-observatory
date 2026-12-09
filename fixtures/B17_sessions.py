#!/usr/bin/env python3
"""B17 lab sessions — crash/freeze/OOM synthetic pair for scenario B17.

Baseline: cold start with crash + OOM + freeze + deadlock + all M6
faults. Candidate: same faults, warm start (cached phases ~70%
faster). Both are synthetic; the runner checks incident capture,
confidence grading and the cold/warm startup comparison.
Usage: python3 fixtures/B17_sessions.py"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

FAULTS = dict(network_burst=True, slow_io=True, mixin_overlap=True,
              mixin_conflict=True, event_hot=True, log_spam=True,
              crash=True, oom=True, freeze=True, deadlock=True,
              lock_contention=True)

if __name__ == "__main__":
    base = Path(__file__).parent / "out-b17-baseline.jsonl"
    cand = Path(__file__).parent / "out-b17-candidate.jsonl"
    evs = make_m6_session(fixture_id="B17", seed=47, cold=True, **FAULTS)
    write_session(evs, base)
    print(f"B17 baseline: wrote {len(evs)} synthetic events to {base}")
    evs = make_m6_session(fixture_id="B17", seed=47, cold=False, **FAULTS)
    write_session(evs, cand)
    print(f"B17 candidate: wrote {len(evs)} synthetic events to {cand}")
