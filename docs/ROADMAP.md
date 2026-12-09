# ROADMAP — Modpack Observatory

Milestone checklist from the source prompt §9. Status values:
`implemented + tested`, `implemented + untested`, `partial`, `blocked`,
`not implemented`. **No milestone is marked complete merely because
files/classes exist.** Each phase needs its commit, tests, evidence, and
limitations. Status reconciled 2026-12-09 ~03:30 -03 by the parent agent
after all four work agents finished and after re-running the core tests
(143/143 PASS) and the CLI smoke checks personally. The audit-time
snapshot below is superseded wherever this reconciliation says otherwise.

> **Reconciliation note (2026-12-09):** the audit agent's snapshot is
> now stale. Core, Forge source, watchdog/CLI/dashboard/lab were all
> delivered after it. Statuses in M0–M2, M3, M6 and M7 below reflect the
> verified deliverables; M4, M5 and M6 are now partial (2026-12-09); M8
> remains not implemented except docs.

## M0 — Audit & baseline

| Item | Status | Evidence / notes |
|---|---|---|
| Inventory of environment, repos, branches, Git status, tools, JDK, disk, target instance, modlist | **partial** | `docs/AUDIT.md` — environment and local repos inventoried; target instance and modlist **not found** (no Forge/Minecraft/modpack on this VM or in the repo) |
| Source audit with commits/licences | **partial** | `docs/REFERENCES.md` — 10 priority sources audited with commit/tag + licence; remaining appendix entries preserved, not re-verified |
| Architecture / schema ADR | **partial** | `docs/ARCHITECTURE.md`, `docs/EVENT_SCHEMA.md`, `docs/adr/0001–0004`; architecture is a design doc, not a validated implementation |
| Event contract schema + examples + OpenAPI | **implemented + tested** | `schemas/event-v1.json`, `schemas/example-session.jsonl` (synthetic, labelled), `schemas/openapi.yaml`; schema validated with `jsonschema` 4.10.3 (3/3 example events pass), YAML parses |
| Forge build (MDK skeleton, Gradle Wrapper pinned) | **partial** | `settings.gradle`, root `build.gradle`, `forge/build.gradle` (ForgeGradle 6.0.21), `gradlew`/`gradlew.bat` + wrapper jar (Gradle 8.5) exist; JDK 17 verified working (`~/jdk17`, Microsoft 17.0.21.1). **Build itself BLOCKED on this VM**: sandbox intercepts Java TCP, ForgeGradle 6.0.21 POM cannot be resolved (`forge/BUILD_LOG.md`); no Forge JAR produced. First command on a real machine: `./gradlew :forge:build` |
| Vanilla test instance + baseline | **blocked** | No Minecraft/Forge on this VM; needs provisioning or the Windows target machine |
| No unsupported upstream claim | **implemented + tested** | Framewatch recorded as `unavailable`; no parity claim anywhere; all unverified items labelled |

**M0 overall: partial.** Docs/schemas done; build and baseline blocked on
environment.

## M1 — Core + basic in-game telemetry

Frame/tick counters, CPU/heap/GC basic metrics, modlist, capabilities,
configurable modes, bounded event queues, command/HUD. Evidence: JAR boots
client and dedicated, captures a real session, T01–T03/basic contract pass.

| Item | Status | Evidence / notes |
|---|---|---|
| `observatory-core` (clocks, schema, buffers, aggregation) | **implemented + tested** | 13 classes, stdlib only; `scripts/test-core.sh` re-run by parent 2026-12-09: **143/143 PASS**; jar `core/build/libs/observatory-core-0.1.0.jar` built (removed from tree before commit — rebuild with `scripts/build-core.sh`) |
| `observatory-forge` (entrypoints, commands, configs, HUD) | **implemented + untested** | 8 common + 4 client classes, `mods.toml`, lang en_us/pt_br, configs; zero mixins (Forge events only); every Forge/Minecraft symbol verified against real 1.20.1 mojmap + Forge 47.2.0 binaries (`javap`) — see `forge/BUILD_LOG.md`; **never compiled as a mod** (Gradle build blocked, above) |
| Frame/tick counters, CPU/heap/GC metrics, modlist, capabilities | **implemented + untested** | Forge-side trackers + core aggregation/rules; no real-game run |
| Configurable modes (off/passive/standard/investigation/deep-trace) | **implemented + tested** (core) / untested (in-game) | `core/Config.java` validated by CoreTests (incl. invalid-profile rejections); Forge config files in `examples/forge-config/` |
| JAR boots client + dedicated, real session captured | blocked (no Forge env) |
| T01–T03, contract tests | **partial** | Contract tests 143/143 in core; T01–T03 as **synthetic** fixtures (`fixtures/`, labelled) with CLI `report` detecting FRAME_SPIKE 80 ms — verified by parent on `examples/session-synthetic-t01.jsonl`; no real-game T01–T03 |

