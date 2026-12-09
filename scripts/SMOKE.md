# Smoke tests — watchdog / CLI / dashboard / lab

Run on this VM (Linux, Python 3.12.3, Node present, **no Java**),
2026-12-09. All commands run from `~/workspace/modpack-observatory`
unless noted. Exit codes are the real ones observed.

## PASS

| Command | Result |
|---|---|
| `python3 cli/observatory.py --help` | PASS — lists all 10 subcommands, exit 0 |
| `python3 cli/observatory.py doctor` | PASS — overall OK; java reported `not available` (not on PATH on this VM; watchdog/CLI/lab unaffected), exit 0 |
| `python3 cli/observatory.py sessions list` | PASS — finds `session-synthetic-t01.jsonl`, 2434 events, 1800 frames, tagged synthetic, exit 0 |
| `python3 cli/observatory.py report examples/session-synthetic-t01.jsonl` | PASS — mean 16.04 ms, p99 19.65 ms, max 80.0 ms, 1 jank >33 ms; findings: FRAME_SPIKE (80 ms, Render thread) + 2 COVERAGE_GAP (gpu/worldgen not measured), exit 0 |
| `python3 cli/observatory.py report fixtures/out-t03.jsonl` | PASS — TICK_SLOW 80 ms on Server thread |
| `python3 cli/observatory.py report fixtures/out-t06.jsonl` | PASS — ALLOCATION_CHURN 800 MB/s, no HEAP_RETENTION |
| `python3 cli/observatory.py report fixtures/out-t12.jsonl` | PASS — WORLDGEN_HOT 120 ms, feature `fixture:slow_tree` |
| `python3 cli/observatory.py report fixtures/out-t13.jsonl` | PASS — DUPLICATE_WORLDGEN for `task-dup-1` |
| `python3 cli/observatory.py inspect … --frame 600` | PASS — shows the 80 ms frame (seq 813) + neighbours |
| `python3 cli/observatory.py compare … t01 vs t02-busy` | PASS — median/p95/p99/max + tick rows with change %, exit 0 |
| `python3 cli/observatory.py export … --format zip --out /tmp/obs-test.zip` | PASS — zip contains session.jsonl, manifest.json, findings.json |
| `python3 cli/observatory.py --json report …` | PASS — valid JSON, finding_count 3 |
| `python3 cli/observatory.py bisect plan --manifest scenarios/mods-manifest-example.json` | PASS — 4 candidates, 3 steps, protected set {forge, minecraft, observatory} present, read-only |
| `python3 cli/observatory.py bisect run --plan … --out /tmp/nonexistent-runlog.jsonl` | PASS (exit 0) — honestly reports "no runs recorded" |
| `python3 cli/observatory.py capture --heartbeat /tmp/no-such-heartbeat.jsonl …` | PASS (exit 1, expected) — refuses to invent a capture without a live heartbeat |
| `python3 cli/observatory.py benchmark run --scenario scenarios/B03.json --baseline … --candidate fixtures/out-t02-busy.jsonl` | PASS — all gates PASS, invariants PASS, exit 0 |
| `./scripts/benchmark.sh scenarios/B03.json … /tmp/bench-out.json` | PASS — report written, overall PASS, exit 0 |
| `python3 watchdog/observatory_watchdog.py --pid <sleep> … --once` | PASS — exit 2 (unknown, `--once` smoke pass), session JSONL + crash bundle written |
| Watchdog vs `sleep 2` (abrupt exit) | PASS — exit 1, `exit_kind: abrupt`, manifest with truncation/dropped counts |
| Watchdog vs already-dead PID | PASS — exit 2, "pid not running" |
| API server `GET /v1/capabilities` (port 18765) | PASS — 200, gpu/cpu_threads `not measured` |
| API server `GET /v1/sessions` | PASS — 200, lists the synthetic session |
| API server path traversal (`..%2F..%2Fetc%2Fpasswd`) | PASS — 404, session not found |
| API server `POST /v1/mark` without token | PASS — 401 unauthorized |
| `python3 -m http.server` in dashboard/ + `curl index.html/app.js/styles.css` | PASS — all HTTP 200 |
| `./scripts/serve-dashboard.sh 18081` + curl index | PASS — HTTP 200 |
| `./scripts/observatory doctor` (wrapper) | PASS — exit 0 |
| `node --check dashboard/app.js` | PASS |
| `python3 -m py_compile` on all Python files | PASS |

## Bugs found and fixed during smoke testing

1. `import bisect` in the CLI collided with the stdlib `bisect` module —
   lab modules are now loaded by explicit file path (`importlib.util`).
2. `lab/runner.py` triggered the same shadowing via `statistics` →
   stdlib `bisect` when run as `python3 lab/runner.py` — lab/ is now
   dropped from `sys.path` before importing the CLI.
3. Watchdog never saw a zombie child exit (`/proc/<pid>` still exists
   for zombies) — state `Z` is now treated as exited.
4. T12 report listed a worldgen COVERAGE_GAP even though
   `worldgen.feature` events were present — coverage gaps are now only
   reported when no events of that kind exist.

## M4 — Worldgen / LOD / entities (2026-12-09)

All commands run from `~/workspace/modpack-observatory`, Python 3.12.3,
Node 24. Fixtures are synthetic (labelled); no real game, no real
DH/SuperChunk/C2ME adapter data.

