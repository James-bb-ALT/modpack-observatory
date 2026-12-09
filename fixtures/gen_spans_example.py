#!/usr/bin/env python3
"""Build examples/session-synthetic-spans.jsonl — a small synthetic span
session for the CPU/Threads flamegraph page.

Two threads, one deterministic span tree each, repeated so the
flamegraph aggregation can be checked by hand:

Render thread — 3 frames, same call path, slightly different durations:
  RenderFrame (16.7 / 17.2 / 16.1 ms)
    RenderLevel (14.0 / 14.4 / 13.6 ms)
      RenderTerrain (8.0 ms each)
        ChunkRebuild (6.0 / 6.2 / 5.8 ms)   <- hottest leaf, self 18.0 ms
        CullChunks   (1.0 ms each)
      RenderEntities (4.0 ms each)
        EntityRender (3.0 ms each)
      UploadBuffers (2.0 ms each)
        glBufferData (1.5 ms each)
  RenderFrame self = frame - RenderLevel = 2.7 / 2.8 / 2.5 ms.
  RenderFrame inclusive total = 50.0 ms. ChunkRebuild self total 18.0 ms.

Server thread — 2 ticks, same call path:
  ServerTick (50.0 / 48.0 ms)
    TickWorld (45.0 ms each)
      TickEntities (20.0 ms each)
        EntityAI (12.0 ms each)
        Pathfinding (5.0 ms each)
      TickBlockEntities (10.0 ms each)
      Worldgen (15.0 ms each)
        FeaturePlace (9.0 ms each)
  ServerTick inclusive total = 98.0 ms. TickEntities self = 3.0 ms each.

Plus: one cpu.lock event (Render thread waits 12 ms on ChunkLock owned
by the Server thread), one async flow (correlation_id "task-92": submit
on the Server thread, complete on a Worker thread), and three matching
`frame` events so Overview/Timeline are not empty. Every span carries
cpu_time_ns (90% of wall) except WaitForGpu, which has wall time only
— a span may have wall time without CPU time.

All events are labelled synthetic; nothing here is a real modpack
finding. Usage: python3 fixtures/gen_spans_example.py
"""
from __future__ import annotations

import json
import sys
import uuid
from pathlib import Path

sys.path.insert(0, __file__.rsplit("/", 1)[0])
from gen_synthetic import base_event, write_session  # noqa: E402

SESSION_ID = str(uuid.uuid4())
T0 = 1_700_000_000_000_000_000  # fixed synthetic epoch, ns
MS = 1_000_000


def span_tree(events, seq, t_ns, tree, thread, parent=None, mod="minecraft"):
    """Emit one span tree. tree = (name, duration_ms, cpu_frac, [children])."""
    name, dur_ms, cpu_frac, children = tree
    span_id = f"span-{seq[0] + 1}"
    seq[0] += 1
    ev = base_event(SESSION_ID, seq[0], t_ns, "span",
                    fixture_id="SPANS", category="cpu",
                    clock_domain="process-monotonic",
                    measurement_kind="sampled", confidence="medium",
                    status="ok", span_id=span_id,
                    parent_span_id=parent,
                    name=name, duration_ns=int(dur_ms * MS),
                    cpu_time_ns=None if cpu_frac is None
                    else int(dur_ms * MS * cpu_frac),
                    thread_name=thread, mod_id=mod)
    events.append(ev)
    child_t = t_ns
    for child in children:
        span_tree(events, seq, child_t, child, thread, parent=span_id, mod=mod)
        child_t += int(child[1] * MS)
    return ev


