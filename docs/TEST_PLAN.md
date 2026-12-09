# Test plan — Modpack Observatory

Evidence matrix for the prompt's §8. This document records **what was
actually run, where, and what counts as PASS** — a SKIP is never a PASS,
and synthetic evidence is never confused with real-modpack findings.
All synthetic data is labelled `synthetic: true` and lives in
`fixtures/` / `examples/` only.

Environment used for everything marked "verified here": this Linux VM
(4 shared vCPU, ~7.8 GiB RAM, Python 3.12.3, Node v24.22.1, Microsoft
JDK 17.0.21.1 at `/home/hatch/jdk17`). **No GPU, no Minecraft, no Forge
instance, no real modpack exists on this VM** — anything needing the
game is marked "pending real game" and is not claimed as tested.

## How to run the suites

```sh
# Core Java (stdlib only, no Gradle needed)
bash scripts/test-core.sh        # CoreTests 143 + WorldgenTests 85 + MemoryTests 160 + M6Tests 133
bash scripts/build-core.sh       # builds observatory-core-0.1.0.jar

# Forge pure-Java parts (against verified-symbol stubs + real LWJGL 3.3.1;
# NOT a real Forge compile — see forge/BUILD_LOG.md)
javac -encoding UTF-8 -cp <junit-console-standalone-1.10.1.jar>:<lwjgl jars> \
  -d /tmp/forge-classes $(find forge/compile-stubs -name "*.java") \
  $(find forge/src/main/java forge/src/test/java -name "*.java")
java -jar <junit-console-standalone-1.10.1.jar> --class-path /tmp/forge-classes \
  --scan-class-path                 # 83 tests

# CLI / lab / dashboard (stdlib only)
python3 -m py_compile cli/observatory.py lab/runner.py lab/bisect.py \
  dashboard/api_server.py watchdog/observatory_watchdog.py
node --check dashboard/app.js
node scripts/e2e-dom-harness.js   # 110 checks (see §E2E)
node scripts/m6-dashboard-harness.js

# One fixture, then the CLI report on it
python3 fixtures/T01_render_delay.py
python3 cli/observatory.py report fixtures/out-t01.jsonl
```

## Evidence matrix — fixtures T01–T32