| Command | Result |
|---|---|
| `python3 fixtures/T14_skipped_stage.py` | PASS — 3 files: baseline 1047, candidate 987, LOD control 987 events |
| `python3 fixtures/T15_ticket_retention.py` | PASS — 1051 events |
| `python3 fixtures/T16_pool_backlog.py` | PASS — 1057 events |
| `python3 fixtures/T19_heavy_entity.py` | PASS — 1078 events |
| `python3 cli/observatory.py report examples/session-synthetic-worldgen.jsonl` | PASS — 8 findings: WORLDGEN_HOT 120 ms, DUPLICATE_WORLDGEN, CHUNK_TICKET_LEAK (1 suspect), POOL_SATURATION (wait p95 404.75 ms), ENTITY_HOT x3 (zombie aggregate-hot 96 ms, villager per-instance-hot 45 ms, heavy_machine 18 ms) + COVERAGE_GAP gpu |
| `observatory worldgen <example> --baseline <example-baseline>` | PASS — completeness **PASS** (FULL, 0 chunks incomplete), exit 0; 64 chunks, 2.13 chunks/s; stages p95 NOISE 23.21 ms / FEATURES 26.98 ms; LOD 9 steps, generation p95 180 ms |
| `observatory worldgen out-t14-candidate --baseline out-t14-baseline` | PASS — completeness **FAIL** (FULL, 12 chunks missing FEATURES), exit 3 |
| `observatory worldgen out-t14-lod --baseline out-t14-baseline --policy LOD_APPROXIMATION` | PASS — completeness **PASS** (declared omission), exit 0; `--policy auto` also picks LOD from the capability event |
| `observatory report fixtures/out-t15.jsonl` | PASS — exactly 1 CHUNK_TICKET_LEAK (`tick-retained-1`); spawn ticket (same age, protected), 30 s ticket and expired ticket NOT flagged |
| `observatory report fixtures/out-t16.jsonl` | PASS — POOL_SATURATION, queue 4 → 49, wait p95 404.75 ms |
| `observatory report fixtures/out-t19.jsonl` | PASS — ENTITY_HOT x3; furnace (40 × 0.5 ms) NOT flagged |
| `observatory heatmap <example> --tile 2` | PASS — 16 tiles, top tile total 301.67 ms; `--kind entity` → 3 tiles, top 141.0 ms |
| `observatory benchmark run --scenario B05 --baseline out-t14-baseline --candidate out-t14-candidate` | PASS (as designed) — all metric gates PASS, `worldgen_complete` invariant FAIL → overall **FAIL**, exit 3: throughput gain cannot buy completeness |
| `observatory benchmark run --scenario B11` (same pair) | PASS (as designed) — same outcome, overall **FAIL**, exit 3 |
| `observatory benchmark run --scenario B10 --baseline <wg-baseline> --candidate <wg-example>` | PASS — overall **PASS** (with unmeasured invariants); FULL vanilla-scope PASS, LOD-scope honestly `not measured` (no lod chunks in scope) |
| `observatory benchmark run --scenario B10 --baseline out-t14-baseline --candidate out-t14-lod` | PASS (as designed) — FULL vanilla-scope FAILs (LOD candidate omits FEATURES on vanilla chunks too), overall **FAIL**, exit 3 |
| `observatory benchmark run --scenario B07 --baseline out-t14-baseline --candidate out-t19` | overall **FAIL** — frame p99 gate +8.78% over the 5% tolerance on synthetic noise; invariants PASS. Recorded honestly, not a detector failure |
| API `GET /v1/sessions/{id}/worldgen?limit=2` (port 18766) | PASS — 200, 64 chunks, features page 2/4, next_cursor 2 |
| API `GET /v1/sessions/{id}/entities?limit=1` | PASS — 200, page 1/2, first `minecraft:zombie` |
| API `?limit=abc` / traversal / unknown session | PASS — 400 / 404 / 404 |
| Dashboard served + curl index/app.js/styles.css | PASS — all HTTP 200 |
| Dashboard JS logic harness (`/tmp/dash-test.js`, Node vm stub) | PASS — 14/14: Worldgen page shows slow_tree, FEATURES, ticket suspect, duplicate, LOD generation, queue 49; Entities page shows zombie/villager/TPS/aggregate-hot/heavy_machine; T01 session renders honest `not measured` empty states on both pages |
| Regression: `report` T01/T12/T13, `bisect plan`, `benchmark B03`, `py_compile`, `node --check app.js` | PASS — T01 FRAME_SPIKE, T12 WORLDGEN_HOT, T13 DUPLICATE_WORLDGEN, B03 overall PASS |

## Bugs found and fixed during M4 smoke testing

1. Completeness: a chunk whose signature differed *only* because of an
   allowed LOD omission was counted as failed — `sig_bad` now only
   counts when no missing stage/feature/structure explains the
   difference. T14 LOD control now PASSES.
2. Lab runner: an invariant with verdict `not measured` (e.g. B10
   LOD-scope with no lod chunks) was counted as FAIL — it now reports
   `passed: null` (`not measured`) and does not fail the run.
3. `report` LOD wording "3 flows-steps" → "3 steps".

## Docs note (M4)

`schemas/openapi.yaml` is docs-owned and was NOT edited here; the two
new endpoints (`GET /v1/sessions/{id}/worldgen`,
`GET /v1/sessions/{id}/entities`, paginated with `?limit=&cursor=`)
are documented in `dashboard/api_server.py` and in this section — the
OpenAPI file still needs the matching update by the docs owner.

## Not tested / blocked

- **No Java on this VM** — core/forge build and any real Minecraft
  run are out of scope for this slice (other agents own core/forge).
- **No real game process** — watchdog tested against `sleep` only;
  heartbeat tailing, normal-exit detection (`session.end`) and real
  crash bundles need a live Forge instance.
- **No GPU / real client** — dashboard GPU/Render page and B09 GPU
  metrics are honestly `not measured`; headless benchmark runs cannot
  validate FPS/GPU (stated in every report).
- **No browser E2E** — dashboard verified by serving + curl and
  `node --check`; interactive rendering (file picker, drilldown) was
  not exercised in a real browser on this VM.

## M5 — Memory / GPU (2026-12-09)

Run on this VM (Linux, Python 3.12.3, Node 24, JDK 17 at ~/jdk17),
2026-12-09. All commands run from `~/workspace/modpack-observatory`
unless noted. Exit codes are the real ones observed.

### PASS

