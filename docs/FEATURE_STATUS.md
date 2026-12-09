# FEATURE STATUS — Modpack Observatory 0.1.0

Complete feature status as of 2026-12-09 (M8), as required by prompt
§10/§11. Every prompt feature is listed with one status:

- **implemented** — built and verified here; evidence pointer given.
- **partial** — built, but with a documented gap (usually: no game
  run, no real data, or a sub-feature missing).
- **not implemented** — no code, or code that was never run.

"Verified here" means executed on this VM and recorded in
`scripts/SMOKE.md` or in a test harness it cites. Synthetic evidence
is labelled `synthetic` wherever it appears. Nothing in this file
claims a game run, a GPU measurement, or a Forge build — none exists.

## M0 — Audit & baseline

| Feature | Status | Evidence |
|---|---|---|
| Environment inventory (this VM) | implemented | `docs/AUDIT.md`; versions re-measured for `docs/COMPATIBILITY.md` |
| Local repos inventoried (gpu-pregenerator, superchunk-forge, arandu-stack) | implemented | `docs/AUDIT.md` |
| 10 priority references audited with commit/licence | implemented | `docs/REFERENCES.md` |
| Framewatch parity claim | not implemented (correctly) | No public code found; recorded as unavailable, `docs/AUDIT.md` |
| Licences unresolved (Crash Assistant, OpenGLDebug, MCTest, TaskManager) | partial | Recorded in `docs/REFERENCES.md`; no code copied |
| Vanilla instance / baseline (B01–B03) | not implemented | Blocked: no Minecraft/Forge on this VM |
| Real modpack inventory (modlist + versions + SHA-256) | not implemented | Blocked: no modpack here; C2ME ambiguity unresolved |

## M1 — Core + basic telemetry

| Feature | Status | Evidence |
|---|---|---|
| `core/` — events, ring buffer, percentiles, aggregation, redaction, config profiles (Off/Passive/Standard/Investigation/DeepTrace) | implemented | `scripts/test-core.sh`: 143/143 PASS; `scripts/build-core.sh` → `observatory-core-0.1.0.jar` |
| Forge mod source (1.20.1/Forge 47.2.0, zero mixins, event-based) | partial | 137 sources compile against stubs + LWJGL 3.3.1; 83/83 unit tests PASS; **never compiled as a mod, never run in-game** |
| Forge/Minecraft symbols verified vs real binaries | implemented | `javap` vs Forge 47.2.0 jars + mojmap `client.txt` (`forge/README.md`) |
| `/observatory` commands + HUD + configs | partial | Source complete; commands/HUD never exercised in-game |
| Dedicated-server safety (no client classes loaded) | not implemented (unverified) | Design only; `./gradlew :forge:runServer` still pending |

## M2 — Timeline / persistence / watchdog

| Feature | Status | Evidence |
|---|---|---|
| Batched JSONL writer + corrupt-line recovery | implemented | Core tests + `scripts/SMOKE.md` |
| Perfetto / Chrome Trace export | partial | Structure-validated; **never opened in the Perfetto UI** |
| Watchdog (PID+start-time, PID-reuse detection, heartbeat tail, crash bundles, abrupt/normal/unknown exit) | partial | Tested against `sleep` only (`scripts/SMOKE.md`); no live game process |
| Dashboard (17 pages) + loopback API (token-gated POSTs) | partial | Served HTTP 200; API 200/400/401/404; DOM harness 110/110 PASS + 1 BLOCKED (no browser) |
| Incident export zip (manifest, findings, timeline, logs, session, summary) | implemented | Verified by parent (M6): 1,864 timeline events, no `.hprof` by default |

## M3 — CPU / thread / mod attribution

| Feature | Status | Evidence |
|---|---|---|
| Aggregation (self/inclusive; parallel spans never double-counted) | implemented | Core tests; flamegraph forest total = self total (155.5 ms, M7) |
| Attribution index (mod id → jar SHA-256 → code source; unknown/shared/vanilla/framework) | partial | Core model + tests; real mod jars never indexed |
| 11 base diagnostic rules (FRAME_SPIKE, CPU_HOT, POOL_SATURATION, ALLOCATION_CHURN, HEAP_RETENTION, DUPLICATE_WORLDGEN, WORLDGEN_INCOMPLETE, ENTITY_HOT, EVENT_HOT, LOG_SPAM, OBSERVER_OVERHEAD) | implemented | Core tests, pos/neg each |
| Flamegraph UI | implemented (synthetic data) | Dashboard CPU page, SVG flamegraph; M7 harness 76/76; spans example only |
| Thread CPU / locks, async provenance | partial | Lock/wait graph + async flows render when events exist; real locks/flows unverified |
| Spark / JFR adapters | not implemented | Reference-only; no adapter code |

## M4 — Worldgen / LOD + ticks / entities