**M1 overall: partial.** Core done and tested; Forge source done and
symbol-verified but uncompiled/unrun in-game.

## M2 — Timeline + persistence + watchdog

Durable captures, session import/export, Perfetto trace, crash recorder and
recovery, external heartbeat, first working dashboard
(overview/frame/incident). Evidence: trace opens in Perfetto, kill/freeze
tests, disk-pressure and buffer tests.

| Item | Status | Evidence / notes |
|---|---|---|
| Durable capture (trace files + JSON index) | **implemented + tested** (outside game) | `core/EventWriter` (batched JSONL, fsync on close, corrupt-line recovery — tested) + `watchdog/observatory_watchdog.py` (incremental writer, PID+start-time, abrupt/normal exit) — watchdog tested against `sleep` only, not a real game |
| Session import/export, Perfetto/Chrome JSON export | **implemented + tested** (synthetic) | `core/PerfettoExporter` (structure-validated, not opened in Perfetto UI); CLI `export` jsonl/chrome-trace/zip; dashboard loads real JSONL |
| Crash recorder + recovery, watchdog heartbeat | **partial** | Watchdog + crash-bundle builder implemented and smoke-tested (`scripts/SMOKE.md`); real crash/freeze recovery untested — needs a live Forge instance |
| Dashboard overview/frame/incident pages | **partial** | Static offline dashboard, 15 pages; Overview/Frame/Mods/Memory/Incidents render real session data (verified: served, HTTP 200, percentiles computed in JS); other 10 pages show honest not-measured states |
| Trace opens in Perfetto UI | not implemented — must be validated with a real export |
| Kill/freeze/disk-pressure tests | **partial** | Watchdog abrupt-exit (forced `sleep` kill) verified; disk-pressure/ring-overflow as code paths only, not exercised end-to-end |

**M2 overall: partial.**

## M3 — CPU/thread/mod attribution

JFR/Spark adapter, flamegraph, thread CPU/locks, async provenance, Forge
EventBus selective profiling, mod rankings. Evidence:
T02/T04/T05/T16/T17/T27, known attribution and coverage.

| Item | Status |
|---|---|
| JFR/JMX adapter | **partial** | `forge/MemoryTracker.java` uses MemoryMXBean/GC beans (uncompiled in-game); no JFR recording adapter yet |
| Spark adapter / offline profile import | not implemented (reference audited: `docs/REFERENCES.md` — Spark, GPL-3.0, API MIT) |
| Flamegraph, thread lanes, lock/wait graph, async flows | **partial** | Core aggregation + async-link events + Perfetto flow export exist; no flamegraph UI yet (dashboard CPU page is a not-measured state) |
| EventBus selective profiling | not implemented |
| Mod rankings with coverage | **partial** | `core/Attribution` + `core/Aggregation` (tested, coverage % reported, unknown/shared/vanilla categories); dashboard Mods page renders rankings from a real session file; no in-game data yet |

**M3 overall: partial.**

## M4 — Worldgen/LOD + ticks/entities

Per-stage, per-feature, chunks/tickets, heatmaps, entity rankings, DH /
Branched / SuperChunk / C2ME adapters when accessible, completeness
checker. Evidence: T12–T16/T19, B05–B11 with policy. Baseline and adapters
absent both boot.

