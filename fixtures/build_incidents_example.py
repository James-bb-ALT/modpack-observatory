#!/usr/bin/env python3
"""Build examples/session-synthetic-incidents.jsonl — one combined
synthetic session showing: a crash with a cause chain, a freeze with
an observed deadlock cycle, an OOM with partial evidence, a compatible
mixin overlap (NOT a conflict), a redirect-vs-redirect overlap
(investigate), a network burst, a slow critical-path I/O read, log
spam with redaction, and a hot EventBus listener. All events are
labelled synthetic; nothing here is a real modpack finding."""
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
from gen_synthetic import make_m6_session, write_session

if __name__ == "__main__":
    out = Path(__file__).parent.parent / "examples" / "session-synthetic-incidents.jsonl"
    evs = make_m6_session(fixture_id="INCIDENTS", seed=49, cold=True,
                          startup=True, network_burst=True, slow_io=True,
                          mixin_overlap=True, mixin_conflict=True,
                          event_hot=True, log_spam=True, crash=True,
                          oom=True, freeze=True, deadlock=True,
                          lock_contention=True)
    write_session(evs, out)
    print(f"incidents example: wrote {len(evs)} synthetic events to {out}")
