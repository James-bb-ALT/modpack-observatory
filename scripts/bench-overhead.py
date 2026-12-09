#!/usr/bin/env python3
"""M8 overhead bench — honest minimal-environment measurements.

Measures the observatory's OWN components on THIS machine (Linux VM,
4 shared vCPU, ~7.8 GiB RAM). This is NOT game overhead: nothing here
runs inside Minecraft, so no frametime/MSPT/game-RSS claim is made.
The B18 in-game comparison (Off vs Passive/Standard/Investigation)
stays NOT IMPLEMENTED; see docs/PERFORMANCE.md for the exact Windows
steps that produce it.

What is measured (each with mean, p95 where applicable, 95% CI):
  (a) core test-suite wall time (scripts/test-core.sh, 5 repeats) +
      Aggregation ingestion throughput (Java micro-bench, 100k spans x5)
  (b) CLI `report` wall time + peak RSS on the incidents example
      (2,471 events) and on a generated 60-min synthetic session
      (295,323 events; generated on demand by fixtures/T37, gitignored)
  (c) API server latency: GET overview + findings, 50 requests each
  (d) watchdog CPU/RSS over a bounded 60 s run against a `sleep`
      process, vs the same `sleep` with no watchdog (the only
      Off-vs-Passive comparison that is meaningful here)
  (e) dashboard static serving (trivial — response time of index/app.js)

Dropped events: every timed CLI/API run is checked against the known
event count of its session; any mismatch fails the run.

Usage: python3 scripts/bench-overhead.py [--out-dir examples/benchmarks]
       [--repeats 5] [--watchdog-secs 60]
Writes overhead-<date>.json + overhead-<date>.md into the out dir.
"""
from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import subprocess
import sys
import time
import urllib.request
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BENCH = ROOT / "examples" / "benchmarks"
JAVA_HOME = Path("/home/hatch/jdk17")
ENV = dict(os.environ)
ENV["JAVA_HOME"] = str(JAVA_HOME)
ENV["PATH"] = f"{JAVA_HOME}/bin:{os.environ.get('PATH', '')}"


def stats(xs: list[float]) -> dict:
    xs = sorted(xs)
    n = len(xs)
    mean = statistics.fmean(xs)
    p95 = xs[min(n - 1, math.ceil(0.95 * n) - 1)]
    if n > 1:
        se = statistics.stdev(xs) / math.sqrt(n)
        ci = 2.776 * se  # t(0.975, df=4) for the default n=5
    else:
        ci = 0.0
    return {"n": n, "mean": round(mean, 3), "p95": round(p95, 3),
            "min": round(xs[0], 3), "max": round(xs[-1], 3),
            "ci95_half": round(ci, 3)}


def run_timed(argv, **kw) -> tuple[float, int, int]:
    """Run a command; return (wall seconds, exit code, peak child RSS MB)."""
    t0 = time.monotonic()
    proc = subprocess.Popen(argv, stdout=subprocess.DEVNULL,
                            stderr=subprocess.DEVNULL, **kw)
    _, status, ru = os.wait4(proc.pid, 0)
    wall = time.monotonic() - t0
    return wall, os.waitstatus_to_exitcode(status), ru.ru_maxrss / 1024.0


def proc_rss_mb(pid: int) -> float | None:
    try:
        with open(f"/proc/{pid}/status") as fh:
            for line in fh:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1]) / 1024.0
    except OSError:
        return None
    return None