| ID | Proves | Detector / rule | Expected detection | Negative control | How to run | Status |
|---|---|---|---|---|---|---|
| T01 | 80 ms render delay is a frame outlier, sleep ≠ CPU busy | FRAME_SPIKE | `FRAME_SPIKE` ~80 ms on Render thread | Baseline session: no `FRAME_SPIKE` | `fixtures/T01_render_delay.py` + `report` | verified here (synthetic) |
| T02 | Wall time ≠ CPU time | frame cpu_ms | Busy frame CPU ≈ wall; sleep frame CPU ≈ 1.5 ms | — | `fixtures/T02_cpu_busy_vs_sleep.py` (2 files) | verified here (synthetic) |
| T03 | Slow server tick is a tick outlier, not a frame spike | TICK_SLOW | Tick outlier with tick ID/stage | No `FRAME_SPIKE` from the tick | `fixtures/T03_slow_tick.py` | verified here (synthetic) |
| T04 | Worker lock held, waiter blocked | LOCK_CONTENTION | Waiter/owner links + wait duration | Idle executor not flagged | **No fixture file.** Covered partially by core M6Tests lock-contention pos/neg tests | not implemented as fixture; rule tested in core |
| T05 | Controlled two-thread deadlock | DEADLOCK | Watchdog report + wait-cycle graph | Only an isolated test process | **No fixture file.** Deadlock detection itself is covered by T25 + core M6Tests | not implemented as fixture; detection tested via T25 |
| T06 | Bounded allocation burst is churn, not a leak | ALLOCATION_CHURN, HEAP_RETENTION | `ALLOCATION_CHURN`; **no** `HEAP_RETENTION` | Post-burst heap plateau | `fixtures/T06_alloc_burst.py` | verified here (synthetic) |
| T07 | Retained world/chunk sentinel leaks | HEAP_RETENTION | Leak suspect `sentinel-retained-1`, probable | Released sentinel: `released=true`, no suspect | `fixtures/T07_retained_sentinel.py` | verified here (synthetic) |
| T08 | Bounded cache plateaus after warmup | post-GC slope | **No** `HEAP_RETENTION` in either file | A genuine leak shows slope > 5 MB/min after warmup | `fixtures/T08_bounded_cache.py` (2 files) | verified here (synthetic) |
| T09 | Direct buffer allocate/release returns to baseline | NATIVE_GROWTH | Native rises ~400 MB then returns — **no** finding | A buffer leak would stay elevated | `fixtures/T09_direct_buffer.py` | verified here (synthetic) |
| T10 | GL create/delete + 3 intentionally retained | GL_RESOURCE_LEAK | 3 × `GL_RESOURCE_LEAK`; deleted NOT flagged | GPU duration **not measured** here (ledger only) | `fixtures/T10_gl_ledger.py` | verified here (synthetic) |
| T11 | Delayed non-blocking GPU timer queries | GPU_BOTTLENECK | GPU p95 ≈ 22 ms > CPU submit p95 → probable | No `gpu.query` events ⇒ GPU "not measured" (T01) | `fixtures/T11_gpu_queries.py` | verified here (synthetic) |
| T12 | Slow worldgen feature attribution | WORLDGEN_HOT | Phase FEATURES + feature `fixture:slow_tree`, 120 ms | Other stages unchanged | `fixtures/T12_slow_worldgen_feature.py` | verified here (synthetic) |
| T13 | Executed duplicate task vs coalesced/cancelled | DUPLICATE_WORLDGEN | Same (dimension, chunk, stage) executed twice | Coalesced/cancelled not flagged | `fixtures/T13_duplicate_task.py` | verified here (synthetic) |
| T14 | Skipped generation stage fails completeness | CompletenessVerifier | `worldgen --baseline` → FAIL (12 chunks); B05/B11 `worldgen_complete` FAILs even if chunks/s rise | LOD control (`out-t14-lod.jsonl`, policy LOD_APPROXIMATION) → PASS | `fixtures/T14_skipped_stage.py` (3 files) | verified here (synthetic) |
| T15 | Intentional ticket retention | CHUNK_TICKET_LEAK | Suspect `tick-retained-1` (900 s, modded, active) | Spawn (protected), 30 s-old, expired tickets NOT flagged | `fixtures/T15_ticket_retention.py` | verified here (synthetic) |
| T16 | Worker pool backlog | POOL_SATURATION | Queue 4 → 49, wait p95 ≈ 425 ms | Flat/shallow queue or idle workers NOT flagged | `fixtures/T16_pool_backlog.py` | verified here (synthetic) |
| T17 | Event listener invoked excessively | EVENT_HOT | Event owner, count, timing; semantics preserved | — | **No fixture file.** Covered by core DiagnosticRules EVENT_HOT pos/neg tests + Forge EventBusProfiler tests | not implemented as fixture; rule tested in core/forge |
| T18 | Two mixins on the same method | MIXIN_OVERLAP | Overlap listed; compatible pair **not** a confirmed conflict | Compatible pair produces no finding | `fixtures/T18_mixin_overlap.py` | verified here (synthetic) |
| T19 | Heavy entity / block entity | ENTITY_HOT | Zombie aggregate-hot, villager per-instance-hot, heavy_machine 18 ms | Furnace (40 × 0.5 ms) NOT flagged | `fixtures/T19_heavy_entity.py` | verified here (synthetic) |
| T20 | Known network packet burst, payload-free | NETWORK_SPAM | `NETWORK_SPAM` on `fixture:spam` only, correct rate | Login handshake (8/s) never spam; output contains **no payload** | `fixtures/T20_network_burst.py` | verified here (synthetic) |
| T21 | Slow disk read/write + correlated wait | IO_STALL | `IO_STALL` for the region read + blocked thread | 900 ms async read listed "NOT blamed" | `fixtures/T21_slow_disk_io.py` | verified here (synthetic) |
| T22 | Repeated log / exception | LOG_SPAM | Deduped by fingerprint, nested cause, redacted snippet | Rare WARN (3/min) NOT flagged; `[REDACTED]` present | `fixtures/T22_log_spam.py` | verified here (synthetic) |
| T23 | Deliberate exception / isolated OOM / native-log | CRASH_CAUSE | Probable (crash) / suspected (OOM, partial evidence) | No "confirmed"; no `.hprof` by default; OOM killer NOT asserted | `fixtures/T23_crash_oom.py` | verified here (synthetic) |
| T24 | External forced termination of a disposable JVM | watchdog exit classification | Durable trace recovered; exit abrupt / reason unknown, 2.0 s gap | **No** `CRASH_CAUSE` — unknown stays unknown | `fixtures/T24_forced_termination.py` | verified here (synthetic) |
| T25 | Heartbeat freeze, UI disconnected | DEADLOCK, CRASH_CAUSE | `DEADLOCK` confirmed (observed cycle) + `CRASH_CAUSE` probable | No kill/restart claimed; idle workers not a cycle | `fixtures/T25_heartbeat_freeze.py` | verified here (synthetic) |
| T26 | Disk full / slow consumer / ring overflow | writer drops, bounded ring | Gameplay continues where safe, drops visible, no silent corruption | — | **No fixture file.** Durable writer + ring behaviour covered by core/watchdog unit tests only | not implemented as fixture |
| T27 | Unknown / shared JAR ownership | attribution index | Candidates + `unknown`, no fabricated mod ID | — | **No fixture file.** Core attribution tests cover unknown/shared candidates | not implemented as fixture; covered in core tests |
| T28 | Repeated world/resource unloads, observatory only | HEAP_RETENTION, lifecycle | **No** leak suspects — profiler memory stabilises | T07 in the same family DOES produce a suspect when a sentinel is retained | `fixtures/T28_repeated_unloads.py` | verified here (synthetic) |
| T29 | Bisect dependency / interaction | bisect plan (ddmin) | Missing mandatory dep flagged; subset without it = **INVALID**, pair = FAIL, minimal failing set = interaction pair | INVALID never counted as a reproduction | `fixtures/T29_bisect_dependency.py` | verified here (synthetic) |
| T30 | Baseline/candidate known speed difference | lab regression gates | B03 overall **FAIL**, frame_median +56.25% (correct sign) | Other-seed candidate excluded as **non-comparable** | `fixtures/T30_baseline_candidate.py` | verified here (synthetic) |
| T31 | Cross-process clock offset / process restart | process identity (pid + start time) | Two process identities + `clock.offset` (+250 ms, ±50 ms uncertainty); cross-segment comparisons labelled uncertain | Live check: two real `sleep` processes have distinct identities; re-read stable | `fixtures/T31_clock_offset.py` | verified here (synthetic + live PID check) |
| T32 | API unauthorized / CORS / traversal / export zip safety | API auth + CORS + path validation | POST no token → 401; with token → 200; traversal → 404; foreign Origin → no ACAO; loopback → ACAO; unknown session → 404; zip members safe (9/9) | Denied bodies leak no session data | `fixtures/T32_api_safety.py` | verified here (live loopback server) |

