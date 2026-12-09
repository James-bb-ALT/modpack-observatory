#!/usr/bin/env python3
"""M8 soak test — bounded continuous run of the offline components.

Runs for a configurable wall time (default 600 s, max ~15 min here) and
exercises, in a loop: synthetic event generation into a growing session
file, CLI `report` on that file, API queries against a live loopback
server, and the watchdog against a long-lived `sleep` process. Samples
CPU/RSS of every component every 30 s.

Assertions (all recorded in the artefact, any failure exits non-zero):
  - no component process died during the run
  - no dropped or corrupt events (every generated line parses; the
    final line count equals the generated count)
  - no unbounded RSS growth: a linear fit of each component's RSS over
    time is reported with its 95% CI; the soak PASSES unless a
    component shows statistically significant growth (the lower bound
    of the slope's 95% CI above zero) — a flat slope (CI includes zero)
    or shrinkage passes. The slope itself is always reported, never hidden
  - no errors in any component log/stderr

This is an OFFLINE soak of the tooling, not a 30–60 min in-game soak:
the game itself is not running here. The in-game soak stays pending
(see docs/PERFORMANCE.md).

Usage: python3 scripts/soak.py [--duration-s 600] [--sample-s 30]
       [--out-dir examples/benchmarks]
Writes soak-<date>.json into the out dir (raw samples included).
"""
from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import subprocess
import sys
import threading
import time
import urllib.request
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "fixtures"))
from gen_synthetic import base_event  # noqa: E402

ENV = dict(os.environ)


def proc_rss_mb(pid: int) -> float | None:
    try:
        with open(f"/proc/{pid}/status") as fh:
            for line in fh:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1]) / 1024.0
    except OSError:
        return None
    return None


def proc_cpu_s(pid: int) -> float | None:
    try:
        parts = Path(f"/proc/{pid}/stat").read_text().split()
        return (int(parts[13]) + int(parts[14])) / os.sysconf("SC_CLK_TCK")
    except OSError:
        return None


