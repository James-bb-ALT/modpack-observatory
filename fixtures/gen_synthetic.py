"""Synthetic session generator — fixtures ONLY (never production data).

Every event emitted here is labelled ``synthetic: true`` and
``fixture_id`` so synthetic sessions can never be confused with real
sessions. Used by fixtures/T*.py and by examples/session-synthetic-t01.
"""
from __future__ import annotations

import json
import math
import random
import uuid
from pathlib import Path

SCHEMA_VERSION = 1


def base_event(session_id, seq, ts_ns, event_type, **kw):
    ev = {"schema_version": SCHEMA_VERSION, "session_id": session_id,
          "process_id": 4242, "process_role": "client", "sequence": seq,
          "ts_ns": ts_ns, "event_type": event_type,
          "measurement_kind": "measured", "synthetic": True, **kw}
    return ev


def make_session(session_id=None, seed=1, duration_s=30.0, fps=60.0,
                 fixture_id="T00", fault=None):
    """Build a list of synthetic events.

    fault: optional dict describing an injected fault, e.g.
      {"kind": "render_delay", "at_s": 10.0, "duration_ms": 80,
       "thread": "Render thread", "mod_id": "fixture"}
    """
    rng = random.Random(seed)
    session_id = session_id or str(uuid.uuid4())
    events = []
    seq = 0
    t0 = 1_700_000_000_000_000_000  # fixed synthetic epoch, ns

    def emit(ts_ns, event_type, **kw):
        nonlocal seq
        seq += 1
        ev = base_event(session_id, seq, ts_ns, event_type, fixture_id=fixture_id, **kw)
        events.append(ev)
        return ev

    emit(t0, "session.start", attributes={"fixture": fixture_id, "seed": seed})
    emit(t0, "capability", attributes={
        "frame": "measured", "tick": "measured", "memory": "measured",
        "gpu": "not measured", "worldgen": "not measured",
        "note": "synthetic fixture — GPU/worldgen not simulated"})
    frame_interval_ns = int(1e9 / fps)
    n_frames = int(duration_s * fps)
    tick_ms = 12.0
    for i in range(n_frames):
        ts = t0 + i * frame_interval_ns
        dur_ms = rng.gauss(16.0, 1.5)
        dur_ms = max(8.0, dur_ms)
        if fault and fault.get("kind") == "render_delay":
            at = fault.get("at_s", 10.0)
            if abs(i / fps - at) < (1.0 / fps):
                dur_ms = fault.get("duration_ms", 80.0)
        emit(ts, "frame", frame_id=i, duration_ns=int(dur_ms * 1e6),
             thread_name="Render thread", mod_id="minecraft",
             attributes={"cpu_ms": round(dur_ms * 0.9, 2)})
        if i % 3 == 0:  # 20 TPS
            tick_dur = rng.gauss(tick_ms, 2.0)
            if fault and fault.get("kind") == "slow_tick" and abs(i / fps - fault.get("at_s", 10.0)) < 0.05:
                tick_dur = fault.get("duration_ms", 80.0)
            emit(ts, "tick", tick_id=i // 3, duration_ns=int(max(1.0, tick_dur) * 1e6),
                 thread_name="Server thread", mod_id="minecraft")
        if i % 60 == 0:
            alloc_rate = rng.gauss(40.0, 5.0)
            if fault and fault.get("kind") == "alloc_burst" and abs(i / fps - fault.get("at_s", 10.0)) < 1.0:
                alloc_rate = fault.get("alloc_mb_s", 800.0)
            emit(ts, "memory.sample",
                 attributes={"heap_used_mb": round(1800 + i * 0.4 + rng.gauss(0, 20), 1),
                             "heap_max_mb": 4096, "gc_count": i // 600,
                             "alloc_rate_mb_s": round(alloc_rate, 1)})
        if fault and fault.get("kind") == "worldgen_feature":
            at_frame = int(fault.get("at_s", 10.0) * fps)
            if i == at_frame:
                emit(ts, "worldgen.feature",
                     attributes={"feature": fault.get("feature", "fixture:slow_tree"),
                                 "stage": "FEATURES", "duration_ms": fault.get("duration_ms", 120.0),
                                 "chunk": [0, 0], "dimension": "minecraft:overworld"})
        if fault and fault.get("kind") == "duplicate_task":
            at_frame = int(fault.get("at_s", 10.0) * fps)
            if i in (at_frame, at_frame + 1):
                emit(ts, "task", attributes={
                    "task_id": "task-dup-1", "correlation_id": "task-dup-1",
                    "stage": "FEATURES", "chunk": [0, 0],
                    "status": "executed", "duplicate_of": "task-dup-1" if i == at_frame + 1 else None})
    if fault and fault.get("kind") == "render_delay":
        emit(t0 + int(fault.get("at_s", 10.0) * 1e9), "incident",
             name="frame_spike", attributes={"frame_ms": fault.get("duration_ms", 80.0),
                                             "thread": "Render thread"})
    emit(t0 + int(duration_s * 1e9), "session.end",
         attributes={"exit": "normal", "frames": n_frames})
    return events


def write_session(events, path: Path) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        for ev in events:
            fh.write(json.dumps(ev, ensure_ascii=False) + "\n")
    return path


# ---------------------------------------------------------------- worldgen (M4)

#: ChunkStatus stages of Minecraft 1.20.1, in generation order.
WG_STAGES = ["STRUCTURE_STARTS", "STRUCTURE_REFERENCES", "BIOMES", "NOISE",
             "SURFACE", "CARVERS", "FEATURES", "LIGHT", "SPAWN", "FULL"]
WG_FEATURES = ["minecraft:trees_plains", "minecraft:flower_plains",
               "fixture:slow_tree", "minecraft:patch_grass"]
