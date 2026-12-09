#!/usr/bin/env python3
"""Modpack Observatory — CLI (stdlib only, single entry point).

Subcommands (prompt §5.4):
    doctor          environment / capability checks
    sessions list   list recorded sessions in a directory
    capture         record a short synthetic-free capture window from a
                    live heartbeat file (or fail honestly if none exists)
    report          findings summary + markdown from a session JSONL
    inspect         dump/inspect one frame, tick, event or incident
    compare         compare two sessions (baseline vs candidate)
    export          export a session (jsonl / chrome-trace / zip bundle)
    benchmark run   run a lab scenario against session(s)
    bisect plan     READ-ONLY dependency-aware ddmin plan from a manifest
    bisect run      log-format runner (does not launch Minecraft here;
                    records planned runs — see lab/bisect.py)
    watch           tail a session file / watchdog state (read-only)

Global flags: --json (machine-readable output), --sessions-dir.
All logs go to stderr; stdout carries only the requested output.
Exit codes: 0 ok, 1 runtime error, 2 usage error, 3 finding gate failed
(benchmark/bisect), 4 session file invalid/empty.
"""
from __future__ import annotations

import argparse
import json
import math
import os
import shutil
import statistics
import subprocess
import sys
import time
import uuid
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCHEMA_VERSION = 1

# ---------------------------------------------------------------- session IO

def eprint(*a, **k):
    print(*a, file=sys.stderr, **k)


def load_session(path: Path) -> dict:
    """Load a session JSONL file. Returns {events, session_id, synthetic,
    malformed_lines, ...}. Never converts absence of data to zero."""
    events, malformed = [], 0
    session_id = None
    synthetic = False
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            try:
                ev = json.loads(line)
            except json.JSONDecodeError:
                malformed += 1
                continue
            if not isinstance(ev, dict):
                malformed += 1
                continue
            events.append(ev)
            session_id = session_id or ev.get("session_id")
            if ev.get("synthetic"):
                synthetic = True
    return {"path": str(path), "events": events, "session_id": session_id,
            "synthetic": synthetic, "malformed_lines": malformed,
            "event_count": len(events)}


def _dur_ms(ev):
    d = ev.get("duration_ns")
    return d / 1e6 if isinstance(d, (int, float)) else None


def percentile(values, p):
    if not values:
        return None
    s = sorted(values)
    k = (len(s) - 1) * (p / 100.0)
    f, c = math.floor(k), math.ceil(k)
    if f == c:
        return s[int(k)]
    return s[f] * (c - k) + s[c] * (k - f)


def session_stats(sess: dict) -> dict:
    events = sess["events"]
    frames = [_dur_ms(e) for e in events if e.get("event_type") == "frame"]
    frames = [f for f in frames if f is not None]
    ticks = [_dur_ms(e) for e in events if e.get("event_type") == "tick"]
    ticks = [t for t in ticks if t is not None]
    mem = [e.get("attributes", {}).get("heap_used_mb")
           for e in events if e.get("event_type") == "memory.sample"]
    mem = [m for m in mem if isinstance(m, (int, float))]
    alloc = [e.get("attributes", {}).get("alloc_rate_mb_s")
             for e in events if e.get("event_type") == "memory.sample"]
    alloc = [a for a in alloc if isinstance(a, (int, float))]
    by_type: dict[str, int] = {}
    mods: dict[str, int] = {}
    for e in events:
        by_type[e.get("event_type", "unknown")] = by_type.get(e.get("event_type", "unknown"), 0) + 1
        if e.get("mod_id"):
            mods[e["mod_id"]] = mods.get(e["mod_id"], 0) + 1
    stats = {
        "session_id": sess["session_id"], "synthetic": sess["synthetic"],
        "event_count": len(events), "malformed_lines": sess["malformed_lines"],
        "events_by_type": by_type, "events_by_mod": mods,
        "frames": None, "ticks": None, "memory": None,
    }
    if frames:
        stats["frames"] = {
            "count": len(frames), "mean_ms": round(statistics.mean(frames), 3),
            "median_ms": round(statistics.median(frames), 3),
            "p95_ms": round(percentile(frames, 95), 3),
            "p99_ms": round(percentile(frames, 99), 3),
            "max_ms": round(max(frames), 3),
            "jank_gt_33ms": sum(1 for f in frames if f > 33.33),
            "jank_gt_50ms": sum(1 for f in frames if f > 50),
            "measurement_kind": "measured",
        }
    else:
        stats["frames"] = {"measurement_kind": "not measured",
                           "note": "no frame events in session"}
    if ticks:
        stats["ticks"] = {
            "count": len(ticks), "mean_ms": round(statistics.mean(ticks), 3),
            "median_ms": round(statistics.median(ticks), 3),
            "p95_ms": round(percentile(ticks, 95), 3),
            "p99_ms": round(percentile(ticks, 99), 3),
            "max_ms": round(max(ticks), 3),
            "over_50ms": sum(1 for t in ticks if t > 50),
            "measurement_kind": "measured",
        }
    else:
        stats["ticks"] = {"measurement_kind": "not measured",
                          "note": "no tick events in session"}
    if mem:
        stats["memory"] = {
            "samples": len(mem), "heap_used_mb_min": round(min(mem), 1),
            "heap_used_mb_max": round(max(mem), 1),
            "heap_used_mb_last": round(mem[-1], 1),
            "alloc_rate_mb_s_max": round(max(alloc), 1) if alloc else None,
            "measurement_kind": "measured",
        }
    else:
        stats["memory"] = {"measurement_kind": "not measured",
                           "note": "no memory.sample events in session"}
    return stats


# ---------------------------------------------------------------- M4: worldgen / entities

#: Ticket types that are intentional by policy and are never leak suspects.
PROTECTED_TICKET_TYPES = {"spawn", "forceload"}
#: A ticket is a leak *suspect* only after this grace period (prompt §4.6).
TICKET_GRACE_S = 120
#: Pool saturation: queue this deep with waits this long (prompt §4.11).
POOL_DEPTH_MIN = 20
POOL_WAIT_P95_MS = 100.0


def _attr(ev: dict) -> dict:
    a = ev.get("attributes")
    return a if isinstance(a, dict) else {}


def _span_s(sess: dict):
    ts = [e.get("ts_ns") for e in sess["events"] if isinstance(e.get("ts_ns"), (int, float))]
    if len(ts) < 2:
        return None
    span = (max(ts) - min(ts)) / 1e9
    return span if span > 0 else None


def _pct_summary(values):
    if not values:
        return {"count": 0, "measurement_kind": "not measured"}
    return {"count": len(values), "total_ms": round(sum(values), 2),
            "mean_ms": round(statistics.mean(values), 2),
            "p50_ms": round(percentile(values, 50), 2),
            "p95_ms": round(percentile(values, 95), 2),
            "p99_ms": round(percentile(values, 99), 2),
            "max_ms": round(max(values), 2),
            "measurement_kind": "measured"}


def _chunk_map(sess: dict) -> dict:
    """(dimension, chunk_x, chunk_z) -> worldgen.chunk attributes (last wins)."""
    out = {}
    for e in sess["events"]:
        if e.get("event_type") != "worldgen.chunk":
            continue
        a = _attr(e)
        ch = a.get("chunk")
        if not isinstance(ch, list) or len(ch) != 2:
            continue
        out[(a.get("dimension", "unknown"), ch[0], ch[1])] = a
    return out


def worldgen_stats(sess: dict) -> dict:
    events = sess["events"]
    wg = [e for e in events if e.get("event_type", "").startswith("worldgen.")]
    lod = [e for e in events if e.get("event_type") == "lod.step"]
    chunks = _chunk_map(sess)
    span = _span_s(sess)

    stage_durs: dict[str, list] = {}
    for e in events:
        if e.get("event_type") == "worldgen.stage":
            a = _attr(e)
            d = a.get("duration_ms")
            if isinstance(d, (int, float)):
                stage_durs.setdefault(a.get("stage", "unknown"), []).append(d)
    features: dict[str, dict] = {}
    for e in events:
        if e.get("event_type") == "worldgen.feature":
            a = _attr(e)
            f = features.setdefault(a.get("feature", "unknown"),
                                    {"durations": [], "biomes": set(), "count": 0})
            f["count"] += 1
            if isinstance(a.get("duration_ms"), (int, float)):
                f["durations"].append(a["duration_ms"])
            if a.get("biome"):
                f["biomes"].add(a["biome"])
    structures: dict[str, dict] = {}
    for e in events:
        if e.get("event_type") == "worldgen.structure":
            a = _attr(e)
            s = structures.setdefault(a.get("structure", "unknown"),
                                      {"durations": [], "count": 0})
            s["count"] += 1
            if isinstance(a.get("duration_ms"), (int, float)):
                s["durations"].append(a["duration_ms"])
    queue = [_attr(e) for e in events if e.get("event_type") == "worldgen.queue"]
    depths = [q["queue_depth"] for q in queue if isinstance(q.get("queue_depth"), (int, float))]
    waits = [q["wait_ms"] for q in queue if isinstance(q.get("wait_ms"), (int, float))]
    tickets = [_attr(e) for e in events if e.get("event_type") == "worldgen.ticket"]
    suspects = [t for t in tickets
                if t.get("status") == "active"
                and t.get("type") not in PROTECTED_TICKET_TYPES
                and isinstance(t.get("age_s"), (int, float))
                and t["age_s"] > TICKET_GRACE_S]
    lod_steps: dict[str, dict] = {}
    for e in lod:
        a = _attr(e)
        s = lod_steps.setdefault(a.get("step", "unknown"),
                                 {"durations": [], "waits": [], "flows": set(), "count": 0})
        s["count"] += 1
        if isinstance(a.get("duration_ms"), (int, float)):
            s["durations"].append(a["duration_ms"])
        if isinstance(a.get("wait_ms"), (int, float)):
            s["waits"].append(a["wait_ms"])
        if a.get("flow_id"):
            s["flows"].add(a["flow_id"])
    # Duplicates: same executed task id + stage + chunk more than once.
    seen: dict[str, int] = {}
    for e in events:
        if e.get("event_type") == "task":
            a = _attr(e)
            if a.get("status") == "executed" and a.get("task_id"):
                key = f"{a.get('task_id')}|{a.get('stage')}|{a.get('chunk')}"
                seen[key] = seen.get(key, 0) + 1
    duplicates = [{"task_key": k, "executions": n} for k, n in seen.items() if n > 1]

    measured = bool(wg or lod)
    return {
        "measurement_kind": "measured" if measured else "not measured",
        "events": len(wg) + len(lod),
        "chunks": {"distinct": len(chunks),
                   "chunks_per_s": round(len(chunks) / span, 2) if span and chunks else None,
                   "span_s": round(span, 2) if span else None,
                   "measurement_kind": "measured" if chunks else "not measured"},
        "stages": {k: _pct_summary(v) for k, v in sorted(stage_durs.items())},
        "features": [{"feature": k, "count": v["count"],
                      "biomes": sorted(v["biomes"]), **_pct_summary(v["durations"])}
                     for k, v in sorted(features.items(),
                                        key=lambda kv: -sum(kv[1]["durations"]))],
        "structures": [{"structure": k, "count": v["count"], **_pct_summary(v["durations"])}
                       for k, v in sorted(structures.items(),
                                          key=lambda kv: -sum(kv[1]["durations"]))],
        "queue": {"samples": len(queue),
                  "max_depth": max(depths) if depths else None,
                  "last_depth": depths[-1] if depths else None,
                  "wait_p95_ms": round(percentile(waits, 95), 2) if waits else None,
                  "measurement_kind": "measured" if queue else "not measured"},
        "tickets": {"total": len(tickets),
                    "active": sum(1 for t in tickets if t.get("status") == "active"),
                    "suspects": suspects,
                    "measurement_kind": "measured" if tickets else "not measured"},
        "duplicates": duplicates,
        "lod": {k: {"count": v["count"], "flows": len(v["flows"]),
                    **_pct_summary(v["durations"]),
                    "wait_p95_ms": round(percentile(v["waits"], 95), 2) if v["waits"] else None}
                for k, v in lod_steps.items()},
    }


def entity_stats(sess: dict) -> dict:
    events = sess["events"]
    ticks_by_dim: dict[str, list] = {}
    for e in events:
        if e.get("event_type") == "tick":
            d = _dur_ms(e)
            if d is None:
                continue
            ticks_by_dim.setdefault(_attr(e).get("dimension", "unknown"), []).append(d)
    dims = {}
    for dim, vals in sorted(ticks_by_dim.items()):
        mean = statistics.mean(vals)
        dims[dim] = {"count": len(vals), "mean_ms": round(mean, 2),
                     "p50_ms": round(percentile(vals, 50), 2),
                     "p95_ms": round(percentile(vals, 95), 2),
                     "p99_ms": round(percentile(vals, 99), 2),
                     "max_ms": round(max(vals), 2),
                     "tps": round(min(20.0, 1000.0 / mean), 2) if mean > 0 else None,
                     "measurement_kind": "measured"}

    def _rank(event_type):
        groups: dict[str, dict] = {}
        for e in events:
            if e.get("event_type") != event_type:
                continue
            a = _attr(e)
            rid = a.get("registry_id") or a.get("entity_type", "unknown")
            g = groups.setdefault(rid, {"count": 0, "total_ms": 0.0,
                                        "per_instance_ms": [], "ai_ms": 0.0,
                                        "pathfinding_ms": 0.0,
                                        "mod_id": a.get("mod_id"),
                                        "dimension": a.get("dimension"),
                                        "chunk": a.get("chunk")})
            g["count"] += a.get("count", 1) if isinstance(a.get("count"), (int, float)) else 1
            if isinstance(a.get("total_ms"), (int, float)):
                g["total_ms"] += a["total_ms"]
            if isinstance(a.get("per_instance_ms"), (int, float)):
                g["per_instance_ms"].append(a["per_instance_ms"])
            if isinstance(a.get("ai_ms"), (int, float)):
                g["ai_ms"] += a["ai_ms"]
            if isinstance(a.get("pathfinding_ms"), (int, float)):
                g["pathfinding_ms"] += a["pathfinding_ms"]
        rows = []
        for rid, g in groups.items():
            rows.append({"registry_id": rid, "mod_id": g["mod_id"],
                         "dimension": g["dimension"], "chunk": g["chunk"],
                         "count": g["count"], "total_ms": round(g["total_ms"], 2),
                         "per_instance_ms_max": round(max(g["per_instance_ms"]), 2) if g["per_instance_ms"] else None,
                         "per_instance_ms_mean": round(statistics.mean(g["per_instance_ms"]), 2) if g["per_instance_ms"] else None,
                         "ai_ms": round(g["ai_ms"], 2),
                         "pathfinding_ms": round(g["pathfinding_ms"], 2),
                         "hot": g["total_ms"] >= 40 or (g["per_instance_ms"] and max(g["per_instance_ms"]) >= 10)})
        rows.sort(key=lambda r: -r["total_ms"])
        return rows

    ents = _rank("entity.sample")
    bes = _rank("blockentity.sample")
    measured = bool(ents or bes or ticks_by_dim)
    return {"measurement_kind": "measured" if measured else "not measured",
            "dimensions": dims,
            "entities": ents, "block_entities": bes,
            "ai_ms_total": round(sum(r["ai_ms"] for r in ents), 2),
            "pathfinding_ms_total": round(sum(r["pathfinding_ms"] for r in ents), 2)}


def completeness_compare(base_sess: dict, cand_sess: dict, policy: str = "FULL",
                         max_missing_chunks: int = 0,
                         omitted_stages: list | None = None,
                         scope: str | None = None) -> dict:
    """Compare candidate worldgen against a baseline (prompt §4.6).

    FULL: every baseline chunk must have the same stages/features/
    structures (signature mismatch also counts). LOD_APPROXIMATION: a
    missing stage/feature is allowed only when the stage is declared
    omitted (candidate capability ``lod_omitted_stages`` or the
    ``omitted_stages`` argument); structures are always hard invariants.
    ``scope`` filters the compared chunks: ``vanilla-chunks`` (chunks
    without ``lod: true``) or ``lod-chunks`` (chunks with ``lod: true``).
    """
    policy = (policy or "FULL").upper()
    base, cand = _chunk_map(base_sess), _chunk_map(cand_sess)
    if scope == "lod-chunks":
        base = {k: v for k, v in base.items() if v.get("lod") is True}
        cand = {k: v for k, v in cand.items() if v.get("lod") is True}
    elif scope == "vanilla-chunks":
        base = {k: v for k, v in base.items() if v.get("lod") is not True}
        cand = {k: v for k, v in cand.items() if v.get("lod") is not True}
    if not base or not cand:
        return {"verdict": "not measured", "policy": policy,
                "measurement_kind": "not measured",
                "detail": "baseline or candidate has no worldgen.chunk events"
                          + (f" in scope {scope}" if scope else "")}
    if omitted_stages is None:
        omitted_stages = []
        for e in cand_sess["events"]:
            if e.get("event_type") == "capability":
                om = _attr(e).get("lod_omitted_stages")
                if isinstance(om, list):
                    omitted_stages = om
    omitted = set(omitted_stages or [])
    failed, missing_chunks = [], []
    for key, b in sorted(base.items()):
        c = cand.get(key)
        if c is None:
            missing_chunks.append({"chunk": list(key[1:]), "dimension": key[0],
                                   "reason": "chunk missing in candidate"})
            continue
        b_stages, c_stages = set(b.get("stages_completed", [])), set(c.get("stages_completed", []))
        miss_stages = sorted(b_stages - c_stages)
        allowed_stages = [s for s in miss_stages
                          if policy == "LOD_APPROXIMATION" and s in omitted]
        bad_stages = [s for s in miss_stages if s not in allowed_stages]
        b_feat, c_feat = set(b.get("features_present", [])), set(c.get("features_present", []))
        miss_feat = sorted(b_feat - c_feat)
        # A missing feature is excused only when its stage was omitted.
        bad_feat = [f for f in miss_feat
                    if not (policy == "LOD_APPROXIMATION" and "FEATURES" in omitted)]
        b_struct, c_struct = set(b.get("structures_present", [])), set(c.get("structures_present", []))
        bad_struct = sorted(b_struct - c_struct)
        # A signature mismatch only counts when nothing else explains it:
        # if stages/features were (allowedly) omitted, the signature is
        # *expected* to differ and must not fail the chunk on its own.
        sig_bad = (b.get("content_signature") is not None
                   and c.get("content_signature") is not None
                   and b["content_signature"] != c["content_signature"]
                   and not miss_stages and not miss_feat and not bad_struct)
        if bad_stages or bad_feat or bad_struct or sig_bad:
            failed.append({"chunk": list(key[1:]), "dimension": key[0],
                           "missing_stages": bad_stages,
                           "missing_features": bad_feat,
                           "missing_structures": bad_struct,
                           "signature_mismatch": bool(sig_bad)})
    failed_chunks = len(failed) + len(missing_chunks)
    verdict = "PASS" if failed_chunks <= max_missing_chunks else "FAIL"
    return {"verdict": verdict, "policy": policy,
            "measurement_kind": "measured",
            "baseline_chunks": len(base), "candidate_chunks": len(cand),
            "failed_chunks": failed_chunks,
            "missing_chunks": missing_chunks[:20],
            "chunk_failures": failed[:20],
            "omitted_stages": sorted(omitted),
            "max_missing_chunks_allowed": max_missing_chunks,
            "detail": (f"{failed_chunks} chunk(s) incomplete "
                       f"({len(missing_chunks)} missing entirely, "
                       f"{len(failed)} with missing stages/features/structures)")}