**ID collision — resolved 2026-12-09:** the M7-lab agent briefly used T29–T32 for different
fixtures (reproducibility, comparison artefact, bisect convergence, MCP read-only). Those were
renumbered to T33–T36; this test plan follows the prompt's §8.2 table for T29–T32, and each ID now
has exactly one meaning (see `fixtures/README.md`).

**Known gap — T30 comparability:** `lab/runner.py` has no
comparability check of its own (it compares whatever two sessions it
is given). The T30 fixture enforces the exclusion (same seed +
duration + fps, else excluded) and records it. Until the runner
gains the check, a comparison of non-comparable runs must be refused
by the operator, not by the tool. See `docs/TROUBLESHOOTING.md`.

## E2E — dashboard

**What was run here (M7):** `scripts/e2e-dom-harness.js` —
**110 PASS, 0 FAIL, 1 BLOCKED** (see below).

- Serves `dashboard/` over HTTP on 127.0.0.1 and asserts
  `index.html` / `app.js` / `styles.css` return 200, the served
  `app.js` is byte-identical to the file on disk, and a missing file
  returns 404.
- Executes `app.js` in a Node `vm` with a minimal DOM stub and
  renders **all 17 pages** against the real example sessions
  (incidents, worldgen, memory, spans, T01), asserting each renders
  without a JS error, is non-empty, and carries its expected heading
  or honest `not measured` state.
- Flamegraph: spans session renders an SVG flamegraph (top-down,
  `RenderFrame` present), bottom-up view renders, lock/wait graph
  present; T01 CPU page is an honest `not measured`.
- Comparison flow: Performance/Comparison shows baseline + candidate
  + verdict + regression gates; Startup cold-vs-warm card renders and
  a self-compare verdicts PASS.
- Lab/Bisect artefact loaders: a loaded B03 report and a loaded T29
  bisect plan render.
- Empty session: all 17 pages render an honest empty state, never
  throw. Zero console errors across all renders.

**BLOCKED — real browser E2E (not faked):** no browser is installed
on this VM — `which chromium chromium-browser google-chrome
google-chrome-stable firefox` finds nothing, `import playwright`
fails, no `~/.cache/ms-playwright`, `npx playwright` is not
installed. No browser was downloaded (the task forbids network-heavy
installs; `/tmp` is a 512 MB tmpfs). The DOM harness above is the
honest substitute. On a machine with a browser, run the real E2E:

```sh
# Windows / a machine with a browser + Playwright installed
npx playwright test            # or the equivalent Playwright script
# — serve the dashboard, load each of the 17 pages in a real browser,
#   load an example session via the file input, assert no console errors,
#   exercise filters/sort/drilldown, the flamegraph zoom, the comparison
#   flow, the incident export button, and save screenshots + traces.
```