| Feature | Status | Evidence |
|---|---|---|
| Worldgen model (12 ChunkStatus stages, feature cost, duplicate detector, ticket tracker, completeness verifier, LOD pipeline, entity stats, heatmap) + 4 rules | implemented | Core WorldgenTests 85/85 PASS; fixtures T14/T15/T16/T19 |
| Forge worldgen/feature/ticket/entity trackers | partial | 20/20 unit tests (M4 slice); never run in-game |
| DH / SuperChunk / C2ME reflection adapters | partial | Detection only (`PARTIAL` if installed, no API calls); real APIs unverified |
| DH Turbo / Branched adapters | not implemented | Explicit `UNTESTED` stubs |
| Per-feature in-game timing | not implemented | Documented capability gap — no safe Forge hook |
| CLI `worldgen`/`heatmap`, API `/worldgen`/`/entities`, dashboard pages | implemented | `scripts/SMOKE.md` M4; T14 FULL FAIL exit 3 / LOD PASS exit 0 |

## M5 — Memory / GPU

| Feature | Status | Evidence |
|---|---|---|
| Memory model (post-GC live set, heap histogram, retained analysis, lifecycle tracker, NMT, direct-buffer ledger) + 3 rules | implemented | Core MemoryTests 160/160 PASS; fixtures T07–T11/T28 |
| GL ledger (mipmap-aware estimates, orphan vs reload) + GPU metrics (delayed timer queries, sensor flags) | partial | Core model + tests; **no GPU here** — all GPU numbers are synthetic |
| Forge MemoryTracker / LifecycleWatcher / HeapDumpGate / GlLedgerTracker / GpuTimerQueries | partial | 48/48 unit tests (M5 slice); never run in-game |
| Embeddium / Oculus adapters | partial | Detection by mod id only |
| Heap dump guard (opt-in, preflight, cooldown, quota) | implemented | Tested with a real dump of this JVM; direct `.hprof` import out of scope |
| CLI `memory`/`gpu`, API `/memory`/`/gpu`, dashboard pages | implemented | `scripts/SMOKE.md` M5; T10 exactly 3 GL orphans |
| Real heap dump + MAT/Jifa; NVML/WDDM sensors | not implemented | Blocked: no game, no GPU |

## M6 — Startup / network / I/O / mixins / incidents

| Feature | Status | Evidence |
|---|---|---|
| Startup model (18 phases, `unobserved` before entrypoint, cold-vs-warm) | implemented | Core M6Tests 133/133 PASS; CLI cold 33,216 ms → warm 9,976 ms (−70%) |
| Packet / I/O metrics, payload-free by construction | implemented | `recordPacket` has no payload parameter; T20 no-payload assertion; T21 async I/O not blamed |
| Mixin index (5 overlap kinds, verdict always INVESTIGATE) + EventBus profile | implemented | Core M6Tests; T18 exactly 1 overlap, compatible pair never a finding |
| Incident model (12 types, T-minus timeline, 60–120 s black box, cause chain, OOM preallocation, native-kill gap) | implemented | Core M6Tests; CLI report: DEADLOCK confirmed, CRASH_CAUSE probable ×2 + suspected ×1 |
| All 26 diagnostic rules (§4.11 table) | implemented | 11 base + 4 worldgen + 3 memory + 9 M6; pos/neg tests each |
| Forge Startup/Network/IO/EventBus/Mixin/Incident trackers | partial | 83/83 unit tests; never run in-game; injection detail `unsupported`, EventBus enumeration unverified |
| CLI `incidents`/`startup`/`mixins`, API `/startup`/`/network`/`/mixins`/`/incidents`, dashboard pages | implemented | `scripts/SMOKE.md` M6; export zip verified |
| Real mixin configs, packet streams, crash reports | not implemented | Blocked: no game |

## M7 — Benchmark Lab / bisect + UI finish

| Feature | Status | Evidence |
|---|---|---|
| Scenario executor, B01–B18 (all manifests, incl. B08/B16) | partial | `lab/run_all.py` **18/18 PASS** on synthetic pairs; **no real-game runs** |
| Regression gates + comparison artefacts | implemented | `examples/lab-runs/B01–B18.json`; `examples/comparisons/` |
| Dependency-aware bisect (ddmin) | partial | Dry run converges to exactly `["examplelib", "examplemod-c"]` (13 tests, 6 INVALID skips); **no real modset run** |
| Dashboard — all 17 pages rendering real data | implemented (synthetic data) | M7 harness 76/76 + M6 65/65; `PARTIAL_PAGES` empty |
| CLI — 17 subcommands + local API (OpenAPI contract) | implemented | `cli/observatory.py --help`; `schemas/openapi.yaml` (all endpoints incl. M4–M6) |
| MCP read-only server (5 tools, stdio JSON-RPC) | partial | Harness 22/22 PASS; **no real MCP client has connected** |
| MCMark / MCTest integration | not implemented | Candidates audited; no integration code |
| Fixtures T29–T32 (§8.2) + T33–T36 | implemented | `docs/TEST_PLAN.md` matrix; T04/T05/T17/T26/T27 have **no fixture file** (rules covered by unit tests) |
| Browser E2E (Playwright) | not implemented | DOM harness 110/110 PASS + 1 BLOCKED — no browser on this VM |
| `docs/TEST_PLAN.md`, `docs/TROUBLESHOOTING.md` | implemented | Written in M7 from real failures |