| Item | Status | Evidence / notes |
|---|---|---|
| ChunkStatus stage instrumentation, per-feature costs | **implemented + tested** (core + synthetic) | `core/Worldgen.java` (12 stages verified vs mojmap 1.20.1), `FeatureCost`/`WorldgenAggregation`; CoreTests 143 + WorldgenTests 85 PASS (re-run by parent); Forge `WorldgenTracker`/`FeatureTracker` event-based, uncompiled in-game; per-feature *timing* in-game is a capability gap (no safe Forge hook — `not measured`) |
| Ticket tracking, duplicate-work detection | **implemented + tested** (core + synthetic) | `core/TicketTracker` (grace period, spawn/forceload protected) + `DuplicateDetector` (only EXECUTED duplicates; coalesced/retry negative controls pass); Forge `TicketTracker`; CLI `report` + `worldgen` find 1 ticket suspect + 1 duplicate on the synthetic session (verified by parent) |
| Entity/block-entity rankings, heatmaps | **implemented + tested** (synthetic) | `core/EntityStats` + `Heatmap` (tile aggregation, cardinality caps); dashboard Entities page + CLI `heatmap`; T19 verified (3 ENTITY_HOT, furnace control not flagged) |
| DH adapter | **partial** | Forge `DistantHorizonsAdapter` — reflection-based detection, no API calls, `PARTIAL` if installed; generic LOD flow model in `core/LodPipeline` (no invented DH API) |
| SuperChunk adapter | **partial** | Forge `SuperChunkAdapter` — same pattern; source read-only for mod id `superchunk`; no code copied (LGPL-3.0) |
| C2ME adapter | **partial** | Forge `C2meAdapter` — same pattern, mod id `c2me`; DH Turbo + Branched are explicit `UNTESTED` stubs (no mod id guessed) |
| Worldgen completeness verifier | **implemented + tested** (synthetic) | `core/CompletenessVerifier` (FULL / LOD_APPROXIMATION / FAST_PATH policies); CLI `worldgen --baseline` exit 3 on T14 FULL FAIL, exit 0 on LOD PASS (verified by parent); lab B05/B10/B11 gates fail a candidate that gains chunks/s by omitting FEATURES |

**M4 overall: partial.** Core + CLI/dashboard/lab done and tested on
synthetic sessions; Forge collectors written and unit-tested (20/20) but
never run in-game; real DH/SuperChunk/C2ME APIs still unverified (no
such mod installed here) — adapters detect presence only and record the
generic flow.

## M5 — Memory/GPU

Heap/native/GC, weak-reference lifecycle, dump/MAT import, resource ledger,
GPU queries and GL labels, render adapters. Evidence: T06–T11/T28,
B09/B12–B15 on appropriate environment. Unsupported GPU data clearly marked.

| Item | Status | Evidence / notes |
|---|---|---|
| Heap/native/GC capture, post-GC live set | **implemented + tested** (core + synthetic) | `core/MemoryStats` (comparable post-GC samples only, RSS/heap/native never conflated), `HeapHistogram` (jcmd + CSV parsers, diff); CoreTests 143 + WorldgenTests 85 + MemoryTests 160 PASS (re-run by parent); Forge `MemoryTracker` extended (MXBeans, GC causes, RSS via /proc on Linux); CLI `report`/`memory` show post-GC slope 2.41 MB/min on the synthetic session (verified by parent) |
| Weak-reference lifecycle detector | **implemented + tested** (synthetic) | `core/LifecycleTracker` (WeakReference + ReferenceQueue, grace + GC threshold, no strong ref — tested) + Forge `LifecycleWatcher` (level/chunk/entity unload); T07 verified (1 suspect, released control clean); T28 clean |
| Heap dump / MAT / Jifa import | **partial** | `core/HeapDump` guard (explicit opt-in, preflight, cooldown, quota — tested incl. a real dump of this JVM) + `RetainedAnalysis` import of `observatory-retained-v1` JSON (dominators, paths to GC roots; no import = `not measured`); direct `.hprof` import out of scope (recorded) |
| GL resource ledger, timer queries, KHR_debug labels | **implemented + tested** (synthetic) | `core/GlLedger` (mipmap-aware estimates, orphan/reload negative control) + `GpuMetrics` (delayed non-blocking timer-query pool, backlog/drops, CPU vs GPU never summed); Forge `GlLedgerTracker` + `GpuTimerQueries` (LWJGL 3.3.1 symbols verified with `javap`: GL_TIME_ELAPSED, GL_TIMESTAMP, KHR_debug); CLI `gpu` finds exactly 3 orphans on the synthetic session (verified by parent) |
| Render adapters (Embeddium/Oculus/DH) | **partial** | Forge `EmbeddiumAdapter` + `OculusAdapter` — reflection-free detection by mod id, `PARTIAL` if installed, no API calls; active renderer recorded as capability |