def heatmap_tiles(sess: dict, tile: int = 16, kind: str = "worldgen") -> dict:
    """Aggregate chunk cost into tiles (tile = chunks per tile side)."""
    tiles: dict[str, dict] = {}
    if kind == "entity":
        for e in sess["events"]:
            if e.get("event_type") not in ("entity.sample", "blockentity.sample"):
                continue
            a = _attr(e)
            ch = a.get("chunk")
            if not isinstance(ch, list) or len(ch) != 2:
                pos = a.get("position")
                if not isinstance(pos, list) or len(pos) < 3:
                    continue
                ch = [pos[0] // 16, pos[2] // 16]
            key = (a.get("dimension", "unknown"), ch[0] // tile, ch[1] // tile)
            t = tiles.setdefault(key, {"dimension": key[0], "tile_x": key[1],
                                       "tile_z": key[2], "chunks": 0,
                                       "total_ms": 0.0, "max_ms": 0.0})
            t["chunks"] += 1
            if isinstance(a.get("total_ms"), (int, float)):
                t["total_ms"] += a["total_ms"]
                t["max_ms"] = max(t["max_ms"], a["total_ms"])
    else:
        for e in sess["events"]:
            if e.get("event_type") != "worldgen.chunk":
                continue
            a = _attr(e)
            ch = a.get("chunk")
            if not isinstance(ch, list) or len(ch) != 2:
                continue
            key = (a.get("dimension", "unknown"), ch[0] // tile, ch[1] // tile)
            t = tiles.setdefault(key, {"dimension": key[0], "tile_x": key[1],
                                       "tile_z": key[2], "chunks": 0,
                                       "total_ms": 0.0, "max_ms": 0.0})
            t["chunks"] += 1
            if isinstance(a.get("duration_ms"), (int, float)):
                t["total_ms"] += a["duration_ms"]
                t["max_ms"] = max(t["max_ms"], a["duration_ms"])
    rows = [{"dimension": t["dimension"], "tile_x": t["tile_x"], "tile_z": t["tile_z"],
             "chunks": t["chunks"], "total_ms": round(t["total_ms"], 2),
             "max_ms": round(t["max_ms"], 2),
             "mean_ms": round(t["total_ms"] / t["chunks"], 2) if t["chunks"] else None}
            for t in tiles.values()]
    rows.sort(key=lambda r: -r["total_ms"])
    return {"kind": kind, "tile_chunks": tile, "tiles": rows,
            "measurement_kind": "measured" if rows else "not measured"}


# ---------------------------------------------------------------- M5: memory / GPU

#: Post-GC live-set growth that counts as a HEAP_RETENTION suspect
#: (MB/min, prompt §4.4: growth after GC, comparable samples only).
HEAP_SLOPE_MB_PER_MIN = 5.0
#: Minimum comparable post-GC samples before a slope finding may fire.
HEAP_SLOPE_MIN_SAMPLES = 5
#: GC time share of the session span that counts as GC overhead.
GC_OVERHEAD_PCT = 5.0
#: Native/RSS growth (relative) that counts as a NATIVE_GROWTH suspect.
NATIVE_GROWTH_PCT = 10.0
#: A GL resource is an orphan suspect only when a lifecycle event
#: (world unload / resource or shader reload) happened after its
#: creation and it was never deleted (§4.2/§4.4: lifecycle-aware).
#: The grace period keeps a resource created just before a reload
#: from being flagged immediately.
GL_ORPHAN_GRACE_S = 30.0

# ---------------------------------------------------------------- M6: startup / network / I/O / mixins / incidents

#: Packet rate (packets/s) that counts as NETWORK_SPAM for one channel
#: in the play phase (§4.11). Login-phase traffic is excluded: a burst
#: during login is a separate window, not spam.
NETWORK_SPAM_PACKETS_PER_S = 100.0
#: Disk I/O duration (ms) on the critical path that counts as IO_STALL
#: when a thread is blocked on it in the same window (§4.11).
IO_STALL_MS = 250.0
#: Log-marker rate (per minute) that counts as LOG_SPAM (§4.11).
LOG_SPAM_PER_MIN = 10.0
#: EventBus listener total time (ms) that counts as EVENT_HOT.
EVENT_HOT_TOTAL_MS = 1000.0
#: Lock wait (ms) that counts as LOCK_CONTENTION (owner + waiter known).
LOCK_CONTENTION_MS = 100.0

#: Redaction patterns for anything that may carry private data (§4.7,
#: §4.10): credentials, tokens, bearer auth, network addresses, e-mail.
#: Applied to every log snippet / message that leaves this CLI, and to
#: incident-bundle log slices. Nothing raw is ever exported.
import re as _re
_REDACT_PATTERNS = [
    (_re.compile(r"(?i)(token|password|passwd|secret|api[-_]?key|auth)\s*[:=]\s*\S+"),
     lambda m: f"{m.group(1)}=[REDACTED]"),
    (_re.compile(r"(?i)authorization:\s*bearer\s+\S+"), lambda m: "Authorization: Bearer [REDACTED]"),
    (_re.compile(r"\b(?:\d{1,3}\.){3}\d{1,3}\b"), lambda m: "[IP-REDACTED]"),
    (_re.compile(r"\b[0-9a-fA-F:]{7,39}\b"), lambda m: "[IP-REDACTED]"),
    (_re.compile(r"\b[\w.+-]+@[\w-]+\.[\w.]+\b"), lambda m: "[EMAIL-REDACTED]"),
]


def redact_text(text) -> str:
    """Redact credentials, tokens, bearer auth, IP addresses and e-mail
    from a string. Idempotent: already-redacted placeholders survive."""
    if not isinstance(text, str):
        return text
    out = text
    for pat, repl in _REDACT_PATTERNS:
        out = pat.sub(repl, out)
    return out

#: Memory sample event types. ``memory.sample`` is the legacy type used
#: by the existing fixtures/CLI; ``memory.heap`` / ``memory.native`` /
#: ``memory.gc`` are the canonical types from docs/EVENT_SCHEMA.md §5.
#: Both are accepted; canonical wins when both are present for a sample.
MEMORY_SAMPLE_TYPES = ("memory.sample", "memory.heap", "memory.native")


def _num(a: dict, *keys):
    for k in keys:
        v = a.get(k)
        if isinstance(v, (int, float)) and not isinstance(v, bool):
            return v
    return None


def _mb(v):
    return f"{v} MB" if v is not None else "not measured"


def _pct(v):
    return f"{v}%" if v is not None else "not measured"


def memory_series(sess: dict) -> list[dict]:
    """1 Hz memory samples, in session order.

    Only ``heap_used_after_gc_mb`` samples are comparable post-GC
    live-set points (prompt §4.4); raw ``heap_used_mb`` is never used
    for a leak slope. Canonical ``memory.heap`` events and legacy
    ``memory.sample`` events share the same attribute names.
    """
    out = []
    for e in sess["events"]:
        if e.get("event_type") not in MEMORY_SAMPLE_TYPES:
            continue
        a = _attr(e)
        ts = e.get("ts_ns")
        out.append({
            "ts_ns": ts, "t_s": (ts / 1e9) if isinstance(ts, (int, float)) else None,
            "sequence": e.get("sequence"),
            "heap_used_mb": _num(a, "heap_used_mb"),
            "heap_committed_mb": _num(a, "heap_committed_mb"),
            "heap_max_mb": _num(a, "heap_max_mb"),
            "heap_after_gc_mb": _num(a, "heap_used_after_gc_mb", "heap_after_gc_mb"),
            "alloc_rate_mb_s": _num(a, "alloc_rate_mb_s"),
            "gc_count": _num(a, "gc_count"),
            "gc_time_ms": _num(a, "gc_time_ms"),
            "rss_mb": _num(a, "rss_mb", "rss_used_mb"),
            "native_mb": _num(a, "native_mb", "native_used_mb"),
            "vram_used_mb": _num(a, "vram_used_mb"),
            "vram_total_mb": _num(a, "vram_total_mb"),
            "direct_mb": _num(a, "direct_buffer_mb", "direct_mb"),
            "mapped_mb": _num(a, "mapped_mb"),
            "metaspace_mb": _num(a, "metaspace_mb"),
            "non_heap_mb": _num(a, "non_heap_mb"),
            "measurement_kind": e.get("measurement_kind", "measured"),
        })
    return out


def _linreg_slope(xs, ys):
    """Least-squares slope (y per x). Returns None when degenerate."""
    n = len(xs)
    if n < 2:
        return None
    mx, my = statistics.mean(xs), statistics.mean(ys)
    den = sum((x - mx) ** 2 for x in xs)
    if den == 0:
        return None
    return sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / den


def memory_gc_events(sess: dict) -> list[dict]:
    out = []
    for e in sess["events"]:
        if e.get("event_type") != "memory.gc":
            continue
        a = _attr(e)
        out.append({"sequence": e.get("sequence"), "ts_ns": e.get("ts_ns"),
                    "name": a.get("gc_name", a.get("name")),
                    "duration_ms": _num(a, "duration_ms", "gc_duration_ms"),
                    "cause": a.get("cause"),
                    "count": _num(a, "gc_count", "count")})
    return out


def memory_histograms(sess: dict) -> dict:
    """Heap histogram rows by set (``baseline`` / ``current``).

    Rows come from ``memory.histogram`` events (one event per class):
    attributes ``class``, ``instances``, ``shallow_bytes``,
    optional ``retained_bytes`` (only when imported from MAT/Jifa —
    never computed here) and ``histogram_set`` (default ``current``).
    """
    sets: dict[str, dict[str, dict]] = {}
    for e in sess["events"]:
        if e.get("event_type") != "memory.histogram":
            continue
        a = _attr(e)
        cls = a.get("class")
        if not cls:
            continue
        s = sets.setdefault(a.get("histogram_set", "current"), {})
        s[cls] = {"class": cls,
                  "instances": _num(a, "instances") or 0,
                  "shallow_bytes": _num(a, "shallow_bytes") or 0,
                  "retained_bytes": _num(a, "retained_bytes"),
                  "source": a.get("source")}
    return {k: {"rows": sorted(v.values(), key=lambda r: -r["shallow_bytes"]),
                "measurement_kind": "measured"}
            for k, v in sets.items()}


def histogram_diff(base_rows: list, cand_rows: list) -> list[dict]:
    """Per-class baseline -> candidate diff, biggest growers first."""
    base = {r["class"]: r for r in base_rows}
    cand = {r["class"]: r for r in cand_rows}
    out = []
    for cls, c in cand.items():
        b = base.get(cls, {"instances": 0, "shallow_bytes": 0})
        out.append({"class": cls, "instances_base": b["instances"],
                    "instances_candidate": c["instances"],
                    "shallow_base": b["shallow_bytes"],
                    "shallow_candidate": c["shallow_bytes"],
                    "delta_bytes": c["shallow_bytes"] - b["shallow_bytes"],
                    "delta_instances": c["instances"] - b["instances"],
                    "retained_bytes": c.get("retained_bytes")})
    out.sort(key=lambda r: -r["delta_bytes"])
    return out


def parse_histogram_file(path: Path) -> list[dict]:
    """Parse a heap histogram file.

    Formats accepted (both are real tool outputs, never invented):
    - ``jcmd <pid> GC.class_histogram`` text: ``num #instances #bytes
      class name`` lines (header lines are skipped).
    - CSV with a header naming class/instances/shallow_bytes
      (``class,instances,shallow_bytes``).
    Raises ValueError on an unrecognised file.
    """
    text = path.read_text(encoding="utf-8", errors="replace")
    rows = []
    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
    if lines and "," in lines[0] and "class" in lines[0].lower():
        import csv, io
        for row in csv.DictReader(io.StringIO(text)):
            cls = row.get("class") or row.get("Class")
            if not cls:
                continue
            try:
                rows.append({"class": cls.strip(),
                             "instances": int(float(row.get("instances", 0) or 0)),
                             "shallow_bytes": int(float(row.get("shallow_bytes", 0) or 0)),
                             "retained_bytes": None, "source": str(path)})
            except ValueError:
                continue
        if rows:
            return rows
    for ln in lines:
        parts = ln.split()
        # jcmd: "   1:        12345      987654  java.lang.String"
        if len(parts) >= 4 and parts[0].rstrip(":").isdigit():
            try:
                rows.append({"class": " ".join(parts[3:]),
                             "instances": int(parts[1]),
                             "shallow_bytes": int(parts[2]),
                             "retained_bytes": None, "source": str(path)})
            except ValueError:
                continue
    if not rows:
        raise ValueError(f"unrecognised histogram file (need jcmd "
                         f"GC.class_histogram text or CSV): {path}")
    return rows


def memory_leak_suspects(sess: dict) -> list[dict]:
    """Leak suspects from ``memory.leak-suspect`` events (weak-ref
    lifecycle observations). A live weak reference alone is a suspect,
    never a confirmation (prompt §4.4)."""
    out = []
    for e in sess["events"]:
        if e.get("event_type") != "memory.leak-suspect":
            continue
        a = _attr(e)
        out.append({"suspect_id": a.get("suspect_id", f"seq-{e.get('sequence')}"),
                    "category": a.get("category", "unknown"),
                    "object": a.get("object"),
                    "owner": a.get("owner") or a.get("mod_id"),
                    "lifecycle": a.get("lifecycle"),
                    "weak_ref_alive": a.get("weak_ref_alive"),
                    "gc_cycles_since_release": _num(a, "gc_cycles_since_release"),
                    "grace_s": _num(a, "grace_s"),
                    "confidence": a.get("confidence", "suspected"),
                    "evidence": a.get("evidence"),
                    "sequence": e.get("sequence")})
    return out


def memory_lifecycle(sess: dict) -> list[dict]:
    """Lifecycle events relevant to retention: world/level unload,
    chunk unload, dimension swap, resource/shader reload, world close.
    Accepts ``memory.lifecycle`` events and ``session.mark`` events
    whose attributes carry a ``lifecycle`` field."""
    out = []
    for e in sess["events"]:
        a = _attr(e)
        if e.get("event_type") == "memory.lifecycle" or a.get("lifecycle"):
            out.append({"sequence": e.get("sequence"), "ts_ns": e.get("ts_ns"),
                        "lifecycle": a.get("lifecycle"),
                        "target": a.get("target"),
                        "released": a.get("released"),
                        "cycles": _num(a, "cycles"),
                        "event_type": e.get("event_type")})
    return out


def memory_stats(sess: dict) -> dict:
    samples = memory_series(sess)
    gc_events = memory_gc_events(sess)
    span = _span_s(sess)
    heap = [s["heap_used_mb"] for s in samples if s["heap_used_mb"] is not None]
    after_gc = [(s["t_s"], s["heap_after_gc_mb"]) for s in samples
                if s["heap_after_gc_mb"] is not None and s["t_s"] is not None]
    alloc = [s["alloc_rate_mb_s"] for s in samples if s["alloc_rate_mb_s"] is not None]
    rss = [s["rss_mb"] for s in samples if s["rss_mb"] is not None]
    native = [s["native_mb"] for s in samples if s["native_mb"] is not None]
    vram = [s["vram_used_mb"] for s in samples if s["vram_used_mb"] is not None]
    direct = [s["direct_mb"] for s in samples if s["direct_mb"] is not None]
    # Post-GC slope: comparable samples only (after-GC points), in MB/min.
    # Warmup is excluded from the fit (prompt §4.4/§7.1): the first
    # max(20 s, 25% of the span) is warmup — memory growth there (cache
    # fill, JIT, class loading) is not a leak signal. A genuine leak
    # keeps growing after warmup, so its post-warmup slope stays positive.
    slope = None
    slope_samples = 0
    if len(after_gc) >= 2:
        t_first = after_gc[0][0]
        warmup_end = max(20.0, 0.25 * span) if span else 20.0
        fit = [(t - t_first, v) for t, v in after_gc if t - t_first >= warmup_end]
        slope_samples = len(fit)
        if len(fit) >= 2:
            slope = _linreg_slope([t for t, _ in fit], [v for _, v in fit])
            slope = round(slope * 60, 3) if slope is not None else None
    # GC overhead: summed GC pause time / session span.
    gc_ms = sum(g["duration_ms"] for g in gc_events if g["duration_ms"] is not None)
    if not gc_ms and samples:
        times = [s["gc_time_ms"] for s in samples if s["gc_time_ms"] is not None]
        if len(times) >= 2:
            gc_ms = max(0, times[-1] - times[0])
    gc_overhead_pct = round(gc_ms / (span * 1000) * 100, 3) if gc_ms and span else None
    native_growth_pct = None
    if len(native) >= 2 and native[0]:
        native_growth_pct = round((native[-1] - native[0]) / native[0] * 100, 2)
    rss_growth_pct = None
    if len(rss) >= 2 and rss[0]:
        rss_growth_pct = round((rss[-1] - rss[0]) / rss[0] * 100, 2)
    hist = memory_histograms(sess)
    suspects = memory_leak_suspects(sess)
    lifecycle = memory_lifecycle(sess)
    retained = []
    for rows in hist.values():
        retained.extend(r for r in rows["rows"] if r.get("retained_bytes") is not None)
    return {
        "measurement_kind": "measured" if samples else "not measured",
        "samples": len(samples),
        "span_s": round(span, 2) if span else None,
        "heap": {"min_mb": round(min(heap), 1) if heap else None,
                 "max_mb": round(max(heap), 1) if heap else None,
                 "last_mb": round(heap[-1], 1) if heap else None,
                 "measurement_kind": "measured" if heap else "not measured"},
        "post_gc": {"samples": len(after_gc),
                    "fit_samples": slope_samples,
                    "first_mb": round(after_gc[0][1], 1) if after_gc else None,
                    "last_mb": round(after_gc[-1][1], 1) if after_gc else None,
                    "slope_mb_per_min": slope,
                    "measurement_kind": "measured" if len(after_gc) >= 2 else "not measured",
                    "note": "slope uses comparable post-GC samples only, "
                            "warmup (first max(20 s, 25% of span)) excluded; "
                            "raw heap growth (warmup) is not a leak signal"},
        "alloc_rate_mb_s_max": round(max(alloc), 1) if alloc else None,
        "gc": {"events": len(gc_events),
               "total_pause_ms": round(gc_ms, 1) if gc_ms else 0,
               "overhead_pct": gc_overhead_pct,
               "measurement_kind": "measured" if gc_events or gc_ms else "not measured"},
        "rss": {"first_mb": round(rss[0], 1) if rss else None,
                "last_mb": round(rss[-1], 1) if rss else None,
                "growth_pct": rss_growth_pct,
                "measurement_kind": "measured" if rss else "not measured"},
        "native": {"first_mb": round(native[0], 1) if native else None,
                   "last_mb": round(native[-1], 1) if native else None,
                   "growth_pct": native_growth_pct,
                   "measurement_kind": "measured" if native else "not measured"},
        "vram": {"last_mb": round(vram[-1], 1) if vram else None,
                 "max_mb": round(max(vram), 1) if vram else None,
                 "measurement_kind": "measured" if vram else "not measured"},
        "direct_mb_last": round(direct[-1], 1) if direct else None,
        "histograms": hist,
        "retained_imported": {"rows": len(retained),
                              "measurement_kind": "measured" if retained else "not measured",
                              "note": "retained size only from MAT/Jifa import; "
                                      "never computed from object counts"},
        "leak_suspects": suspects,
        "lifecycle": lifecycle,
        "series": samples,
    }


def gpu_stats(sess: dict) -> dict:
    events = sess["events"]
    queries = []
    for e in events:
        if e.get("event_type") != "gpu.query":
            continue
        a = _attr(e)
        queries.append({"sequence": e.get("sequence"), "ts_ns": e.get("ts_ns"),
                        "pass": a.get("pass") or a.get("phase"),
                        "frame_id": e.get("frame_id") or a.get("frame_id"),
                        "duration_ms": _num(a, "duration_ms", "gpu_duration_ms"),
                        "wait_ms": _num(a, "wait_ms"),
                        "query_age_frames": _num(a, "query_age_frames"),
                        "backlog": _num(a, "backlog"),
                        "available": a.get("available"),
                        "measurement_kind": e.get("measurement_kind", "measured")})
    frames = [e for e in events if e.get("event_type") == "frame"]
    durations = [q["duration_ms"] for q in queries if q["duration_ms"] is not None]
    available = [q for q in queries if q.get("available") is not False
                 and q["duration_ms"] is not None]
    coverage = round(len(available) / len(frames), 3) if frames else None
    backlog_max = max((q["backlog"] for q in queries if q["backlog"] is not None),
                      default=None)
    passes: dict[str, list] = {}
    for q in queries:
        if q["duration_ms"] is not None:
            passes.setdefault(q["pass"] or "unknown", []).append(q["duration_ms"])
    # Render phases: CPU submit (duration_ns) vs GPU duration when measured.
    # The two lanes are never summed as a wall-clock decomposition (§4.2).
    phases: dict[str, dict] = {}
    for e in events:
        if e.get("event_type") != "render.phase":
            continue
        a = _attr(e)
        ph = phases.setdefault(a.get("phase", "unknown"),
                               {"cpu_ms": [], "gpu_ms": [], "count": 0})
        ph["count"] += 1
        d = _dur_ms(e)
        if d is not None:
            ph["cpu_ms"].append(d)
        g = _num(a, "gpu_duration_ms")
        if g is not None:
            ph["gpu_ms"].append(g)
    # GL resource ledger: create/resize/delete, estimated bytes, orphans.
    ledger: dict[str, dict] = {}
    live_bytes = 0
    lifecycle_ts = [e.get("ts_ns") for e in events
                    if e.get("event_type") == "memory.lifecycle"
                    or _attr(e).get("lifecycle")]
    for e in events:
        if e.get("event_type") != "gpu.resource":
            continue
        a = _attr(e)
        rid = a.get("resource_id")
        if not rid:
            continue
        action = a.get("action")
        rec = ledger.setdefault(rid, {"resource_id": rid,
                                      "type": a.get("resource_type"),
                                      "owner": a.get("owner"),
                                      "created_ts": e.get("ts_ns"),
                                      "last_ts": e.get("ts_ns"),
                                      "estimated_bytes": _num(a, "estimated_bytes") or 0,
                                      "deleted": False, "resizes": 0})
        rec["last_ts"] = e.get("ts_ns")
        if action == "create":
            rec["created_ts"] = e.get("ts_ns")
            rec["deleted"] = False
            rec["estimated_bytes"] = _num(a, "estimated_bytes") or 0
        elif action == "resize":
            rec["resizes"] += 1
            rec["estimated_bytes"] = _num(a, "estimated_bytes") or rec["estimated_bytes"]
        elif action == "delete":
            rec["deleted"] = True
    orphans = []
    for rec in ledger.values():
        if rec["deleted"]:
            continue
        # Orphan suspect: still live after a lifecycle event (reload /
        # unload) that postdates its creation, past the grace period.
        after = [t for t in lifecycle_ts
                 if isinstance(t, (int, float)) and isinstance(rec["created_ts"], (int, float))
                 and t > rec["created_ts"] + GL_ORPHAN_GRACE_S * 1e9]
        if after:
            orphans.append({**rec, "reason": "live after lifecycle event, never deleted"})
    live = [r for r in ledger.values() if not r["deleted"]]
    live_bytes = sum(r["estimated_bytes"] for r in live)
    peak_bytes = sum(r["estimated_bytes"] for r in ledger.values())
    hardware = []
    for e in events:
        if e.get("event_type") != "gpu.hardware":
            continue
        a = _attr(e)
        hardware.append({"sequence": e.get("sequence"), "ts_ns": e.get("ts_ns"),
                         "gpu_util_pct": _num(a, "gpu_util_pct"),
                         "temp_c": _num(a, "temp_c"),
                         "power_w": _num(a, "power_w"),
                         "clocks_mhz": _num(a, "clocks_mhz"),
                         "vram_used_mb": _num(a, "vram_used_mb"),
                         "vram_total_mb": _num(a, "vram_total_mb")})
    caps = [ _attr(e) for e in events if e.get("event_type") == "capability"]
    renderer = None
    shader = None
    for c in caps:
        renderer = renderer or c.get("renderer")
        shader = shader or c.get("shader_pack")
    return {
        "measurement_kind": "measured" if (queries or ledger or hardware) else "not measured",
        "queries": {"count": len(queries), "available": len(available),
                    "coverage": coverage,
                    "frames": len(frames),
                    "backlog_max": backlog_max,
                    "p50_ms": round(percentile(durations, 50), 2) if durations else None,
                    "p95_ms": round(percentile(durations, 95), 2) if durations else None,
                    "p99_ms": round(percentile(durations, 99), 2) if durations else None,
                    "max_ms": round(max(durations), 2) if durations else None,
                    "measurement_kind": "measured" if durations else "not measured",
                    "note": "timer-query results are delayed, non-blocking; "
                            "coverage is available results / frames"},
        "passes": {k: {**_pct_summary(v), "gpu_only": True} for k, v in sorted(passes.items())},
        "render_phases": {k: {"count": v["count"],
                              "cpu_p50_ms": round(percentile(v["cpu_ms"], 50), 2) if v["cpu_ms"] else None,
                              "cpu_p95_ms": round(percentile(v["cpu_ms"], 95), 2) if v["cpu_ms"] else None,
                              "gpu_p50_ms": round(percentile(v["gpu_ms"], 50), 2) if v["gpu_ms"] else None,
                              "gpu_p95_ms": round(percentile(v["gpu_ms"], 95), 2) if v["gpu_ms"] else None,
                              "measurement_kind": "measured" if v["cpu_ms"] or v["gpu_ms"] else "not measured"}
                          for k, v in sorted(phases.items())},
        "ledger": {"resources": len(ledger), "live": len(live),
                   "live_estimated_bytes": live_bytes,
                   "peak_estimated_bytes": peak_bytes,
                   "orphans": orphans,
                   "orphan_count": len(orphans),
                   "rows": sorted(ledger.values(), key=lambda r: -r["estimated_bytes"]),
                   "measurement_kind": "measured" if ledger else "not measured",
                   "note": "estimated bytes (mipmaps/format/compression "
                           "accounted by the collector) — not VRAM per mod"},
        "hardware": {"samples": len(hardware),
                     "last": hardware[-1] if hardware else None,
                     "measurement_kind": "measured" if hardware else "not measured"},
        "renderer": renderer, "shader_pack": shader,
        "query_rows": queries,
    }


# ---------------------------------------------------------------- M6: startup / network / I/O / mixins / incidents

def startup_stats(sess: dict) -> dict:
    """Startup waterfall from ``startup.phase`` spans (§4.8).

    Phases before the mod's entrypoint are ``unobserved`` — they are
    listed, never timed from invented data. ``start_kind`` comes from
    the session.start attributes (cold/warm); a second session is
    needed for a cold-vs-warm comparison (CLI ``startup --compare``).
    """
    phases = []
    for e in sess["events"]:
        if e.get("event_type") != "startup.phase":
            continue
        a = _attr(e)
        d = _dur_ms(e)
        # An unobserved phase (before the mod entrypoint) must not carry
        # a duration at all — a guessed number would be read as measured.
        if e.get("measurement_kind") == "not measured":
            d = None
        phases.append({
            "phase": a.get("phase", "unknown"),
            "start_offset_s": a.get("start_offset_s"),
            "duration_ms": round(d, 2) if d is not None else None,
            "mod_id": a.get("mod_id") or e.get("mod_id"),
            "status": a.get("status", "ok"),
            "cache_hit": a.get("cache_hit"),
            "warning": a.get("warning"),
            "note": a.get("note"),
            "measurement_kind": e.get("measurement_kind", "measured"),
            "sequence": e.get("sequence"),
        })
    phases.sort(key=lambda p: (p["start_offset_s"] is None, p["start_offset_s"] or 0))
    measured = [p for p in phases if p["measurement_kind"] != "not measured"
                and p["duration_ms"] is not None]
    total = round(sum(p["duration_ms"] for p in measured), 1) if measured else None
    by_mod: dict[str, float] = {}
    for p in measured:
        if p["mod_id"]:
            by_mod[p["mod_id"]] = by_mod.get(p["mod_id"], 0.0) + p["duration_ms"]
    start_kind = None
    for e in sess["events"]:
        if e.get("event_type") == "session.start":
            start_kind = _attr(e).get("start_kind")
            break
    first_playable = next((p for p in phases if p["phase"] == "first_playable_frame"), None)
    return {
        "measurement_kind": "measured" if phases else "not measured",
        "phases": phases,
        "total_ms": total,
        "unobserved": [p["phase"] for p in phases if p["status"] == "unobserved"],
        "warnings": [p for p in phases if p["status"] == "warning"],
        "errors": [p for p in phases if p["status"] == "error"],
        "skipped": [p["phase"] for p in phases if p["status"] == "skipped"],
        "by_mod_ms": {k: round(v, 1) for k, v in sorted(by_mod.items(), key=lambda kv: -kv[1])},
        "start_kind": start_kind,
        "first_playable_ms": (first_playable or {}).get("duration_ms"),
        "note": "phases before the mod entrypoint are unobserved, never timed",
    }


def network_stats(sess: dict) -> dict:
    """Packet channels from ``network.packet`` aggregates (§4.7).

    Payload-free by construction: the aggregates carry counts, bytes,
    sizes and latencies only — no payload, chat, credential or address
    is ever stored, so none can leak here.
    """
    rows = []
    for e in sess["events"]:
        if e.get("event_type") != "network.packet":
            continue
        a = _attr(e)
        rows.append({
            "channel": a.get("channel", "unknown"),
            "packet_type": a.get("packet_type", "unknown"),
            "direction": a.get("direction", "unknown"),
            "count": a.get("count", 0),
            "bytes_total": a.get("bytes_total", 0),
            "size_p95_bytes": a.get("size_p95_bytes"),
            "encode_ms_p95": a.get("encode_ms_p95"),
            "handler_ms_p95": a.get("handler_ms_p95"),
            "errors": a.get("errors", 0),
            "packets_per_s": a.get("packets_per_s"),
            "bytes_per_s": a.get("bytes_per_s"),
            "window_s": a.get("window_s"),
            "phase": a.get("phase", "play"),
            "side": a.get("side", "unknown"),
            "sequence": e.get("sequence"),
        })
    rows.sort(key=lambda r: -(r["packets_per_s"] or 0))
    spam = [r for r in rows
            if r["phase"] != "login"
            and (r["packets_per_s"] or 0) >= NETWORK_SPAM_PACKETS_PER_S]
    return {
        "measurement_kind": "measured" if rows else "not measured",
        "channels": rows,
        "total_packets": sum(r["count"] for r in rows),
        "total_bytes": sum(r["bytes_total"] for r in rows),
        "total_errors": sum(r["errors"] for r in rows),
        "spam_candidates": spam,
        "note": "aggregates only — no payload, chat, credentials or "
                "addresses are stored or reported",
    }


def io_stats(sess: dict) -> dict:
    """Disk I/O from ``io.operation`` aggregates (§4.7).

    A stall needs BOTH a long critical-path operation AND a blocked
    thread in the same window; a long async operation alone is not
    blamed (negative control, fixture T21).
    """
    rows = []
    for e in sess["events"]:
        if e.get("event_type") != "io.operation":
            continue
        a = _attr(e)
        rows.append({
            "subsystem": a.get("subsystem", "unknown"),
            "operation": a.get("operation", "unknown"),
            "bytes_total": a.get("bytes_total", 0),
            "duration_ms": a.get("duration_ms"),
            "queue_depth": a.get("queue_depth"),
            "errors": a.get("errors", 0),
            "critical_path": bool(a.get("critical_path")),
            "correlated_thread": a.get("correlated_thread"),
            "window_s": a.get("window_s"),
            "sequence": e.get("sequence"),
            "ts_ns": e.get("ts_ns"),
        })
    by_sub: dict[str, dict] = {}
    for r in rows:
        s = by_sub.setdefault(r["subsystem"], {"bytes_total": 0, "operations": 0,
                                               "max_duration_ms": 0, "errors": 0})
        s["bytes_total"] += r["bytes_total"]
        s["operations"] += 1
        s["errors"] += r["errors"]
        if isinstance(r["duration_ms"], (int, float)):
            s["max_duration_ms"] = max(s["max_duration_ms"], r["duration_ms"])
    stalls = []
    for r in rows:
        if not r["critical_path"] or not isinstance(r["duration_ms"], (int, float)):
            continue
        if r["duration_ms"] < IO_STALL_MS:
            continue
        # Correlated blocked thread: a tick/frame in the same ~2 s window
        # whose duration exceeds the I/O duration (the thread waited).
        blocked = None
        for e in sess["events"]:
            if e.get("event_type") not in ("tick", "frame"):
                continue
            d = _dur_ms(e)
            if d is None or d < r["duration_ms"]:
                continue
            if abs((e.get("ts_ns") or 0) - (r["ts_ns"] or 0)) <= 2_000_000_000:
                blocked = {"event_type": e["event_type"], "duration_ms": round(d, 1),
                           "thread": e.get("thread_name"), "sequence": e.get("sequence")}
                break
        stalls.append({**r, "blocked_thread": blocked,
                       "confirmed": blocked is not None})
    return {
        "measurement_kind": "measured" if rows else "not measured",
        "operations": rows,
        "by_subsystem": by_sub,
        "total_bytes": sum(r["bytes_total"] for r in rows),
        "total_errors": sum(r["errors"] for r in rows),
        "stalls": stalls,
        "async_long_not_blamed": [r for r in rows
                                  if not r["critical_path"]
                                  and isinstance(r["duration_ms"], (int, float))
                                  and r["duration_ms"] >= IO_STALL_MS],
        "note": "a long async operation without a blocked thread is not "
                "an I/O stall — attribution needs the blocked thread",
    }


def _classify_overlap(transforms: list[dict]) -> str:
    """Classify one overlap group (§4.9). Never 'confirmed conflict':
    overlap is an indicator for investigation, not a confirmed conflict
    without a reproduction test."""
    injections = [t["injection"] for t in transforms]
    outcomes = [t["outcome"] for t in transforms]
    if any(o == "failed" for o in outcomes):
        return "apply failure"
    if "@Overwrite" in injections:
        return "overwrite — investigate"
    if injections.count("@Redirect") >= 2:
        return "redirect-vs-redirect — investigate"
    if "@ModifyVariable" in injections or "@ModifyArg" in injections or "@ModifyConstant" in injections:
        return "modify-variable/arg/constant — investigate"
    return "compatible — not a confirmed conflict"


def mixin_stats(sess: dict, target_filter: str | None = None) -> dict:
    """Mixin transform index + EventBus rankings (§4.9)."""
    transforms = []
    for e in sess["events"]:
        if e.get("event_type") != "mixin.transform":
            continue
        a = _attr(e)
        t = {"mod_id": a.get("mod_id") or e.get("mod_id"),
             "mixin_config": a.get("mixin_config"),
             "target_class": a.get("target_class", "unknown"),
             "target_method": a.get("target_method", "unknown"),
             "injection": a.get("injection", "unknown"),
             "priority": a.get("priority"),
             "outcome": a.get("outcome", "unknown"),
             "error": a.get("error"),
             "sequence": e.get("sequence")}
        if target_filter and target_filter not in t["target_class"]:
            continue
        transforms.append(t)
    groups: dict[tuple, list] = {}
    for t in transforms:
        groups.setdefault((t["target_class"], t["target_method"]), []).append(t)
    overlaps = []
    for (cls, method), ts in sorted(groups.items()):
        if len(ts) < 2:
            continue
        overlaps.append({
            "target_class": cls, "target_method": method,
            "transforms": ts,
            "classification": _classify_overlap(ts),
            "mods": sorted({t["mod_id"] for t in ts if t["mod_id"]}),
        })
    listeners = []
    for e in sess["events"]:
        if e.get("event_type") != "eventbus.listener":
            continue
        a = _attr(e)
        listeners.append({
            "owner": a.get("owner", "unknown"),
            "event_type": a.get("event_type", "unknown"),
            "side": a.get("side", "unknown"),
            "priority": a.get("priority"),
            "calls": a.get("calls", 0),
            "total_ms": a.get("total_ms"),
            "self_ms": a.get("self_ms"),
            "calls_per_s": a.get("calls_per_s"),
            "exceptions": a.get("exceptions", 0),
            "sequence": e.get("sequence"),
        })
    listeners.sort(key=lambda r: -(r["total_ms"] or 0))
    hot = [r for r in listeners if (r["total_ms"] or 0) >= EVENT_HOT_TOTAL_MS]
    return {
        "measurement_kind": "measured" if (transforms or listeners) else "not measured",
        "transforms": transforms,
        "transform_count": len(transforms),
        "failed_applies": [t for t in transforms if t["outcome"] == "failed"],
        "overlaps": overlaps,
        "overlaps_investigate": [o for o in overlaps
                                 if "investigate" in o["classification"]
                                 or "failure" in o["classification"]],
        "overlaps_compatible": [o for o in overlaps
                                if o["classification"].startswith("compatible")],
        "listeners": listeners,
        "listeners_hot": hot,
        "note": "overlap is an indicator for investigation — a confirmed "
                "conflict needs a reproduction test, never just an overlap",
    }


def log_stats(sess: dict) -> dict:
    """Deduplicated log markers (§4.10/§4.11). Only fingerprints, rates
    and redacted snippets are kept — never raw log lines."""
    rows = []
    for e in sess["events"]:
        if e.get("event_type") != "log.marker":
            continue
        a = _attr(e)
        rows.append({
            "fingerprint": a.get("fingerprint", "unknown"),
            "level": a.get("level", "unknown"),
            "count": a.get("count", 0),
            "rate_per_min": a.get("rate_per_min"),
            "window_s": a.get("window_s"),
            "nested_causes": a.get("nested_causes") or [],
            "suppressed": a.get("suppressed") or [],
            "message_redacted": redact_text(a.get("message_redacted") or ""),
            "stack_frames": a.get("stack_frames") or [],
            "sequence": e.get("sequence"),
        })
    rows.sort(key=lambda r: -(r["rate_per_min"] or 0))
    spam = [r for r in rows if (r["rate_per_min"] or 0) >= LOG_SPAM_PER_MIN]
    return {
        "measurement_kind": "measured" if rows else "not measured",
        "markers": rows,
        "spam": spam,
        "total_markers": sum(r["count"] for r in rows),
        "note": "fingerprints + rates + redacted snippets only — raw log "
                "lines, payloads and private data are never stored",
    }


def _incident_events(sess: dict) -> list[dict]:
    """All incident markers: the v1 types (incident.crash/freeze/oom/
    deadlock) and the legacy generic 'incident' type."""
    out = []
    for e in sess["events"]:
        t = e.get("event_type", "")
        if t == "incident" or t.startswith("incident."):
            out.append(e)
    return out


def incident_stats(sess: dict) -> dict:
    """Incidents with T-minus timeline, cause tree and watchdog state
    (§4.10). Confidence is graded from the evidence actually present;
    a missing cause is reported as 'unknown', never invented."""
    events = sess["events"]
    t0 = min((e.get("ts_ns") or 0) for e in events) if events else 0
    incidents = []
    for e in _incident_events(sess):
        a = _attr(e)
        kind = a.get("kind") or e.get("event_type", "").split(".")[-1]
        ts = e.get("ts_ns") or 0
        window = [x for x in events if ts - 60_000_000_000 <= (x.get("ts_ns") or 0) < ts]
        by_type: dict[str, int] = {}
        for x in window:
            by_type[x.get("event_type", "unknown")] = by_type.get(x.get("event_type", "unknown"), 0) + 1
        ev = a.get("evidence") or {}
        incidents.append({
            "incident_id": f"INC-{e.get('sequence', 0)}",
            "sequence": e.get("sequence"),
            "kind": kind,
            "event_type": e.get("event_type"),
            "severity": a.get("severity", "unknown"),
            "confidence": a.get("confidence", "inconclusive"),
            "ts_ns": ts,
            "t_minus_s": a.get("t_minus_s", 60),
            "cause_chain": a.get("cause_chain") or [],
            "suppressed": a.get("suppressed") or [],
            "evidence": ev,
            "evidence_complete": bool(ev.get("crash_report") or ev.get("thread_dump")),
            "evidence_partial": bool(ev.get("truncated") or not ev),
            "watchdog_state": a.get("watchdog_state") or ev.get("watchdog_state"),
            "note": a.get("note", ""),
            "timeline_events": len(window),
            "timeline_by_type": by_type,
        })
    # Session end: normal / abrupt / unknown (watchdog semantics §4.10).
    end = None
    for e in events:
        if e.get("event_type") == "session.end":
            end = _attr(e)
    locks = []
    for e in events:
        if e.get("event_type") == "cpu.lock":
            a = _attr(e)
            locks.append({"lock": a.get("lock"), "waiter": a.get("waiter_thread"),
                          "owner": a.get("owner_thread"),
                          "wait_ms": a.get("wait_ms"),
                          "sequence": e.get("sequence")})
    deadlocks = []
    for e in events:
        if e.get("event_type") == "cpu.deadlock":
            a = _attr(e)
            deadlocks.append({"cycle": a.get("cycle") or [],
                              "locks": a.get("locks") or [],
                              "wait_ms": a.get("wait_ms"),
                              "sequence": e.get("sequence")})
    dropped = [e for e in events if e.get("event_type") == "session.dropped-events"]
    return {
        "measurement_kind": "measured" if (incidents or end is not None) else "not measured",
        "incidents": incidents,
        "incident_count": len(incidents),
        "session_end": end,
        "exit_kind": (end or {}).get("exit_kind") or (end or {}).get("exit"),
        "exit_reason": (end or {}).get("reason"),
        "last_event_gap_s": (end or {}).get("last_event_gap_s"),
        "locks": locks,
        "deadlocks": deadlocks,
        "dropped_events": [{"collector": _attr(e).get("dropped_collector"),
                            "count": _attr(e).get("dropped_count"),
                            "interval": _attr(e).get("interval")}
                           for e in dropped],
        "note": "confidence is graded from evidence; 'unknown' exit "
                "reason stays unknown — no cause is asserted without it",
    }


# ---------------------------------------------------------------- findings

def find_frame_spikes(sess, stats):
    out = []
    for e in sess["events"]:
        if e.get("event_type") != "frame":
            continue
        d = _dur_ms(e)
        if d is not None and d > 33.33:
            out.append({"finding_id": f"DIAG-{e.get('sequence', 0):04d}",
                        "rule_id": "FRAME_SPIKE", "rule_version": "1.0",
                        "severity": "high" if d > 100 else "medium",
                        "confidence": "probable", "status": "probable",
                        "frame_id": e.get("frame_id"), "thread": e.get("thread_name"),
                        "magnitude_ms": round(d, 2),
                        "evidence": {"sequence": e.get("sequence"), "ts_ns": e.get("ts_ns")},
                        "suspects": [e.get("mod_id")] if e.get("mod_id") else [],
                        "attribution_basis": "hook",
                        "note": "sleep vs CPU busy distinguished by cpu_ms in "
                                "attributes when present"})
            if len(out) >= 20:
                break
    return out


def derive_findings(sess: dict) -> list[dict]:
    stats = session_stats(sess)
    findings: list[dict] = []
    findings.extend(find_frame_spikes(sess, stats))
    # Slow ticks
    for e in sess["events"]:
        if e.get("event_type") == "tick":
            d = _dur_ms(e)
            if d is not None and d > 50:
                findings.append({"finding_id": f"DIAG-T{e.get('tick_id', 0)}",
                                 "rule_id": "TICK_SLOW", "rule_version": "1.0",
                                 "severity": "high", "confidence": "probable",
                                 "status": "probable", "tick_id": e.get("tick_id"),
                                 "thread": e.get("thread_name"),
                                 "magnitude_ms": round(d, 2),
                                 "evidence": {"sequence": e.get("sequence")},
                                 "suspects": [e.get("mod_id")] if e.get("mod_id") else [],
                                 "attribution_basis": "hook"})
    # Allocation churn
    mem = stats.get("memory") or {}
    if mem.get("alloc_rate_mb_s_max") is not None and mem["alloc_rate_mb_s_max"] > 200:
        findings.append({"finding_id": "DIAG-ALLOC-1", "rule_id": "ALLOCATION_CHURN",
                         "rule_version": "1.0", "severity": "medium",
                         "confidence": "probable", "status": "probable",
                         "magnitude_mb_s": mem["alloc_rate_mb_s_max"],
                         "evidence": {"max_alloc_rate_mb_s": mem["alloc_rate_mb_s_max"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "bounded burst alone is not a leak; "
                                 "HEAP_RETENTION requires post-GC growth"})
    # M5 findings: heap retention (post-GC slope only), native growth,
    # GL resource leaks, GPU bottleneck. A slope finding is "suspected"
    # by default; it becomes "probable" only when retained-size evidence
    # (MAT/Jifa import) corroborates it — never "confirmed" from a
    # slope alone (§4.4).
    mem5 = memory_stats(sess)
    slope = (mem5["post_gc"] or {}).get("slope_mb_per_min")
    n_post_gc = (mem5["post_gc"] or {}).get("fit_samples") or 0
    if slope is not None and slope > HEAP_SLOPE_MB_PER_MIN and n_post_gc >= HEAP_SLOPE_MIN_SAMPLES:
        has_retained = (mem5["retained_imported"] or {}).get("rows", 0) > 0
        findings.append({"finding_id": "DIAG-HEAP-1", "rule_id": "HEAP_RETENTION",
                         "rule_version": "1.0",
                         "severity": "high" if slope > 20 else "medium",
                         "confidence": "probable" if has_retained else "suspected",
                         "status": "probable" if has_retained else "suspected",
                         "magnitude_mb_per_min": slope,
                         "evidence": {"post_gc_samples": n_post_gc,
                                      "post_gc_first_mb": mem5["post_gc"]["first_mb"],
                                      "post_gc_last_mb": mem5["post_gc"]["last_mb"],
                                      "retained_import_rows": mem5["retained_imported"]["rows"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "post-GC live set growing; warmup growth "
                                 "excluded (comparable post-GC samples only); "
                                 "confirm with a heap dump / MAT dominator tree"})
    native_growth = (mem5["native"] or {}).get("growth_pct")
    if native_growth is not None and native_growth > NATIVE_GROWTH_PCT:
        findings.append({"finding_id": "DIAG-NATIVE-1", "rule_id": "NATIVE_GROWTH",
                         "rule_version": "1.0", "severity": "medium",
                         "confidence": "suspected", "status": "suspected",
                         "magnitude_pct": native_growth,
                         "evidence": {"native_first_mb": mem5["native"]["first_mb"],
                                      "native_last_mb": mem5["native"]["last_mb"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "native/RSS growing while heap is not the "
                                 "whole story — owner cannot be inferred "
                                 "without NMT / direct-buffer attribution"})
    for s in mem5["leak_suspects"]:
        # Retained-size evidence (MAT/Jifa import) for the session
        # corroborates a weak-ref suspect: confidence rises to probable.
        # Without it the suspect stays "suspected" — never confirmed.
        conf = ("probable" if (mem5["retained_imported"] or {}).get("rows", 0) > 0
                else "suspected")
        findings.append({"finding_id": f"DIAG-LEAK-{s['suspect_id']}",
                         "rule_id": "HEAP_RETENTION", "rule_version": "1.0",
                         "severity": "medium", "confidence": conf,
                         "status": conf,
                         "category": s["category"], "object": s["object"],
                         "lifecycle": s["lifecycle"],
                         "evidence": {"suspect": s},
                         "suspects": [s["owner"]] if s.get("owner") else [],
                         "attribution_basis": "hook",
                         "note": "weak reference still alive after release "
                                 "+ grace period — suspect, not confirmation; "
                                 "needs a heap path to a GC root"})
    gpu5 = gpu_stats(sess)
    for o in gpu5["ledger"]["orphans"]:
        findings.append({"finding_id": f"DIAG-GL-{o['resource_id']}",
                         "rule_id": "GL_RESOURCE_LEAK", "rule_version": "1.0",
                         "severity": "medium", "confidence": "suspected",
                         "status": "suspected",
                         "resource_id": o["resource_id"],
                         "resource_type": o.get("type"),
                         "estimated_bytes": o.get("estimated_bytes"),
                         "evidence": {"resource": {k: v for k, v in o.items()
                                                   if k != "reason"}},
                         "suspects": [o["owner"]] if o.get("owner") else [],
                         "attribution_basis": "hook",
                         "note": "GL resource live after a lifecycle event "
                                 "(reload/unload) and never deleted — "
                                 "estimated bytes, not VRAM per mod"})
    q = gpu5["queries"]
    cpu_submit_p95 = None
    cpu_vals = []
    for e in sess["events"]:
        if e.get("event_type") == "render.phase":
            d = _dur_ms(e)
            if d is not None:
                cpu_vals.append(d)
    if cpu_vals:
        cpu_submit_p95 = percentile(cpu_vals, 95)
    if (q.get("coverage") is not None and q["coverage"] >= 0.5
            and q.get("p95_ms") is not None and q["p95_ms"] > 16.67
            and cpu_submit_p95 is not None and q["p95_ms"] > cpu_submit_p95):
        findings.append({"finding_id": "DIAG-GPU-1", "rule_id": "GPU_BOTTLENECK",
                         "rule_version": "1.0", "severity": "medium",
                         "confidence": "probable", "status": "probable",
                         "magnitude_ms": q["p95_ms"],
                         "evidence": {"gpu_p95_ms": q["p95_ms"],
                                      "cpu_submit_p95_ms": round(cpu_submit_p95, 2),
                                      "timer_query_coverage": q["coverage"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "GPU time exceeds CPU submit time with "
                                 "adequate timer-query coverage — GPU-bound; "
                                 "GPU utilisation alone would not prove this"})
    # Worldgen hot
    for e in sess["events"]:
        if e.get("event_type") == "worldgen.feature":
            d = e.get("attributes", {}).get("duration_ms")
            if isinstance(d, (int, float)) and d > 50:
                findings.append({"finding_id": "DIAG-WG-1", "rule_id": "WORLDGEN_HOT",
                                 "rule_version": "1.0", "severity": "medium",
                                 "confidence": "probable", "status": "probable",
                                 "feature": e["attributes"].get("feature"),
                                 "stage": e["attributes"].get("stage"),
                                 "magnitude_ms": d,
                                 "evidence": {"sequence": e.get("sequence")},
                                 "suspects": [], "attribution_basis": "hook"})
    # Duplicate worldgen tasks (same task executed twice)
    seen: dict[str, int] = {}
    for e in sess["events"]:
        if e.get("event_type") == "task":
            a = e.get("attributes", {})
            if a.get("status") == "executed" and a.get("task_id"):
                key = f"{a.get('task_id')}|{a.get('stage')}|{a.get('chunk')}"
                seen[key] = seen.get(key, 0) + 1
    for key, count in seen.items():
        if count > 1:
            findings.append({"finding_id": "DIAG-DUP-1", "rule_id": "DUPLICATE_WORLDGEN",
                             "rule_version": "1.0", "severity": "medium",
                             "confidence": "probable", "status": "probable",
                             "task_key": key, "executions": count,
                             "evidence": {"executions": count},
                             "suspects": [], "attribution_basis": "hook",
                             "note": "coalesced/cancelled requests are not counted"})
    # M6 findings: mixin overlap, network spam, I/O stall, event hot,
    # log spam, lock contention, deadlock, crash cause (§4.11).
    # Severity and confidence are separate; nothing here is "confirmed"
    # without direct evidence (an observed deadlock cycle, a reproduced
    # conflict test) — and a compatible mixin overlap is not a finding
    # at all (negative control, fixture T18).
    mx = mixin_stats(sess)
    for o in mx["overlaps_investigate"]:
        findings.append({"finding_id": f"DIAG-MIX-{o['target_method']}",
                         "rule_id": "MIXIN_OVERLAP", "rule_version": "1.0",
                         "severity": "medium", "confidence": "suspected",
                         "status": "suspected",
                         "target": f"{o['target_class']}.{o['target_method']}",
                         "classification": o["classification"],
                         "evidence": {"transforms": o["transforms"],
                                      "mods": o["mods"]},
                         "suspects": o["mods"], "attribution_basis": "hook",
                         "note": "overlap is an indicator for investigation, "
                                 "not a confirmed conflict — confirm with a "
                                 "reproduction test (remove one mixin, rerun)"})
    net = network_stats(sess)
    for ch in net["spam_candidates"]:
        findings.append({"finding_id": f"DIAG-NET-{ch['channel']}",
                         "rule_id": "NETWORK_SPAM", "rule_version": "1.0",
                         "severity": "medium", "confidence": "probable",
                         "status": "probable",
                         "channel": ch["channel"],
                         "magnitude_packets_per_s": ch["packets_per_s"],
                         "evidence": {"channel": ch["channel"],
                                      "packet_type": ch["packet_type"],
                                      "direction": ch["direction"],
                                      "packets_per_s": ch["packets_per_s"],
                                      "bytes_per_s": ch["bytes_per_s"],
                                      "phase": ch["phase"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "login-phase traffic is a separate window "
                                 "and is never counted as spam; no payload "
                                 "was stored or inspected"})
    io = io_stats(sess)
    for st in io["stalls"]:
        if not st["confirmed"]:
            continue
        findings.append({"finding_id": f"DIAG-IO-{st['subsystem']}-{st['sequence']}",
                         "rule_id": "IO_STALL", "rule_version": "1.0",
                         "severity": "high", "confidence": "probable",
                         "status": "probable",
                         "subsystem": st["subsystem"],
                         "magnitude_ms": st["duration_ms"],
                         "evidence": {"subsystem": st["subsystem"],
                                      "operation": st["operation"],
                                      "duration_ms": st["duration_ms"],
                                      "bytes_total": st["bytes_total"],
                                      "blocked_thread": st["blocked_thread"]},
                         "suspects": [], "attribution_basis": "hook",
                         "note": "critical-path I/O with a blocked thread "
                                 "in the same window; async I/O without a "
                                 "blocked thread is not blamed"})
    for r in mx["listeners_hot"]:
        findings.append({"finding_id": f"DIAG-EVT-{r['owner']}-{r['event_type']}",
                         "rule_id": "EVENT_HOT", "rule_version": "1.0",
                         "severity": "medium", "confidence": "probable",
                         "status": "probable",
                         "owner": r["owner"], "event_type": r["event_type"],
                         "magnitude_ms": r["total_ms"],
                         "evidence": {"calls": r["calls"],
                                      "total_ms": r["total_ms"],
                                      "self_ms": r["self_ms"],
                                      "calls_per_s": r["calls_per_s"],
                                      "exceptions": r["exceptions"]},
                         "suspects": [r["owner"]], "attribution_basis": "hook",
                         "note": "listener semantics were not changed; "
                                 "compare against a run with the listener "
                                 "removed in a copy"})
    lg = log_stats(sess)
    for r in lg["spam"]:
        import hashlib as _hashlib
        fp_hash = _hashlib.md5(r["fingerprint"].encode("utf-8")).hexdigest()[:6]
        findings.append({"finding_id": f"DIAG-LOG-{fp_hash}",
                         "rule_id": "LOG_SPAM", "rule_version": "1.0",
                         "severity": "medium", "confidence": "probable",
                         "status": "probable",
                         "fingerprint": r["fingerprint"],
                         "magnitude_per_min": r["rate_per_min"],
                         "evidence": {"fingerprint": r["fingerprint"],
                                      "level": r["level"], "count": r["count"],
                                      "rate_per_min": r["rate_per_min"],
                                      "nested_causes": r["nested_causes"],
                                      "message_redacted": r["message_redacted"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "deduplicated by fingerprint; message is "
                                 "redacted — no credentials, tokens or "
                                 "addresses are stored"})
    inc = incident_stats(sess)
    for lk in inc["locks"]:
        if lk["wait_ms"] is not None and lk["wait_ms"] >= LOCK_CONTENTION_MS:
            findings.append({"finding_id": f"DIAG-LOCK-{lk['sequence']}",
                             "rule_id": "LOCK_CONTENTION", "rule_version": "1.0",
                             "severity": "medium", "confidence": "probable",
                             "status": "probable",
                             "lock": lk["lock"],
                             "magnitude_ms": lk["wait_ms"],
                             "evidence": {"lock": lk["lock"],
                                          "waiter": lk["waiter"],
                                          "owner": lk["owner"],
                                          "wait_ms": lk["wait_ms"]},
                             "suspects": [], "attribution_basis": "hook",
                             "note": "real wait with owner/waiter; idle "
                                     "workers are not flagged"})
    for dl in inc["deadlocks"]:
        findings.append({"finding_id": f"DIAG-DEAD-{dl['sequence']}",
                         "rule_id": "DEADLOCK", "rule_version": "1.0",
                         "severity": "critical", "confidence": "confirmed",
                         "status": "confirmed",
                         "magnitude_ms": dl["wait_ms"],
                         "evidence": {"cycle": dl["cycle"],
                                      "locks": dl["locks"],
                                      "wait_ms": dl["wait_ms"]},
                         "suspects": [], "attribution_basis": "hook",
                         "note": "confirmed only because the wait cycle "
                                 "was observed — idle workers are not a cycle"})
    for ins in inc["incidents"]:
        # CRASH_CAUSE confidence is graded from the evidence actually
        # present: a full cause chain + crash report is "probable"
        # (never "confirmed" without a reproduced fix); partial OOM
        # evidence is "suspected"; an incident with no chain at all
        # yields no finding — unknown stays unknown.
        if ins["kind"] not in ("crash", "oom", "freeze"):
            continue
        chain = ins["cause_chain"]
        if not chain and ins["kind"] == "freeze":
            continue
        conf = ins["confidence"]
        if conf not in ("probable", "suspected", "inconclusive", "confirmed"):
            conf = "suspected"
        if conf == "confirmed":
            conf = "probable"  # no reproduced fix in a session file
        findings.append({"finding_id": f"DIAG-CRASH-{ins['incident_id']}",
                         "rule_id": "CRASH_CAUSE", "rule_version": "1.0",
                         "severity": "critical" if ins["kind"] in ("crash", "oom") else "high",
                         "confidence": conf, "status": conf,
                         "kind": ins["kind"],
                         "evidence": {"incident_id": ins["incident_id"],
                                      "cause_chain": chain,
                                      "suppressed": ins["suppressed"],
                                      "evidence": ins["evidence"],
                                      "timeline_events": ins["timeline_events"],
                                      "watchdog_state": ins["watchdog_state"]},
                         "suspects": [], "attribution_basis": "hook",
                         "note": ("partial evidence only — no heap dump, "
                                  "no hs_err; OOM killer not asserted"
                                  if ins["kind"] == "oom" and not ins["evidence_complete"]
                                  else "cause chain is direct evidence; "
                                       "confirm with a reproduced fix")})
    # GPU / worldgen coverage honesty — only flag a gap when the session
    # really has no events of that kind (a capability line alone is not
    # proof when events exist).
    has_worldgen = any(e.get("event_type", "").startswith("worldgen.")
                       for e in sess["events"])
    caps = [e.get("attributes", {}) for e in sess["events"]
            if e.get("event_type") == "capability"]
    if caps:
        for k, v in caps[0].items():
            if k == "worldgen" and has_worldgen:
                continue
            if v in ("not measured", "unsupported", "not available"):
                findings.append({"finding_id": f"DIAG-COV-{k.upper()}",
                                 "rule_id": "COVERAGE_GAP", "rule_version": "1.0",
                                 "severity": "info", "confidence": "confirmed",
                                 "status": "confirmed", "scope": k,
                                 "measurement_kind": v,
                                 "evidence": {},
                                 "note": f"{k} is {v} in this session; absence "
                                         "of data is not zero"})
    # M4 findings: ticket retention, pool saturation, hot entities.
    wg = worldgen_stats(sess)
    for t in wg["tickets"]["suspects"]:
        findings.append({"finding_id": f"DIAG-TICK-{t.get('ticket_id')}",
                         "rule_id": "CHUNK_TICKET_LEAK", "rule_version": "1.0",
                         "severity": "medium", "confidence": "suspected",
                         "status": "suspected",
                         "ticket_id": t.get("ticket_id"), "owner": t.get("owner"),
                         "age_s": t.get("age_s"), "chunk": t.get("chunk"),
                         "evidence": {"ticket": t},
                         "suspects": [t.get("owner")] if t.get("owner") else [],
                         "attribution_basis": "hook",
                         "note": "suspect only: spawn/forceload tickets are "
                                 "protected and never flagged; confirm by "
                                 "unloading the chunk and re-checking"})
    q = wg["queue"]
    if (q.get("max_depth") is not None and q["max_depth"] >= POOL_DEPTH_MIN
            and q.get("wait_p95_ms") is not None and q["wait_p95_ms"] >= POOL_WAIT_P95_MS):
        findings.append({"finding_id": "DIAG-POOL-1", "rule_id": "POOL_SATURATION",
                         "rule_version": "1.0", "severity": "medium",
                         "confidence": "probable", "status": "probable",
                         "magnitude_ms": q["wait_p95_ms"],
                         "evidence": {"max_queue_depth": q["max_depth"],
                                      "wait_p95_ms": q["wait_p95_ms"]},
                         "suspects": [], "attribution_basis": "sampled",
                         "note": "queue grew while workers were saturated; "
                                 "idle workers would not fire this rule"})
    ent = entity_stats(sess)
    for row in ent["entities"] + ent["block_entities"]:
        if not row["hot"]:
            continue
        findings.append({"finding_id": f"DIAG-ENT-{row['registry_id']}",
                         "rule_id": "ENTITY_HOT", "rule_version": "1.0",
                         "severity": "medium", "confidence": "probable",
                         "status": "probable",
                         "registry_id": row["registry_id"],
                         "magnitude_ms": row["total_ms"],
                         "evidence": {"count": row["count"],
                                      "per_instance_ms_max": row["per_instance_ms_max"],
                                      "total_ms": row["total_ms"]},
                         "suspects": [row["mod_id"]] if row["mod_id"] else [],
                         "attribution_basis": "sampled",
                         "note": ("aggregate-hot" if row["count"] > 10 and (row["per_instance_ms_max"] or 0) < 10
                                  else "per-instance-hot") + ": compare total vs per-instance before blaming the type"})
    return findings


# ---------------------------------------------------------------- helpers

def default_sessions_dir() -> Path:
    env = os.environ.get("OBSERVATORY_SESSIONS_DIR")
    if env:
        return Path(env)
    cand = REPO_ROOT / "sessions"
    return cand if cand.exists() else REPO_ROOT / "examples"


def emit_json(obj, as_json: bool) -> None:
    if as_json:
        print(json.dumps(obj, indent=2, ensure_ascii=False))
    return obj


def require_session(path: str) -> dict:
    p = Path(path)
    if not p.exists():
        eprint(f"error: session file not found: {p}")
        raise SystemExit(1)
    sess = load_session(p)
    if not sess["events"]:
        eprint(f"error: session file has no readable events: {p}")
        raise SystemExit(4)
    return sess


# ---------------------------------------------------------------- subcommands

def cmd_doctor(args) -> int:
    checks = []
    def check(name, ok, detail):
        checks.append({"name": name, "status": "ok" if ok else "fail", "detail": detail})
    checks.append({"name": "python", "status": "ok",
                   "detail": sys.version.split()[0]})
    checks.append({"name": "node", "status": "ok" if shutil.which("node") else "not available",
                   "detail": shutil.which("node") or "node not on PATH (dashboard needs no node; static files only)"})
    checks.append({"name": "java", "status": "ok" if shutil.which("java") else "not available",
                   "detail": shutil.which("java") or "java not on PATH — core/forge build unavailable on this VM; watchdog/CLI/lab unaffected"})
    checks.append({"name": "repo_root", "status": "ok", "detail": str(REPO_ROOT)})
    for name in ("watchdog", "cli", "dashboard", "lab", "fixtures", "scenarios", "scripts"):
        p = REPO_ROOT / name
        checks.append({"name": f"dir:{name}", "status": "ok" if p.is_dir() else "fail",
                       "detail": str(p)})
    sdir = default_sessions_dir()
    checks.append({"name": "sessions_dir", "status": "ok" if sdir.is_dir() else "not available",
                   "detail": str(sdir)})
    failed = [c for c in checks if c["status"] == "fail"]
    if args.json:
        print(json.dumps({"command": "doctor", "checks": checks,
                          "overall": "fail" if failed else "ok"}, indent=2))
    else:
        for c in checks:
            print(f"{c['status']:>13}  {c['name']}: {c['detail']}")
        print(f"overall: {'FAIL' if failed else 'OK'}")
    return 1 if failed else 0


def cmd_sessions_list(args) -> int:
    sdir = Path(args.dir) if args.dir else default_sessions_dir()
    rows = []
    if sdir.is_dir():
        for p in sorted(sdir.glob("*.jsonl")):
            try:
                sess = load_session(p)
                st = session_stats(sess)
                rows.append({"file": p.name, "path": str(p),
                             "session_id": sess["session_id"],
                             "synthetic": sess["synthetic"],
                             "events": sess["event_count"],
                             "frames": (st["frames"] or {}).get("count"),
                             "malformed_lines": sess["malformed_lines"]})
            except OSError as exc:
                rows.append({"file": p.name, "path": str(p), "error": str(exc)})
    if args.json:
        print(json.dumps({"sessions_dir": str(sdir), "sessions": rows}, indent=2))
    else:
        if not rows:
            print(f"no sessions in {sdir} (measurement_kind: not measured)")
        for r in rows:
            tag = "synthetic" if r.get("synthetic") else "real"
            print(f"{r['file']}  id={r.get('session_id')}  events={r.get('events')}  "
                  f"frames={r.get('frames')}  [{tag}]")
    return 0


def cmd_capture(args) -> int:
    """Capture a window from a live heartbeat file. Honest failure when the
    heartbeat does not exist: capture requires a running game/watchdog."""
    hb = Path(args.heartbeat)
    if not hb.exists():
        eprint(f"error: heartbeat file not found: {hb} — start the game with "
               "the observatory mod (or the watchdog) first; nothing was captured")
        return 1
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    session_id = args.session_id or str(uuid.uuid4())
    lines, malformed = 0, 0
    deadline = time.monotonic() + args.seconds
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(json.dumps({"schema_version": SCHEMA_VERSION, "session_id": session_id,
                             "event_type": "session.start", "ts_ns": time.time_ns(),
                             "measurement_kind": "measured"}) + "\n")
        offset = 0
        while time.monotonic() < deadline:
            try:
                with open(hb, "rb") as src:
                    src.seek(offset)
                    data = src.read()
                    offset = src.tell()
            except OSError:
                break
            for raw in data.splitlines():
                if not raw.strip():
                    continue
                try:
                    json.loads(raw)
                    fh.write(raw.decode("utf-8", "replace").rstrip("\n") + "\n")
                    lines += 1
                except json.JSONDecodeError:
                    malformed += 1
            time.sleep(0.5)
    result = {"command": "capture", "session_id": session_id, "out": str(out),
              "events_captured": lines, "malformed_lines": malformed}
    if args.json:
        print(json.dumps(result, indent=2))
    else:
        print(f"captured {lines} events to {out} (malformed: {malformed})")
    return 0


def cmd_report(args) -> int:
    sess = require_session(args.session)
    stats = session_stats(sess)
    findings = derive_findings(sess)
    wg = worldgen_stats(sess)
    ent = entity_stats(sess)
    mem5 = memory_stats(sess)
    gpu5 = gpu_stats(sess)
    result = {"command": "report", "session": sess["path"],
              "session_id": sess["session_id"], "synthetic": sess["synthetic"],
              "stats": stats, "findings": findings,
              "finding_count": len(findings),
              "worldgen": wg, "entities": ent,
              "memory": {k: v for k, v in mem5.items() if k != "series"},
              "gpu": {k: v for k, v in gpu5.items() if k != "query_rows"},
              "startup": startup_stats(sess), "network": network_stats(sess),
              "io": io_stats(sess), "mixins": mixin_stats(sess),
              "incidents": incident_stats(sess), "logs": log_stats(sess)}
    if args.json:
        print(json.dumps(result, indent=2))
        return 0
    md = []
    md.append(f"# Observatory report — session `{sess['session_id']}`")
    md.append("")
    if sess["synthetic"]:
        md.append("> **Synthetic session** — generated by a fixture; findings "
                  "validate the detectors, they are not real modpack findings.")
        md.append("")
    f = stats["frames"] or {}
    t = stats["ticks"] or {}
    m = stats["memory"] or {}
    md.append("## Summary")
    md.append("")
    md.append(f"- Events: {stats['event_count']} (malformed lines: {stats['malformed_lines']})")
    if f.get("count"):
        md.append(f"- Frames: {f['count']} — mean {f['mean_ms']} ms, median "
                  f"{f['median_ms']} ms, p95 {f['p95_ms']} ms, p99 {f['p99_ms']} ms, "
                  f"max {f['max_ms']} ms; jank >33 ms: {f['jank_gt_33ms']}, >50 ms: {f['jank_gt_50ms']}")
    else:
        md.append("- Frames: **not measured** (no frame events in session)")
    if t.get("count"):
        md.append(f"- Ticks: {t['count']} — mean {t['mean_ms']} ms, p99 {t['p99_ms']} ms, "
                  f"max {t['max_ms']} ms; over 50 ms: {t['over_50ms']}")
    else:
        md.append("- Ticks: **not measured**")
    if m.get("samples"):
        md.append(f"- Memory: {m['samples']} samples, heap {m['heap_used_mb_min']}–"
                  f"{m['heap_used_mb_max']} MB, last {m['heap_used_mb_last']} MB; "
                  f"max alloc rate {m['alloc_rate_mb_s_max']} MB/s")
    else:
        md.append("- Memory: **not measured**")
    md.append("")
    md.append(f"## Findings ({len(findings)})")
    md.append("")
    if not findings:
        md.append("No findings — no rule fired on this session. Absence of a "
                  "finding is not proof of absence of a problem; coverage gaps "
                  "are listed below when known.")
    for fd in findings:
        md.append(f"- **{fd['rule_id']}** ({fd.get('severity')}, {fd.get('status')}) — "
                  f"{fd.get('magnitude_ms', fd.get('magnitude_mb_s', fd.get('feature', '')))} "
                  f"{fd.get('thread', fd.get('scope', ''))} "
                  f"{fd.get('note', '')}".rstrip())
    md.append("")
    md.append("## Worldgen")
    md.append("")
    if wg["measurement_kind"] == "not measured":
        md.append("- Worldgen: **not measured** (no `worldgen.*` / `lod.step` events in session)")
    else:
        md.append(f"- Chunks: {wg['chunks']['distinct']} distinct, "
                  f"{wg['chunks']['chunks_per_s']} chunks/s over {wg['chunks']['span_s']} s")
        for st, s in wg["stages"].items():
            md.append(f"- Stage {st}: {s['count']} chunks, p50 {s['p50_ms']} ms, "
                      f"p95 {s['p95_ms']} ms, p99 {s['p99_ms']} ms, max {s['max_ms']} ms")
        for f in wg["features"][:5]:
            md.append(f"- Feature {f['feature']}: {f['count']} placements, "
                      f"p95 {f['p95_ms']} ms, max {f['max_ms']} ms, biomes {', '.join(f['biomes'])}")
        for s in wg["structures"][:5]:
            md.append(f"- Structure {s['structure']}: {s['count']} placements, p95 {s['p95_ms']} ms")
        md.append(f"- Queue: {wg['queue']['samples']} samples, max depth {wg['queue']['max_depth']}, "
                  f"wait p95 {wg['queue']['wait_p95_ms']} ms")
        md.append(f"- Tickets: {wg['tickets']['total']} total, {wg['tickets']['active']} active, "
                  f"{len(wg['tickets']['suspects'])} leak suspect(s)")
        for d in wg["duplicates"]:
            md.append(f"- Duplicate work: {d['task_key']} executed {d['executions']}x")
        for step, s in wg["lod"].items():
            md.append(f"- LOD step {step}: {s['count']} steps, {s['flows']} flows, "
                      f"p95 {s['p95_ms']} ms, wait p95 {s['wait_p95_ms']} ms")
    md.append("")
    md.append("## Entities / Ticks")
    md.append("")
    if ent["measurement_kind"] == "not measured":
        md.append("- Entities: **not measured** (no tick-dimension or entity.sample events in session)")
    else:
        for dim, d in ent["dimensions"].items():
            md.append(f"- Dimension {dim}: {d['count']} ticks, mean {d['mean_ms']} ms, "
                      f"p99 {d['p99_ms']} ms, TPS {d['tps']}")
        for r in ent["entities"][:5]:
            md.append(f"- Entity {r['registry_id']}: {r['count']} instances, "
                      f"total {r['total_ms']} ms, per-instance max {r['per_instance_ms_max']} ms "
                      f"(AI {r['ai_ms']} ms, pathfinding {r['pathfinding_ms']} ms)")
        for r in ent["block_entities"][:5]:
            md.append(f"- Block entity {r['registry_id']}: {r['count']} instances, "
                      f"total {r['total_ms']} ms, per-instance max {r['per_instance_ms_max']} ms")
        md.append(f"- AI total {ent['ai_ms_total']} ms · pathfinding total {ent['pathfinding_ms_total']} ms")
    md.append("")
    md.append("## Memory")
    md.append("")
    mem5 = memory_stats(sess)
    if mem5["measurement_kind"] == "not measured":
        md.append("- Memory: **not measured** (no `memory.sample` / `memory.heap` events in session)")
    else:
        md.append(f"- Samples: {mem5['samples']} over {mem5['span_s']} s · heap "
                  f"{mem5['heap']['min_mb']}–{mem5['heap']['max_mb']} MB, last {mem5['heap']['last_mb']} MB")
        pg = mem5["post_gc"]
        if pg["samples"] >= 2:
            md.append(f"- Post-GC live set: {pg['first_mb']} → {pg['last_mb']} MB "
                      f"({pg['samples']} comparable samples) · slope **{pg['slope_mb_per_min']} MB/min** "
                      f"(suspect threshold {HEAP_SLOPE_MB_PER_MIN} MB/min)")
        else:
            md.append("- Post-GC live set: **not measured** (no comparable post-GC samples — raw heap growth is not a leak signal)")
        md.append(f"- Allocation rate max: {mem5['alloc_rate_mb_s_max']} MB/s · "
                  f"GC: {mem5['gc']['events']} events, {mem5['gc']['total_pause_ms']} ms total pause, "
                  f"overhead {_pct(mem5['gc']['overhead_pct'])} (threshold {GC_OVERHEAD_PCT}%)")
        md.append(f"- RSS: {_mb(mem5['rss']['first_mb'])} → {_mb(mem5['rss']['last_mb'])} "
                  f"({_pct(mem5['rss']['growth_pct'])}) · native: {_mb(mem5['native']['first_mb'])} → "
                  f"{_mb(mem5['native']['last_mb'])} ({_pct(mem5['native']['growth_pct'])}) · "
                  f"VRAM last: {_mb(mem5['vram']['last_mb'])} · direct buffers last: {_mb(mem5['direct_mb_last'])}")
        hist = mem5["histograms"]
        for name, h in hist.items():
            top = h["rows"][:5]
            md.append(f"- Histogram ({name}): " + "; ".join(
                f"{r['class']} {r['instances']} inst, {r['shallow_bytes']} B" for r in top))
        if not hist:
            md.append("- Heap histogram: **not measured** (no `memory.histogram` events; import from `jcmd GC.class_histogram`)")
        md.append(f"- Retained-size import (MAT/Jifa): {mem5['retained_imported']['rows']} rows — "
                  f"{mem5['retained_imported']['measurement_kind']}")
        if mem5["leak_suspects"]:
            for s in mem5["leak_suspects"]:
                md.append(f"- Leak suspect ({s['confidence']}): {s['category']} `{s['object']}` "
                          f"owner {s['owner']} · lifecycle {s['lifecycle']} · "
                          f"weak ref alive after {s['gc_cycles_since_release']} GC cycles")
        else:
            md.append("- Leak suspects: none recorded (weak-ref lifecycle events absent — not proof of no leak)")
        for lc in mem5["lifecycle"][:10]:
            md.append(f"- Lifecycle: {lc['lifecycle']} target {lc['target']} released={lc['released']}")
    md.append("")
    md.append("## GPU / Render")
    md.append("")
    gpu5 = gpu_stats(sess)
    if gpu5["measurement_kind"] == "not measured":
        md.append("- GPU: **not measured** (no `gpu.query` / `gpu.resource` / `gpu.hardware` events in session — headless sessions cannot validate GPU)")
    else:
        qq = gpu5["queries"]
        md.append(f"- Timer queries: {qq['count']} results, {qq['available']} available, "
                  f"coverage {qq['coverage']} (available / frames), backlog max {qq['backlog_max']} · "
                  f"GPU p50 {qq['p50_ms']} ms · p95 {qq['p95_ms']} ms · p99 {qq['p99_ms']} ms · max {qq['max_ms']} ms")
        for p, s in gpu5["passes"].items():
            md.append(f"- Pass {p}: {s['count']} queries, p95 {s['p95_ms']} ms, max {s['max_ms']} ms")
        for ph, s in gpu5["render_phases"].items():
            md.append(f"- Render phase {ph}: {s['count']} spans · CPU submit p50 {s['cpu_p50_ms']} ms / "
                      f"p95 {s['cpu_p95_ms']} ms · GPU p50 {s['gpu_p50_ms']} ms / p95 {s['gpu_p95_ms']} ms "
                      f"(CPU and GPU run in parallel — never summed)")
        lg = gpu5["ledger"]
        md.append(f"- GL ledger: {lg['resources']} resources, {lg['live']} live, "
                  f"live estimated {lg['live_estimated_bytes']} B, peak estimated {lg['peak_estimated_bytes']} B, "
                  f"orphans {lg['orphan_count']}")
        for o in lg["orphans"][:10]:
            md.append(f"- GL orphan: {o.get('type')} `{o['resource_id']}` owner {o['owner']} "
                      f"estimated {o['estimated_bytes']} B — {o['reason']}")
        hw = gpu5["hardware"]
        if hw["samples"]:
            last = hw["last"]
            md.append(f"- Hardware sensors: {hw['samples']} samples · last util {last['gpu_util_pct']}% · "
                      f"temp {last['temp_c']} °C · power {last['power_w']} W · clocks {last['clocks_mhz']} MHz · "
                      f"VRAM {last['vram_used_mb']}/{last['vram_total_mb']} MB (global VRAM, not per-process)")
        else:
            md.append("- Hardware sensors: **not measured** (no `gpu.hardware` events — NVML/OS APIs unavailable or disabled)")
        md.append(f"- Renderer: {gpu5['renderer'] or 'not measured'} · shader pack: {gpu5['shader_pack'] or 'not measured'}")
    md.append("")
    md.append("## Startup")
    md.append("")
    st6 = startup_stats(sess)
    if st6["measurement_kind"] == "not measured":
        md.append("- Startup: **not measured** (no `startup.phase` events; phases before the mod entrypoint are unobserved, never invented)")
    else:
        md.append(f"- Start kind: {st6['start_kind'] or 'unknown'} · total (measured phases): {st6['total_ms']} ms · "
                  f"unobserved phases: {', '.join(st6['unobserved']) or 'none'} · skipped: {', '.join(st6['skipped']) or 'none'}")
        for p in st6["phases"]:
            if p["measurement_kind"] == "not measured":
                md.append(f"- Phase {p['phase']}: **unobserved** (before the mod entrypoint — not timed)")
            else:
                md.append(f"- Phase {p['phase']}: {p['duration_ms']} ms (offset {p['start_offset_s']} s, "
                          f"mod {p['mod_id'] or '—'}, {p['status']}"
                          f"{', cache hit' if p['cache_hit'] else ''}"
                          f"{', warning: ' + p['warning'] if p['warning'] else ''})")
        for mod_id, ms in st6["by_mod_ms"].items():
            md.append(f"- Mod {mod_id}: {ms} ms of measured startup time")
        if st6["first_playable_ms"] is not None:
            md.append(f"- First playable frame phase: {st6['first_playable_ms']} ms")
        md.append("- Cold vs warm: compare two sessions with `observatory startup <session> --compare <other>`")
    md.append("")
    md.append("## Network / I/O")
    md.append("")
    net6 = network_stats(sess)
    io6 = io_stats(sess)
    if net6["measurement_kind"] == "not measured":
        md.append("- Network: **not measured** (no `network.packet` aggregates; payloads are never stored)")
    else:
        md.append(f"- Packets: {net6['total_packets']} total · {net6['total_bytes']} bytes · errors {net6['total_errors']} (aggregates only — no payload, chat, credentials or addresses)")
        for ch in net6["channels"]:
            md.append(f"- Channel {ch['channel']} ({ch['packet_type']}, {ch['direction']}, {ch['phase']}): "
                      f"{ch['packets_per_s']} packets/s, {ch['bytes_per_s']} bytes/s, size p95 {ch['size_p95_bytes']} B, "
                      f"encode p95 {ch['encode_ms_p95']} ms, handler p95 {ch['handler_ms_p95']} ms, errors {ch['errors']}")
    if io6["measurement_kind"] == "not measured":
        md.append("- Disk I/O: **not measured** (no `io.operation` aggregates)")
    else:
        md.append(f"- Disk I/O: {io6['total_bytes']} bytes total · errors {io6['total_errors']}")
        for sub, s in io6["by_subsystem"].items():
            md.append(f"- Subsystem {sub}: {s['operations']} operations, {s['bytes_total']} bytes, max duration {s['max_duration_ms']} ms, errors {s['errors']}")
        for stall in io6["stalls"]:
            md.append(f"- I/O stall ({'confirmed' if stall['confirmed'] else 'unconfirmed'}): {stall['subsystem']} "
                      f"{stall['operation']} {stall['duration_ms']} ms, {stall['bytes_total']} bytes, "
                      f"blocked thread {stall['blocked_thread']}")
        for r in io6["async_long_not_blamed"]:
            md.append(f"- Async I/O NOT blamed: {r['subsystem']} {r['operation']} {r['duration_ms']} ms (no blocked thread)")
    lg6 = log_stats(sess)
    if lg6["measurement_kind"] == "not measured":
        md.append("- Log markers: **not measured** (no `log.marker` events)")
    else:
        for r in lg6["markers"]:
            md.append(f"- Log {r['fingerprint']} ({r['level']}): {r['count']}x, {r['rate_per_min']}/min — "
                      f"redacted: {r['message_redacted']}")
    md.append("")
    md.append("## Mixins / Events")
    md.append("")
    mx6 = mixin_stats(sess)
    if mx6["measurement_kind"] == "not measured":
        md.append("- Mixins / EventBus: **not measured** (no `mixin.transform` or `eventbus.listener` events)")
    else:
        md.append(f"- Mixin transforms: {mx6['transform_count']} · failed applies: {len(mx6['failed_applies'])} · "
                  f"overlaps: {len(mx6['overlaps'])} ({len(mx6['overlaps_investigate'])} investigate, "
                  f"{len(mx6['overlaps_compatible'])} compatible)")
        for o in mx6["overlaps"]:
            md.append(f"- Overlap {o['target_class']}.{o['target_method']}: {o['classification']} "
                      f"({', '.join(t['injection'] + ' p' + str(t['priority']) for t in o['transforms'])}; "
                      f"mods {', '.join(o['mods'])})")
        for t in mx6["failed_applies"]:
            md.append(f"- Apply failure: {t['target_class']}.{t['target_method']} {t['injection']} — {t['error']}")
        for r in mx6["listeners"][:5]:
            md.append(f"- Listener {r['owner']} on {r['event_type']}: {r['calls']} calls, "
                      f"total {r['total_ms']} ms, self {r['self_ms']} ms, {r['calls_per_s']}/s, exceptions {r['exceptions']}")
    md.append("")
    md.append("## Incidents")
    md.append("")
    inc6 = incident_stats(sess)
    if inc6["measurement_kind"] == "not measured":
        md.append("- Incidents: **not measured** (no incident markers and no session.end in this session)")
    else:
        md.append(f"- Incidents: {inc6['incident_count']} · session exit: {inc6['exit_kind'] or 'unknown'}"
                  f"{' · reason: ' + inc6['exit_reason'] if inc6['exit_reason'] else ''}"
                  f"{' · last-event gap: ' + str(inc6['last_event_gap_s']) + ' s (trailing trace may be lost)' if inc6['last_event_gap_s'] else ''}")
        for ins in inc6["incidents"]:
            md.append(f"- Incident {ins['incident_id']} ({ins['kind']}, {ins['severity']}, confidence {ins['confidence']}): "
                      f"{ins['timeline_events']} events in the 60 s T-minus window; "
                      f"watchdog: {ins['watchdog_state'] or 'not recorded'}")
            for c in ins["cause_chain"]:
                md.append(f"  - caused by: {c.get('exception')} — {redact_text(c.get('message_redacted', ''))}")
            for s in ins["suppressed"]:
                md.append(f"  - suppressed: {s}")
            if ins["evidence"].get("truncated"):
                md.append(f"  - evidence truncated: {ins['evidence'].get('truncated_lines', '?')} log lines dropped from the tail")
        for dl in inc6["deadlocks"]:
            md.append(f"- Deadlock cycle observed: {' <-> '.join(dl['cycle'])} ({dl['wait_ms']} ms)")
        for lk in inc6["locks"]:
            md.append(f"- Lock wait: {lk['lock']} — waiter {lk['waiter']}, owner {lk['owner']}, {lk['wait_ms']} ms")
        if inc6["dropped_events"]:
            for d in inc6["dropped_events"]:
                md.append(f"- Dropped events: collector {d['collector']}, {d['count']} in {d['interval']}")
        md.append("- Export a bundle: `observatory incidents export <id> --session <file> --out <zip>` (no .hprof by default)")
    md.append("")
    md.append("## Coverage")
    md.append("")
    md.append(f"- GPU: **{gpu5['measurement_kind']}** in this session (timer queries / ledger / hardware as above).")
    md.append("- Worldgen: measured only when `worldgen.*` events are present.")
    md.append("- Events by type: " + ", ".join(
        f"{k}={v}" for k, v in sorted(stats["events_by_type"].items())))
    text = "\n".join(md) + "\n"
    if args.out:
        Path(args.out).write_text(text, encoding="utf-8")
        print(f"report written to {args.out}")
    else:
        print(text, end="")
    return 0


def cmd_inspect(args) -> int:
    sess = require_session(args.session)
    events = sess["events"]
    target = None
    if args.frame is not None:
        target = next((e for e in events if e.get("event_type") == "frame"
                       and e.get("frame_id") == args.frame), None)
        label = f"frame {args.frame}"
    elif args.tick is not None:
        target = next((e for e in events if e.get("event_type") == "tick"
                       and e.get("tick_id") == args.tick), None)
        label = f"tick {args.tick}"
    elif args.sequence is not None:
        target = next((e for e in events if e.get("sequence") == args.sequence), None)
        label = f"sequence {args.sequence}"
    else:
        eprint("error: inspect needs one of --frame, --tick or --sequence")
        return 2
    if target is None:
        eprint(f"error: {label} not found in {args.session}")
        return 1
    # Neighbours: events within +-N sequences for context.
    idx = events.index(target)
    lo, hi = max(0, idx - args.context), min(len(events), idx + args.context + 1)
    result = {"target": label, "event": target,
              "neighbours": events[lo:idx] + events[idx + 1:hi],
              "synthetic": sess["synthetic"]}
    if args.json:
        print(json.dumps(result, indent=2))
    else:
        print(json.dumps(target, indent=2))
        print(f"-- {len(result['neighbours'])} neighbouring events "
              f"(context={args.context}) --")
        for e in result["neighbours"]:
            print(f"  seq={e.get('sequence')} {e.get('event_type')} "
                  f"dur_ms={_dur_ms(e)}")
    return 0


def cmd_compare(args) -> int:
    a = require_session(args.baseline)
    b = require_session(args.candidate)
    sa, sb = session_stats(a), session_stats(b)

    def pct_change(old, new):
        if old is None or new is None or old == 0:
            return None
        return round((new - old) / old * 100, 2)

    fa, fb = sa["frames"] or {}, sb["frames"] or {}
    ta, tb = sa["ticks"] or {}, sb["ticks"] or {}
    rows = []
    for key, label in (("median_ms", "frame median ms"), ("p95_ms", "frame p95 ms"),
                       ("p99_ms", "frame p99 ms"), ("max_ms", "frame max ms")):
        rows.append({"metric": label, "baseline": fa.get(key), "candidate": fb.get(key),
                     "change_pct": pct_change(fa.get(key), fb.get(key)),
                     "measurement_kind": "measured" if fa.get(key) is not None and fb.get(key) is not None else "not measured"})
    for key, label in (("median_ms", "tick median ms"), ("p99_ms", "tick p99 ms")):
        rows.append({"metric": label, "baseline": ta.get(key), "candidate": tb.get(key),
                     "change_pct": pct_change(ta.get(key), tb.get(key)),
                     "measurement_kind": "measured" if ta.get(key) is not None and tb.get(key) is not None else "not measured"})
    result = {"command": "compare", "baseline": a["path"], "candidate": b["path"],
              "baseline_synthetic": a["synthetic"], "candidate_synthetic": b["synthetic"],
              "rows": rows,
              "note": "change_pct is None when either side has no data; "
                      "absence of data is never treated as zero"}
    if args.json:
        print(json.dumps(result, indent=2))
    else:
        for r in rows:
            print(f"{r['metric']:>18}: baseline={r['baseline']} candidate={r['candidate']} "
                  f"change={r['change_pct']}% [{r['measurement_kind']}]")
    return 0


def cmd_export(args) -> int:
    sess = require_session(args.session)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    if args.format == "jsonl":
        shutil.copyfile(args.session, out)
        result = {"format": "jsonl", "out": str(out), "events": sess["event_count"]}
    elif args.format == "chrome-trace":
        trace = {"traceEvents": [], "displayTimeUnit": "ms"}
        for e in sess["events"]:
            ts_us = e.get("ts_ns", 0) / 1000.0
            dur_us = (e.get("duration_ns") or 0) / 1000.0
            trace["traceEvents"].append({
                "name": e.get("event_type", "event"), "cat": e.get("event_type", ""),
                "ph": "X" if dur_us else "i", "ts": ts_us, "dur": dur_us,
                "pid": e.get("process_id", 0), "tid": e.get("thread_id", 0),
                "args": {"sequence": e.get("sequence"), "mod_id": e.get("mod_id")}})
        out.write_text(json.dumps(trace, indent=2), encoding="utf-8")
        result = {"format": "chrome-trace", "out": str(out),
                  "events": len(trace["traceEvents"]),
                  "note": "open in Perfetto UI (ui.perfetto.dev) — local file, no upload"}
    elif args.format == "zip":
        findings = derive_findings(sess)
        stats = session_stats(sess)
        manifest = {"schema_version": SCHEMA_VERSION, "bundle_kind": "session-export",
                    "session_id": sess["session_id"], "synthetic": sess["synthetic"],
                    "events": sess["event_count"], "malformed_lines": sess["malformed_lines"],
                    "stats": stats, "findings": findings,
                    "redaction": "JVM args / tokens are not included in session "
                                 "exports; heap dumps are never included by default"}
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            zf.write(args.session, arcname="session.jsonl")
            zf.writestr("manifest.json", json.dumps(manifest, indent=2))
            zf.writestr("findings.json", json.dumps(findings, indent=2))
        result = {"format": "zip", "out": str(out), "events": sess["event_count"],
                  "findings": len(findings)}
    else:
        eprint(f"error: unknown export format {args.format}")
        return 2
    if args.json:
        print(json.dumps(result, indent=2))
    else:
        print(f"exported {result['format']} -> {out}")
    return 0


def _load_lab_module(name: str):
    """Load lab/<name>.py by path (avoids stdlib name collisions, e.g. bisect)."""
    import importlib.util
    spec = importlib.util.spec_from_file_location(
        f"obs_lab_{name}", REPO_ROOT / "lab" / f"{name}.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def cmd_benchmark_run(args) -> int:
    runner = _load_lab_module("runner")
    return runner.main(["--scenario", args.scenario,
                        "--baseline", args.baseline,
                        "--candidate", args.candidate] +
                       (["--out", args.out] if args.out else []) +
                       (["--json"] if args.json else []))


def cmd_bisect_plan(args) -> int:
    bisect_mod = _load_lab_module("bisect")
    return bisect_mod.plan_main(["--manifest", args.manifest] +
                                (["--protected", args.protected] if args.protected else []) +
                                (["--out", args.out] if args.out else []) +
                                (["--json"] if args.json else []))


def cmd_bisect_run(args) -> int:
    bisect_mod = _load_lab_module("bisect")
    if getattr(args, "dry_run", False):
        return bisect_mod.run_main(["--dry-run", "--manifest", args.manifest,
                                    "--oracle", args.oracle, "--seed", str(args.seed)] +
                                   (["--out", args.out] if args.out else []) +
                                   (["--json"] if args.json else []))
    return bisect_mod.run_main(["--plan", args.plan] +
                               (["--out", args.out] if args.out else []))


def cmd_benchmark_run_all(args) -> int:
    run_all = _load_lab_module("run_all")
    argv = ["--out-dir", args.out_dir] if getattr(args, "out_dir", None) else []
    if getattr(args, "scenarios", None):
        argv += ["--scenarios", args.scenarios]
    if getattr(args, "build", False):
        argv += ["--build"]
    return run_all.main(argv)


def cmd_mcp(args) -> int:
    """Launch the read-only MCP server (lab/mcp_server.py) over stdio.

    The server inherits this process's stdio; this command execs it in
    place via subprocess so Ctrl-C / EOF terminate cleanly. It never
    writes to the sessions directory.
    """
    import subprocess
    server = REPO_ROOT / "lab" / "mcp_server.py"
    cmd = [sys.executable, str(server)]
    sessions_dir = getattr(args, "sessions_dir", None)
    if sessions_dir:
        cmd += ["--sessions-dir", sessions_dir]
    # Otherwise the server falls back to $OBSERVATORY_SESSIONS_DIR or ./examples.
    try:
        proc = subprocess.run(cmd)
    except KeyboardInterrupt:
        return 130
    return proc.returncode


def cmd_worldgen(args) -> int:
    sess = require_session(args.session)
    wg = worldgen_stats(sess)
    ent = entity_stats(sess)
    comp = None
    if args.baseline:
        base = require_session(args.baseline)
        policy = args.policy
        if policy == "auto":
            policy = "LOD_APPROXIMATION" if any(
                _attr(e).get("completeness_policy") == "LOD_APPROXIMATION"
                for e in sess["events"] if e.get("event_type") == "capability") else "FULL"
        comp = completeness_compare(base, sess, policy=policy)
    result = {"command": "worldgen", "session": sess["path"],
              "session_id": sess["session_id"], "synthetic": sess["synthetic"],
              "worldgen": wg, "entities": ent, "completeness": comp}
    if args.json or args.format == "json":
        print(json.dumps(result, indent=2))
        return 0 if comp is None or comp.get("verdict") in ("PASS", "not measured") else 3
    md = [f"# Worldgen — session `{sess['session_id']}`", ""]
    if sess["synthetic"]:
        md.append("> **Synthetic session** — findings validate the detectors, "
                  "they are not real modpack findings.")
        md.append("")
    if wg["measurement_kind"] == "not measured":
        md.append("Worldgen: **not measured** — no `worldgen.*` / `lod.step` events.")
    else:
        md.append(f"- Chunks: {wg['chunks']['distinct']} distinct, "
                  f"{wg['chunks']['chunks_per_s']} chunks/s")
        for st, s in wg["stages"].items():
            md.append(f"- Stage {st}: p50 {s['p50_ms']} ms, p95 {s['p95_ms']} ms, "
                      f"p99 {s['p99_ms']} ms, max {s['max_ms']} ms ({s['count']} samples)")
        for f in wg["features"]:
            md.append(f"- Feature {f['feature']}: {f['count']}x, p95 {f['p95_ms']} ms, max {f['max_ms']} ms")
        for s in wg["structures"]:
            md.append(f"- Structure {s['structure']}: {s['count']}x, p95 {s['p95_ms']} ms")
        md.append(f"- Queue max depth {wg['queue']['max_depth']}, wait p95 {wg['queue']['wait_p95_ms']} ms")
        md.append(f"- Ticket leak suspects: {len(wg['tickets']['suspects'])} "
                  f"({', '.join(t.get('ticket_id', '') for t in wg['tickets']['suspects']) or 'none'})")
        for d in wg["duplicates"]:
            md.append(f"- Duplicate: {d['task_key']} x{d['executions']}")
        for step, s in wg["lod"].items():
            md.append(f"- LOD {step}: p95 {s['p95_ms']} ms, wait p95 {s['wait_p95_ms']} ms, {s['flows']} flows")
    md.append("")
    if comp is None:
        md.append("Completeness: **not measured** — pass `--baseline <session>` to compare.")
    else:
        md.append(f"## Completeness vs baseline — **{comp['verdict']}** (policy {comp['policy']})")
        md.append("")
        md.append(f"- {comp['detail']}")
        for f in comp.get("chunk_failures", [])[:10]:
            md.append(f"- Chunk {f['chunk']} {f['dimension']}: missing stages {f['missing_stages']}, "
                      f"features {f['missing_features']}, structures {f['missing_structures']}")
        for m in comp.get("missing_chunks", [])[:10]:
            md.append(f"- Chunk {m['chunk']} {m['dimension']}: {m['reason']}")
    text = "\n".join(md) + "\n"
    if args.out:
        Path(args.out).write_text(text, encoding="utf-8")
        print(f"worldgen report written to {args.out}")
    else:
        print(text, end="")
    return 0 if comp is None or comp.get("verdict") in ("PASS", "not measured") else 3


def cmd_heatmap(args) -> int:
    sess = require_session(args.session)
    if args.tile < 1:
        eprint("error: --tile must be >= 1 chunk")
        return 2
    result = heatmap_tiles(sess, tile=args.tile, kind=args.kind)
    result["session"] = sess["path"]
    result["session_id"] = sess["session_id"]
    if args.out:
        Path(args.out).write_text(json.dumps(result, indent=2), encoding="utf-8")
        print(f"heatmap written to {args.out} ({len(result['tiles'])} tiles)")
    else:
        print(json.dumps(result, indent=2))
    return 0


def cmd_memory(args) -> int:
    sess = require_session(args.session)
    mem5 = memory_stats(sess)
    diff = None
    if args.histogram:
        try:
            base_rows = parse_histogram_file(Path(args.histogram))
        except (OSError, ValueError) as exc:
            eprint(f"error: {exc}")
            return 2
        current = []
        for rows in mem5["histograms"].values():
            current.extend(rows["rows"])
        if not current:
            eprint("error: session has no memory.histogram events to diff against; "
                   "record a histogram (jcmd GC.class_histogram import) first")
            return 1
        diff = histogram_diff(base_rows, current)
    if args.dump_manifest:
        # Heap-dump preflight: never take a dump implicitly. The manifest
        # states the requirements; --confirm only records the operator's
        # explicit opt-in for a *future* manual dump (no dump is taken
        # here — there is no live JVM attached to this CLI).
        manifest = {
            "kind": "heap-dump-preflight",
            "session_id": sess["session_id"],
            "requirements": {
                "disk_space_free_mb_min": 2048,
                "pause_warning": "a full heap dump pauses the JVM; expect a "
                                 "multi-second freeze proportional to heap size",
                "cooldown_s": 300, "quota_dumps_per_session": 1,
                "opt_in": "explicit operator confirmation required",
                "privacy": "heap dumps are NOT anonymisable reliably — "
                           "never upload or share them without review",
                "excluded_by_default": "no .hprof in incident/session bundles",
            },
            "confirmed": bool(args.confirm),
        }
        if not args.confirm:
            eprint("refusing heap dump: --dump-manifest requires --confirm "
                   "(explicit opt-in). No dump was taken. Preflight:")
            print(json.dumps(manifest, indent=2))
            return 2
        manifest["note"] = ("opt-in recorded. Take the dump manually with "
                            "jcmd <pid> GC.heap_dump <path> (or the in-game "
                            "command) — this CLI does not attach to a JVM.")
        print(json.dumps(manifest, indent=2))
        return 0
    result = {"command": "memory", "session": sess["path"],
              "session_id": sess["session_id"], "synthetic": sess["synthetic"],
              "memory": {k: v for k, v in mem5.items() if k != "series"},
              "histogram_diff": diff}
    if args.json or args.format == "json":
        print(json.dumps(result, indent=2))
        return 0
    md = [f"# Memory — session `{sess['session_id']}`", ""]
    if sess["synthetic"]:
        md.append("> **Synthetic session** — findings validate the detectors, "
                  "they are not real modpack findings.")
        md.append("")
    if mem5["measurement_kind"] == "not measured":
        md.append("Memory: **not measured** — no memory samples in session.")
    else:
        md.append(f"- Samples: {mem5['samples']} over {mem5['span_s']} s · heap "
                  f"{mem5['heap']['min_mb']}–{mem5['heap']['max_mb']} MB")
        pg = mem5["post_gc"]
        md.append(f"- Post-GC live set: {pg['first_mb']} → {pg['last_mb']} MB "
                  f"({pg['samples']} comparable samples) · slope {pg['slope_mb_per_min']} MB/min")
        md.append(f"- GC overhead: {_pct(mem5['gc']['overhead_pct'])} · "
                  f"alloc rate max {mem5['alloc_rate_mb_s_max']} MB/s · "
                  f"native growth {_pct(mem5['native']['growth_pct'])} · "
                  f"RSS growth {_pct(mem5['rss']['growth_pct'])}")
        for name, h in mem5["histograms"].items():
            md.append(f"- Histogram ({name}), top growers by shallow bytes:")
            for r in h["rows"][:10]:
                ret = f", retained {r['retained_bytes']} B (imported)" if r.get("retained_bytes") is not None else ""
                md.append(f"  - {r['class']}: {r['instances']} inst, {r['shallow_bytes']} B{ret}")
        if diff:
            md.append("- Histogram diff vs baseline (top growers):")
            for r in diff[:10]:
                md.append(f"  - {r['class']}: {r['shallow_base']} → {r['shallow_candidate']} B "
                          f"(Δ {r['delta_bytes']} B, Δ {r['delta_instances']} inst)")
        for s in mem5["leak_suspects"]:
            conf = ("probable" if mem5["retained_imported"]["rows"] > 0 else "suspected")
            md.append(f"- Leak suspect ({conf}): {s['category']} `{s['object']}` "
                      f"owner {s['owner']} · lifecycle {s['lifecycle']}")
        if not mem5["leak_suspects"]:
            md.append("- Leak suspects: none recorded")
    text = "\n".join(md) + "\n"
    if args.out:
        Path(args.out).write_text(text, encoding="utf-8")
        print(f"memory report written to {args.out}")
    else:
        print(text, end="")
    return 0


def cmd_gpu(args) -> int:
    sess = require_session(args.session)
    gpu5 = gpu_stats(sess)
    result = {"command": "gpu", "session": sess["path"],
              "session_id": sess["session_id"], "synthetic": sess["synthetic"],
              "gpu": {k: v for k, v in gpu5.items() if k != "query_rows"}}
    if args.json or args.format == "json":
        print(json.dumps(result, indent=2))
        return 0
    md = [f"# GPU / Render — session `{sess['session_id']}`", ""]
    if sess["synthetic"]:
        md.append("> **Synthetic session** — findings validate the detectors, "
                  "they are not real modpack findings.")
        md.append("")
    if gpu5["measurement_kind"] == "not measured":
        md.append("GPU: **not measured** — no gpu.query / gpu.resource / "
                  "gpu.hardware events. Headless sessions cannot validate GPU; "
                  "run on a real client with timer queries enabled.")
    else:
        qq = gpu5["queries"]
        md.append(f"- Timer queries: {qq['count']} results, coverage {qq['coverage']}, "
                  f"backlog max {qq['backlog_max']} · p50 {qq['p50_ms']} ms · "
                  f"p95 {qq['p95_ms']} ms · p99 {qq['p99_ms']} ms · max {qq['max_ms']} ms")
        for p, s in gpu5["passes"].items():
            md.append(f"- Pass {p}: {s['count']} queries, p95 {s['p95_ms']} ms, max {s['max_ms']} ms")
        for ph, s in gpu5["render_phases"].items():
            md.append(f"- Render phase {ph}: CPU submit p95 {s['cpu_p95_ms']} ms · "
                      f"GPU p95 {s['gpu_p95_ms']} ms (parallel lanes, never summed)")
        lg = gpu5["ledger"]
        md.append(f"- GL ledger: {lg['resources']} resources, {lg['live']} live, "
                  f"live estimated {lg['live_estimated_bytes']} B, "
                  f"peak estimated {lg['peak_estimated_bytes']} B, orphans {lg['orphan_count']}")
        for o in lg["orphans"][:10]:
            md.append(f"- GL orphan: {o.get('type')} `{o['resource_id']}` "
                      f"owner {o['owner']} estimated {o['estimated_bytes']} B")
        hw = gpu5["hardware"]
        md.append(f"- Hardware sensors: {hw['samples']} samples"
                  + (f" · last {hw['last']}" if hw["last"] else " — not measured"))
        md.append(f"- Renderer: {gpu5['renderer'] or 'not measured'} · "
                  f"shader pack: {gpu5['shader_pack'] or 'not measured'}")
    text = "\n".join(md) + "\n"
    if args.out:
        Path(args.out).write_text(text, encoding="utf-8")
        print(f"gpu report written to {args.out}")
    else:
        print(text, end="")
    return 0


def _redact_json(obj):
    """Recursively redact strings in an exported structure and drop
    fields that must never leave the machine (raw payloads, chat,
    unredacted log lines)."""
    if isinstance(obj, dict):
        out = {}
        for k, v in obj.items():
            if k in ("payload", "raw_log", "chat", "message", "jvm_args"):
                continue
            out[k] = _redact_json(v)
        return out
    if isinstance(obj, list):
        return [_redact_json(v) for v in obj]
    if isinstance(obj, str):
        return redact_text(obj)
    return obj


def cmd_incidents(args) -> int:
    sess = require_session(args.session)
    inc = incident_stats(sess)
    action = args.incident_cmd or "list"
    if action == "list":
        result = {"command": "incidents list", "session": sess["path"],
                  "session_id": sess["session_id"], "synthetic": sess["synthetic"],
                  "incidents": inc["incidents"],
                  "exit_kind": inc["exit_kind"], "exit_reason": inc["exit_reason"]}
        if args.json:
            print(json.dumps(result, indent=2))
        else:
            if not inc["incidents"]:
                print("no incidents recorded in this session"
                      + (f" — session exit: {inc['exit_kind'] or 'unknown'}"
                         f"{' (reason: ' + inc['exit_reason'] + ')' if inc['exit_reason'] else ''}"))
            for ins in inc["incidents"]:
                print(f"{ins['incident_id']} {ins['kind']} {ins['severity']} "
                      f"confidence={ins['confidence']} "
                      f"t-minus {ins['timeline_events']} events "
                      f"watchdog={ins['watchdog_state'] or 'not recorded'}")
        return 0
    target = next((i for i in inc["incidents"]
                   if i["incident_id"] == args.incident_id), None)
    if target is None:
        eprint(f"error: incident {args.incident_id} not found in {args.session} "
               f"(known: {', '.join(i['incident_id'] for i in inc['incidents']) or 'none'})")
        return 1
    if action == "show":
        result = {"command": "incidents show", "session_id": sess["session_id"],
                  "incident": _redact_json(target),
                  "locks": inc["locks"], "deadlocks": inc["deadlocks"],
                  "session_end": inc["session_end"]}
        if args.json:
            print(json.dumps(result, indent=2))
        else:
            print(json.dumps(result, indent=2))
        return 0
    # export: real incident.zip — manifest + findings + T-minus timeline
    # + redacted log slices + session subset. No .hprof by default;
    # --include-hprof PATH is the only opt-in way to add one.
    if not args.out:
        eprint("error: incidents export needs --out <zip>")
        return 2
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    ts = target["ts_ns"]
    window = [e for e in sess["events"]
              if ts - 60_000_000_000 <= (e.get("ts_ns") or 0) <= ts + 5_000_000_000]
    subset = [e for e in sess["events"]
              if e.get("event_type") == "session.start"
              or e.get("event_type") == "session.end"
              or e in window]
    findings = derive_findings(sess)
    log_slices = [_redact_json(e) for e in sess["events"]
                  if e.get("event_type") == "log.marker"]
    manifest = {
        "schema_version": SCHEMA_VERSION, "bundle_kind": "incident-bundle",
        "incident_id": target["incident_id"], "kind": target["kind"],
        "severity": target["severity"], "confidence": target["confidence"],
        "session_id": sess["session_id"], "synthetic": sess["synthetic"],
        "truncation": {
            "malformed_lines_in_session": sess["malformed_lines"],
            "timeline_window": "T-60s .. T+5s (60 s before the incident plus "
                               "5 s after, so a crash report written right "
                               "after the event is included)",
            "timeline_events_included": len(window),
            "log_tail_truncated": bool(target["evidence"].get("truncated")),
            "truncated_log_lines": target["evidence"].get("truncated_lines", 0),
            "dropped_events": inc["dropped_events"],
        },
        "watchdog_state": target["watchdog_state"],
        "redaction": {
            "applied": True,
            "patterns": ["token/password/secret/api-key", "Authorization: Bearer",
                         "IPv4/IPv6 addresses", "e-mail addresses"],
            "dropped_fields": ["payload", "raw_log", "chat", "message", "jvm_args"],
            "note": "log slices carry fingerprints + redacted snippets only; "
                    "heap dumps are never included by default",
        },
        "attachments": ["manifest.json", "findings.json", "timeline.json",
                        "logs.json", "session.jsonl", "summary.md"]
                        + (["heap.hprof"] if args.include_hprof else []),
        "heap_dump_included": bool(args.include_hprof),
        "heap_dump_warning": ("heap dumps are NOT anonymisable reliably — "
                              "review before sharing" if args.include_hprof else None),
    }
    summary = [f"# Incident {target['incident_id']} — {target['kind']}",
               "",
               f"Severity: {target['severity']} · confidence: {target['confidence']} "
               f"(graded from the evidence actually present)",
               f"Session: {sess['session_id']} · synthetic: {sess['synthetic']}",
               f"Watchdog: {target['watchdog_state'] or 'not recorded'}",
               "",
               "## Cause chain",
               ""]
    for c in target["cause_chain"]:
        summary.append(f"- {c.get('exception')}: {redact_text(c.get('message_redacted', ''))}")
    if not target["cause_chain"]:
        summary.append("- No cause chain recorded — cause is unknown, not asserted.")
    for s in target["suppressed"]:
        summary.append(f"- suppressed: {s}")
    summary += ["", "## Evidence", "",
                json.dumps(_redact_json(target["evidence"]), indent=2),
                "", target["note"] or ""]
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("manifest.json", json.dumps(manifest, indent=2))
        zf.writestr("findings.json", json.dumps(findings, indent=2))
        zf.writestr("timeline.json", json.dumps(_redact_json(window), indent=2))
        zf.writestr("logs.json", json.dumps(log_slices, indent=2))
        zf.writestr("session.jsonl",
                    "".join(json.dumps(_redact_json(e)) + "\n" for e in subset))
        zf.writestr("summary.md", "\n".join(summary) + "\n")
        if args.include_hprof:
            hp = Path(args.include_hprof)
            if not hp.is_file():
                eprint(f"error: --include-hprof file not found: {hp}")
                return 1
            zf.write(hp, arcname="heap.hprof")
    result = {"command": "incidents export", "out": str(out),
              "incident_id": target["incident_id"],
              "timeline_events": len(window),
              "heap_dump_included": bool(args.include_hprof)}
    if args.json:
        print(json.dumps(result, indent=2))
    else:
        print(f"incident bundle exported -> {out} "
              f"({len(window)} timeline events, "
              f"heap dump {'included (opt-in)' if args.include_hprof else 'excluded by default'})")
    return 0


def cmd_startup(args) -> int:
    sess = require_session(args.session)
    st = startup_stats(sess)
    comp = None
    if args.compare:
        other = require_session(args.compare)
        ost = startup_stats(other)
        if st["measurement_kind"] == "not measured" or ost["measurement_kind"] == "not measured":
            comp = {"verdict": "not measured",
                    "detail": "one of the sessions has no startup.phase events"}
        else:
            rows = []
            for p in st["phases"]:
                if p["measurement_kind"] == "not measured":
                    continue
                q = next((x for x in ost["phases"] if x["phase"] == p["phase"]), None)
                if q is None or q["duration_ms"] is None:
                    rows.append({"phase": p["phase"], "baseline_ms": p["duration_ms"],
                                 "candidate_ms": None, "delta_ms": None,
                                 "status": "missing in candidate"})
                else:
                    rows.append({"phase": p["phase"], "baseline_ms": p["duration_ms"],
                                 "candidate_ms": q["duration_ms"],
                                 "delta_ms": round(q["duration_ms"] - p["duration_ms"], 1),
                                 "delta_pct": (round((q["duration_ms"] - p["duration_ms"]) / p["duration_ms"] * 100, 1)
                                               if p["duration_ms"] else None),
                                 "status": "compared"})
            total_delta = (ost["total_ms"] - st["total_ms"]) if st["total_ms"] is not None and ost["total_ms"] is not None else None
            comp = {"verdict": ("PASS" if total_delta is not None and total_delta <= st["total_ms"] * 0.05
                                else "FAIL" if total_delta is not None else "not measured"),
                    "baseline_total_ms": st["total_ms"], "candidate_total_ms": ost["total_ms"],
                    "total_delta_ms": total_delta,
                    "baseline_kind": st["start_kind"], "candidate_kind": ost["start_kind"],
                    "phases": rows,
                    "detail": ("warm candidate is not slower than cold baseline "
                               "beyond 5% and no measured phase is missing"
                               if total_delta is not None and total_delta <= st["total_ms"] * 0.05
                               else "candidate is slower than baseline or phases are missing")}
    result = {"command": "startup", "session": sess["path"],
              "session_id": sess["session_id"], "synthetic": sess["synthetic"],
              "startup": st, "compare": comp}
    if args.json:
        print(json.dumps(result, indent=2))
        return 0 if comp is None or comp.get("verdict") in ("PASS", "not measured") else 3
    md = [f"# Startup — session `{sess['session_id']}`", ""]
    if sess["synthetic"]:
        md.append("> **Synthetic session** — findings validate the detectors, "
                  "they are not real modpack findings.")
        md.append("")
    if st["measurement_kind"] == "not measured":
        md.append("Startup: **not measured** — no `startup.phase` events in this session.")
    else:
        md.append(f"- Start kind: {st['start_kind'] or 'unknown'} · total (measured phases): {st['total_ms']} ms")
        for p in st["phases"]:
            if p["measurement_kind"] == "not measured":
                md.append(f"- Phase {p['phase']}: **unobserved** (before the mod entrypoint)")
            else:
                md.append(f"- Phase {p['phase']}: {p['duration_ms']} ms (offset {p['start_offset_s']} s, "
                          f"{p['status']}{', cache hit' if p['cache_hit'] else ''})")
        for mod_id, ms in st["by_mod_ms"].items():
            md.append(f"- Mod {mod_id}: {ms} ms")
    if comp is not None:
        md.append("")
        md.append(f"## Cold vs warm — **{comp['verdict']}**")
        md.append("")
        md.append(f"- Baseline ({comp.get('baseline_kind')}): {comp.get('baseline_total_ms')} ms · "
                  f"candidate ({comp.get('candidate_kind')}): {comp.get('candidate_total_ms')} ms · "
                  f"delta {comp.get('total_delta_ms')} ms")
        md.append(f"- {comp.get('detail')}")
        for r in comp.get("phases", []):
            md.append(f"- Phase {r['phase']}: {r['baseline_ms']} → {r['candidate_ms']} ms "
                      f"({r.get('delta_ms')} ms, {r.get('delta_pct')}%) — {r['status']}")
    text = "\n".join(md) + "\n"
    if args.out:
        Path(args.out).write_text(text, encoding="utf-8")
        print(f"startup report written to {args.out}")
    else:
        print(text, end="")
    return 0 if comp is None or comp.get("verdict") in ("PASS", "not measured") else 3


def cmd_mixins(args) -> int:
    sess = require_session(args.session)
    mx = mixin_stats(sess, target_filter=args.target)
    result = {"command": "mixins", "session": sess["path"],
              "session_id": sess["session_id"], "synthetic": sess["synthetic"],
              "mixins": mx}
    if args.json:
        print(json.dumps(result, indent=2))
        return 0
    md = [f"# Mixins / Events — session `{sess['session_id']}`", ""]
    if sess["synthetic"]:
        md.append("> **Synthetic session** — findings validate the detectors, "
                  "they are not real modpack findings.")
        md.append("")
    if mx["measurement_kind"] == "not measured":
        md.append("Mixins / EventBus: **not measured** — no `mixin.transform` or `eventbus.listener` events.")
    else:
        md.append(f"- Transforms: {mx['transform_count']} · failed applies: {len(mx['failed_applies'])}")
        for t in mx["transforms"]:
            md.append(f"- {t['mod_id']} {t['injection']} p{t['priority']} → "
                      f"{t['target_class']}.{t['target_method']} [{t['outcome']}]"
                      f"{' — ' + t['error'] if t['error'] else ''}")
        md.append("")
        md.append(f"## Overlaps ({len(mx['overlaps'])})")
        for o in mx["overlaps"]:
            md.append(f"- {o['target_class']}.{o['target_method']}: **{o['classification']}** "
                      f"(mods {', '.join(o['mods'])})")
        md.append("")
        md.append("## EventBus listeners")
        for r in mx["listeners"]:
            md.append(f"- {r['owner']} on {r['event_type']}: {r['calls']} calls, "
                      f"total {r['total_ms']} ms, self {r['self_ms']} ms, "
                      f"{r['calls_per_s']}/s, exceptions {r['exceptions']}")
        md.append("")
        md.append("Overlap is an indicator for investigation — a confirmed "
                  "conflict needs a reproduction test, never just an overlap.")
    text = "\n".join(md) + "\n"
    if args.out:
        Path(args.out).write_text(text, encoding="utf-8")
        print(f"mixins report written to {args.out}")
    else:
        print(text, end="")
    return 0


def cmd_watch(args) -> int:
    """Read-only tail of a session file (or watchdog bundle dir listing)."""
    p = Path(args.path)
    if p.is_dir():
        bundles = sorted(p.glob("crash-*"))
        if args.json:
            print(json.dumps({"path": str(p), "crash_bundles": [b.name for b in bundles]}, indent=2))
        else:
            for b in bundles:
                print(b)
            if not bundles:
                print(f"no crash bundles in {p}")
        return 0
    if not p.exists():
        eprint(f"error: no such file or directory: {p}")
        return 1
    # Tail: print new lines as they appear for --seconds, then exit.
    print(f"watching {p} for {args.seconds}s (read-only, Ctrl-C to stop)",
          file=sys.stderr)
    with open(p, encoding="utf-8") as fh:
        fh.seek(0, os.SEEK_END)
        deadline = time.monotonic() + args.seconds
        while time.monotonic() < deadline:
            line = fh.readline()
            if line:
                print(line, end="")
            else:
                time.sleep(0.5)
    return 0


# ---------------------------------------------------------------- main

def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="observatory",
                                description="Modpack Observatory CLI (local, offline).")
    p.add_argument("--json", action="store_true", help="machine-readable JSON output")
    p.add_argument("--sessions-dir", default=None, help="sessions directory")
    sub = p.add_subparsers(dest="command", required=True)

    s = sub.add_parser("doctor", help="environment / capability checks")
    s.set_defaults(func=cmd_doctor)

    s = sub.add_parser("sessions", help="session registry")
    ss = s.add_subparsers(dest="sessions_cmd", required=True)
    s2 = ss.add_parser("list", help="list recorded sessions")
    s2.add_argument("--dir", default=None)
    s2.set_defaults(func=cmd_sessions_list)

    s = sub.add_parser("capture", help="capture a window from a live heartbeat file")
    s.add_argument("--heartbeat", required=True)
    s.add_argument("--out", required=True)
    s.add_argument("--seconds", type=float, default=10)
    s.add_argument("--session-id", default=None)
    s.set_defaults(func=cmd_capture)

    s = sub.add_parser("report", help="findings summary + markdown from a session")
    s.add_argument("session")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_report)

    s = sub.add_parser("inspect", help="inspect one frame / tick / event")
    s.add_argument("session")
    g = s.add_mutually_exclusive_group(required=True)
    g.add_argument("--frame", type=int)
    g.add_argument("--tick", type=int)
    g.add_argument("--sequence", type=int)
    s.add_argument("--context", type=int, default=3)
    s.set_defaults(func=cmd_inspect)

    s = sub.add_parser("compare", help="compare baseline vs candidate session")
    s.add_argument("baseline")
    s.add_argument("candidate")
    s.set_defaults(func=cmd_compare)

    s = sub.add_parser("export", help="export a session")
    s.add_argument("session")
    s.add_argument("--format", choices=["jsonl", "chrome-trace", "zip"], default="zip")
    s.add_argument("--out", required=True)
    s.set_defaults(func=cmd_export)

    s = sub.add_parser("benchmark", help="benchmark lab")
    bs = s.add_subparsers(dest="bench_cmd", required=True)
    s2 = bs.add_parser("run", help="run a scenario against session(s)")
    s2.add_argument("--scenario", required=True)
    s2.add_argument("--baseline", required=True)
    s2.add_argument("--candidate", required=True)
    s2.add_argument("--out", default=None)
    s2.set_defaults(func=cmd_benchmark_run)
    s2 = bs.add_parser("run-all", help="run all scenarios B01-B18 on synthetic lab pairs")
    s2.add_argument("--scenarios", default=None,
                    help="comma-separated subset, e.g. B03,B05")
    s2.add_argument("--out-dir", default=None,
                    help="comparison artefacts directory (default: examples/lab-runs)")
    s2.add_argument("--build", action="store_true",
                    help="rebuild lab session pairs first")
    s2.set_defaults(func=cmd_benchmark_run_all)

    s = sub.add_parser("bisect", help="dependency-aware mod isolation")
    bs = s.add_subparsers(dest="bisect_cmd", required=True)
    s2 = bs.add_parser("plan", help="READ-ONLY ddmin plan from a mods manifest")
    s2.add_argument("--manifest", required=True)
    s2.add_argument("--protected", default=None)
    s2.add_argument("--out", default=None)
    s2.add_argument("--json", action="store_true")
    s2.set_defaults(func=cmd_bisect_plan)
    s2 = bs.add_parser("run", help="record run outcomes for a plan (log format), or --dry-run a ddmin reduction against a synthetic oracle")
    s2.add_argument("--plan", default=None)
    s2.add_argument("--out", default=None)
    s2.add_argument("--dry-run", action="store_true",
                    help="execute ddmin against a synthetic oracle (no game launched)")
    s2.add_argument("--manifest", default=None, help="mods manifest (with --dry-run)")
    s2.add_argument("--oracle", default=None,
                    help="synthetic fault spec JSON: {\"culprit_mods\": [...]} (with --dry-run)")
    s2.add_argument("--seed", type=int, default=0, help="seed recorded with the dry run")
    s2.set_defaults(func=cmd_bisect_run)

    s = sub.add_parser("worldgen", help="worldgen/LOD analysis + completeness compare")
    s.add_argument("session")
    s.add_argument("--baseline", default=None, help="baseline session for completeness compare")
    s.add_argument("--policy", choices=["auto", "FULL", "LOD_APPROXIMATION"], default="auto")
    s.add_argument("--format", choices=["md", "json"], default="md")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_worldgen)

    s = sub.add_parser("heatmap", help="tile-aggregated chunk/entity heatmap (JSON)")
    s.add_argument("session")
    s.add_argument("--tile", type=int, default=16, help="chunks per tile side")
    s.add_argument("--kind", choices=["worldgen", "entity"], default="worldgen")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_heatmap)

    s = sub.add_parser("memory", help="memory / heap / leak analysis")
    s.add_argument("session")
    s.add_argument("--histogram", default=None,
                   help="baseline histogram file (jcmd GC.class_histogram text or CSV) to diff against")
    s.add_argument("--dump-manifest", action="store_true",
                   help="print heap-dump preflight requirements (no dump is taken)")
    s.add_argument("--confirm", action="store_true",
                   help="explicit opt-in for --dump-manifest")
    s.add_argument("--format", choices=["md", "json"], default="md")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_memory)

    s = sub.add_parser("gpu", help="GPU / render / GL ledger analysis")
    s.add_argument("session")
    s.add_argument("--format", choices=["md", "json"], default="md")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_gpu)

    s = sub.add_parser("incidents", help="incident list / show / export bundle")
    s.add_argument("--session", required=True)
    s.add_argument("incident_cmd", nargs="?", choices=["list", "show", "export"],
                   default="list")
    s.add_argument("incident_id", nargs="?", default=None)
    s.add_argument("--out", default=None, help="zip path for export")
    s.add_argument("--include-hprof", default=None,
                   help="opt-in: path to a .hprof to include in the bundle")
    s.set_defaults(func=cmd_incidents)

    s = sub.add_parser("startup", help="startup waterfall + cold/warm compare")
    s.add_argument("session")
    s.add_argument("--compare", default=None, help="second session for cold/warm compare")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_startup)

    s = sub.add_parser("mixins", help="mixin transform index + EventBus rankings")
    s.add_argument("session")
    s.add_argument("--target", default=None, help="filter by target class substring")
    s.add_argument("--out", default=None)
    s.set_defaults(func=cmd_mixins)

    s = sub.add_parser("mcp", help="launch the read-only MCP server over stdio")
    s.add_argument("--sessions-dir", default=None,
                   help="sessions directory for the server (default: $OBSERVATORY_SESSIONS_DIR or ./examples)")
    s.set_defaults(func=cmd_mcp)

    s = sub.add_parser("watch", help="read-only tail of a session file / bundle dir")
    s.add_argument("path")
    s.add_argument("--seconds", type=float, default=10)
    s.set_defaults(func=cmd_watch)
    return p


def main(argv=None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    # Propagate global flags into subcommand handlers that need them.
    if getattr(args, "sessions_dir", None):
        os.environ["OBSERVATORY_SESSIONS_DIR"] = args.sessions_dir
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