Pending in real-browser E2E (never claimed as done): layout,
real file-picker clicks, keyboard navigation / contrast, responsive
behaviour, performance with a large session (e.g. 1M events —
paginated, no full browser materialization), screenshots/traces.

## Lab scenario matrix — B01–B18

All 18 manifests exist in `scenarios/`. A manifest existing is not a
run. Statuses:

| Scenario | What it measures | Status |
|---|---|---|
| B01 cold/warm boot to menu | startup phases, first menu | manifest only — pending real game |
| B02 create/load world | first playable frame | manifest only — pending real game |
| B03 idle camera | baseline FPS/MSPT/CPU/RAM | **verified here (synthetic)** — T30 pair: FAIL on the known slowdown, +56.25% (artefact `examples/comparisons/B03-baseline-vs-slow.json`) |
| B04 walk/fly existing chunks | frame tails, load/rebuild/IO | manifest only — pending real game |
| B05 new-chunks flight | chunks/s, per-stage/feature, backlog, completeness | **verified here (synthetic)** — T14 pair: FAIL on completeness even though chunks/s rise (artefact `examples/comparisons/B05-baseline-vs-candidate.json`) |
| B06 dense forest / trees | generation + rendering | manifest only — pending real game |
| B07 village / NPC / pathfinding | entity AI, MSPT | manifest only — pending real game |
| B08 complex structure / machines | block entities, scheduled ticks | manifest only — pending real game |
| B09 shader/PBR off vs on | GPU/CPU phases, visual checks | manifest only — pending real game + GPU |
| B10 Distant Horizons off/on | LOD throughput/backlog, quality policy | manifest only — pending real game |
| B11 DH Turbo / generator variants | stage completeness, duplicate work | manifest only — pending real game |
| B12 sustained exploration 30–60 min | post-GC slope, native/GL growth | **verified here (synthetic)** — same-session artefact FAILs only on the 3 intentional GL orphans in the example (`examples/comparisons/B12-same-session.json`); B12 PASS with designed FAILs was verified in M5 |
| B13 enter/exit worlds | world/level/thread/resource leaks | manifest only — pending real game |
| B14 dimension swaps | entity/chunk/resource release | manifest only — pending real game |
| B15 resource/shader reload cycles | GL ledger, heap/native | manifest only — pending real game |
| B16 multiplayer / dedicated | sides, packet handling, tick | manifest only — pending real game |
| B17 crash/freeze/OOM synthetic | incident capture, durability, confidence | **verified here (synthetic)** — overall PASS (M6) |
| B18 profiler overhead | Off vs Passive/Standard/Investigation | manifest only — **not implemented**: needs the target machine + a real build (M8) |

Reproducing a comparison artefact: re-run the lab runner with the
same scenario + sessions; verdicts and gate values must match (only
timestamps/session UUIDs differ). Verified by re-run in M7 — see
`scripts/SMOKE.md` (M7-e2e section).

## Release-smoke checklist (M8 — what will be run)

From prompt §10 / M8 acceptance, not yet run:

1. Fresh install on a clean Windows machine: JDK 17, `./gradlew
   :forge:build`, `:forge:runClient` / `:forge:runServer` in a clean
   Forge 1.20.1-47.2.0 instance; dedicated server boots with no
   client classes loaded.
2. Baseline B01–B03 + B18 overhead (Off vs Passive/Standard/
   Investigation) on the target hardware (Ryzen 7 5700X, RTX 3080).
3. Real modpack inventory (modlist + versions + SHA-256) resolving
   the C2ME ambiguity and verifying real DH/SuperChunk/C2ME/
   Embeddium/Oculus APIs before any adapter API call.
4. Real Perfetto export opened in Perfetto UI; real heap dump + MAT;
   GPU validation on RTX 3080 (timer queries, VRAM, NVML/WDDM).
5. Real-browser Playwright E2E (see §E2E above) + soak 30–60 min.
6. Compatibility runtime matrix (Forge patch versions, client +
   dedicated, adapters present/absent/version mismatch).
7. Release: SHA-256 of the distribution, reproducible build
   instructions, `git` tag; no secrets in outputs.

## What a PASS means — and what it does not

- A fixture PASS means the detector fires (or correctly does not
  fire) on the synthetic input it was built for. It does **not**
  mean the detector works in a real game, against a real modpack,
  or on real hardware.
- A lab PASS on synthetic sessions means the gates, invariants and
  verdict arithmetic are correct. It does **not** mean the modpack
  is fast, stable, or correctly diagnosed.
- The DOM harness PASS means the dashboard renders its pages from
  real example data without JS errors. It does **not** mean the
  dashboard works in a real browser, with real sessions, at real
  scale.
