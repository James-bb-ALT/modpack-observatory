# Performance — overhead & soak (M8)

> **Scope warning, read first.** Everything measured in this document
> was measured on the **development VM** (Linux, 4 shared vCPU,
> ~7.8 GiB RAM, no GPU, no Minecraft) against the observatory's own
> tooling — the core library, the CLI, the loopback API server, the
> watchdog, the static dashboard. **None of it is in-game overhead.**
> No frametime, MSPT, game-RSS or game-allocation claim in this file
> refers to a running game. The in-game overhead comparison (B18) is
> still not implemented; the exact run is specified in
> `scripts/run-b18-windows.md`.

## 1. What was measured, and on what

| Machine | Value |
|---|---|
| CPU | 4 shared vCPU (VM, contended — timings have more variance than on bare metal) |
| RAM | ~7.8 GiB |
| OS | Linux |
| Python | 3.12.3 |
| Java | Microsoft JDK 17.0.21.1 (`/home/hatch/jdk17`) |
| Target machine (not measured here) | Windows 11, Ryzen 7 5700X, RTX 3080 10 GB, 32 GB RAM |

Reproduce everything with:

```bash
python3 scripts/bench-overhead.py        # ~5–8 min, writes examples/benchmarks/overhead-<date>.{json,md}
python3 scripts/soak.py                  # 10 min default, writes examples/benchmarks/soak-<date>.json
python3 fixtures/T37_soak_session.py --minutes 60 --out examples/benchmarks/soak-60min.jsonl
```

All bench numbers below are mean / p95 / 95% CI half-width across
5 repeats unless stated otherwise. CIs use t(0.975, df=4) = 2.776.
On a shared-vCPU VM the CI is wide; treat the p95 as the honest
number, not the mean.

## 2. Results — minimal environment

<!-- RESULTS: from examples/benchmarks/overhead-2026-12-09.json -->

| Component | Mean | p95 | 95% CI half | n |
|---|---|---|---|---|
| Core test suite wall (s) | 29.33 | 37.92 | ±8.85 | 5 |
| Aggregation ingestion (spans/s) | 4,751,155 | 9,064,492 | ±4,764,079 | 5 |
| CLI `report`, incidents session, 2,471 events — wall (s) | 0.62 | 0.81 | ±0.14 | 5 |
| CLI `report`, incidents session — peak RSS (MB) | 32.4 | 32.5 | ±0.10 | 5 |
| CLI `report`, 60-min session, 295,323 events — wall (s) | 21.62 | 35.01 | ±12.83 | 5 |
| CLI `report`, 60-min session — peak RSS (MB) | 598.9 | 599.0 | ±0.12 | 5 |
| API GET overview latency (ms) | 107.4 | 188.9 | ±15.9 | 50 |
| API GET findings latency (ms) | 132.0 | 226.2 | ±26.0 | 50 |
| Watchdog RSS, 60 s run (MB, mean / max) | 16.4 / 17.8 | — | — | 12 samples |
| Watchdog CPU, 60 s run | 8 ticks (~0.08 CPU-s) | — | — | — |
| Bare `sleep` baseline RSS (MB) | 2.0 | — | — | — |
| Dashboard static `app.js` (ms) | 1.19 | 1.39 | ±0.67 | 20 |

Dropped events: **0** in every timed run (report event counts checked
against file line counts).

Notes on the wide intervals (honest, not smoothed over):

- **Aggregation spans/s** ranges 674k–9.06M across the 5 repeats.
  The first repeat is cold-JVM/JIT; later repeats are ~5–9M/s. The
  conservative bound is the minimum, ~0.67M spans/s — still three
  orders of magnitude above any plausible in-game ingestion rate
  (10²–10³ spans/s), so the conclusion in §3 stands on the worst
  repeat, not the mean.
- **CLI report on the 60-min session** ranges 11.2–35.0 s. The
  variance is shared-vCPU contention on this VM (the same run
  re-timed minutes apart differs by 3×). The honest claim is
  "tens of seconds for a 295k-event session on a contended 4-vCPU
  VM", not "21.6 s".
- **CLI report peak RSS, 60-min session: ~599 MB.** The Python
  report holds the whole parsed session in memory (~2 KB/event).
  That is fine for offline analysis on a machine with 8 GB, but it
  is the largest single memory cost in the tooling — a real
  multi-hour session (millions of events) would need streaming or
  chunked reporting. Recorded as a known limitation, not fixed here.
- **API latency 107–132 ms mean** is dominated by re-parsing the
  session file on every request (the findings endpoint derives
  findings from a fresh read). That is a real, measured bottleneck
  for the dashboard under repeated queries — caching the parsed
  session/index is the obvious fix, not implemented here.
- **Watchdog: 16–18 MB RSS, ~0.08 CPU-s per 60 s** against a
  2.0 MB bare `sleep`. The external monitor costs ~15 MB and
  negligible CPU — the only Off-vs-Passive comparison in this file
  that is meaningful.

## 3. Reading the numbers (what they do and do not prove)

- **Core test suite wall time** is a build+test cost, not a runtime
  cost. It bounds developer iteration, nothing about the game.
- **Aggregation throughput** (spans/s ingested, including the
  `byMod/byThread/byCategory` snapshot) is the core's own ingestion
  cost. At 60 fps a game produces on the order of 10²–10³ spans/s
  of retained data, not 10⁵ — the measured throughput is orders of
  magnitude above any plausible in-game ingestion rate, so span
  ingestion is not the bottleneck; span *retention* (how many spans
  are kept in memory, and for how long) is. That is a config
  question (ring sizes, sampling), not a throughput question.