WG_STRUCTURES = ["minecraft:village_plains", "minecraft:ruined_portal"]


def make_worldgen_session(session_id=None, seed=21, duration_s=30.0,
                          grid=8, fixture_id="T14", policy="FULL",
                          slow_feature=None, duplicate_task_id=None,
                          skipped_stage=None, skipped_chunks=12,
                          ticket_retention=False, pool_backlog=False,
                          heavy_entity=False, lod=False, lod_chunks=0):
    """Synthetic worldgen session (M4 fixtures).

    Emits a grid x grid of chunks in minecraft:overworld, each with the
    full 1.20.1 ChunkStatus stage list, per-stage durations, features and
    (for a few chunks) structures, plus optional injected faults:

    - slow_feature: (feature, duration_ms, chunk) -> one WORLDGEN_HOT feature
    - duplicate_task_id: task id executed twice for the same chunk/stage
    - skipped_stage: stage name omitted from ``skipped_chunks`` chunks
      (completeness failure under policy FULL; allowed under
      policy LOD_APPROXIMATION when the stage is declared omitted)
    - ticket_retention: one old modded ticket + one old *spawn* ticket
      (protected control — must NOT be flagged)
    - pool_backlog: worldgen.queue events with growing depth / wait
    - heavy_entity: entity/block-entity samples (aggregate vs per-instance)
    - lod: lod.step chains (request -> render) for a few flows
    """
    rng = random.Random(seed)
    session_id = session_id or str(uuid.uuid4())
    events = []
    seq = 0
    t0 = 1_700_000_000_000_000_000

    def emit(ts_ns, event_type, **kw):
        nonlocal seq
        seq += 1
        ev = base_event(session_id, seq, ts_ns, event_type, fixture_id=fixture_id, **kw)
        events.append(ev)
        return ev

    emit(t0, "session.start", attributes={"fixture": fixture_id, "seed": seed,
                                          "completeness_policy": policy})
    cap = {"frame": "measured", "tick": "measured", "memory": "measured",
           "gpu": "not measured", "worldgen": "measured",
           "completeness_policy": policy,
           "note": "synthetic fixture — GPU not simulated"}
    if policy == "LOD_APPROXIMATION" and skipped_stage:
        cap["lod_omitted_stages"] = [skipped_stage]
    if lod_chunks:
        # Leading chunks generated through the LOD pipeline (B10): they
        # are marked lod:true, omit FEATURES by design, and are compared
        # under LOD_APPROXIMATION (declared omission), never under FULL.
        cap["lod_omitted_stages"] = ["FEATURES"]
    emit(t0, "capability", attributes=cap)

    # A few frames/ticks so the session is a complete session, not only wg.
    for i in range(60):
        ts = t0 + i * int(1e9 / 60)
        emit(ts, "frame", frame_id=i, duration_ns=int(rng.gauss(16.0, 1.5) * 1e6),
             thread_name="Render thread", mod_id="minecraft",
             attributes={"cpu_ms": 14.0})
        if i % 3 == 0:
            emit(ts, "tick", tick_id=i // 3,
                 duration_ns=int(rng.gauss(12.0, 2.0) * 1e6),
                 thread_name="Server thread", mod_id="minecraft",
                 attributes={"dimension": "minecraft:overworld"})

    stage_base_ms = {"STRUCTURE_STARTS": 4.0, "STRUCTURE_REFERENCES": 2.0,
                     "BIOMES": 3.0, "NOISE": 18.0, "SURFACE": 6.0,
                     "CARVERS": 3.0, "FEATURES": 22.0, "LIGHT": 8.0,
                     "SPAWN": 1.0, "FULL": 2.0}
    chunk_index = 0
    for cx in range(grid):
        for cz in range(grid):
            chunk_index += 1
            ts = t0 + chunk_index * int(1e8)
            skipped = skipped_stage is not None and chunk_index <= skipped_chunks
            is_lod = lod_chunks and chunk_index <= lod_chunks
            stages = [s for s in WG_STAGES
                      if not (skipped and s == skipped_stage)
                      and not (is_lod and s == "FEATURES")]
            features = [f for f in WG_FEATURES
                        if not (skipped and skipped_stage == "FEATURES")
                        and not is_lod]
            total_ms = 0.0
            for st in stages:
                d = max(0.5, rng.gauss(stage_base_ms[st], stage_base_ms[st] * 0.2))
                total_ms += d
                emit(ts, "worldgen.stage",
                     attributes={"stage": st, "duration_ms": round(d, 2),
                                 "chunk": [cx, cz], "dimension": "minecraft:overworld",
                                 "generation_source": "vanilla"})
            for feat in features:
                d = max(0.5, rng.gauss(6.0, 2.0))
                if slow_feature and feat == slow_feature[0] and [cx, cz] == slow_feature[2]:
                    d = slow_feature[1]
                emit(ts, "worldgen.feature",
                     attributes={"feature": feat, "stage": "FEATURES",
                                 "duration_ms": round(d, 2), "chunk": [cx, cz],
                                 "dimension": "minecraft:overworld",
                                 "biome": "minecraft:plains",
                                 "placement_attempts": 12, "placement_success": 10})
            if chunk_index % 16 == 0:
                emit(ts, "worldgen.structure",
                     attributes={"structure": WG_STRUCTURES[0], "stage": "STRUCTURE_STARTS",
                                 "duration_ms": round(rng.gauss(9.0, 2.0), 2),
                                 "chunk": [cx, cz], "dimension": "minecraft:overworld"})
            emit(ts, "worldgen.chunk",
                 attributes={"chunk": [cx, cz], "dimension": "minecraft:overworld",
                             "stages_completed": stages, "duration_ms": round(total_ms, 2),
                             "generation_source": "distant-horizons" if is_lod else "vanilla",
                             "lod": True if is_lod else False,
                             "requester": "player",
                             "cache_hit": False, "features_present": features,
                             "structures_present": [WG_STRUCTURES[0]] if chunk_index % 16 == 0 else [],
                             "content_signature": f"sig-{cx}-{cz}-{'lod' if is_lod else ('full' if not skipped else 'skip-' + skipped_stage)}"})
            if duplicate_task_id and chunk_index == 1:
                for _ in range(2):
                    emit(ts, "task", attributes={
                        "task_id": duplicate_task_id, "correlation_id": duplicate_task_id,
                        "stage": "FEATURES", "chunk": [0, 0],
                        "status": "executed"})
    if ticket_retention:
        ts = t0 + int(20e9)
        emit(ts, "worldgen.ticket",
             attributes={"ticket_id": "tick-retained-1", "owner": "fixture:leaky_mod",
                         "type": "modded", "level": 33, "chunk": [3, 3],
                         "dimension": "minecraft:overworld", "age_s": 900,
                         "status": "active", "reason": "chunk loader left running"})
        emit(ts, "worldgen.ticket",
             attributes={"ticket_id": "tick-spawn-1", "owner": "minecraft",
                         "type": "spawn", "level": 32, "chunk": [0, 0],
                         "dimension": "minecraft:overworld", "age_s": 900,
                         "status": "active", "reason": "spawn area (protected)"})
        emit(ts, "worldgen.ticket",
             attributes={"ticket_id": "tick-ok-1", "owner": "fixture:ok_mod",
                         "type": "modded", "level": 33, "chunk": [5, 5],
                         "dimension": "minecraft:overworld", "age_s": 30,
                         "status": "active", "reason": "player nearby"})
        emit(ts, "worldgen.ticket",
             attributes={"ticket_id": "tick-exp-1", "owner": "fixture:ok_mod",
                         "type": "player", "level": 31, "chunk": [6, 6],
                         "dimension": "minecraft:overworld", "age_s": 600,
                         "status": "expired", "reason": "player left"})
    if pool_backlog:
        for i in range(10):
            ts = t0 + i * int(1e9)
            emit(ts, "worldgen.queue",
                 attributes={"queue_depth": 4 + i * 5, "wait_ms": round(20 + i * 45, 1),
                             "active_workers": 8, "max_workers": 8,
                             "throughput_chunks_s": round(6.0 - i * 0.3, 2),
                             "dimension": "minecraft:overworld"})
    if lod:
        for flow in range(3):
            ts = t0 + flow * int(2e9)
            for step, d, w in (("request", 1.0, 0.0), ("queue", 2.0, 120.0),
                               ("generation", 180.0, 5.0), ("lod_data", 40.0, 2.0),
                               ("serialization", 12.0, 1.0), ("database", 8.0, 1.0),
                               ("mesh_build", 60.0, 3.0), ("gpu_upload", 9.0, 2.0),
                               ("render", 4.0, 0.0)):
                emit(ts, "lod.step",
                     attributes={"step": step, "duration_ms": d, "wait_ms": w,
                                 "flow_id": f"lod-flow-{flow}", "chunk": [flow, flow],
                                 "dimension": "minecraft:overworld",
                                 "pipeline": "distant-horizons"})
    if heavy_entity:
        ts = t0 + int(15e9)
        # Aggregate-hot but per-instance cheap (many zombies) vs
        # per-instance hot (one villager with expensive AI/pathfinding).
        emit(ts, "entity.sample",
             attributes={"entity_type": "minecraft:zombie", "registry_id": "minecraft:zombie",
                         "mod_id": "minecraft", "count": 120, "total_ms": 96.0,
                         "per_instance_ms": 0.8, "ai_ms": 40.0, "pathfinding_ms": 12.0,
                         "chunk": [2, 2], "dimension": "minecraft:overworld",
                         "position": [32, 64, 32]})
        emit(ts, "entity.sample",
             attributes={"entity_type": "minecraft:villager", "registry_id": "minecraft:villager",
                         "mod_id": "minecraft", "count": 3, "total_ms": 45.0,
                         "per_instance_ms": 15.0, "ai_ms": 30.0, "pathfinding_ms": 22.0,
                         "chunk": [2, 3], "dimension": "minecraft:overworld",
                         "position": [40, 64, 48]})
        emit(ts, "blockentity.sample",
             attributes={"entity_type": "minecraft:furnace", "registry_id": "minecraft:furnace",
                         "mod_id": "minecraft", "count": 40, "total_ms": 20.0,
                         "per_instance_ms": 0.5, "chunk": [1, 1],
                         "dimension": "minecraft:overworld", "position": [16, 64, 16]})
        emit(ts, "blockentity.sample",
             attributes={"entity_type": "fixture:heavy_machine", "registry_id": "fixture:heavy_machine",
                         "mod_id": "fixture", "count": 1, "total_ms": 18.0,
                         "per_instance_ms": 18.0, "chunk": [1, 2],
                         "dimension": "minecraft:overworld", "position": [24, 64, 32]})
    emit(t0 + int(duration_s * 1e9), "session.end",
         attributes={"exit": "normal", "chunks": grid * grid})
    return events