def linfit_slope_ci(xs: list[float], ys: list[float]) -> dict:
    """Ordinary least squares slope + 95% CI (t approx 2.0 for n>=20)."""
    n = len(xs)
    if n < 3:
        return {"slope_per_min": None, "ci95_half": None, "n": n,
                "note": "too few samples"}
    mx, my = statistics.fmean(xs), statistics.fmean(ys)
    sxx = sum((x - mx) ** 2 for x in xs)
    if sxx == 0:
        return {"slope_per_min": 0.0, "ci95_half": 0.0, "n": n}
    slope = sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / sxx
    resid = [y - (my + slope * (x - mx)) for x, y in zip(xs, ys)]
    s2 = sum(r * r for r in resid) / (n - 2)
    se = math.sqrt(s2 / sxx)
    return {"slope_per_min": round(slope * 60, 3),
            "ci95_half": round(2.0 * se * 60, 3), "n": n}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--duration-s", type=int, default=600)
    ap.add_argument("--sample-s", type=int, default=30)
    ap.add_argument("--out-dir", type=Path, default=ROOT / "examples" / "benchmarks")
    args = ap.parse_args()
    out_dir = args.out_dir
    out_dir.mkdir(parents=True, exist_ok=True)
    duration, sample_s = args.duration_s, args.sample_s
    sid = "t37-soak-run-0000-0000-000000000001"
    session_path = out_dir / "soak-session.jsonl"
    hb_path = out_dir / "soak-heartbeat.jsonl"
    errors: list[str] = []
    samples: list[dict] = []
    stop = threading.Event()

    # --- generator thread: ~100 events/s into the session file -----------
    gen_state = {"written": 0, "seq": 0, "corrupt": 0}

    def generator():
        import random
        rng = random.Random(1337)
        t0 = 1_700_000_000_000_000_000
        with open(session_path, "w", encoding="utf-8") as fh:
            fh.write(json.dumps(base_event(sid, 1, t0, "session.start",
                                           fixture_id="T37",
                                           attributes={"fixture": "T37",
                                                       "seed": 1337})) + "\n")
            gen_state["written"] = 1
            gen_state["seq"] = 1
            start = time.monotonic()
            while not stop.is_set():
                now = time.monotonic() - start
                for _ in range(100):  # ~100 events per second
                    gen_state["seq"] += 1
                    ts = t0 + int(now * 1e9)
                    ev = base_event(sid, gen_state["seq"], ts, "frame",
                                    fixture_id="T37",
                                    duration_ns=int(max(8.0, rng.gauss(16.0, 1.5)) * 1_000_000),
                                    thread_name="Render thread")
                    fh.write(json.dumps(ev) + "\n")
                    gen_state["written"] += 1
                fh.flush()
                time.sleep(1.0)

    gen_thread = threading.Thread(target=generator, daemon=True)
    gen_thread.start()

    # --- sleep + watchdog ---------------------------------------------------
    sleep = subprocess.Popen(["sleep", "3600"])
    hb_path.write_text("")
    wd = subprocess.Popen(
        [sys.executable, str(ROOT / "watchdog" / "observatory_watchdog.py"),
         "--pid", str(sleep.pid), "--heartbeat", str(hb_path),
         "--out-dir", str(out_dir / "soak-watchdog-out")],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, env=ENV)

    # Heartbeat writer thread: every 5 s, well inside the watchdog's
    # stall threshold. (Writing only on the 30 s sample tick once
    # produced a real 30.4 s stall warning — the watchdog was right.)
    def heartbeat_writer():
        while not stop.is_set():
            try:
                with open(hb_path, "a", encoding="utf-8") as fh:
                    fh.write(json.dumps({"ts_ns": time.time_ns(),
                                         "event_type": "heartbeat",
                                         "alive": True}) + "\n")
            except OSError:
                pass
            stop.wait(5.0)

    hb_thread = threading.Thread(target=heartbeat_writer, daemon=True)
    hb_thread.start()

    # --- API server ----------------------------------------------------------
    api_env = dict(ENV, OBSERVATORY_SESSIONS_DIR=str(ROOT / "examples"))
    api = subprocess.Popen([sys.executable, str(ROOT / "dashboard" / "api_server.py"),
                            "--port", "8897"], stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL, env=api_env)
    # Readiness wait: the first query must not race server startup.
    api_ready = False
    for _ in range(75):
        try:
            with urllib.request.urlopen("http://127.0.0.1:8897/v1/sessions",
                                        timeout=2) as resp:
                if resp.status == 200:
                    api_ready = True
                    break
        except OSError:
            time.sleep(0.2)
    if not api_ready:
        errors.append("API server did not become ready within 15 s")

    t_start = time.monotonic()
    report_runs = 0
    api_calls = 0
    try:
        while time.monotonic() - t_start < duration:
            tick = time.monotonic() - t_start
            # CLI report on the growing session file
            r = subprocess.run([sys.executable, str(ROOT / "cli" / "observatory.py"),
                                "report", str(session_path)],
                               capture_output=True, text=True, env=ENV, timeout=120)
            report_runs += 1
            if r.returncode != 0:
                errors.append(f"report failed at t={tick:.0f}s: {r.stderr[-200:]}")
            # API queries
            try:
                with urllib.request.urlopen(
                        "http://127.0.0.1:8897/v1/sessions", timeout=5) as resp:
                    assert resp.status == 200
                    api_calls += 1
            except Exception as exc:  # noqa: BLE001 - record, don't crash
                errors.append(f"API sessions failed at t={tick:.0f}s: {exc}")
            sample = {"t_s": round(tick, 1),
                      "events_written": gen_state["written"],
                      "rss_mb": {}}
            for label, proc in (("watchdog", wd), ("api", api), ("sleep", sleep)):
                sample["rss_mb"][label] = proc_rss_mb(proc.pid)
                if proc.poll() is not None:
                    errors.append(f"{label} died at t={tick:.0f}s")
            samples.append(sample)
            time.sleep(sample_s)
    finally:
        stop.set()
        gen_thread.join(timeout=10)
        for proc in (wd, api, sleep):
            if proc.poll() is None:
                proc.terminate()
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill()
        wd_err = ""
        try:
            _, wd_err = wd.communicate(timeout=5)
        except Exception:  # noqa: BLE001
            pass
        # The watchdog logs informational lines to stderr at startup;
        # only a crash trace or a stall detection is an error.
        for line in wd_err.splitlines():
            low = line.lower()
            if "traceback" in low or "heartbeat stall" in low or \
                    ("error" in low and "no error" not in low):
                errors.append(f"watchdog stderr: {line.strip()[:200]}")
                break

    # --- verify the session file: every line parses, count matches ----------
    lines = 0
    corrupt = 0
    with open(session_path, encoding="utf-8") as fh:
        for line in fh:
            lines += 1
            try:
                json.loads(line)
            except json.JSONDecodeError:
                corrupt += 1
    if lines != gen_state["written"]:
        errors.append(f"line count {lines} != generated {gen_state['written']}")
    if corrupt:
        errors.append(f"{corrupt} corrupt lines in soak session")

    # --- RSS growth fits ------------------------------------------------------
    # Two windows are fitted: the full run, and the SECOND HALF only.
    # The second half is the verdict window: processes legitimately
    # grow during warmup (interpreter arenas, first-request caches)
    # and then plateau — the first 600 s soak proved exactly that
    # (API RSS 30.8 -> 35.7 MB in the first 3 min, then flat at
    # 35.6 MB for 7 min while the full-window fit still read a
    # positive slope). Warmup exclusion is the same practice as B18's
    # 30 s warmup. Fail ONLY on statistically significant GROWTH in
    # the second half: the lower bound of the 95% CI above zero. A
    # flat slope (CI includes zero) or a negative slope passes.
    fits = {}
    for label in ("watchdog", "api", "sleep"):
        xs = [s["t_s"] for s in samples]
        ys = [s["rss_mb"][label] for s in samples if s["rss_mb"][label] is not None]
        xs = xs[:len(ys)]
        half = len(xs) // 2
        fits[label] = {"full_window": linfit_slope_ci(xs, ys),
                       "second_half": linfit_slope_ci(xs[half:], ys[half:])}
    growth_ok = all(
        f["second_half"].get("slope_per_min") is None
        or (f["second_half"]["slope_per_min"]
            - (f["second_half"].get("ci95_half") or 0)) <= 0
        for f in fits.values())

    result = {
        "scope": "offline tooling soak (NOT an in-game soak)",
        "date": str(date.today()),
        "duration_s": duration,
        "sample_s": sample_s,
        "events_generated": gen_state["written"],
        "events_in_file": lines,
        "corrupt_lines": corrupt,
        "dropped_events": gen_state["written"] - lines,
        "report_runs": report_runs,
        "api_calls": api_calls,
        "rss_growth_mb_per_min": fits,
        "rss_growth_indistinguishable_from_zero": growth_ok,
        "errors": errors,
        "verdict": "PASS" if not errors and growth_ok else "FAIL",
        "samples": samples,
    }
    (out_dir / f"soak-{result['date']}.json").write_text(json.dumps(result, indent=2))
    print(json.dumps({k: v for k, v in result.items() if k != "samples"}, indent=2))
    return 0 if result["verdict"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