**M5 overall: partial.** Core + CLI/dashboard/lab done and tested on
synthetic sessions; Forge collectors written and unit-tested (48/48) but
never run in-game or on a real GPU; real heap dumps / MAT on a real
`.hprof` / NVML sensors still unverified.

## M6 — Startup/network/I/O/mixin/crash rules

Detailed phase instrumentation, packets and I/O, conflict index,
deterministic findings and evidence navigation. Evidence: T18/T20–T25 and
negative controls; no false certainty, no payload leakage.

| Item | Status | Evidence / notes |
|---|---|---|
| Startup waterfall | **implemented + tested** (synthetic) | `core/Startup` (18 phases, unobserved before entrypoint, cold-vs-warm compare) + Forge `StartupTracker`/`StartupWaterfall` (FML lifecycle events verified); dashboard Startup page (canvas waterfall) + CLI `startup [--compare]` (cold 33.216 ms → warm 9.976 ms, −70%, verified by parent via CLI) |
| Packet / I/O metrics (payload-free) | **implemented + tested** (synthetic) | `core/NetworkIo` (recordPacket has no payload parameter — payload-free by construction) + Forge `NetworkTracker`/`IoTracker` (verified NetworkEvent symbols; vanilla packets + encode/decode are capability gaps); dashboard Network/I/O page + CLI sections; T20 no-payload assertion passed, T21 async I/O not blamed |
| Mixin/event conflict index | **implemented + tested** (synthetic) | `core/MixinIndex` (`observatory-mixin-index-v1` import, 5 overlap kinds, verdict always INVESTIGATE) + `EventBusProfile` (listener ranking, registration-leak grace) + Forge `MixinIndexCollector`/`EventBusProfiler` (mixin config list via IModFileInfo, injection detail `unsupported`); dashboard Mixins/Events page + CLI `mixins [--target]`; T18: exactly 1 overlap, compatible pair never a finding |
| Deterministic diagnostic rules (§4.11 table) | **implemented + tested** | **All 26 rules now implemented**: 11 base + 4 worldgen + 3 memory + 9 M6 (CPU_BOTTLENECK, GPU_BOTTLENECK, LOCK_CONTENTION, DEADLOCK, OVERSUBSCRIPTION, IO_STALL, NETWORK_SPAM, MIXIN_OVERLAP, CRASH_CAUSE), each with pos/neg tests; CoreTests 143 + WorldgenTests 85 + MemoryTests 160 + M6Tests 133 PASS (re-run by parent) |
| Incident recorder / crash bundles | **implemented + tested** (synthetic) | `core/Incident` (12 types, T-minus timeline, 60–120 s black box, cause-chain parser, OOM preallocation, native-kill gap) + Forge `IncidentRecorder`/`IncidentRing` (heartbeat freeze detection, rate-limited thread dumps, never kills the game) + watchdog bundles (M2); CLI `incidents list/show/export` — export zip verified by parent (manifest, findings, timeline 1.864 events, logs, session, summary; no .hprof by default); dashboard Incidents page |

**M6 overall: partial.** Core + CLI/dashboard/lab done and tested on
synthetic sessions; Forge collectors written and unit-tested (83/83) but
never run in-game; real mixin configs, packet streams and crash reports
still unverified.

## M7 — Benchmark Lab / bisect + UI finish

Scenario executor, reproducible routes, comparisons/gates,
dependency-aware ddmin, all dashboard pages, CLI/API, optional read-only
MCP. Evidence: T29–T32, browser E2E, actual run and comparison artefacts.