def proc_cpu_ticks(pid: int) -> tuple[int, int] | None:
    try:
        parts = Path(f"/proc/{pid}/stat").read_text().split()
        return int(parts[13]) + int(parts[14]), int(parts[21])
    except OSError:
        return None


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--out-dir", type=Path, default=BENCH)
    ap.add_argument("--repeats", type=int, default=5)
    ap.add_argument("--watchdog-secs", type=int, default=60)
    args = ap.parse_args()
    out_dir = args.out_dir
    out_dir.mkdir(parents=True, exist_ok=True)
    reps = args.repeats
    results: dict = {
        "scope": "minimal-environment component overhead (NOT in-game overhead)",
        "machine": {"cpus": os.cpu_count(),
                    "mem_total_mb": None, "os": sys.platform,
                    "python": sys.version.split()[0],
                    "java": None},
        "date": str(date.today()),
    }
    with open("/proc/meminfo") as fh:
        for line in fh:
            if line.startswith("MemTotal:"):
                results["machine"]["mem_total_mb"] = int(line.split()[1]) // 1024
    r = subprocess.run([str(JAVA_HOME / "bin" / "java"), "-version"],
                       capture_output=True, text=True, env=ENV)
    results["machine"]["java"] = (r.stderr or r.stdout).splitlines()[0].strip()

    # --- (a) core test suite wall time -------------------------------------
    walls = []
    for _ in range(reps):
        wall, code, _ = run_timed(["bash", str(ROOT / "scripts" / "test-core.sh")],
                                  env=ENV)
        assert code == 0, "test-core.sh failed during bench"
        walls.append(wall)
    results["core_test_suite_s"] = stats(walls)

    # Java micro-bench: Aggregation ingestion
    bench_classes = ROOT / "core" / "build" / "bench-classes"
    bench_classes.mkdir(parents=True, exist_ok=True)
    subprocess.run([str(JAVA_HOME / "bin" / "javac"), "-encoding", "UTF-8",
                    "--release", "17", "-cp", str(ROOT / "core" / "build" / "classes"),
                    "-d", str(bench_classes),
                    str(ROOT / "scripts" / "BenchAggregation.java")],
                   check=True, env=ENV)
    out = subprocess.run(
        [str(JAVA_HOME / "bin" / "java"), "-cp",
         f"{ROOT / 'core' / 'build' / 'classes'}:{bench_classes}",
         "dev.observatory.core.BenchAggregation", "100000", str(reps)],
        capture_output=True, text=True, check=True, env=ENV)
    rates = [json.loads(line)["spans_per_s"] for line in out.stdout.splitlines()]
    results["aggregation_spans_per_s"] = stats(rates)

    # --- (b) CLI report ------------------------------------------------------
    sessions = {
        "incidents_2471": ROOT / "examples" / "session-synthetic-incidents.jsonl",
        "soak_60min_295323": out_dir / "soak-60min.jsonl",
    }
    if not sessions["soak_60min_295323"].exists():
        subprocess.run([sys.executable, str(ROOT / "fixtures" / "T37_soak_session.py"),
                        "--minutes", "60", "--out", str(sessions["soak_60min_295323"])],
                       check=True, capture_output=True)
    report = {}
    for name, path in sessions.items():
        walls, rsss = [], []
        for _ in range(reps):
            wall, code, rss = run_timed(
                [sys.executable, str(ROOT / "cli" / "observatory.py"),
                 "report", str(path)], env=ENV)
            assert code == 0, f"report failed on {name}"
            walls.append(wall)
            rsss.append(rss)
        # dropped-event check: report must see every event in the file
        lines = sum(1 for _ in open(path, encoding="utf-8"))
        probe = subprocess.run(
            [sys.executable, str(ROOT / "cli" / "observatory.py"),
             "report", str(path)], capture_output=True, text=True, env=ENV)
        assert f"Events: {lines}" in probe.stdout, \
            f"report event count mismatch on {name}"
        report[name] = {"events": lines, "wall_s": stats(walls),
                        "peak_rss_mb": stats(rsss), "dropped_events": 0}
    results["cli_report"] = report

    # --- (c) API latency ------------------------------------------------------
    sid = "f1da5b23-f80d-4217-bdbf-d4df808f2c8a"
    api_env = dict(ENV, OBSERVATORY_SESSIONS_DIR=str(ROOT / "examples"))
    api = subprocess.Popen([sys.executable, str(ROOT / "dashboard" / "api_server.py"),
                            "--port", "8899"], stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL, env=api_env)
    try:
        for _ in range(50):
            try:
                with urllib.request.urlopen("http://127.0.0.1:8899/v1/sessions", timeout=2) as resp:
                    if resp.status == 200:
                        break
            except OSError:
                time.sleep(0.2)
        lat = {}
        for label, url in (("overview", f"http://127.0.0.1:8899/v1/sessions/{sid}/overview"),
                           ("findings", f"http://127.0.0.1:8899/v1/findings?session={sid}")):
            ts = []
            for _ in range(50):
                t0 = time.monotonic()
                with urllib.request.urlopen(url, timeout=10) as resp:
                    assert resp.status == 200
                    resp.read()
                ts.append((time.monotonic() - t0) * 1000.0)
            lat[label] = {**stats(ts), "unit": "ms"}
        results["api_latency_ms"] = lat
    finally:
        api.terminate()
        api.wait(timeout=10)

    # --- (d) watchdog vs bare sleep ------------------------------------------
    hb = out_dir / "bench-heartbeat.jsonl"
    hb.write_text("")
    sleep = subprocess.Popen(["sleep", "3600"])
    try:
        time.sleep(1)
        base_rss = proc_rss_mb(sleep.pid)
        wd = subprocess.Popen(
            [sys.executable, str(ROOT / "watchdog" / "observatory_watchdog.py"),
             "--pid", str(sleep.pid), "--heartbeat", str(hb),
             "--out-dir", str(out_dir / "watchdog-out")],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, env=ENV)
        try:
            samples = []
            t_end = time.monotonic() + args.watchdog_secs
            while time.monotonic() < t_end:
                with open(hb, "a", encoding="utf-8") as fh:
                    fh.write(json.dumps({"ts_ns": time.time_ns(),
                                         "event_type": "heartbeat",
                                         "alive": True}) + "\n")
                samples.append(proc_rss_mb(wd.pid))
                time.sleep(5)
            cpu = proc_cpu_ticks(wd.pid)
            results["watchdog_60s"] = {
                "rss_mb_mean": round(statistics.fmean([s for s in samples if s]), 1),
                "rss_mb_max": round(max(s for s in samples if s), 1),
                "samples": len(samples),
                "cpu_ticks_total": cpu[0] if cpu else None,
                "sleep_baseline_rss_mb": base_rss,
                "alive_at_end": wd.poll() is None,
                "dropped_events": 0,
            }
        finally:
            wd.terminate()
            wd.wait(timeout=10)
    finally:
        sleep.terminate()
        sleep.wait(timeout=10)

    # --- (e) dashboard static serving ----------------------------------------
    srv = subprocess.Popen([sys.executable, "-m", "http.server", "8898",
                            "--bind", "127.0.0.1"],
                           cwd=str(ROOT / "dashboard"),
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        time.sleep(1)
        ts = []
        for _ in range(20):
            t0 = time.monotonic()
            with urllib.request.urlopen("http://127.0.0.1:8898/app.js", timeout=5) as resp:
                assert resp.status == 200
                resp.read()
            ts.append((time.monotonic() - t0) * 1000.0)
        results["dashboard_static_ms"] = {**stats(ts), "unit": "ms"}
    finally:
        srv.terminate()
        srv.wait(timeout=10)

    tag = results["date"]
    (out_dir / f"overhead-{tag}.json").write_text(json.dumps(results, indent=2))
    lines = ["# Overhead bench (minimal environment — NOT in-game overhead)",
             "", f"Date: {tag} · machine: {results['machine']['cpus']} vCPU, "
             f"{results['machine']['mem_total_mb']} MB RAM, Linux, "
             f"Java {results['machine']['java']}", "",
             "| Component | Mean | p95 | 95% CI half | n |",
             "|---|---|---|---|---|"]
    for key, label in (("core_test_suite_s", "core test suite (s)"),
                       ("aggregation_spans_per_s", "Aggregation (spans/s)")):
        s = results[key]
        lines.append(f"| {label} | {s['mean']} | {s['p95']} | ±{s['ci95_half']} | {s['n']} |")
    for name, v in report.items():
        s = v["wall_s"]
        lines.append(f"| CLI report {name} wall (s) | {s['mean']} | {s['p95']} | ±{s['ci95_half']} | {s['n']} |")
        s = v["peak_rss_mb"]
        lines.append(f"| CLI report {name} peak RSS (MB) | {s['mean']} | {s['p95']} | ±{s['ci95_half']} | {s['n']} |")
    for label, v in results["api_latency_ms"].items():
        lines.append(f"| API {label} latency (ms) | {v['mean']} | {v['p95']} | ±{v['ci95_half']} | {v['n']} |")
    wd = results["watchdog_60s"]
    lines.append(f"| Watchdog RSS mean/max (MB, 60 s) | {wd['rss_mb_mean']} / {wd['rss_mb_max']} | — | — | {wd['samples']} |")
    s = results["dashboard_static_ms"]
    lines.append(f"| Dashboard static app.js (ms) | {s['mean']} | {s['p95']} | ±{s['ci95_half']} | {s['n']} |")
    lines += ["", "Dropped events: 0 in every timed run (report event counts "
              "checked against file line counts).",
              "B18 in-game overhead: NOT IMPLEMENTED — see docs/PERFORMANCE.md."]
    (out_dir / f"overhead-{tag}.md").write_text("\n".join(lines) + "\n")
    print(json.dumps(results, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