def main() -> int:
    events: list[dict] = []
    seq = [0]

    def emit(ts_ns, event_type, **kw):
        seq[0] += 1
        ev = base_event(SESSION_ID, seq[0], ts_ns, event_type,
                        fixture_id="SPANS", **kw)
        events.append(ev)
        return ev

    emit(T0, "session.start", attributes={"fixture": "SPANS"})
    emit(T0, "capability", attributes={
        "frame": "measured", "tick": "measured", "cpu": "sampled",
        "note": "synthetic spans — Spark/JFR import shape, no real sampler"})

    # --- Render thread: 3 frames, same paths, durations 16.7 / 17.2 / 16.1
    # RenderLevel is 14.0 ms in every frame so its children (8+4+2=14.0)
    # never overlap it; only the frame self time varies (2.7 / 3.2 / 2.1).
    frame_durs = [16.7, 17.2, 16.1]
    rebuild_durs = [6.0, 6.2, 5.8]
    t = T0
    for i, (fd, rd) in enumerate(zip(frame_durs, rebuild_durs)):
        tree = ("RenderFrame", fd, 0.9, [
            ("RenderLevel", 14.0, 0.9, [
                ("RenderTerrain", 8.0, 0.9, [
                    ("ChunkRebuild", rd, 0.95, []),
                    ("CullChunks", 1.0, 0.9, []),
                ]),
                ("RenderEntities", 4.0, 0.9, [
                    ("EntityRender", 3.0, 0.9, []),
                ]),
                ("UploadBuffers", 2.0, 0.9, [
                    ("glBufferData", 1.5, 0.9, []),
                ]),
            ]),
        ])
        span_tree(events, seq, t, tree, "Render thread")
        emit(t, "frame", frame_id=i, duration_ns=int(fd * MS),
             thread_name="Render thread", mod_id="minecraft",
             attributes={"cpu_ms": round(fd * 0.9, 2)})
        t += int(fd * MS) + 100_000  # 0.1 ms gap between frames

    # --- Server thread: 2 ticks, same paths
    tick_durs = [50.0, 48.0]
    t = T0
    for i, td in enumerate(tick_durs):
        tree = ("ServerTick", td, 0.9, [
            ("TickWorld", 45.0, 0.9, [
                ("TickEntities", 20.0, 0.9, [
                    ("EntityAI", 12.0, 0.9, []),
                    ("Pathfinding", 5.0, 0.9, []),
                ]),
                ("TickBlockEntities", 10.0, 0.9, []),
                ("Worldgen", 15.0, 0.9, [
                    ("FeaturePlace", 9.0, 0.9, []),
                ]),
            ]),
        ])
        span_tree(events, seq, t, tree, "Server thread", mod="fixture")
        emit(t, "tick", tick_id=i, duration_ns=int(td * MS),
             thread_name="Server thread", mod_id="minecraft")
        t += int(td * MS) + 100_000

    # --- One span with wall time but no CPU time (waiting on the GPU).
    emit(T0 + 60 * MS, "span", category="cpu",
         clock_domain="process-monotonic", measurement_kind="sampled",
         confidence="medium", status="ok", span_id="span-wait",
         parent_span_id=None, name="WaitForGpu",
         duration_ns=int(3.0 * MS), cpu_time_ns=None,
         thread_name="Render thread", mod_id="minecraft")

    # --- Lock wait: Render thread waits 12 ms on ChunkLock (Server owns it).
    emit(T0 + 20 * MS, "cpu.lock", category="cpu",
         clock_domain="process-monotonic", measurement_kind="measured",
         confidence="medium", status="ok",
         attributes={"lock": "ChunkLock", "waiter_thread": "Render thread",
                     "owner_thread": "Server thread", "wait_ms": 12.0})

    # --- Async flow: submit on Server thread, complete on a Worker thread.
    emit(T0 + 30 * MS, "span", category="cpu",
         clock_domain="process-monotonic", measurement_kind="sampled",
         confidence="medium", status="ok", span_id="span-async-submit",
         parent_span_id=None, name="AsyncTaskSubmit",
         duration_ns=int(0.5 * MS), cpu_time_ns=int(0.45 * MS),
         thread_name="Server thread", mod_id="fixture",
         correlation_id="task-92")
    emit(T0 + 45 * MS, "span", category="cpu",
         clock_domain="process-monotonic", measurement_kind="sampled",
         confidence="medium", status="ok", span_id="span-async-complete",
         parent_span_id=None, name="AsyncTaskComplete",
         duration_ns=int(4.0 * MS), cpu_time_ns=int(3.6 * MS),
         thread_name="Worker thread", mod_id="fixture",
         correlation_id="task-92")

    emit(T0 + 200 * MS, "session.end",
         attributes={"exit_kind": "normal", "reason": "fixture complete"})

    out = Path(__file__).parent.parent / "examples" / "session-synthetic-spans.jsonl"
    write_session(events, out)
    print(f"spans example: wrote {len(events)} synthetic events to {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