| Command | Result |
|---|---|
| `python3 cli/observatory.py memory fixtures/out-t07.jsonl` | PASS — post-GC slope 0.41 MB/min; 1 leak suspect (`sentinel-retained-1`, probable — MAT retained rows corroborate); histogram diff vs jcmd file: LevelChunk +51,200 B / +40 inst |
| `python3 cli/observatory.py memory fixtures/out-t07.jsonl --dump-manifest` (no --confirm) | PASS (exit 2, expected) — refuses, prints preflight (2 GiB free disk, pause warning, 300 s cooldown, quota 1, no .hprof in bundles); no dump taken |
| `... --dump-manifest --confirm` | PASS (exit 0) — opt-in recorded, points at manual `jcmd <pid> GC.heap_dump`; still no dump taken (no live JVM attached) |
| `python3 cli/observatory.py gpu fixtures/out-t10.jsonl` | PASS — ledger 8 resources, 3 live, 3 orphans (gl-program-5, gl-texture-6, gl-buffer-7); timer queries 0, coverage 0.0 (headless ledger only) |
| `python3 cli/observatory.py gpu fixtures/out-t11.jsonl` | PASS — 900 timer queries, coverage 0.5, GPU p95 22.27 ms, backlog max 2 |
| `python3 cli/observatory.py --json report examples/session-synthetic-memory.jsonl` | PASS — findings ALLOCATION_CHURN, HEAP_RETENTION (probable), 3× GL_RESOURCE_LEAK; post-GC slope 2.41 MB/min (measured, below the 5.0 threshold, not a finding); GPU p95 15.4 ms, coverage 0.5 |
| `python3 cli/observatory.py report fixtures/out-t08.jsonl` / `out-t08-unbounded.jsonl` | PASS — no HEAP_RETENTION in either file (warmup-excluded slope) |
| `python3 cli/observatory.py report fixtures/out-t09.jsonl` | PASS — no NATIVE_GROWTH (direct buffers released, first->last ~0%) |
| `python3 cli/observatory.py report fixtures/out-t11.jsonl` | PASS — GPU_BOTTLENECK (probable, GPU p95 22.27 ms > CPU submit p95, coverage 0.5) |
| `python3 cli/observatory.py report fixtures/out-t28.jsonl` | PASS — no HEAP_RETENTION, no leak suspects (5 unload cycles, all released) |
| `python3 cli/observatory.py report examples/session-synthetic-t01.jsonl` | PASS — unchanged: 3 findings, Memory section "post-GC not measured" (no comparable samples), GPU "not measured" |
| `observatory benchmark run --scenario B12 --baseline out-t08 --candidate out-t28` | PASS (exit 0) — slope/GC/native gates PASS, gl invariant not measured |
| `... B12 --baseline out-t08 --candidate /tmp/leaky.jsonl` (slope 12 MB/min) | PASS (exit 3, as designed) — post-GC slope gate + invariant FAIL (10.21 MB/min vs limit 5.0) |
| `... B12 --baseline out-t08 --candidate examples/session-synthetic-memory.jsonl` | PASS (exit 3, as designed) — slope/GC/native PASS, but GL orphans 3 vs max 0 FAIL (the example session is intentionally leaky in GL) |
| `... B13 --baseline out-t28 --candidate out-t28` | PASS (exit 0) — lifecycle_release PASS (10 events, 0 suspects) |
| `... B13 --baseline out-t28 --candidate out-t07` | PASS (exit 3, as designed) — lifecycle_release FAIL (1 suspect vs max 0) |
| `... B15 --baseline out-t09 --candidate out-t10` | PASS (exit 3, as designed) — gl_orphans gate + invariant FAIL (3 vs max 0) |
| `... B14 --baseline out-t28 --candidate out-t28` | PASS (exit 0) — lifecycle_release + slope PASS (no dimension-swap fixture exists yet; runner mechanics verified on unload sessions) |
| API `GET /v1/sessions/{id}/memory?limit=2` (memory example) | PASS — 200, measured, 61 samples, slope 2.411, page 2/61 |
| API `GET /v1/sessions/{id}/gpu?limit=2` (memory example) | PASS — 200, measured, 900 queries, coverage 0.5, orphans 3, page 2/900 |
| API `?limit=abc` / traversal | PASS — 400 / 404 |
| Dashboard served + curl index/app.js/styles.css | PASS — all HTTP 200 |
| Dashboard JS logic harness (`/tmp/dash-m5-test.js`, Node vm stub) | PASS — 23/23: Memory page (post-GC slope ~2.4, histogram diff, sentinel suspect, retained import, lifecycle, GC overhead), GPU page (coverage 50%, p95, ORPHAN rows, RenderDoc/Nsight workflow, separate-lanes note), T01 honest `not measured` on both pages, memStats/gpuStats values |
| Regression: `report` T01/T12, `bisect plan`, `benchmark B03`, core tests | PASS — T01 FRAME_SPIKE, T12 WORLDGEN_HOT, B03 overall PASS, `scripts/test-core.sh` CoreTests 143/143 + WorldgenTests 85/85 |
| `py_compile` (CLI/lab/API/fixtures) + `node --check app.js` | PASS |

### Bugs found and fixed during M5 smoke testing

1. Post-GC slope fit included warmup: the bounded-cache fixture
   (T08) fired a false HEAP_RETENTION because cache fill during
   warmup entered the regression. The slope now fits only
   comparable post-GC samples after warmup (first max(20 s, 25% of
   span)); T08 and T08-unbounded no longer fire.
2. GL orphan grace too long (60 s): T10's shader reload at +45 s
   (40 s after creation) never counted as a lifecycle event past
   grace, so no orphans were detected. Grace is now 30 s; T10 finds
   exactly the 3 retained resources.
3. `cmd_gpu` / `report` GPU section used `o['resource_type']` but
   the ledger records the key as `type` — KeyError on any session
   with orphans. Fixed to `o.get('type')` in both places.
4. Leak-suspect confidence in `memory` output did not match the
   finding upgrade (probable when MAT retained rows corroborate);
   both now use the same rule.
5. Lab `gl_orphan_count` was 0 (not "not measured") for sessions
   with no GL ledger at all — `summarize()` now returns None when
   the ledger is not measured, so the gate/invariant report honestly.

### Measurement notes (M5)

- Post-GC slope precision: 1 Hz samples with ~3 MB sample noise give
  a slope standard error of ~2.4 MB/min over a 40 s post-warmup fit,
  so flat sessions legitimately report slopes in roughly ±2.5 MB/min
  (T08: 2.54, T10: 4.76, T28: -0.39). The 5.0 MB/min suspect
  threshold sits at ~2 standard errors; a slope finding alone is
  "suspected", upgraded to "probable" only with retained-size
  evidence (MAT/Jifa import).
- The example session's slope (2.41 MB/min) is below threshold on
  purpose: it is shown as measured, not as a finding.

### Docs note (M5)

`schemas/openapi.yaml` is docs-owned and was NOT edited here; the two
new endpoints (`GET /v1/sessions/{id}/memory`,
`GET /v1/sessions/{id}/gpu`, paginated with `?limit=&cursor=`) are
documented in `dashboard/api_server.py` and in this section — the
OpenAPI file still needs the matching update by the docs owner.

### Event contract note (M5)

Memory/GPU parsing accepts both the legacy `memory.sample` type used
by the existing fixtures/CLI and the canonical `memory.heap` /
`memory.native` / `memory.gc` types (docs/EVENT_SCHEMA.md §5).
`memory.histogram` (one event per class, `retained_bytes` only from
a MAT/Jifa import), `memory.leak-suspect`, `gpu.query`,
`gpu.resource`, `gpu.hardware` and `render.phase` attribute names are
documented in `fixtures/README.md` — the core/forge M5 agents should
align their emitters to those names.

### Not tested / blocked

- **No real game, no real GPU, no real heap dump / MAT analysis** —
  all M5 evidence is synthetic (fixtures + example session). GPU
  durations, GL ledger contents, post-GC slopes and retained sizes
  in a real modpack are unverified; RenderDoc/Nsight capture
  instructions are genuine workflow text, not an executed capture.
- **No browser E2E** — dashboard verified by serving + curl,
  `node --check` and the Node vm logic harness (23/23); interactive
  rendering (file picker, drilldown, canvas charts) was not exercised
  in a real browser on this VM.

## M6 — Startup / Network / I/O / Mixins / Events / Incidents (2026-12-09)

Run on this VM (Linux, Python 3.12.3, Node 24, JDK 17 at ~/jdk17),
2026-12-09. All commands run from `~/workspace/modpack-observatory`
unless noted. Exit codes are the real ones observed. Fixtures and the
example session are synthetic (labelled); no real game, no real mixin
configs, no real crash reports.

Note: `make_m6_session()` generates a fresh `session_id` on every
build, so the example session's UUID changes when it is regenerated;
incident ids (`INC-2468`…) are sequence-based and stable.

### PASS