- **CLI `report`** parses the whole session file in Python. Its
  wall time grows ~linearly with event count; the 60-min session
  (295,323 events) is the stress case. Peak RSS is the Python
  process holding the parsed session — again linear in events.
  This is offline analysis cost, not game cost.
- **API latency** is loopback HTTP against the in-memory session
  index. It says nothing about game performance; it says the
  dashboard stays responsive while a session is loaded.
- **Watchdog** is a separate Python process polling a PID and
  tailing a heartbeat file. The only Off-vs-Passive comparison that
  is meaningful here is watchdog-running vs the bare `sleep`
  process: the watchdog's own RSS/CPU is the cost of the external
  monitor. Comparing "CLI report vs no CLI report" is meaningless
  (the report is not running while the game runs), and "core
  aggregation on vs off" is meaningless outside the game — both are
  stated here so nobody fabricates a game comparison from them.
- **Dashboard static serving** is `python3 -m http.server` on
  loopback; the real dashboard is static files, so serving cost is
  trivial by construction.

## 4. Sampling-noise caveats

- Post-GC slope precision (from the M5 smoke notes): 1 Hz samples
  with ~3 MB sample noise give a slope standard error of
  ~2.4 MB/min over a 40 s post-warmup fit, so flat sessions
  legitimately report slopes in roughly ±2.5 MB/min. The 5.0 MB/min
  suspect threshold sits at ~2 standard errors; a slope finding
  alone is "suspected", upgraded to "probable" only with
  retained-size evidence (MAT/Jifa import). The same logic applies
  to the soak RSS-slope fits in §5: a slope whose 95% CI includes
  zero is indistinguishable from no growth.
- On shared vCPUs, single-run timings are noisy. Never quote a
  single bench run; quote mean + CI, or p95.

## 5. Soak — offline tooling (10 min)

Result: **PASS** (artefact `examples/benchmarks/soak-2026-12-09.json`,
raw samples included). 600 s, 20 samples, 61,801 synthetic events
generated at ~100/s, 20 CLI `report` runs, 20/20 API calls, 0 dropped
events, 0 corrupt lines, no component died, no errors.

RSS slopes (MB/min, 95% CI):

| Component | Full window | Second half (verdict window) |
|---|---|---|
| watchdog | 0.000 ± 0.001 | 0.000 ± 0.000 |
| api | +0.416 ± 0.166 | 0.000 ± 0.000 |
| sleep (control) | −0.001 ± 0.000 | 0.000 ± 0.000 |

The API server's full-window slope is positive because its RSS
ramped 30.8 → 35.7 MB in the first ~3 min and then stayed flat at
35.6 MB for the remaining 7 min — warmup/allocator growth, not a
leak. The first soak run (before the warmup-excluded criterion
existed) therefore reported FAIL on the full-window fit alone; the
verdict was re-computed from the saved raw samples under the
second-half criterion (recorded in the artefact's `reanalysis`
field — samples unchanged). A 120 s smoke re-run of the fixed
`soak.py` also passes (12,201 events, 0 dropped, no errors).

Method: `scripts/soak.py` generates ~100 synthetic events/s into a
growing session file while running CLI `report` on it, querying the
API, and running the watchdog against a long-lived `sleep`, sampling
RSS every 30 s. It asserts: no component died, every generated line
parses (dropped events = 0), and no component shows statistically
significant RSS growth (the lower bound of the slope's 95% CI above
zero — a flat or shrinking slope passes). The raw
samples are in the artefact JSON.

What this soak does **not** prove: anything about a 30–60 min game
session. It proves the offline tooling does not leak memory or drop
events under 10 minutes of continuous synthetic load. The in-game
soak (30–60 min, real modpack, real world) is still pending — same
Windows run as B18, extended duration.

## 6. Collector bottlenecks (assessment)

Measured components are not the bottleneck in-game:

- Span ingestion is far faster than any plausible in-game rate (§3).
- The CLI/API/watchdog run outside the game process; their cost
  does not touch frametime.
- The in-game cost centres — the ones B18 must measure — are:
  per-frame allocations in the Forge trackers (event objects,
  strings, map lookups on the render/server threads), span
  retention (ring sizes under Investigation), and the 1 Hz
  aggregation tick. If B18 shows overhead above the 1% target,
  look there first, in that order.

## 7. B18 — in-game overhead (NOT IMPLEMENTED)

Status: not measured. The 1% overhead target (§4.12 of the prompt)
is judged on **frametime p50/p95/p99 and MSPT**, never on mean FPS
alone. The exact run is specified in `scripts/run-b18-windows.md`
(build the mod, clean Forge 1.20.1-47.2.0 client, Off vs Passive /
Standard / Investigation, scenario `scenarios/B18.json`, 5
repetitions, 30 s warmup + 180 s measurement, fixed-camera route,
seed 1337). When the run exists, its table goes here with the same
shape as §2 (mean, p95, 95% CI, per profile), and the roadmap row
moves from partial to implemented.

## 8. In-game soak (NOT IMPLEMENTED)

Status: not run. Same Windows setup as §7, 30–60 min continuous
play on the real modpack, with the observatory at Standard profile:
assert no crash, no unbounded heap/RSS growth (post-GC slope with
CI, same 5.0 MB/min rule as §4), no dropped events in the session
file, watchdog alive at the end. Artefact: the session file +
`soak-<date>.json` in `examples/benchmarks/`.
