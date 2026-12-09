#!/usr/bin/env python3
"""T31 — cross-process clock offset / process restart.

Two process segments in one session file: segment 1 (pid 1234,
start_ticks 100000) runs 10 s, then the process restarts — segment 2
(pid 5678, start_ticks 200000) starts with a +250 ms clock offset
(`clock.offset` event, uncertainty 50 ms). The session carries the
offset explicitly; no event timestamp is silently "corrected".

Expected detection: the session file shows two distinct process
identities (pid + start_ticks), a `process.restart` marker, and a
`clock.offset` event with `uncertainty_ms` — cross-segment timing
comparisons are labelled uncertain, never silently merged.
Negative control: a live PID-reuse check — two different disposable
processes must never share an identity, and the same process read
twice must keep the same identity (watchdog identity = pid AND
start time, so a reused PID after a restart is a NEW process).

Usage: python3 fixtures/T31_clock_offset.py [out-dir]
Writes out-t31.jsonl (session) and out-t31.json (report incl. the
live PID-identity check against real `sleep` processes).
"""
import json
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent))
from gen_synthetic import base_event, write_session  # noqa: E402
from watchdog import observatory_watchdog as wd  # noqa: E402


def _pid_identity_check():
    """Live check: spawn two disposable `sleep` processes; each must
    have a distinct (pid, start_ticks) identity, and re-reading the
    same process must return the same start_ticks."""
    procs = []
    try:
        for _ in range(2):
            p = subprocess.Popen(["sleep", "30"])
            procs.append(p)
            time.sleep(0.2)
        ids = []
        for p in procs:
            st = wd.read_proc_start_time(p.pid)
            assert st is not None, f"could not read start time of pid {p.pid}"
            ids.append((p.pid, st))
        # Same process, read twice: identical identity.
        again = wd.read_proc_start_time(procs[0].pid)
        assert again == ids[0][1], "start time changed for a live process"
        distinct = ids[0] != ids[1]
        assert distinct, "two live processes must have distinct identities"
        return {"process_1": {"pid": ids[0][0], "start_ticks": ids[0][1]},
                "process_2": {"pid": ids[1][0], "start_ticks": ids[1][1]},
                "same_process_reread_stable": True,
                "distinct_identities": True,
                "note": "identity is (pid, start_ticks): a reused PID after a "
                        "restart has a different start_ticks, so it is a new "
                        "process — PID reuse alone can never merge two runs"}
    finally:
        for p in procs:
            p.terminate()


def main(argv=None) -> int:
    out_dir = Path(argv[1]) if argv and len(argv) > 1 else HERE
    sid = "t31-fixture-session"
    t0 = 1_700_000_000_000_000_000
    evs, seq = [], [0]

    def emit(ts_ns, event_type, **kw):
        seq[0] += 1
        evs.append(base_event(sid, seq[0], ts_ns, event_type,
                              fixture_id="T31", **kw))

    emit(t0, "session.start", attributes={"fixture": "T31", "seed": 1337,
                                          "process_id": 1234, "process_start_ticks": 100000})
    emit(t0, "capability", attributes={"frame": "measured", "tick": "measured",
                                       "note": "synthetic fixture T31"})
    for i in range(600):  # 10 s at 60 fps, segment 1
        emit(t0 + i * 16_666_667, "frame", frame_id=i,
             duration_ns=int(16.0 * 1e6), thread_name="Render thread",
             mod_id="minecraft", attributes={"cpu_ms": 14.0})
    # Process restart: new pid + new start time; clock jumps +250 ms.
    t1 = t0 + 10_000_000_000 + 250_000_000
    emit(t1, "process.restart",
         attributes={"old_process_id": 1234, "old_process_start_ticks": 100000,
                     "new_process_id": 5678, "new_process_start_ticks": 200000,
                     "reason": "synthetic fixture restart"})
    emit(t1, "clock.offset",
         attributes={"offset_ms": 250, "uncertainty_ms": 50,
                     "note": "cross-segment timestamps are uncertain by "
                             "+/-50 ms; do not compare segment 1 and 2 "
                             "durations directly"})
    emit(t1, "session.start", attributes={"fixture": "T31", "seed": 1337,
                                          "process_id": 5678,
                                          "process_start_ticks": 200000,
                                          "segment": 2})
    for i in range(600, 1200):  # 10 s at 60 fps, segment 2
        emit(t1 + (i - 600) * 16_666_667, "frame", frame_id=i,
             duration_ns=int(16.0 * 1e6), thread_name="Render thread",
             mod_id="minecraft", attributes={"cpu_ms": 14.0})
    emit(t1 + 10_000_000_000, "session.end",
         attributes={"exit": "normal", "frames": 1200,
                     "segments": 2, "clock_offset_ms": 250,
                     "clock_uncertainty_ms": 50})
    write_session(evs, out_dir / "out-t31.jsonl")

    pid_check = _pid_identity_check()
    report = {"fixture_id": "T31", "synthetic": True,
              "segments": [
                  {"segment": 1, "process_id": 1234, "process_start_ticks": 100000},
                  {"segment": 2, "process_id": 5678, "process_start_ticks": 200000}],
              "clock_offset_ms": 250, "clock_uncertainty_ms": 50,
              "cross_segment_comparison": "uncertain — do not merge durations across the restart",
              "pid_identity_check_live": pid_check}
    (out_dir / "out-t31.json").write_text(json.dumps(report, indent=2),
                                          encoding="utf-8")
    print("T31: 2 segments, clock offset +250 ms (uncertainty +/-50 ms), "
          "live PID-identity check passed (distinct (pid, start_ticks))")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