# ---------------------------------------------------------------- memory / GPU (M5)

#: Heap histogram classes used by the M5 fixtures (baseline set).
HIST_CLASSES = [
    ("java.lang.String", 120000, 2_880_000),
    ("java.util.HashMap$Node", 45000, 1_440_000),
    ("net.minecraft.world.level.chunk.LevelChunk", 800, 1_024_000),
    ("fixture.CacheEntry", 20000, 640_000),
    ("java.nio.DirectByteBuffer", 120, 384_000),
]


def make_memory_session(session_id=None, seed=31, duration_s=60.0,
                        fixture_id="T07", fps=30.0,
                        heap_base_mb=1800.0, post_gc_base_mb=1200.0,
                        post_gc_slope_mb_per_min=0.0,
                        alloc_burst=None, retained_sentinel=False,
                        released_sentinel=False, bounded_cache=False,
                        unbounded_cache=False, direct_buffers=False,
                        gl_orphans=0, gl_total=0, gpu_queries=False,
                        gpu_mean_ms=14.0, unload_cycles=0,
                        histogram=True, retained_import=False):
    """Synthetic memory/GPU session (M5 fixtures).

    Emits 1 Hz memory samples (heap used/committed/max, post-GC live
    set, alloc rate, RSS/native/VRAM/direct buffers), GC pause events,
    heap histogram rows (baseline + current sets), weak-ref lifecycle
    observations, GL ledger events, timer queries and render phases.
    Every injected fault has a negative control in the same session:

    - alloc_burst: (at_s, alloc_mb_s) -> ALLOCATION_CHURN, heap returns
      to baseline (no HEAP_RETENTION by itself)
    - retained_sentinel: one chunk sentinel still weak-ref alive after
      a world unload + grace period -> leak suspect (confidence
      "suspected", never confirmed without retained evidence)
    - released_sentinel: a second sentinel released on unload -> NO
      suspect event (control)
    - bounded_cache / unbounded_cache: cache grows then plateaus
      (unbounded-like has a hard cap, so it plateaus too — the control
      is that neither fires HEAP_RETENTION)
    - direct_buffers: direct/native memory rises then falls after
      release -> no NATIVE_GROWTH
    - gl_orphans: N of gl_total GL resources never deleted, then a
      shader reload -> GL_RESOURCE_LEAK suspects (ledger only; GPU
      duration is not measured in this fixture)
    - gpu_queries: delayed (3-frame-old) non-blocking timer queries,
      one per 2nd frame; coverage ~= 0.5
    - unload_cycles: N world/resource unload cycles with all sentinels
      released -> lifecycle_release invariant passes, post-GC flat
    - retained_import: MAT/Jifa-style retained rows for the leaked
      class (the only source of retained size in this repo)
    """
    rng = random.Random(seed)
    session_id = session_id or str(uuid.uuid4())
    events = []
    seq = 0
    t0 = 1_700_000_000_000_000_000

    def emit(ts_ns, event_type, **kw):
        nonlocal seq
        seq += 1
        ev = base_event(session_id, seq, ts_ns, event_type, fixture_id=fixture_id, **kw)
        events.append(ev)
        return ev

    emit(t0, "session.start", attributes={"fixture": fixture_id, "seed": seed})
    emit(t0, "capability", attributes={
        "frame": "measured", "tick": "measured", "memory": "measured",
        "gpu": "measured" if gpu_queries or gl_total else "not measured",
        "renderer": "minecraft", "shader_pack": "none",
        "note": "synthetic fixture — GPU durations only when gpu_queries"})

    slope_per_s = post_gc_slope_mb_per_min / 60.0
    warmup_s = 20.0
    gc_count = 0
    gc_time_ms = 0
    n_frames = int(duration_s * fps)
    frame_interval_ns = int(1e9 / fps)
    passes = ["terrain", "entities", "translucent", "sky", "post"]
    for i in range(n_frames):
        ts = t0 + i * frame_interval_ns
        dur_ms = max(8.0, rng.gauss(16.0, 1.5))
        emit(ts, "frame", frame_id=i, duration_ns=int(dur_ms * 1e6),
             thread_name="Render thread", mod_id="minecraft",
             attributes={"cpu_ms": round(dur_ms * 0.9, 2)})
        if gpu_queries and i % 2 == 0:
            q_dur = max(2.0, rng.gauss(gpu_mean_ms, 2.0))
            emit(ts, "gpu.query",
                 attributes={"pass": passes[(i // 2) % len(passes)],
                             "duration_ms": round(q_dur, 2),
                             "frame_id": i - 3, "query_age_frames": 3,
                             "backlog": rng.randint(0, 2), "available": True})
        if i % int(fps) == 0:  # 1 Hz render-phase spans (CPU submit + GPU)
            for ph in ("terrain", "entities", "upload"):
                emit(ts, "render.phase", duration_ns=int(rng.gauss(6.0, 1.0) * 1e6),
                     thread_name="Render thread", mod_id="minecraft",
                     attributes={"phase": ph,
                                 "gpu_duration_ms": round(rng.gauss(4.0, 1.0), 2)
                                 if gpu_queries else None})
    # 1 Hz memory samples + GC pauses.
    native_extra = 0.0
    for s in range(int(duration_s) + 1):
        ts = t0 + s * int(1e9)
        t = float(s)
        # Post-GC live set: flat during warmup, then the configured slope.
        eff_t = max(0.0, t - warmup_s) if post_gc_slope_mb_per_min else 0.0
        after_gc = post_gc_base_mb + slope_per_s * eff_t + rng.gauss(0, 3)
        heap_used = heap_base_mb + slope_per_s * eff_t * 0.5 + rng.gauss(0, 20)
        if bounded_cache or unbounded_cache:
            # Cache fills for 20 s, then plateaus (hard cap in both cases).
            heap_used += min(150.0, t * 7.5)
            after_gc += min(120.0, t * 6.0)
        alloc = rng.gauss(40.0, 5.0)
        if alloc_burst and abs(t - alloc_burst[0]) < 1.0:
            alloc = alloc_burst[1]
        if direct_buffers:
            # Allocate 400 MB of direct buffers at 10 s, release at 40 s.
            native_extra = 400.0 if 10 <= t < 40 else 0.0
        gc_happened = (s % 10 == 0 and s > 0)
        if gc_happened:
            gc_count += 1
            gc_dur = round(rng.gauss(45.0, 10.0), 1)
            gc_time_ms += gc_dur
            emit(ts, "memory.gc",
                 attributes={"gc_name": "G1 Young Generation",
                             "duration_ms": gc_dur, "cause": "Allocation Failure",
                             "gc_count": gc_count})
        emit(ts, "memory.sample",
             attributes={"heap_used_mb": round(heap_used, 1),
                         "heap_committed_mb": round(heap_used + 256, 1),
                         "heap_max_mb": 4096,
                         "heap_used_after_gc_mb": round(after_gc, 1),
                         "alloc_rate_mb_s": round(alloc, 1),
                         "gc_count": gc_count, "gc_time_ms": round(gc_time_ms, 1),
                         "rss_mb": round(heap_used + 420 + native_extra, 1),
                         "native_mb": round(300 + native_extra, 1),
                         "vram_used_mb": round(4200 + rng.gauss(0, 50), 1) if gpu_queries else None,
                         "vram_total_mb": 10240 if gpu_queries else None,
                         "direct_buffer_mb": round(native_extra, 1),
                         "metaspace_mb": round(180 + rng.gauss(0, 2), 1)})
        if gpu_queries and s % 5 == 0:
            emit(ts, "gpu.hardware",
                 attributes={"gpu_util_pct": round(rng.gauss(72, 5), 1),
                             "temp_c": round(rng.gauss(68, 2), 1),
                             "power_w": round(rng.gauss(220, 10), 1),
                             "clocks_mhz": 1800,
                             "vram_used_mb": round(4200 + rng.gauss(0, 50), 1),
                             "vram_total_mb": 10240})
    # Heap histograms: baseline at t=5 s, current at the end.
    if histogram:
        for hist_set, mult in (("baseline", 1.0), ("current", 1.0)):
            for cls, inst, shallow in HIST_CLASSES:
                extra_inst, extra_bytes = 0, 0
                if retained_sentinel and cls == "net.minecraft.world.level.chunk.LevelChunk":
                    extra_inst = 40 if hist_set == "current" else 0
                    extra_bytes = 51_200 if hist_set == "current" else 0
                if (bounded_cache or unbounded_cache) and cls == "fixture.CacheEntry" and hist_set == "current":
                    extra_inst, extra_bytes = 20000, 640_000
                emit(t0 + int(5e9 if hist_set == "baseline" else duration_s * 1e9),
                     "memory.histogram",
                     attributes={"class": cls, "instances": inst + extra_inst,
                                 "shallow_bytes": shallow + extra_bytes,
                                 "retained_bytes": (8_400_000 if (retained_import and hist_set == "current"
                                                                  and cls == "net.minecraft.world.level.chunk.LevelChunk")
                                                    else None),
                                 "source": "MAT" if retained_import else None,
                                 "histogram_set": hist_set})
    # Weak-ref lifecycle: retained sentinel vs released control.
    unload_ts = t0 + int(30e9)
    if retained_sentinel:
        emit(unload_ts, "memory.lifecycle",
             attributes={"lifecycle": "world_unload", "target": "minecraft:overworld",
                         "released": False, "cycles": 1})
        emit(unload_ts, "memory.leak-suspect",
             attributes={"suspect_id": "sentinel-retained-1", "category": "chunk",
                         "object": "fixture:RetainedChunk[0,0]", "owner": "fixture:leaky_mod",
                         "lifecycle": "world_unload", "weak_ref_alive": True,
                         "gc_cycles_since_release": 5, "grace_s": 120,
                         "confidence": "suspected",
                         "evidence": "weak reference alive 5 GC cycles after world unload"})
    if released_sentinel:
        emit(unload_ts, "memory.lifecycle",
             attributes={"lifecycle": "world_unload", "target": "minecraft:overworld",
                         "released": True, "cycles": 1})
    # Repeated unload cycles (T28): everything released, flat post-GC.
    for c in range(unload_cycles):
        ts = t0 + int((10 + c * 10) * 1e9)
        emit(ts, "memory.lifecycle",
             attributes={"lifecycle": "world_unload", "target": "minecraft:overworld",
                         "released": True, "cycles": c + 1})
        emit(ts, "memory.lifecycle",
             attributes={"lifecycle": "resource_reload", "target": "resourcepacks",
                         "released": True, "cycles": c + 1})
    # GL ledger: create gl_total resources, delete all but gl_orphans,
    # then a shader reload — the survivors are orphans (T10).
    if gl_total:
        for i in range(gl_total):
            rtype = ["texture", "buffer", "program"][i % 3]
            emit(t0 + int(5e9), "gpu.resource",
                 attributes={"resource_id": f"gl-{rtype}-{i}",
                             "resource_type": rtype, "action": "create",
                             "estimated_bytes": 4_194_304 if rtype == "texture" else 262_144,
                             "owner": "fixture" if i >= gl_total - gl_orphans else "minecraft",
                             "lifecycle": "context-1"})
        for i in range(gl_total - gl_orphans):
            rtype = ["texture", "buffer", "program"][i % 3]
            emit(t0 + int(20e9), "gpu.resource",
                 attributes={"resource_id": f"gl-{rtype}-{i}",
                             "resource_type": rtype, "action": "delete",
                             "estimated_bytes": 4_194_304 if rtype == "texture" else 262_144,
                             "owner": "minecraft", "lifecycle": "context-1"})
        emit(t0 + int(45e9), "memory.lifecycle",
             attributes={"lifecycle": "shader_reload", "target": "shaders",
                         "released": True, "cycles": 1})
    emit(t0 + int(duration_s * 1e9), "session.end",
         attributes={"exit": "normal", "frames": n_frames})
    return events


# ---------------------------------------------------------------- startup / network / io / mixins / incidents (M6)

#: Startup phases of a Forge 1.20.1 client boot, in order. Phases before
#: the mod's entrypoint are unobserved by the mod itself (prompt §4.8)
#: and are emitted with measurement_kind "not measured".
STARTUP_PHASES = [
    # (phase, cold_offset_s, cold_duration_ms, mod_id)
    ("process_start", 0.0, 800, None),
    ("jvm_init", 0.8, 1200, None),
    ("mod_discovery", 2.0, 3500, "minecraft"),
    ("dependency_resolution", 5.5, 900, "minecraft"),
    ("class_loading", 6.4, 6800, "minecraft"),
    ("mixin_transform_apply", 13.2, 2400, "minecraft"),
    ("registry_init", 15.6, 3100, "fixture:worldgen_mod"),
    ("common_setup", 18.7, 2200, "minecraft"),
    ("client_setup", 20.9, 1800, "minecraft"),
    ("resource_reload", 22.7, 4200, "minecraft"),
    ("shader_compile", 26.9, 2600, "minecraft"),
    ("menu_ready", 29.5, 300, "minecraft"),
    ("world_create", 29.8, 5400, "minecraft"),
    ("first_playable_frame", 35.2, 16, "minecraft"),
]
#: Phases the mod cannot observe (before its entrypoint).
UNOBSERVED_PHASES = {"process_start", "jvm_init"}


def make_m6_session(session_id=None, seed=41, duration_s=60.0,
                    fixture_id="T18", cold=True, startup=True,
                    network_burst=False, slow_io=False,
                    mixin_overlap=False, mixin_conflict=False,
                    event_hot=False, log_spam=False,
                    crash=False, oom=False, freeze=False,
                    deadlock=False, terminated=False,
                    lock_contention=False):
    """Synthetic startup/network/io/mixin/incident session (M6 fixtures).

    Emits 30 fps frames + 20 TPS ticks for ``duration_s`` seconds plus
    the injected faults selected by the flags. Every value is
    deterministic (seeded). Payload-free by construction: no event
    carries a raw payload, chat text, credential, address or log line
    — log markers carry only a fingerprint, a rate and a redacted
    snippet (``[REDACTED]`` placeholders).

    Flags (each fixture enables the ones it needs):
    - startup: startup.phase spans (cold ~35 s / warm ~11 s, cached);
      pre-entrypoint phases are emitted as ``unobserved``.
    - network_burst: a custom-payload channel at 200 packets/s while
      the player is idle (T20); login-phase handshake traffic is a
      control (separate window, not spam).
    - slow_io: a 1200 ms region read on the critical path with a
      blocked server tick, plus a 900 ms *async* shader-cache read
      that must NOT be blamed (control).
    - mixin_overlap: @Inject + @Redirect on the same method
      (compatible overlap — NOT a confirmed conflict).
    - mixin_conflict: two @Redirects on one method (investigate) plus
      an @Overwrite that failed to apply.
    - event_hot: one EventBus listener with 3600 calls / 4200 ms total.
    - log_spam: one exception fingerprint at 240/min with a nested
      cause chain (redacted); a rare marker (3x) is the control.
    - crash: incident.crash with a nested cause chain + suppressed
      exceptions and a crash-report attachment record.
    - oom: incident.oom with *partial* evidence only (heap samples
      stop, no heap dump, no hs_err; OOM-killer NOT asserted).
    - freeze/deadlock: incident.freeze with a 45 s heartbeat stall,
      watchdog_state "captured", UI disconnected, no auto-restart;
      with deadlock=True an observed cpu.deadlock wait cycle is the
      (observed, not inferred) cause.
    - terminated: session ends abnormally with reason "unknown" and a
      2 s trailing gap — no incident claims a cause.
    - lock_contention: a cpu.lock event (320 ms wait, owner + waiter).
    """
    rng = random.Random(seed)
    session_id = session_id or str(uuid.uuid4())
    events = []
    seq = 0
    t0 = 1_700_000_000_000_000_000

    def emit(ts_ns, event_type, **kw):
        nonlocal seq
        seq += 1
        ev = base_event(session_id, seq, ts_ns, event_type, fixture_id=fixture_id, **kw)
        events.append(ev)
        return ev

    emit(t0, "session.start",
         attributes={"fixture": fixture_id, "seed": seed,
                     "start_kind": "cold" if cold else "warm"})
    emit(t0, "capability", attributes={
        "frame": "measured", "tick": "measured", "memory": "measured",
        "startup": "measured" if startup else "not measured",
        "network": "measured", "io": "measured",
        "mixin": "measured" if (mixin_overlap or mixin_conflict) else "not measured",
        "eventbus": "measured" if event_hot else "not measured",
        "incident": "measured",
        "note": "synthetic fixture — payload-free by construction"})

    # ---- startup waterfall -------------------------------------------
    if startup:
        scale = 1.0 if cold else 0.3
        for phase, off, dur_ms, mod_id in STARTUP_PHASES:
            ts = t0 + int(off * scale * 1e9)
            d = max(16, int(dur_ms * scale))
            status = "unobserved" if phase in UNOBSERVED_PHASES else "ok"
            if phase == "shader_compile":
                status = "skipped"
            if phase == "resource_reload":
                status = "warning"
            attrs = {"phase": phase, "start_offset_s": round(off * scale, 2),
                     "mod_id": mod_id, "status": status,
                     "cache_hit": (not cold) and phase not in UNOBSERVED_PHASES}
            if phase == "resource_reload":
                attrs["warning"] = "datapack 'fixture:extra' overrides 3 tags"
            if phase == "shader_compile":
                attrs["note"] = "no shader pack active — phase skipped, not an error"
            ev = emit(ts, "startup.phase", duration_ns=d * 1_000_000,
                      thread_name="Render thread", mod_id=mod_id,
                      attributes=attrs)
            if phase in UNOBSERVED_PHASES:
                ev["measurement_kind"] = "not measured"

    # ---- frames / ticks ----------------------------------------------
    fps = 30.0
    n_frames = int(duration_s * fps)
    frame_interval_ns = int(1e9 / fps)
    freeze_at = int(45 * fps) if freeze else None
    end_frame = n_frames
    if terminated:
        end_frame = int(48 * fps)  # trace stops 2 s before the end event
    for i in range(end_frame):
        ts = t0 + i * frame_interval_ns
        dur_ms = max(8.0, rng.gauss(16.0, 1.5))
        if freeze and i == freeze_at:
            dur_ms = 45000.0  # one frozen frame: heartbeat stall
        emit(ts, "frame", frame_id=i, duration_ns=int(dur_ms * 1e6),
             thread_name="Render thread", mod_id="minecraft",
             attributes={"cpu_ms": round(min(dur_ms, 16.0) * 0.9, 2)})
        if i % 3 == 0:  # 20 TPS... at 30 fps this is 10 TPS of samples; ticks carry ids
            tick_dur = rng.gauss(12.0, 2.0)
            if slow_io and i == int(30 * fps):
                tick_dur = 1250.0  # blocked on the slow region read
            emit(ts, "tick", tick_id=i // 3,
                 duration_ns=int(max(1.0, tick_dur) * 1e6),
                 thread_name="Server thread", mod_id="minecraft",
                 attributes={"dimension": "minecraft:overworld"})
        if i % 60 == 0:
            emit(ts, "memory.sample",
                 attributes={"heap_used_mb": round(1800 + i * 0.2 + rng.gauss(0, 15), 1),
                             "heap_max_mb": 4096, "gc_count": i // 600,
                             "alloc_rate_mb_s": round(rng.gauss(40.0, 5.0), 1)})

    # ---- network ------------------------------------------------------
    def _packet(channel, packet_type, direction, count, bytes_total,
                size_p95, encode_p95, handler_p95, errors, window_s,
                phase="play", side="integrated"):
        ts = t0 + int(10e9)
        emit(ts, "network.packet",
             attributes={"channel": channel, "packet_type": packet_type,
                         "direction": direction, "count": count,
                         "bytes_total": bytes_total,
                         "size_p95_bytes": size_p95,
                         "encode_ms_p95": encode_p95,
                         "handler_ms_p95": handler_p95, "errors": errors,
                         "packets_per_s": round(count / window_s, 1),
                         "bytes_per_s": round(bytes_total / window_s, 1),
                         "window_s": window_s, "phase": phase, "side": side})
    _packet("minecraft:play", "minecraft:play", "server->client",
            1800, 540_000, 300, 0.2, 0.4, 0, 60.0)
    _packet("minecraft:play", "minecraft:play", "client->server",
            1200, 96_000, 80, 0.1, 0.2, 0, 60.0)
    _packet("forge:handshake", "forge:handshake", "server->client",
            40, 8_000, 200, 0.3, 0.5, 0, 5.0, phase="login")
    if network_burst:
        _packet("fixture:spam", "minecraft:custom_payload", "server->client",
                12_000, 6_000_000, 500, 0.2, 0.4, 0, 60.0,
                phase="play", side="integrated")
        # The burst happens while the player is idle (standing still).
        emit(t0 + int(10e9), "session.mark",
             attributes={"label": "player_idle_during_burst",
                         "note": "burst observed while standing still — "
                                 "not login traffic"})

    # ---- disk I/O ------------------------------------------------------
    def _io(subsystem, operation, bytes_total, duration_ms, queue,
            errors, critical_path, correlated_thread=None):
        emit(t0 + int(30e9), "io.operation",
             attributes={"subsystem": subsystem, "operation": operation,
                         "bytes_total": bytes_total,
                         "duration_ms": duration_ms, "queue_depth": queue,
                         "errors": errors, "critical_path": critical_path,
                         "correlated_thread": correlated_thread,
                         "window_s": 60.0})
    _io("region", "read", 48_000_000, 320, 2, 0, False)
    _io("save", "write", 12_000_000, 180, 1, 0, False)
    _io("config", "read", 200_000, 12, 0, 0, False)
    if slow_io:
        _io("region", "read", 8_388_608, 1200, 1, 0, True,
            correlated_thread="Server thread")
        _io("shader_cache", "read", 64_000_000, 900, 3, 0, False,
            correlated_thread=None)

    # ---- mixins + EventBus --------------------------------------------
    def _mixin(mod_id, config, target_class, target_method, injection,
               priority, outcome, error=None):
        attrs = {"mod_id": mod_id, "mixin_config": config,
                 "target_class": target_class,
                 "target_method": target_method,
                 "injection": injection, "priority": priority,
                 "outcome": outcome}
        if error:
            attrs["error"] = error
        emit(t0 + int(13e9), "mixin.transform", mod_id=mod_id,
             attributes=attrs)
    if mixin_overlap:
        _mixin("fixture", "fixture.mixins.json",
               "net.minecraft.world.level.chunk.LevelChunk",
               "getBlockState", "@Inject", 1000, "applied")
        _mixin("fixture", "fixture.mixins.json",
               "net.minecraft.world.level.chunk.LevelChunk",
               "getBlockState", "@Redirect", 1000, "applied")
    if mixin_conflict:
        _mixin("fixture", "fixture.mixins.json",
               "net.minecraft.server.MinecraftServer",
               "tick", "@Redirect", 500, "applied")
        _mixin("fixture", "fixture.mixins.json",
               "net.minecraft.server.MinecraftServer",
               "tick", "@Redirect", 1000, "applied")
        _mixin("fixture", "fixture.mixins.json",
               "net.minecraft.world.entity.Entity",
               "tick", "@Overwrite", 1000, "failed",
               error="target method not found (remap mismatch)")
    if event_hot:
        emit(t0 + int(20e9), "eventbus.listener",
             attributes={"owner": "fixture", "event_type": "TickEvent.ServerTickEvent",
                         "side": "server", "priority": "NORMAL",
                         "calls": 3600, "total_ms": 4200.0, "self_ms": 3800.0,
                         "calls_per_s": 60.0, "exceptions": 0})
        emit(t0 + int(20e9), "eventbus.listener",
             attributes={"owner": "minecraft", "event_type": "TickEvent.RenderTickEvent",
                         "side": "client", "priority": "NORMAL",
                         "calls": 1800, "total_ms": 120.0, "self_ms": 110.0,
                         "calls_per_s": 30.0, "exceptions": 0})

    # ---- log markers ----------------------------------------------------
    if log_spam:
        emit(t0 + int(25e9), "log.marker",
             attributes={"fingerprint": "java.lang.NullPointerException:tick_entity",
                         "level": "ERROR", "count": 240, "rate_per_min": 240.0,
                         "window_s": 60.0,
                         "nested_causes": ["java.lang.NullPointerException",
                                           "java.lang.IllegalStateException"],
                         "suppressed": [],
                         "message_redacted": "NullPointerException at tick_entity "
                                             "token=[REDACTED] user=[REDACTED]",
                         "stack_frames": ["net.minecraft.world.level.Level.tick",
                                          "fixture.LeakyTickHandler.onTick",
                                          "net.minecraftforge.eventbus.EventBus.post"]})
        emit(t0 + int(25e9), "log.marker",
             attributes={"fingerprint": "java.lang.IllegalArgumentException:bad_config",
                         "level": "WARN", "count": 3, "rate_per_min": 3.0,
                         "window_s": 60.0, "nested_causes": [],
                         "suppressed": [],
                         "message_redacted": "bad config value [REDACTED]",
                         "stack_frames": []})

    # ---- locks / deadlock ----------------------------------------------
    if lock_contention:
        emit(t0 + int(30e9), "cpu.lock",
             attributes={"lock": "chunk-load-lock",
                         "waiter_thread": "Server thread",
                         "owner_thread": "Worldgen worker-1",
                         "wait_ms": 320.0, "thread": "Server thread"},
             thread_name="Server thread")
    if deadlock:
        emit(t0 + int(45e9), "cpu.deadlock",
             attributes={"cycle": ["Render thread", "Server thread"],
                         "locks": ["chunk-load-lock", "render-lock"],
                         "wait_ms": 45000.0},
             thread_name="Render thread")

    # ---- incidents -------------------------------------------------------
    if crash:
        emit(t0 + int(40e9), "incident.crash",
             attributes={"kind": "crash", "severity": "critical",
                         "confidence": "probable",
                         "cause_chain": [
                             {"exception": "java.lang.RuntimeException",
                              "message_redacted": "tick loop failed [REDACTED]",
                              "stack_frames": ["net.minecraft.server.MinecraftServer.tick",
                                               "fixture.CrashyMod.onServerTick"]},
                             {"exception": "java.lang.NullPointerException",
                              "message_redacted": "null entity [REDACTED]",
                              "stack_frames": ["net.minecraft.world.level.Level.tick",
                                               "fixture.LeakyTickHandler.onTick"]}],
                         "suppressed": ["java.lang.IllegalStateException: suppressed cleanup"],
                         "evidence": {"crash_report": True, "hs_err": False,
                                      "log_tail_lines": 200, "truncated": False,
                                      "jvm_args_redacted": True,
                                      "modlist_hash": "sha256:fixture-only"},
                         "t_minus_s": 60,
                         "watchdog_state": "bundle written",
                         "note": "cause chain is direct evidence; the crash "
                                 "is probable, not confirmed, without a "
                                 "reproduced fix"})
    if oom:
        emit(t0 + int(50e9), "incident.oom",
             attributes={"kind": "oom", "severity": "critical",
                         "confidence": "suspected",
                         "cause_chain": [],
                         "suppressed": [],
                         "evidence": {"heap_dump": False, "hs_err": False,
                                      "heap_samples_stop": True,
                                      "log_tail_lines": 120, "truncated": True,
                                      "truncated_lines": 40,
                                      "oom_killer_asserted": False},
                         "t_minus_s": 60,
                         "watchdog_state": "bundle written (partial)",
                         "note": "partial evidence only — heap samples stop "
                                 "at the OOM; no heap dump, no hs_err. The "
                                 "OOM killer / driver reset is NOT asserted "
                                 "without OS evidence."})
    if freeze:
        emit(t0 + int(45e9), "incident.freeze",
             attributes={"kind": "freeze", "severity": "high",
                         "confidence": "probable" if deadlock else "suspected",
                         "cause_chain": ([{"exception": "deadlock cycle observed",
                                           "message_redacted": "Render thread <-> Server thread",
                                           "stack_frames": []}] if deadlock else []),
                         "suppressed": [],
                         "evidence": {"heartbeat_stall_s": 45,
                                      "watchdog_state": "captured",
                                      "ui_connected": False,
                                      "auto_restart": False,
                                      "thread_dump": True,
                                      "truncated": False},
                         "t_minus_s": 60,
                         "watchdog_state": "captured",
                         "note": "watchdog captured the freeze; the game "
                                 "was NOT killed or restarted automatically"})

    # ---- session end ------------------------------------------------------
    if terminated:
        emit(t0 + int(50e9), "session.end",
             attributes={"exit": "abnormal", "exit_kind": "abrupt",
                         "reason": "unknown",
                         "last_event_gap_s": 2.0,
                         "note": "externally terminated disposable JVM; "
                                 "durable trace recovered, last 2.0 s may be "
                                 "lost; no cause is asserted"})
    else:
        emit(t0 + int(duration_s * 1e9), "session.end",
             attributes={"exit": "normal", "frames": end_frame})
    return events