## M8 — Hardening / release

| Feature | Status | Evidence |
|---|---|---|
| Overhead measurement (B18) | not implemented | No game, no build, no GPU here. B18 ran only as a synthetic gate check (PASS in `run_all.py` 18/18) — that is **not** an overhead measurement. Measure on Windows: `observatory benchmark run --scenario scenarios/B18.json` with the mod installed, profiles Off vs Passive vs Standard |
| Soak test (30–60 min) | not implemented | No game process to soak; no soak script exists |
| Compatibility matrix | implemented | `docs/COMPATIBILITY.md` (this release) |
| Complete feature status | implemented | This file |
| Documentation (user guide, security, limitations, troubleshooting, test plan, ADRs 0001–0006) | implemented | `docs/`; see "Claims downgraded" below for the stale items fixed in M8 |
| Distributions / release smoke / SHA-256 | not implemented | **No release bundle exists yet**: no Forge JAR (build blocked), no GitHub release, no SHA-256 file. The bundle, when built on Windows, is the repo tree + `observatory-core-0.1.0.jar` + the Forge JAR from `./gradlew :forge:build` |
| Reproducible build instructions | partial | `forge/BUILD_LOG.md` (diagnosis + first Windows commands) + `docs/USER_GUIDE.md` §14; a from-scratch reproducibility check has never been run |
| Full-pack evaluation | not implemented | Blocked: no modpack here |
| CI (`.github/workflows/ci.yml`) | partial | Workflow file exists; **never run** (no remote, no GitHub Actions run) |

## Claims downgraded in M8 (what this pass corrected)

These items were described more strongly than the evidence supports
in earlier docs, and were corrected in this release:

1. **`docs/USER_GUIDE.md` header** said "Nenhum componente está
   implementado ainda". False since M1: core, CLI, watchdog,
   dashboard, lab and MCP are implemented and tested on synthetic
   data. Header rewritten; sections that are still only planned are
   now marked `(planejado — sem JAR ainda)`.
2. **`docs/COMPATIBILITY.md` §5** said the JDK 17 install was "in
   progress, completion unverified". It completed: Microsoft JDK
   17.0.21.1 at `/home/hatch/jdk17`, verified with `java -version`.
   The file also said "nothing has been runtime-tested yet" — core,
   CLI, API, dashboard harness, MCP and lab **have** been
   runtime-tested on this VM (unit/contract level); only game runs
   remain untested. Rewritten as the real matrix above.
3. **`docs/adr/0005-static-dashboard.md`** said "15 páginas" and
   listed the flamegraph as a future reason to re-evaluate. The
   dashboard now has **17 pages** and the flamegraph is implemented
   in static JS. ADR updated.
4. **`docs/ROADMAP.md` "Next steps" items 5–6** were stale: the 15
   remaining rules, the flamegraph and the M4/M5 adapters are done;
   the dashboard-framework decision is closed (ADR 0005). Fixed.
5. **`FINAL_REPORT.md` delivery table** (M0–M2 section) still said
   "15 páginas", "CLI com 10 subcomandos", "lab — B01–B06, B09, B18"
   and "5 ADRs". The current numbers are 17 pages, 17 subcommands,
   B01–B18 and 6 ADRs. (The M4–M7 sections of the report were already
   current; only the early table and totals line were stale.)
6. **SMOKE.md M7-lab section** cites
   `fixtures/out-t31-manifest.json` for the bisect dry run. That file
   no longer exists — the fixture was renumbered to T35
   (`fixtures/out-t35-manifest.json`). Stale reference, flagged here;
   fixed in M8 by the parent (SMOKE.md now cites
   `out-t35-manifest.json`).
7. **"Overhead <1% / <3% / <10%" (USER_GUIDE §4)** remain **project
   goals, not measurements**. No overhead number is claimed anywhere
   in this release.

## What 0.1.0 is, in one paragraph

A working vertical slice, verified outside the game: a tested Java
core (521 tests), a complete Forge mod source (83 unit tests, symbols
verified, never built or run), a CLI + watchdog + lab + read-only MCP
server (all smoke-tested on synthetic sessions), a 17-page offline
dashboard (DOM-harness tested, no real browser), and 36 fixtures +
18 lab scenarios with comparison artefacts. It is **not** a releasable
mod: there is no Forge JAR, no game validation, no GPU measurement,
no overhead/soak data, and no real browser E2E. See
`docs/adr/0006-release-scope.md`.