| Item | Status |
|---|---|
| Scenario executor (B01–B18) | **implemented + tested** (synthetic) | All 18 manifests (B08 + B16 created in M7); `lab/run_all.py` + `benchmark run-all` — **18/18 PASS** on deterministic synthetic pairs (re-run by parent); B12/B15 GL invariants honestly "not measured" headless; no real-game runs |
| MCMark / MCTest integration | not implemented (both audited as candidates: MCMark GPL-3.0, MCTest licence unverified) |
| Dependency-aware bisect (ddmin) | **implemented + tested** (synthetic) | `lab/bisect.py` required-closure ddmin; `bisect run --dry-run` converges to exactly `["examplelib", "examplemod-c"]` (13 tests, 6 INVALID skips, deterministic — re-run by parent); `bisect plan` read-only (4 candidates, 3 steps); no real modset run |
| All dashboard pages | **implemented + tested** (DOM harness) | **17 pages, all render real data** (`PARTIAL_PAGES` empty): flamegraph (SVG, click-to-zoom, thread lanes, lock/wait graph, async flows) on CPU page, Timeline with shared time range, Performance/Comparison with 5 gates, Benchmark Lab + Bisect artefact loaders, Settings with 5 profiles; M7 harness 76/76 + M6 65/65 PASS (re-run by parent) |
| CLI / local API (contract in `schemas/openapi.yaml`) | **implemented + tested** (offline) | CLI 17 subcommands (incl. `mcp`, `benchmark run-all`, `bisect run --dry-run`) + loopback API server (token-gated POSTs, traversal denied — smoke-tested, `scripts/SMOKE.md`); MCP implemented (see below) |
| Optional read-only MCP | **implemented + tested** (stdio harness) | `lab/mcp_server.py` — stdio JSON-RPC 2.0, exactly 5 read-only tools (`list_sessions`, `session_summary`, `list_findings`, `get_incident`, `compare_sessions`), resources `observatory://…`; harness 22/22 PASS (re-run by parent); no real MCP client has connected |

**M7 overall: partial.** Lab, bisect, MCP, dashboard and evidence are
done and tested on synthetic data; real browser E2E is still pending
(no browser on this VM — DOM harness 110/110 PASS + 1 BLOCKED), real
game runs are still pending, and T04/T05/T17/T26/T27 have no fixture
yet (see `docs/TEST_PLAN.md`).

## M8 — Hardening / release

Overhead/soak, compatibility matrix, full-pack evaluation if accessible,
documentation, distributions, complete feature status. Evidence: B18 and
actual measurements, release smoke, SHA-256, reproducible build
instructions.

| Item | Status |
|---|---|
| Overhead measurement (B18) | **partial** — minimal-environment bench done, in-game B18 not implemented | `scripts/bench-overhead.py` measures the tooling itself on this VM (core suite, Aggregation throughput, CLI report, API latency, watchdog, static serving — see `docs/PERFORMANCE.md`); the in-game Off-vs-Passive/Standard/Investigation comparison needs the Windows machine + a real build; exact steps in `scripts/run-b18-windows.md`. B18 ran only as a synthetic gate check in `lab/run_all.py` (18/18 PASS) — that is **not** an overhead measurement |
| Soak test (30–60 min) | **partial** — offline soak done, in-game soak not implemented | `scripts/soak.py` (10 min default, bounded) runs generator + CLI + API + watchdog in a loop with RSS-slope fits; `fixtures/T37_soak_session.py` generates the 60-min-equivalent session (295,323 events); a real 30–60 min in-game soak needs the Windows machine |
| Compatibility matrix | **implemented** — `docs/COMPATIBILITY.md` is now a real runtime matrix (verified vs untested vs blocked, with the exact versions measured on this VM and the verification command for each untested cell) |
| Documentation | **implemented** — docs set complete for this slice: audit, references, architecture, event schema, roadmap, known limitations, user guide (§13 release bundle, §14 Windows first steps), security, compatibility matrix, feature status (`docs/FEATURE_STATUS.md`), test plan, troubleshooting, ADRs 0001–0006; see `docs/FEATURE_STATUS.md` "Claims downgraded in M8" for the stale items this pass corrected |
| Distributions / release smoke / SHA-256 | **implemented + tested** | `scripts/package-release.sh` builds source + bundle `.tar.gz` under `dist/` (gitignored) with `SHA256SUMS` + `manifest.json` (git status recorded honestly as uncommitted); source archive is byte-reproducible with `SOURCE_DATE_EPOCH` (verified: identical SHA-256 across two runs); bundle is not (core jar embeds compile timestamps — see `docs/RELEASE.md`); `scripts/release-smoke.sh` verified from a clean bundle copy and re-run by the parent: **9/9 PASS, 0 SKIP** (forge-tests recovered — the stub tree was rebuilt durably as `forge/compile-stubs/` after `/tmp` lost it; real gate is still the Windows ForgeGradle build). No Forge JAR in the bundle (build blocked), no GitHub release yet — see ADR 0006 for what 0.1.0 is and is not |
| Reproducible build instructions | **implemented** | `docs/RELEASE.md` — exact commands + tool versions (Gradle 8.5, Forge 47.2.0, Java 17, Python 3.12, Node 24), why the Forge JAR cannot be built on this VM, exact Windows commands; `docs/CHANGELOG.md` 0.1.0 entry; `forge/BUILD_LOG.md` (diagnosis) + `docs/USER_GUIDE.md` §14 remain the Windows first-steps reference |