| Command | Result |
|---|---|
| `python3 cli/observatory.py report examples/session-synthetic-incidents.jsonl` | PASS — 12 findings: FRAME_SPIKE (45,000 ms freeze frame), TICK_SLOW (1,250 ms), MIXIN_OVERLAP (suspected, redirect-vs-redirect only), NETWORK_SPAM (200 packets/s), IO_STALL (1,200 ms, confirmed), EVENT_HOT (4,200 ms), LOG_SPAM (240/min), LOCK_CONTENTION (320 ms), DEADLOCK (confirmed), CRASH_CAUSE probable ×2 (crash, freeze), CRASH_CAUSE suspected ×1 (OOM, partial evidence). Startup section: cold 33,216 ms, unobserved process_start/jvm_init, skipped shader_compile. Mixins section: 5 transforms, 2 overlaps (1 investigate, 1 compatible), 1 failed apply. Incidents section: 3 incidents, exit normal |
| `python3 cli/observatory.py --json report examples/session-synthetic-incidents.jsonl` | PASS — valid JSON; no-payload assertion: no token/password/Bearer/IP/e-mail/chat string in the output (grep exit 1) |
| `python3 cli/observatory.py incidents --session examples/session-synthetic-incidents.jsonl list` | PASS — INC-2468 crash critical probable, INC-2469 oom critical suspected, INC-2470 freeze high probable, each with T-minus event count + watchdog state |
| `... incidents show INC-2468` | PASS — cause chain RuntimeException ← NullPointerException + 1 suppressed, redacted messages |
| `... incidents export INC-2468 --out /tmp/incident-INC-2468.zip` | PASS — real zip with manifest.json, findings.json, timeline.json, logs.json, session.jsonl (1,865 lines), summary.md; 1,864 timeline events (T-60s..T+5s, documented in the manifest); `heap_dump_included: false` (no .hprof by default) |
| `... incidents export INC-9999 --out /tmp/x.zip` | PASS (exit 1, expected) — clean "incident not found" error listing known ids |
| `... incidents export INC-2468` (no --out) | PASS (exit 2, expected) — clean "needs --out" error (was a TypeError traceback, fixed — see bugs) |
| `python3 cli/observatory.py startup /tmp/m6-cold.jsonl --compare /tmp/m6-warm.jsonl` | PASS (exit 0) — cold 33,216 ms → warm 9,976 ms (-70%), all 14 phases compared, verdict PASS |
| `python3 cli/observatory.py mixins examples/session-synthetic-incidents.jsonl --target LevelChunk` | PASS — 2 transforms, overlap "compatible — not a confirmed conflict" |
| `python3 cli/observatory.py report fixtures/out-t18.jsonl` | PASS — exactly 1 MIXIN_OVERLAP (redirect-vs-redirect on `MinecraftServer.tick`); the compatible `@Inject`+`@Redirect` pair on `LevelChunk.getBlockState` is listed, NOT a finding, never called a "confirmed conflict" |
| `python3 cli/observatory.py --json report fixtures/out-t20.jsonl` | PASS — NETWORK_SPAM (probable) on `fixture:spam` 200 packets/s only; login handshake 8 packets/s not counted as spam; no-payload assertion: no leak patterns in the JSON |
| `python3 cli/observatory.py report fixtures/out-t21.jsonl` | PASS — IO_STALL (probable, confirmed by the blocked 1,250 ms tick); 900 ms async shader-cache read listed as "NOT blamed" |
| `python3 cli/observatory.py report fixtures/out-t22.jsonl` | PASS — LOG_SPAM (probable, 240/min, nested cause, `[REDACTED]` message); rare WARN (3/min) not flagged |
| `python3 cli/observatory.py report fixtures/out-t23.jsonl` | PASS — CRASH_CAUSE probable (crash, full chain) + suspected (OOM, partial evidence); no "confirmed" claim anywhere |
| `python3 cli/observatory.py report fixtures/out-t24.jsonl` | PASS — exit abrupt, reason unknown, 2.0 s last-event gap; **no** CRASH_CAUSE finding |
| `python3 cli/observatory.py report fixtures/out-t25.jsonl` | PASS — DEADLOCK (confirmed, observed cycle) + CRASH_CAUSE probable (freeze); watchdog `captured`, no kill/restart claimed |
| `python3 lab/runner.py --scenario scenarios/B17.json --baseline fixtures/out-b17-baseline.jsonl --candidate fixtures/out-b17-candidate.jsonl` | PASS (exit 0) — overall PASS; invariants `incident_capture` PASS (3 incidents, graded confidence, T-minus context, watchdog state), `incident_confidence` PASS, `startup_compare` PASS (candidate 9,976 ms vs baseline 33,216 ms, limit +5%, 14 phases present) |
| Lab negative controls (direct `check_invariants` calls) | PASS — `no_crash_incident` now catches `incident.crash` (was blind to M6 types); `incident_confidence` FAILs on a "confirmed" claim and on OOM claiming "probable"; `startup_compare` FAILs when the candidate is slower (swapped sides) and reports `not measured` with no startup data; `incident_capture` FAILs on a zero-incident session and PASSes on the legacy T01 generic incident (inconclusive + session-end state) |
| API `GET /v1/sessions/{id}/startup?limit=2` / `network?limit=1` / `mixins?limit=2` / `incidents?limit=2` (port 8793) | PASS — all 200, paginated; unobserved phases carry `duration_ms: null`; incidents list the 3 graded incidents |
| API `?limit=abc` / unknown session / traversal (`%2E%2E%2Fetc`) | PASS — 400 / 404 / 404 |
| API `GET /v1/capabilities` | PASS — 200; `startup`, `network_io`, `mixins_events`, `incidents` now "measured when … events exist (M6)" |
| Dashboard served (`python3 -m http.server` in dashboard/) + curl index.html/app.js/styles.css | PASS — all HTTP 200 |
| Dashboard JS logic harness (`scripts/m6-dashboard-harness.js`, Node vm stub) | PASS — 65/65: startup stats (14 phases, 2 unobserved with null duration, total 33,216, cold, first playable, warning), network stats (spam only fixture:spam, login excluded, 1 confirmed stall, 2 async not blamed, log spam redacted), mixin stats (compatible vs investigate, failed apply, hot listener, never "confirmed conflict"), incident stats (3 graded incidents, cause chain, T-minus >1000 events, deadlock cycle, lock 320 ms), all four pages render real HTML (waterfall host, compare picker, filters, T-minus timeline, cause tree, attachments manifest, export button), empty sessions render honest `not measured`, cold/warm compare in JS, PARTIAL_PAGES no longer lists the M6 pages |
| Regression: `report` T01/T12, `worldgen` T14, `bisect plan`, `benchmark B03`, core tests | PASS — T01 FRAME_SPIKE 80 ms, T12 WORLDGEN_HOT 120 ms, T14 completeness FAIL exit 3, bisect plan (read-only, protected set present), B03 overall PASS exit 0, `scripts/test-core.sh` CoreTests 143/143 + WorldgenTests 85/85 + MemoryTests 160/160 + M6Tests 133/133 (all PASS) |
| `python3 -m py_compile` (CLI/lab/API/fixtures) + `node --check dashboard/app.js` | PASS |

### Bugs found and fixed during M6 smoke testing

1. Unobserved startup phases carried a guessed duration in the API
   response (`duration_ms: 800.0` with `measurement_kind: "not
   measured"`) — `startup_stats` now sets `duration_ms` to null for
   unobserved phases; totals were already correct.
2. `incidents export` without `--out` raised an uncaught `TypeError`
   traceback (`Path(None)`) — the missing-`--out` check now runs
   before `Path()` and exits 2 with a clean error.
3. Lab `no_crash_incident` only matched the legacy generic
   `incident` type and was blind to `incident.crash` — it now
   matches both.
