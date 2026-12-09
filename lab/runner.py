"""Benchmark Lab — scenario runner (stdlib only).

Executes a scenario manifest against a baseline and a candidate session
file and produces a comparison report with median/range/sample count and
a regression gate. Honest about limits: headless sessions cannot validate
GPU/FPS — scenarios that need a real client are marked
``requires_real_client: true`` and the runner reports them as
``not measured`` for GPU metrics instead of inventing numbers.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
# NOTE: this file lives in lab/ next to lab/bisect.py, which shadows the
# stdlib `bisect` module (imported by `statistics`). Drop lab/ from the
# front of sys.path before importing the CLI, so `statistics` resolves
# the stdlib `bisect`, not lab/bisect.py.
sys.path = [p for p in sys.path
            if Path(p).resolve() != Path(__file__).resolve().parent] if sys.path else sys.path
sys.path.insert(0, str(REPO_ROOT / "cli"))
import observatory as cli  # noqa: E402  (shared session loader/stats)

# Initial configurable regression tolerances (prompt §7.1):
# 5% frametime/MSPT, 10% memory/throughput.
DEFAULT_TOLERANCES = {"frametime_pct": 5.0, "mspt_pct": 5.0,
                      "memory_pct": 10.0, "throughput_pct": 10.0}


def load_scenario(path: Path) -> dict:
    data = json.loads(path.read_text(encoding="utf-8"))
    required = ["scenario_id", "seed", "warmup_s", "duration_s", "repetitions",
                "invariants", "tolerances"]
    missing = [k for k in required if k not in data]
    if missing:
        raise ValueError(f"scenario {path} missing fields: {missing}")
    return data


def summarize(sess: dict) -> dict:
    st = cli.session_stats(sess)
    f, t, m = st["frames"] or {}, st["ticks"] or {}, st["memory"] or {}
    frames = [cli._dur_ms(e) for e in sess["events"] if e.get("event_type") == "frame"]
    frames = [x for x in frames if x is not None]
    wg = cli.worldgen_stats(sess)
    mem = cli.memory_stats(sess)
    gpu = cli.gpu_stats(sess)
    return {
        "session_id": sess["session_id"], "synthetic": sess["synthetic"],
        "frame_median_ms": f.get("median_ms"), "frame_p95_ms": f.get("p95_ms"),
        "frame_p99_ms": f.get("p99_ms"), "frame_max_ms": f.get("max_ms"),
        "frame_count": f.get("count"),
        "frame_range_ms": ([round(min(frames), 2), round(max(frames), 2)]
                           if frames else None),
        "tick_median_ms": t.get("median_ms"), "tick_p99_ms": t.get("p99_ms"),
        "tick_over_50ms": t.get("over_50ms"),
        "heap_last_mb": m.get("heap_used_mb_last"),
        "heap_max_mb": m.get("heap_used_mb_max"),
        "post_gc_slope_mb_per_min": mem["post_gc"].get("slope_mb_per_min"),
        "post_gc_samples": mem["post_gc"].get("samples"),
        "gc_overhead_pct": mem["gc"].get("overhead_pct"),
        "native_growth_pct": mem["native"].get("growth_pct"),
        "rss_growth_pct": mem["rss"].get("growth_pct"),
        "alloc_rate_max_mb_s": mem.get("alloc_rate_mb_s_max"),
        "leak_suspects": len(mem["leak_suspects"]),
        "lifecycle_events": len(mem["lifecycle"]),
        "gl_orphan_count": (gpu["ledger"].get("orphan_count")
                            if gpu["ledger"].get("measurement_kind") == "measured" else None),
        "gl_live_estimated_bytes": (gpu["ledger"].get("live_estimated_bytes")
                                    if gpu["ledger"].get("measurement_kind") == "measured" else None),
        "gpu_p95_ms": gpu["queries"].get("p95_ms"),
        "gpu_coverage": gpu["queries"].get("coverage"),
        "chunks_per_s": wg["chunks"].get("chunks_per_s"),
        "chunks_distinct": wg["chunks"].get("distinct"),
        "worldgen": wg,
        "memory": {k: v for k, v in mem.items() if k != "series"},
        "gpu": {k: v for k, v in gpu.items() if k != "query_rows"},
        "measurement": {"gpu": "not measured — headless session, no GPU events",
                        "frames": f.get("measurement_kind"),
                        "ticks": t.get("measurement_kind"),
                        "memory": m.get("measurement_kind"),
                        "worldgen": wg.get("measurement_kind")},
    }


def check_invariants(scenario: dict, cand: dict, base: dict | None = None) -> list[dict]:
    results = []
    events = cand["events"]
    for inv in scenario.get("invariants", []):
        kind = inv.get("kind")
        if kind == "no_crash_incident":
            # M6 incidents use incident.crash / incident.* types; the
            # legacy generic "incident" type is still accepted.
            def _is_crash(e):
                t = e.get("event_type", "")
                if t == "incident":
                    return "crash" in str(e.get("name", "")).lower()
                if t.startswith("incident."):
                    return t == "incident.crash" or e.get("attributes", {}).get("kind") == "crash"
                return False
            found = [e for e in events if _is_crash(e)]
            results.append({"invariant": kind, "passed": not found,
                            "detail": f"{len(found)} crash incidents"})
        elif kind == "no_uncaught_errors":
            found = [e for e in events if e.get("event_type") == "log"
                     and e.get("attributes", {}).get("level") == "ERROR"]
            results.append({"invariant": kind, "passed": not found,
                            "detail": f"{len(found)} ERROR log events"})
        elif kind == "max_frame_ms":
            frames = [cli._dur_ms(e) for e in events if e.get("event_type") == "frame"]
            frames = [x for x in frames if x is not None]
            mx = max(frames) if frames else None
            limit = inv.get("limit_ms", 250)
            results.append({"invariant": kind, "passed": mx is None or mx <= limit,
                            "detail": f"max frame {mx} ms vs limit {limit} ms",
                            "measurement_kind": "measured" if mx is not None else "not measured"})
        elif kind == "max_tick_ms":
            ticks = [cli._dur_ms(e) for e in events if e.get("event_type") == "tick"]
            ticks = [x for x in ticks if x is not None]
            mx = max(ticks) if ticks else None
            p99 = cli.percentile(sorted(ticks), 99) if ticks else None
            limit = inv.get("limit_ms", 50)
            results.append({"invariant": kind, "passed": mx is None or mx <= limit,
                            "detail": f"max tick {mx} ms (p99 {p99} ms) vs limit {limit} ms",
                            "measurement_kind": "measured" if mx is not None else "not measured"})
        elif kind == "network_rate_max":
            # Play-phase packet rate only — login-phase handshake traffic
            # is a separate window and is never counted as spam.
            net = cli.network_stats({"events": events})
            play = [r for r in net["channels"] if r.get("phase") != "login"]
            rate = max((r.get("packets_per_s") or 0) for r in play) if play else None
            limit = inv.get("limit_packets_per_s", 100)
            results.append({"invariant": kind, "passed": None if rate is None else rate <= limit,
                            "detail": (f"max play-phase rate {rate} packets/s vs limit {limit} packets/s "
                                       f"({len(play)} play channels, login excluded)"
                                       if rate is not None else
                                       "not measured — no network.packet events in session"),
                            "measurement_kind": net["measurement_kind"]})
        elif kind == "worldgen_complete":
            if base is None:
                results.append({"invariant": kind, "passed": None,
                                "detail": "not measured — completeness needs a baseline session",
                                "measurement_kind": "not measured"})
                continue
            policy = inv.get("policy", "FULL")
            comp = cli.completeness_compare(
                base, cand, policy=policy,
                max_missing_chunks=inv.get("max_missing_chunks", 0),
                omitted_stages=inv.get("omitted_stages"),
                scope=inv.get("scope"))
            if comp["verdict"] == "not measured" and inv.get("scope") == "lod-chunks":
                # The baseline (DH off) has no LOD chunks by definition,
                # so a scope comparison against it is vacuous. Check the
                # candidate's LOD chunks directly: they must contain
                # every stage of a full vanilla chunk except the declared
                # omitted stages, and nothing else may be missing.
                base_map = cli._chunk_map(base)
                cand_map = cli._chunk_map(cand)
                vanilla = [v for v in base_map.values() if v.get("lod") is not True]
                expected = set()
                for v in vanilla:
                    expected |= set(v.get("stages_completed") or [])
                lod_chunks = {k: v for k, v in cand_map.items() if v.get("lod") is True}
                omitted = set(inv.get("omitted_stages") or [])
                bad = []
                for key, v in sorted(lod_chunks.items()):
                    missing = expected - set(v.get("stages_completed") or [])
                    extra = missing - omitted
                    if extra:
                        bad.append(f"{key[1:]} missing {sorted(extra)}")
                if not lod_chunks:
                    passed, detail = None, "not measured — candidate has no lod:true chunks"
                    mk = "not measured"
                elif bad:
                    passed, detail = False, ("LOD chunks fail LOD_APPROXIMATION: " + "; ".join(bad))
                    mk = "measured"
                else:
                    passed, detail = True, (f"{len(lod_chunks)} LOD chunks: only declared "
                                             f"omitted stages {sorted(omitted)} missing vs full list")
                    mk = "measured"
                results.append({"invariant": kind, "passed": passed,
                                "detail": detail, "measurement_kind": mk,
                                "completeness": comp})
                continue
            if comp["verdict"] == "FAIL" and inv.get("scope") == "vanilla-chunks":
                # A chunk generated through the LOD pipeline is not
                # "missing" from the vanilla scope — it exists in the
                # candidate under lod:true and is covered by the
                # lod-chunks invariant. Only chunks absent everywhere,
                # or with stage/feature/structure failures, fail FULL.
                cand_map = cli._chunk_map(cand)
                lod_keys = {k for k, v in cand_map.items() if v.get("lod") is True}
                missing = comp.get("missing_chunks") or []
                missing_keys = {(m.get("dimension", "unknown"),
                                 (m.get("chunk") or [None, None])[0],
                                 (m.get("chunk") or [None, None])[1]) for m in missing}
                if missing_keys and missing_keys <= lod_keys and not comp.get("chunk_failures"):
                    comp = dict(comp, verdict="PASS",
                                detail=(f"policy FULL: {len(missing_keys)} chunk(s) generated "
                                        "via LOD (covered by the lod-chunks invariant), "
                                        "all other vanilla chunks complete"))
            # "not measured" is unmeasured, never a failure: a missing
            # scope must not fail a run, it must be reported as such.
            passed = None if comp["verdict"] == "not measured" else comp["verdict"] == "PASS"
            results.append({"invariant": kind, "passed": passed,
                            "detail": f"policy {policy}: {comp['detail']}",
                            "measurement_kind": comp["measurement_kind"],
                            "completeness": comp})
        elif kind in ("post_gc_slope_max", "gc_overhead_max",
                      "native_growth_max", "gl_orphans_max",
                      "lifecycle_release"):
            # M5 memory/GPU invariants — evaluated from the candidate
            # session alone (baseline is not needed for an absolute limit).
            mem = cli.memory_stats({"events": events})
            gpu = cli.gpu_stats({"events": events})
            if kind == "post_gc_slope_max":
                slope = mem["post_gc"].get("slope_mb_per_min")
                n = mem["post_gc"].get("samples") or 0
                limit = inv.get("limit_mb_per_min", 5.0)
                passed = None if slope is None or n < 2 else slope <= limit
                detail = (f"post-GC slope {slope} MB/min vs limit {limit} "
                          f"MB/min ({n} comparable samples)")
                mk = mem["post_gc"].get("measurement_kind")
            elif kind == "gc_overhead_max":
                ov = mem["gc"].get("overhead_pct")
                limit = inv.get("limit_pct", 5.0)
                passed = None if ov is None else ov <= limit
                detail = f"GC overhead {ov}% vs limit {limit}%"
                mk = mem["gc"].get("measurement_kind")
            elif kind == "native_growth_max":
                gr = mem["native"].get("growth_pct")
                limit = inv.get("limit_pct", 10.0)
                passed = None if gr is None else gr <= limit
                detail = f"native growth {gr}% vs limit {limit}%"
                mk = mem["native"].get("measurement_kind")
            elif kind == "gl_orphans_max":
                orphans = gpu["ledger"].get("orphan_count")
                limit = inv.get("max", 0)
                passed = None if gpu["ledger"].get("measurement_kind") == "not measured" else orphans <= limit
                detail = f"GL orphans {orphans} vs max {limit}"
                mk = gpu["ledger"].get("measurement_kind")
            else:  # lifecycle_release
                suspects = mem["leak_suspects"]
                cycles = mem["lifecycle"]
                max_suspects = inv.get("max_suspects", 0)
                if not cycles:
                    passed = None
                    detail = "not measured — no lifecycle (unload/reload) events in session"
                else:
                    passed = len(suspects) <= max_suspects
                    detail = (f"{len(cycles)} lifecycle events, "
                              f"{len(suspects)} leak suspects vs max {max_suspects}")
                mk = "measured" if cycles else "not measured"
            results.append({"invariant": kind, "passed": passed,
                            "detail": detail, "measurement_kind": mk})
        elif kind in ("incident_capture", "incident_confidence",
                      "startup_compare"):
            # M6 invariants — evaluated from the candidate session alone
            # (incident_*) or against the baseline (startup_compare).
            if kind == "incident_capture":
                # An incident run must produce a bundle-able incident:
                # graded confidence + T-minus context + watchdog or
                # session-end state. No incident at all is a FAIL here
                # (the capture itself failed), not "not measured".
                inc = cli.incident_stats({"events": events})
                missing = []
                for i in inc["incidents"]:
                    if i["confidence"] not in ("probable", "suspected",
                                               "inconclusive", "confirmed"):
                        missing.append(f"{i['incident_id']}: ungraded confidence")
                    if i["timeline_events"] < 1:
                        missing.append(f"{i['incident_id']}: no T-minus context")
                    if not i["watchdog_state"] and inc["session_end"] is None:
                        missing.append(f"{i['incident_id']}: no watchdog state "
                                       "and no session.end")
                if not inc["incidents"]:
                    passed, detail = False, "no incident captured in this run"
                elif missing:
                    passed, detail = False, "; ".join(missing)
                else:
                    passed = True
                    detail = (f"{len(inc['incidents'])} incidents with graded "
                              f"confidence, T-minus context and "
                              f"{'watchdog state' if any(i['watchdog_state'] for i in inc['incidents']) else 'session-end state'}")
                mk = "measured"
            elif kind == "incident_confidence":
                # Confidence never exceeds the evidence actually present:
                # complete evidence (crash report / thread dump, or a
                # full cause chain with a crash report) allows at most
                # "probable"; partial evidence (truncated, no heap dump,
                # no hs_err) at most "suspected"; no evidence only
                # "inconclusive". "confirmed" needs a reproduced
                # intervention, which a session file never is.
                inc = cli.incident_stats({"events": events})
                order = {"inconclusive": 0, "suspected": 1, "probable": 2,
                         "confirmed": 3}
                bad = []
                for i in inc["incidents"]:
                    ev = i["evidence"]
                    complete = bool(ev.get("crash_report") or ev.get("thread_dump"))
                    partial = bool(ev.get("truncated") or not complete)
                    allowed = 2 if complete else (1 if partial else 0)
                    if order.get(i["confidence"], 0) > allowed:
                        bad.append(f"{i['incident_id']}: confidence "
                                   f"{i['confidence']} exceeds evidence "
                                   f"(max {'probable' if allowed == 2 else 'suspected' if allowed == 1 else 'inconclusive'})")
                    if i["confidence"] == "confirmed":
                        bad.append(f"{i['incident_id']}: 'confirmed' needs a "
                                   "reproduced intervention, not a session file")
                if not inc["incidents"]:
                    passed, detail = None, "not measured — no incidents in session"
                elif bad:
                    passed, detail = False, "; ".join(bad)
                else:
                    passed = True
                    detail = (f"{len(inc['incidents'])} incidents: confidence "
                              "matches evidence level (crash probable, OOM suspected)")
                mk = "measured" if inc["incidents"] else "not measured"
            else:  # startup_compare
                if base is None:
                    passed, detail, mk = None, "not measured — comparison needs a baseline session", "not measured"
                else:
                    bs = cli.startup_stats(base)
                    cs = cli.startup_stats({"events": events})
                    if bs["measurement_kind"] == "not measured" or cs["measurement_kind"] == "not measured":
                        passed, detail, mk = None, "not measured — one session has no startup.phase events", "not measured"
                    else:
                        limit = inv.get("tolerance_pct", 5.0)
                        total_ok = (cs["total_ms"] is not None and bs["total_ms"] is not None
                                    and cs["total_ms"] <= bs["total_ms"] * (1 + limit / 100))
                        missing_ph = [p["phase"] for p in bs["phases"]
                                      if p["measurement_kind"] != "not measured"
                                      and not any(q["phase"] == p["phase"] for q in cs["phases"])]
                        if not total_ok:
                            passed = False
                            detail = (f"candidate total {cs['total_ms']} ms exceeds "
                                      f"baseline {bs['total_ms']} ms + {limit}%")
                        elif missing_ph:
                            passed = False
                            detail = f"phases missing in candidate: {', '.join(missing_ph)}"
                        else:
                            passed = True
                            detail = (f"candidate {cs['total_ms']} ms vs baseline "
                                      f"{bs['total_ms']} ms (limit +{limit}%); "
                                      f"{len(bs['phases'])} baseline phases all present or unobserved")
                        mk = "measured"
            results.append({"invariant": kind, "passed": passed,
                            "detail": detail, "measurement_kind": mk})
        else:
            results.append({"invariant": kind, "passed": None,
                            "detail": "unknown invariant kind — not evaluated",
                            "measurement_kind": "not measured"})
    return results


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="lab-runner",
                                 description="Run a benchmark scenario against baseline/candidate sessions.")
    ap.add_argument("--scenario", required=True)
    ap.add_argument("--baseline", required=True)
    ap.add_argument("--candidate", required=True)
    ap.add_argument("--out", default=None)
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)

    try:
        scenario = load_scenario(Path(args.scenario))
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    try:
        base = cli.load_session(Path(args.baseline))
        cand = cli.load_session(Path(args.candidate))
    except OSError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    if not base["events"] or not cand["events"]:
        print("error: baseline or candidate session has no events", file=sys.stderr)
        return 4

    tol = {**DEFAULT_TOLERANCES, **scenario.get("tolerances", {})}
    bs, cs = summarize(base), summarize(cand)

    def change(old, new):
        if old is None or new is None or old == 0:
            return None
        return round((new - old) / old * 100, 2)

    gates = []
    for metric, tol_key, direction in (
            ("frame_median_ms", "frametime_pct", "lower_is_better"),
            ("frame_p99_ms", "frametime_pct", "lower_is_better"),
            ("tick_median_ms", "mspt_pct", "lower_is_better"),
            ("heap_max_mb", "memory_pct", "lower_is_better")):
        ch = change(bs[metric], cs[metric])
        passed = None if ch is None else ch <= tol[tol_key]
        gates.append({"metric": metric, "baseline": bs[metric], "candidate": cs[metric],
                      "change_pct": ch, "tolerance_pct": tol[tol_key],
                      "passed": passed,
                      "measurement_kind": "measured" if ch is not None else "not measured"})
    # Throughput gate (higher is better): a candidate must not lose more
    # than throughput_pct of chunks/s. Throughput alone never passes a
    # run that fails the completeness invariant (see below).
    ch = change(bs["chunks_per_s"], cs["chunks_per_s"])
    gates.append({"metric": "chunks_per_s", "baseline": bs["chunks_per_s"],
                  "candidate": cs["chunks_per_s"], "change_pct": ch,
                  "tolerance_pct": tol["throughput_pct"],
                  "passed": None if ch is None else ch >= -tol["throughput_pct"],
                  "direction": "higher_is_better",
                  "measurement_kind": "measured" if ch is not None else "not measured"})
    # M5 absolute memory/GPU gates: a candidate that grows the post-GC
    # heap, GC overhead, native memory or GL orphans beyond the scenario
    # limits FAILS, whatever its frametime does. Limits are absolute
    # (not % change) — a leak is a leak even from a small baseline.
    for metric, limit_key, default in (
            ("post_gc_slope_mb_per_min", "post_gc_slope_mb_per_min", 5.0),
            ("gc_overhead_pct", "gc_overhead_pct", 5.0),
            ("native_growth_pct", "native_growth_pct", 10.0),
            ("gl_orphan_count", "gl_orphans_max", 0)):
        limit = tol.get(limit_key, default)
        val = cs[metric]
        gates.append({"metric": metric, "baseline": bs[metric],
                      "candidate": val, "change_pct": None,
                      "tolerance_pct": None, "limit": limit,
                      "passed": None if val is None else val <= limit,
                      "direction": "lower_is_better",
                      "measurement_kind": "measured" if val is not None else "not measured"})

    invariants = check_invariants(scenario, cand, base=base)
    inv_failed = [i for i in invariants if i.get("passed") is False]
    gate_failed = [g for g in gates if g.get("passed") is False]
    overall = "PASS" if not inv_failed and not gate_failed else "FAIL"
    if any(i.get("passed") is None for i in invariants):
        overall += " (with unmeasured invariants — see report)"

    report = {"command": "benchmark run", "scenario_id": scenario["scenario_id"],
              "scenario": scenario.get("description"),
              "seed": scenario["seed"], "warmup_s": scenario["warmup_s"],
              "duration_s": scenario["duration_s"],
              "repetitions": scenario["repetitions"],
              "tolerances_pct": tol,
              "baseline": bs, "candidate": cs, "gates": gates,
              "invariants": invariants, "overall": overall,
              "honesty": {"gpu": "not measured in headless session runs — "
                          "GPU/FPS claims require a real client on real hardware",
                          "sample_count": "1 session per side in this run; "
                          "repetitions in the manifest refer to in-game runs"}}
    if args.out:
        Path(args.out).write_text(json.dumps(report, indent=2), encoding="utf-8")
    if args.json or args.out:
        if not args.out:
            print(json.dumps(report, indent=2))
        else:
            print(f"benchmark report written to {args.out} — overall: {overall}")
    else:
        print(f"scenario {scenario['scenario_id']}: {scenario.get('description')}")
        for g in gates:
            tol_txt = (f"limit={g['limit']}" if g.get("limit") is not None
                       else f"tol={g['tolerance_pct']}%")
            print(f"  {g['metric']:>16}: baseline={g['baseline']} candidate={g['candidate']} "
                  f"change={g['change_pct']}% {tol_txt} "
                  f"-> {'PASS' if g['passed'] else ('FAIL' if g['passed'] is False else 'not measured')}")
        for i in invariants:
            print(f"  invariant {i['invariant']}: "
                  f"{'PASS' if i['passed'] else ('FAIL' if i['passed'] is False else 'not measured')} — {i['detail']}")
        print(f"overall: {overall}")
    return 0 if overall.startswith("PASS") else 3


if __name__ == "__main__":
    raise SystemExit(main())