**M8 overall: partial.** Documentation, compatibility matrix and
feature status are done; the minimal-environment overhead bench and
offline soak are done; the release bundle + release smoke are done
(`dist/`, `docs/RELEASE.md`); in-game overhead, in-game soak and the
GitHub release remain not implemented because they all need a real
machine, a real game and a real GPU.

## Docs delivered in this run (2026-12-09)

- `docs/AUDIT.md`, `docs/REFERENCES.md`, `docs/ARCHITECTURE.md`,
  `docs/EVENT_SCHEMA.md`, `docs/ROADMAP.md` (this file),
  `docs/KNOWN_LIMITATIONS.md`, `docs/USER_GUIDE.md`, `docs/SECURITY.md`,
  `docs/COMPATIBILITY.md`, `docs/THIRD_PARTY.md`
- `docs/adr/0001-language-and-runtime.md`,
  `docs/adr/0002-event-model.md`, `docs/adr/0003-no-auto-fix.md`,
  `docs/adr/0004-offline-by-default.md`,
  `docs/adr/0005-static-dashboard.md`,
  `docs/adr/0006-release-scope.md`
- `docs/FEATURE_STATUS.md`, `docs/TEST_PLAN.md`,
  `docs/TROUBLESHOOTING.md`
- `schemas/event-v1.json`, `schemas/example-session.jsonl`,
  `schemas/openapi.yaml`
- `.github/workflows/ci.yml`

## Next steps (in order)

1. On a real machine (Windows, JDK 17, internet): `./gradlew :forge:build`
   — first command; then `:forge:runClient` / `:forge:runServer` in a clean
   Forge 1.20.1-47.2.0 instance. This unblocks M1/M2 evidence.
2. Provision a disposable Forge 1.20.1 instance (clean, vanilla+Forge) and
   record its baseline — unblocks M0/M1 evidence and B18 overhead.
3. Inventory the real target modpack (modlist + versions + SHA-256) on the
   Windows machine before any adapter work — unblocks M4 adapter design
   (DH/SuperChunk/C2ME ambiguity is unresolved).
4. Open a real Perfetto export in the Perfetto UI and validate the trace.
5. ~~Implement the remaining 15 diagnostic rules, flamegraph UI, and
   the M4 worldgen/LOD adapters; then M5 memory/GPU (GL ledger, timer
   queries).~~ **Done in M4–M6:** all 26 diagnostic rules implemented,
   flamegraph UI done (M7), M4 worldgen/LOD adapters and M5 memory/GPU
   done (synthetic slice). Remaining: Spark/JFR adapters, real-game
   validation of all of it.
6. ~~Decide the dashboard framework question is closed for this slice:
   static offline HTML/JS was chosen (ADR to be added) — React/Svelte
   only if the dashboard outgrows it.~~ **Closed:** static offline
   HTML/JS chosen — see ADR 0005 (17 pages, flamegraph included).