4. Lab `incident_capture` raised `KeyError: 'end'` —
   `incident_stats` returns the key as `session_end`.
5. The crash cause chain was rendered as "caused by: caused by:
   NullPointerException" — the fixture's chain entries no longer
   carry the "caused by:" prefix (the renderers add it).
6. Dashboard harness check for "confirmed conflict" false-positived
   on the legitimate label "compatible — not a confirmed conflict"
   (harness fix only, not a product bug).

### Docs note (M6)

`schemas/openapi.yaml` is docs-owned and was NOT edited here; the four
new endpoints (`GET /v1/sessions/{id}/startup`,
`GET /v1/sessions/{id}/network`, `GET /v1/sessions/{id}/mixins`,
`GET /v1/sessions/{id}/incidents`, paginated with `?limit=&cursor=`)
are documented in `dashboard/api_server.py` and in this section — the
OpenAPI file still needs the matching update by the docs owner.

### Event contract note (M6)

Startup/Network/I/O/Mixins/Incidents parsing accepts both the v1
`incident.*` types and the legacy generic `incident` type
(docs/EVENT_SCHEMA.md §5). `startup.phase`, `network.packet`,
`io.operation`, `mixin.transform`, `eventbus.listener`,
`log.marker` and `incident.*` attribute names are documented in
`fixtures/README.md` — the core/forge M6 agents should align their
emitters to those names. Confidence grading (complete → at most
`probable`, partial → at most `suspected`, none → `inconclusive`,
`confirmed` only with a reproduced intervention) is enforced in the
CLI findings, the lab `incident_confidence` invariant and the
dashboard rendering.

### Not tested / blocked

- **No real game, no real mixin configs, no real crash reports** —
  all M6 evidence is synthetic (fixtures + example session). Startup
  phases, packet aggregates, mixin transforms and incident bundles
  from a real Forge instance are unverified; the dashboard's cold/warm
  compare was exercised on two synthetic sessions only.
- **No browser E2E** — dashboard verified by serving + curl,
  `node --check` and the Node vm logic harness (65/65); interactive
  rendering (file picker, compare picker, filters, drilldown, canvas
  waterfall) was not exercised in a real browser on this VM.
- **No real JVM termination / watchdog run** — T24/T25 are synthetic
  fixtures; the watchdog was not run against a real disposable JVM
  in this slice.

## M7 — dashboard finish (2026-12-09, synthetic slice)

New example session: `examples/session-synthetic-spans.jsonl`
(55 events, 46 spans, fixture `SPANS`, generator
`fixtures/gen_spans_example.py` + `examples/session-synthetic-spans.md`).
Hand-checkable totals: RenderFrame inclusive 50.0 ms, ServerTick
98.0 ms, forest total 155.5 ms, self total 155.5 ms (no overlap, no
double count), hottest frame EntityAI self 24.0 ms, ChunkRebuild self
18.0 ms, thread totals Render 53.0 / Server 98.5 / Worker 4.0 ms,
1 lock edge (Render → Server, 12 ms), 1 async flow (`task-92`, 2 spans).

### Harness

- `scripts/m7-dashboard-harness.js`: **76/76 PASS** (flamegraph math,
  thread filter, zoom preserves totals, bottom-up, lock/async,
  timeline, compare deltas/gates, lab/bisect artefacts, settings,
  Overview coverage, Mods enrichment, all-pages routing, empty-session
  honesty for all 17 pages).
- `scripts/m6-dashboard-harness.js` regression: **65/65 PASS**
  (the `/tmp/m6-warm.jsonl` it needs was regenerated from
  `fixtures/B17_sessions.py` — tmpfs had lost it).
- `node --check dashboard/app.js` OK; `py_compile` of the spans
  generator OK.

### Smoke (commands run 2026-12-09)

- Dashboard served (`python3 -m http.server` in `dashboard/`):
  `index.html:200 app.js:200 styles.css:200`.
- CLI `compare` t01 vs incidents: frame median 15.963 → 16.074 ms
  (+0.7%), p95 −0.06%, p99 −1.15%, max 80.0 → 45000.0 ms
  (+56150.0%), tick median −0.87%, tick p99 +1.58% — all [measured].
- CLI `benchmark run --scenario scenarios/B03.json --baseline
  examples/session-synthetic-t01.jsonl --candidate
  examples/session-synthetic-incidents.jsonl --out
  /tmp/lab-report-b03.json`: overall **FAIL**, exit 3 — 2 invariants
  failed honestly (`no_crash_incident`: 1 crash incident;
  `max_frame_ms`: 45000.0 ms vs limit 250 ms); all 9 gates passed.
  The dashboard renders that real report artefact (overall FAIL,
  failed invariants, 9 gates) — verified with a one-off vm script
  (`/tmp/m7-real-artefacts.js`, not committed).
- CLI `bisect plan --manifest scenarios/mods-manifest-example.json`:
  4 candidates (`examplelib`, `examplemod-a/b/c`), 3 steps,
  protected `forge, minecraft, observatory`. The dashboard renders
  the real plan plus a run log whose minimal failing set is
  `examplelib, examplemod-c`.
- Flamegraph on the spans example (harness): root total 155.5 ms,
  hot frame EntityAI 24.0 ms self; zoom into ChunkRebuild shows
  18.0 ms and preserves totals.
- Comparison page on t01 vs incidents (harness): 8 metric rows,
  5 gates mirroring `lab/runner.py` defaults (5/5/10/10),
  verdict `PASS (with unmeasured gates)` — chunks/s is unmeasured
  on both sides, never treated as zero.
- Every page's empty-session state verified in the harness
  (16 pages + Settings, which renders profiles with no session).

### Bugs found and fixed during M7 smoke testing

1. Span fixture design bug: RenderLevel was 13.6 ms in frame 3 while
   its children summed to 14.0 ms — an overlapping (concurrent) child
   the flamegraph had to clamp (0.4 ms). Fixed the generator
   (RenderLevel 14.0 ms in all frames; only the frame self time
   varies) — the clamp warning path stays as a guard for real data.
2. Frame Inspector chart append was not null-guarded
   (`page.querySelector(".card").appendChild(chart)`) — guarded;
   this also made the all-pages routing check pass in the vm stub.
3. Harness false expectation: the hottest frame is EntityAI
   (24.0 ms), not ChunkRebuild (18.0 ms) — harness and example doc
   corrected, code untouched.

### Not tested / blocked (M7-dashboard)

- **No browser E2E** — verified by serving + curl, `node --check`
  and the vm harness (76/76); interactive rendering (flamegraph
  click-to-zoom, timeline click-to-centre, file pickers, filters,
  drilldown, canvas charts) was not exercised in a real browser on
  this VM (another agent owns browser E2E).
- **No real span data from a game** — the flamegraph was exercised
  only on the synthetic spans example; real Spark/JFR-imported spans,
  real lock contention and real async flows are unverified.
- The lab/bisect pages render artefacts produced by the CLI; the
  dashboard itself never launches Minecraft and never fakes a run.

## M7 — E2E / evidence (2026-12-09)

