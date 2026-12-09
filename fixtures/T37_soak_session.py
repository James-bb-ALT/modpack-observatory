"""T37 — soak session generator: a long deterministic synthetic session.

Writes a session JSONL file streaming (never holds all events in memory)
at realistic rates: 60 frames/s, 20 ticks/s, 1 memory.sample/s, a GC
event every ~30 s and an occasional worldgen chunk. A 60-minute session
is ~292k events (~35 MB) — this is the accelerated 60-min-equivalent
used by the M8 soak/stress checks (scripts/soak.py,
scripts/bench-overhead.py). It is NOT a real 60-minute game run: the
events are generated in seconds, so wall-clock duration is not the
soak under test — the session *content* is.

Every event is labelled ``synthetic: true`` / ``fixture_id: T37``.
Deterministic: same seed + minutes => byte-identical file.

Usage:
  python3 fixtures/T37_soak_session.py [--minutes 60] [--out PATH]
                                       [--session-id UUID] [--seed 1337]
"""
from __future__ import annotations

import argparse
import json
import math
import random
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from gen_synthetic import base_event  # noqa: E402

T0_NS = 1_700_000_000_000_000_000
FRAME_INTERVAL_NS = int(1e9 / 60)
TICK_INTERVAL_NS = int(1e9 / 20)


def generate(out: Path, minutes: float, session_id: str, seed: int) -> dict:
    rng = random.Random(seed)
    total_s = int(minutes * 60)
    n_frames = total_s * 60
    n_ticks = total_s * 20
    seq = 0
    written = 0
    with open(out, "w", encoding="utf-8") as fh:
        def emit(ts_ns, event_type, **kw):
            nonlocal seq, written
            seq += 1
            ev = base_event(session_id, seq, ts_ns, event_type,
                            fixture_id="T37", **kw)
            fh.write(json.dumps(ev) + "\n")
            written += 1

        emit(T0_NS, "session.start",
             attributes={"fixture": "T37", "seed": seed,
                         "minutes": minutes, "accelerated": True,
                         "note": "synthetic soak session — generated in "
                                 "seconds, not recorded over 60 min"})
        emit(T0_NS, "capability", attributes={
            "frame": "measured", "tick": "measured",
            "memory": "measured", "gpu": "not measured",
            "worldgen": "measured",
            "note": "synthetic fixture — GPU not simulated"})
        # Interleave frames (60/s), ticks (20/s), memory (1/s), GC (~30 s),
        # worldgen chunks (~1/s) in timestamp order, one second at a time.
        heap_mb = 1800.0
        for s in range(total_s):
            base = T0_NS + s * 1_000_000_000
            for f in range(60):
                dur_ms = max(8.0, rng.gauss(16.0, 1.5))
                emit(base + f * FRAME_INTERVAL_NS, "frame",
                     duration_ns=int(dur_ms * 1_000_000),
                     thread_name="Render thread",
                     attributes={"cpu_ms": round(max(4.0, rng.gauss(9.0, 1.0)), 3)})
            for t in range(20):
                emit(base + t * TICK_INTERVAL_NS, "tick",
                     duration_ns=int(max(5.0, rng.gauss(12.0, 2.0)) * 1_000_000),
                     thread_name="Server thread")
            heap_mb = max(1500.0, min(2400.0, heap_mb + rng.gauss(0.5, 2.0)))
            emit(base, "memory.sample",
                 attributes={"heap_used_mb": round(heap_mb, 1),
                             "heap_max_mb": 4096.0,
                             "rss_mb": round(heap_mb + 420.0, 1)})
            if s % 30 == 29:
                emit(base, "memory.gc",
                     duration_ns=int(rng.gauss(25.0, 5.0) * 1_000_000),
                     attributes={"cause": "Allocation Failure",
                                 "freed_mb": round(rng.gauss(180.0, 40.0), 1)})
            emit(base, "worldgen.chunk",
                 attributes={"chunk": {"x": rng.randint(-64, 64),
                                       "z": rng.randint(-64, 64)},
                             "stage": "FULL",
                             "duration_ms": round(max(1.0, rng.gauss(8.0, 3.0)), 2)})
        emit(T0_NS + total_s * 1_000_000_000, "session.end",
             attributes={"fixture": "T37", "exit": "normal",
                         "events": written + 1})
    return {"fixture": "T37", "synthetic": True, "minutes": minutes,
            "seed": seed, "session_id": session_id,
            "events": written, "frames": n_frames, "ticks": n_ticks,
            "file": str(out), "bytes": out.stat().st_size,
            "verdict": "PASS"}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--minutes", type=float, default=60.0)
    ap.add_argument("--out", type=Path, default=None)
    ap.add_argument("--session-id", default="t37-soak-0000-0000-000000000001")
    ap.add_argument("--seed", type=int, default=1337)
    args = ap.parse_args()
    out = args.out or (Path(__file__).parent /
                       f"out-t37-{int(args.minutes)}min.jsonl")
    result = generate(out, args.minutes, args.session_id, args.seed)
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
