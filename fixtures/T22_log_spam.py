#!/usr/bin/env python3
"""T22 — repeated log/exception (dedupe, rate, nested cause, redaction).
Expected detection: LOG_SPAM for fingerprint
java.lang.NullPointerException:tick_entity (240/min, nested cause
IllegalStateException); the redacted snippet must contain [REDACTED]
and no token, password or address.
Negative control: the rare WARN marker (3x in 60 s) must NOT be flagged.
Usage: python3 fixtures/T22_log_spam.py [out.jsonl]"""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t22.jsonl"
    evs = make_m6_session(fixture_id="T22", seed=45, log_spam=True)
    write_session(evs, out)
    print(f"T22: wrote {len(evs)} synthetic events to {out}")