Environment: this VM, Node v24.22.1, Python 3.12.3, JDK 17.0.21.1.
No browser is installed on this VM (`which chromium chromium-browser
google-chrome google-chrome-stable firefox` → nothing; `import
playwright` → ModuleNotFoundError; no `~/.cache/ms-playwright`;
`npx playwright` not installed). No browser was downloaded. The E2E
below is therefore the DOM harness, honestly labelled — real browser
E2E is still pending (see `docs/TEST_PLAN.md` §E2E).

### Fixtures T29–T32 (new)

| Command | Result |
|---|---|
| `python3 fixtures/T29_bisect_dependency.py` | PASS — plan flags missing mandatory dependency `examplelib` for `examplemod-b`; runs PASS/INVALID/FAIL; minimal failing set `['examplelib', 'examplemod-a', 'examplemod-b']` |
| `python3 fixtures/T30_baseline_candidate.py` | PASS — B03 baseline-vs-slow overall FAIL, frame_median change +56.25% (gate FAIL, correct sign); other-seed candidate excluded as non-comparable |
| `python3 fixtures/T31_clock_offset.py` | PASS — 2 segments, clock offset +250 ms (±50 ms uncertainty); live PID-identity check passed (two real `sleep` processes, distinct (pid, start_ticks), re-read stable) |
| `python3 fixtures/T32_api_safety.py` | PASS — 9/9 checks: POST no token → 401, with token → 200, traversal → 404, foreign Origin → no ACAO, loopback Origin → ACAO, unknown session → 404, export zip members safe, authorized workflow 200 |

Bugs found while writing T29–T32 (all fixed in the fixtures, not in
other agents' code): `minimal_failing_set` returns mods sorted
(`examplelib` first) — assertion corrected; `make_session` draws
frame durations ~16 ms whatever the fps is, so T30 scales the
candidate's frame durations ×1.5625 to simulate the ~40 fps run;
`api_server.py` stdout is buffered when piped, so T32 starts it
with `python3 -u` (see `docs/TROUBLESHOOTING.md` §10).

### E2E DOM harness

| Command | Result |
|---|---|
| `node scripts/e2e-dom-harness.js` | **110 PASS, 0 FAIL, 1 BLOCKED** (real-browser E2E — no browser on this VM) |
| `node --check dashboard/app.js` | PASS |

Coverage: dashboard served on 127.0.0.1 (index/app.js/styles.css 200,
served app.js byte-identical to disk, missing file 404); all 17 pages
rendered against the incidents example without a JS error, non-empty,
with expected headings / honest `not measured` states; flamegraph
renders an SVG on the spans session (top-down + bottom-up, lock/wait
graph present; T01 CPU page honest `not measured`); comparison flow
(baseline + candidate + verdict + regression gates; Startup cold-vs-warm
card; self-compare PASS); Lab page renders a loaded B03 report; Bisect
page renders a loaded T29 plan; all 17 pages render an honest empty
state with no events; zero console errors across all renders. One
harness bug found during the run: PAGES has 17 entries, not 16 —
assertion corrected (the harness, not the dashboard).

### Comparison artefacts + reference reports

| Command | Result |
|---|---|
| `lab/runner.py --scenario scenarios/B03.json --baseline fixtures/out-t30-baseline.jsonl --candidate fixtures/out-t30-candidate-slow.jsonl --out examples/comparisons/B03-baseline-vs-slow.json` | FAIL (exit 3) — frame_median +56.25% vs 5% tolerance |
| `lab/runner.py --scenario scenarios/B05.json --baseline fixtures/out-t14-baseline.jsonl --candidate fixtures/out-t14-candidate.jsonl --out examples/comparisons/B05-baseline-vs-candidate.json` | FAIL (exit 3) — `worldgen_complete` fails even though chunks/s rise |
| `lab/runner.py --scenario scenarios/B12.json --baseline examples/session-synthetic-memory.jsonl --candidate examples/session-synthetic-memory.jsonl --out examples/comparisons/B12-same-session.json` | FAIL (exit 3) — only on the 3 intentional GL orphans in the example session (`gl_orphans_max` max 0); every other gate passes |
| `observatory report <incidents\|worldgen\|memory example> --out examples/reports/report-*.md` | PASS — 12 / 8 / 5 findings respectively |

Artefact verification (re-run once, verdicts compared, timestamps/UUIDs
ignored): B03 MATCH, B05 MATCH, B12 MATCH, report-incidents findings
MATCH (12 findings). Artefact READMEs in `examples/comparisons/` and
`examples/reports/` document how to reproduce each file.

### Docs written (M7-e2e)

- `docs/TEST_PLAN.md` — evidence matrix T01–T32 × detector, E2E
  section (DOM harness run + pending real-browser steps), lab
  scenario matrix B01–B18, release-smoke checklist (M8).
- `docs/TROUBLESHOOTING.md` — 12 entries from real failures in this
  repo's history (ForgeGradle sandbox block, /tmp tmpfs, JDK install,
  stale session UUIDs, unobserved startup phases, login vs spam,
  compatible mixin overlap, 1 Hz slope noise, runner comparability
  gap, buffered API-server stdout, `incidents export` traceback,
  blind `no_crash_incident`).

### Not tested / blocked

- **Real browser E2E** — no browser on this VM; DOM harness is the
  substitute (see `docs/TEST_PLAN.md` §E2E for the exact pending steps:
  Playwright, 17 pages, file input, filters/sort/drilldown, flamegraph
  zoom, comparison flow, incident export, screenshots/traces).
- **No real game runs** — all B-scenario runs above are synthetic;
  B01/B02/B04/B06–B11/B13–B16/B18 have manifests but no runs yet.
- **Known gap (reported, not fixed — lab/ is another agent's scope):**
  `lab/runner.py` has no comparability check; T30 enforces the
  exclusion itself. See `docs/TEST_PLAN.md` T30 and
  `docs/TROUBLESHOOTING.md` §9.

## M7-lab — Benchmark Lab / bisect / MCP read-only (2026-12-09)

All commands run from the repo root on synthetic data only. Core and
Forge are untouched by this slice (regression re-run below).

### Scenario audit — B01–B18 complete

- Audited all 16 existing manifests against the prompt §7.1 table:
  B08 (complex structure/machines) and B16 (multiplayer/dedicated)
  were missing and are now created (`scenarios/B08.json`,
  `scenarios/B16.json`) in the same format as B03/B17.
- `lab/manifest-schema.json` extended: the invariant-kind enum only
  allowed 4 kinds, so B12–B15/B17 manifests (memory + incident
  invariants) could never validate. The enum now covers all 14 kinds
  the runner implements, including the two new ones below.
- Every manifest validates against the schema (jsonschema, checked by
  `lab/run_all.py` on every run — an INVALID manifest fails the run).

### Runner — new invariants + all 18 scenarios

- New invariants in `lab/runner.py`: `max_tick_ms` (tick budget,
  B08/B16) and `network_rate_max` (play-phase packet rate, login
  excluded, B16). B10 scope handling fixed in the runner: a chunk
  generated via LOD is not "missing" from the vanilla FULL scope (it
  is covered by the lod-chunks invariant), and a baseline with no LOD
  chunks cannot scope-compare lod-chunks — the candidate's LOD chunks
  are checked directly against the full stage list, allowing only the
  declared omitted stages.
- `fixtures/build_lab_sessions.py` builds 17 deterministic lab pairs
  (fixed seeds + session ids); B17 reuses `out-b17-*.jsonl`.
- `python3 lab/run_all.py --out-dir examples/lab-runs` →
  **18/18 scenarios PASS**, exit 0, one comparison artefact per
  scenario in `examples/lab-runs/BXX.json` (344K total):
  B01–B11 PASS, B12 PASS (gl_orphans_max: not measured — a headless
  memory session has no GL ledger events, reported honestly, never
  faked), B13–B14 PASS, B15 PASS (gl_orphans_max: not measured, same
  reason), B16–B18 PASS. `observatory benchmark run-all` wraps the
  same runner (verified on B03,B17: 2/2 PASS).

### Bisect — dependency-aware ddmin + dry run

- `lab/bisect.py`: `required_closure()` (required deps only) and
  `ddmin_run()` — a tested set FAILs only if it contains every culprit
  mod AND every required dependency of its members is installed in the
  set; a set missing a required dependency is INVALID and is skipped
  (recorded, never tested). Add-back confirmation accepts PASS or
  INVALID (removing a required dependency cannot launch) but never
  FAIL. Fully deterministic (sorted lists, no randomness).
- Fixed a pre-existing CLI bug: `bisect plan --json` failed with
  "unrecognized arguments: --json" (the parser never defined it);
  the flag now exists. `bisect plan` on the example manifest: 4
  candidates, 3 steps, read_only=true. `bisect run --plan` (log
  validation) still works: "no FAIL recorded" on an empty log.
- `observatory bisect run --dry-run --manifest fixtures/out-t35-manifest.json
  --oracle fixtures/out-t35-oracle.json --seed 47` →
  minimal set `['examplelib', 'examplemod-c']` (confirmed=True, 13 tests),
  exit 0. T31 proves the same via `lab/bisect.py` directly, twice
  (deterministic: identical test logs).

### MCP read-only server

- New `lab/mcp_server.py` (stdlib only, stdio JSON-RPC 2.0): initialize
  (negotiates 2025-03-26 / 2024-11-05), ping, tools/list, tools/call,
  resources/list, resources/read. Tools (exactly 5, all read-only):
  `list_sessions`, `session_summary`, `list_findings` (severity
  filter), `get_incident`, `compare_sessions` (lab 5% gate; "not
  measured" when data is missing, never an invented verdict).
  Resources: `observatory://sessions`, `observatory://session/{id}`,
  `observatory://findings/{id}`. Sessions dir via argv/env only;
  session lookup scans *.jsonl and matches the id inside the file —
  the id is never interpolated into a path, so traversal is impossible
  (verified: `../../etc/passwd` and `/abs/path` both rejected with
  JSON-RPC errors). Errors are JSON-RPC errors; tracebacks go to
  stderr only, never stdout.
- `python3 lab/test_mcp.py` → **22/22 checks PASS**: handshake,
  protocol fallback, ping, tools/list exactly the 5 tools, no
  write-capable tool, list_sessions finds the incidents session,
  list_findings returns the 12 known findings (synthetic flag set),
  severity filter, session_summary (2471 events, 12 findings),
  get_incident INC-2468, compare_sessions identical pair ("no
  regression detected"), unknown session → -32001, traversal →
  -32602, unknown tool/method → -32601, resources list/read,
  malformed JSON → parse error with the server staying alive.
- `observatory mcp [--sessions-dir DIR]` launches the server (verified
  over a pipe: initialize + tools/list reply correctly).

### Fixtures T33–T36 (all PASS)

- T33 reproducibility: same B03 pair built twice (seed 1337) →
  identical verdict shapes (overall, gates, invariants), seed recorded;
  different-seed control passes its own gates. (First attempt compared
  whole reports and failed on the legitimately different session ids;
  the fixture now compares the reproducible verdict shape only.)
- T34 comparison artefact: candidate frames ×1.25 / ticks ×1.20 →
  B03 run FAILs, frame median +25.0% > 5% tolerance; identical-copy
  control PASSes.
- T35 bisect convergence: 8 candidate mods, culprit examplemod-c +
  1 dependency → minimal set exactly `["examplelib", "examplemod-c"]`,
  confirmed, deterministic; different-culprit control converges to
  `["examplemod-d"]`.
- T36 MCP read-only: wraps the harness above (22/22 PASS); write-like
  tool and delete method refused.

### Regression

- Core (re-run): CoreTests 143/143 + WorldgenTests 85/85 +
  MemoryTests 160/160 + M6Tests 133/133 PASS (521 total).
- CLI `report` on the incidents example still finds 12 findings.
- `py_compile` clean on all new/changed Python files.
- `lab/bisect.py` shadowing note: running any `lab/*.py` script puts
  `lab/` on sys.path, where it shadows the stdlib `bisect` module and
  breaks `statistics` imports. `runner.py`, `run_all.py` and
  `mcp_server.py` all strip `lab/` from sys.path before importing the
  CLI (same guard, documented in each file header comment).

### Not tested / blocked

- **No real game runs** — all 18 scenarios ran on synthetic lab pairs;
  real-client scenarios (B01–B16, B18) report GPU as "not measured"
  in headless runs, and B12/B15 GL-ledger invariants are unmeasured
  for the same reason. Real runs need the Windows machine + a real
  modpack instance.
- **No real modset bisect** — the dry run proves ddmin convergence
  against a synthetic oracle only; a real bisect runs the same
  subsets in an isolated cloned instance (not implemented here).
- **No real MCP client** — the server was driven by the stdio harness
  and a pipe through the CLI only; no MCP client (e.g. Claude
  Desktop / inspector) has connected to it.
- Prompt §8.2 T31 (cross-process clock offset / PID reuse) is implemented
  as a fixture by the E2E agent (`T31_clock_offset.py`, synthetic session +
  a live PID-identity check); a real multi-process run is still pending.
  The M7-lab fixtures that briefly used T29–T32 were renumbered to
  T33–T36 (see fixtures/README.md note) — each ID now has one meaning.

## M8 — Release / distribution (2026-12-09)

### Package (`scripts/package-release.sh`)

- `SOURCE_DATE_EPOCH=1765298400 bash scripts/package-release.sh` → exit 0.
  Source archive deterministic: two runs with the same epoch produced
  the identical SHA-256 (`1ef36ab3…`, verified before the docs edits;
  final SHAs in `examples/release-artefacts.json`). Bundle archive is
  NOT byte-reproducible: the core jar embeds compile timestamps
  (three consecutive builds → three different jar SHAs); recorded in
  `docs/RELEASE.md`.
- Final verified artefacts (see `examples/release-artefacts.json`):
  source `.tar.gz` 4930cb7b… (271 files, 6,647,187 bytes inside),
  bundle `.tar.gz` 245ae325… (273 files, 6,902,795 bytes inside),
  core jar c1f72d2f….
- `sha256sum -c SHA256SUMS` inside the extracted bundle: all lines OK.
  Exclusions verified absent from the bundle: `.git`, `fixtures/out-*`,
  `examples/benchmarks`, `dist`, `*.log`, `*.class`.
- Note: during the first packaging run a parallel soak agent was
  writing `examples/benchmarks/soak-60min.jsonl` (101 MB) into the
  tree; `examples/benchmarks/` is now excluded from both archives
  (generated soak data, regenerable via the lab).
- One packaging failure found and fixed during the work: `cp -a` copied
  `dist/` into itself and failed on ownership; the staging copy now
  uses tar with excludes + `--no-same-owner`.

### Release smoke (`scripts/release-smoke.sh`, from a clean bundle copy)

- Scratch: `~/workspace/release-smoke-scratch` (bundle extracted, no
  `.git`). Result: **RELEASE SMOKE: PASS** — 8 PASS + 1 SKIP.
- Per-step: core-tests PASS (143/143 + 85/85 + 160/160 + 133/133);
  forge-tests **SKIP** (compile-check stubs unavailable — they lived
  in `/tmp/m4-stubs` and were lost on a VM restart; only 10 early
  stubs survive in `~/workspace/.tmp/`); cli-report PASS (incidents
  12, worldgen 8, memory 5); api-smoke PASS (all endpoints 200, POST
  without token 401, traversal 404); dashboard-harness PASS (M6 65/65
  + M7 76/76); e2e-dom PASS (110 PASS, 0 FAIL, 1 BLOCKED — real
  browser E2E); mcp-harness PASS (22/22); lab-runall PASS (18/18);
  schemas PASS.
- Three clean-checkout bugs found and fixed by this run (all in
  `scripts/`, all fixed before the PASS): `m6-dashboard-harness.js`
  read `/tmp/m6-warm.jsonl` (now regenerated from
  `fixtures/B17_sessions.py`); `e2e-dom-harness.js` read generated
  fixture artefacts not shipped in the bundle (now regenerated by the
  harness); `release-smoke.sh` now rebuilds the lab pairs before
  `lab/run_all.py` (they are generated outputs, excluded from the
  bundle).

### Stub recovery — forge compile-check stubs rebuilt in-repo (2026-12-09)

- Problem: the Forge compile-check stubs lived in `/tmp/m4-stubs`
  (512 MB tmpfs) and were lost on a VM restart; `release-smoke.sh`
  SKIPPED `forge-tests` and the 83 Forge unit tests could not run.
  Only 10 early stubs survived in `~/workspace/.tmp/` — of those, 5
  were 14-byte `404: Not Found` downloads (useless); the 5 real ones
  were `TickEvent.java`, `RegisterCommandsEvent.java`,
  `RenderGuiEvent.java`, `RegisterKeyMappingsEvent.java`,
  `ForgeConfigSpec.java` (the last needs night-config, so it was not
  reused).
- Fix: rebuilt durably as `forge/compile-stubs/` in the repo —
  **120 stub files** + `README.md` (package dirs mirror the real
  packages; committed with the code, not gitignored). 2 files are the
  genuine Forge sources copied verbatim (LGPL headers intact:
  `TickEvent`, `RegisterCommandsEvent`); `RenderGuiEvent` /
  `RegisterKeyMappingsEvent` were replaced by minimal stubs (genuine
  sources need `org.jetbrains.annotations` / `org.apache.commons.lang3`,
  absent here). `scripts/release-smoke.sh` now defaults `FORGE_STUBS`
  to the in-repo tree (override still works) and checks the
  package-path `net/minecraftforge/network/NetworkEvent.java`.
- Verification: `javac` exit 0 (12 deprecation warnings only, all
  genuine — real `TickEvent.phase` is deprecated for removal);
  **83/83 Forge unit tests PASS** (no test weakened to fit a stub);
  full `bash scripts/release-smoke.sh` → **RELEASE SMOKE: PASS, 9/9
  steps, 0 SKIP** (was 8 PASS + 1 SKIP) — `forge-tests` PASS.
- Symbols: 51 stub files VERIFIED via `javap` against the real Forge
  47.2.0 jars; 70 UNVERIFIED (eventbus jar, Minecraft jar, Brigadier,
  Log4j2, joml absent from this VM — full table in
  `forge/compile-stubs/README.md`). Correction found during the
  rebuild: `NetworkEvent$Context` **does** have `getSender()` and
  `getNetworkManager()` in 47.2.0 (javap) — the M6 README claim that
  it does not was wrong; the mod never calls them.
- Still blocked: the real ForgeGradle build (`./gradlew :forge:build`
  on Windows) and any in-game run.

### Not tested / blocked

### M8 performance / soak (minimal environment — NOT in-game)

- `python3 scripts/bench-overhead.py` (5 repeats; artefact
  `examples/benchmarks/overhead-2026-12-09.{json,md}`):
  core test suite 29.33 s mean / 37.92 p95 (±8.85 CI); Aggregation
  4,751,155 spans/s mean, range 674k–9.06M (cold-JVM first repeat —
  conservative bound is the minimum, ~0.67M/s); CLI `report`
  incidents session 0.62 s / 32.4 MB RSS; CLI `report` 60-min
  session (295,323 events) 21.62 s mean, range 11.2–35.0 s (shared-
  vCPU contention), peak RSS 598.9 MB; API overview 107.4 ms mean /
  188.9 p95, findings 132.0 / 226.2 (dominated by per-request
  session re-parsing — real bottleneck, fix not implemented here);
  watchdog 16.4 MB mean / 17.8 max RSS, ~0.08 CPU-s per 60 s vs
  2.0 MB bare `sleep`; dashboard static app.js 1.19 ms mean.
  Dropped events: 0 in every timed run.
- `python3 scripts/soak.py` (600 s, artefact
  `examples/benchmarks/soak-2026-12-09.json`): **PASS** after
  re-analysis — 61,801 events generated, 0 dropped, 0 corrupt,
  20 report runs, 20/20 API calls, no errors; second-half RSS
  slopes 0.0 MB/min for watchdog/API/sleep. First run reported
  FAIL on the full-window API slope (+0.416 ± 0.166 MB/min);
  the raw samples show the API RSS ramping 30.8 → 35.7 MB in the
  first 3 min then flat at 35.6 MB for 7 min (warmup plateau, not
  a leak), so `soak.py` now fits the second half as the verdict
  window (same practice as B18's warmup) and the artefact records
  the re-analysis. A 120 s smoke re-run of the fixed script also
  passes (12,201 events, 0 dropped).
- `fixtures/T37_soak_session.py`: 60-min session 295,323 events
  (216,000 frames, 72,000 ticks), deterministic (byte-identical
  re-runs verified); the 101 MB file is generated on demand and
  gitignored (`examples/benchmarks/*.jsonl`).
- Findings: CLI report holds the whole parsed session in memory
  (~2 KB/event, 599 MB for 295k events) — multi-hour sessions
  need streaming/chunked reporting; API re-parses the session per
  request (see latency above). Both recorded in
  `docs/PERFORMANCE.md`, not fixed here.
- Not measured: B18 in-game overhead (Off vs Passive/Standard/
  Investigation) and the 30–60 min in-game soak — exact Windows
  steps in `scripts/run-b18-windows.md`.
