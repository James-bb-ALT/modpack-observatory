# fixtures — synthetic fault fixtures (dev-only)

All files here emit **labelled synthetic** session JSONL (`"synthetic": true`
+ `fixture_id`). They are never production data and must never be mixed
with real sessions. Each script is runnable standalone:

```sh
python3 fixtures/T01_render_delay.py [out.jsonl]
```

## Fixtures in this slice

| ID | Injected problem | Expected detection | Negative control |
|----|------------------|--------------------|------------------|
| T01 | 80 ms render-thread delay (sleep) | `FRAME_SPIKE` on Render thread, ~80 ms frame | Baseline session: no `FRAME_SPIKE` |
| T02 | 80 ms CPU busy-work vs 80 ms sleep (two files) | Similar wall time, distinct CPU time; busy frame CPU ≈ wall, sleep frame CPU ≈ 1.5 ms | — |
| T03 | Slow server tick > 50 ms | Tick outlier with tick ID/stage; client frames stay separate | No `FRAME_SPIKE` from the tick |
| T06 | Bounded allocation burst (800 MB/s) | `ALLOCATION_CHURN`; **no** `HEAP_RETENTION` (heap returns to baseline) | Post-burst heap plateau |
| T12 | Slow worldgen feature `fixture:slow_tree` (120 ms) | `WORLDGEN_HOT`, phase `FEATURES` + feature attribution | Other stages unchanged |
| T13 | Duplicate task `task-dup-1` executed twice | `DUPLICATE_WORLDGEN` for same (dimension, chunk, stage) | Coalesced/cancelled requests not flagged |
| T14 | 12/64 chunks missing `FEATURES` stage (3 files: baseline / candidate / LOD control) | `observatory worldgen --baseline` → completeness **FAIL** (12 chunks); benchmark B05/B11 invariant `worldgen_complete` FAILs even if chunks/s rise | LOD control (`out-t14-lod.jsonl`, policy `LOD_APPROXIMATION`, omission declared) → completeness **PASS** |
| T15 | Intentional ticket retention (modded ticket, age 900 s, active) | `CHUNK_TICKET_LEAK` suspect for `tick-retained-1` | Spawn ticket same age (protected type), 30 s-old ticket and expired ticket must NOT be flagged |
| T16 | Worker pool backlog (queue 4 → 49, wait p95 ≈ 425 ms, 8/8 workers) | `POOL_SATURATION` | Flat/shallow queue or idle workers must NOT fire it |
| T19 | Heavy entity/block entity (zombie aggregate-hot, villager per-instance-hot, heavy_machine 18 ms) | `ENTITY_HOT` for zombie, villager and heavy_machine, labelled aggregate- vs per-instance-hot | Furnace (40 × 0.5 ms) must NOT be flagged |
| T07 | Retained world/chunk sentinel (weak ref alive 5 GC cycles after world unload + grace) | `HEAP_RETENTION` leak suspect for `sentinel-retained-1` (confidence "probable" here — MAT retained rows corroborate; "suspected" without them) | Released sentinel on the same unload: lifecycle `released=true`, NO suspect |
| T08 | Bounded cache plateau (two files: bounded + unbounded-like with hard cap) | **No** `HEAP_RETENTION` in either file — post-GC live set plateaus after warmup (warmup excluded from the slope fit) | A genuine leak shows post-GC slope > 5 MB/min after warmup |
| T09 | Direct buffer allocate (10 s) / release (40 s) | Native/direct rises ~400 MB then returns to baseline — **no** `NATIVE_GROWTH` | A buffer leak would keep native_mb elevated to the end |
| T10 | GL create/delete + 3 intentionally retained (8 total, shader reload) | 3 × `GL_RESOURCE_LEAK` (gl-program-5, gl-texture-6, gl-buffer-7); deleted resources NOT flagged | GPU duration is **not measured** here (no gpu.query events) — ledger only; headless |
| T11 | GPU workload, delayed non-blocking timer queries (age 3 frames, 1 per 2nd frame, coverage ≈ 0.5) | Real GPU p95 ≈ 22 ms > CPU submit p95 → `GPU_BOTTLENECK` (probable) | A session with no gpu.query events reports GPU as "not measured" (T01) |
| T28 | 5 repeated world/resource unload cycles, observatory only | **No** leak suspects, **no** `HEAP_RETENTION` — profiler memory stabilises (lifecycle `released=true` each cycle) | T07 in the same generator family DOES produce a suspect when a sentinel is retained |
| T18 | Two mixins on the same method (`LevelChunk.getBlockState`): `@Inject` p1000 + `@Redirect` p1000, same mod | Overlap listed as **compatible — not a confirmed conflict**; the redirect-vs-redirect pair on `MinecraftServer.tick` in the same file DOES raise `MIXIN_OVERLAP` (investigate) | The compatible pair must NOT produce a `MIXIN_OVERLAP` finding and must never be called a "confirmed conflict" |
| T20 | Network packet burst on `fixture:spam` (200 packets/s, `minecraft:custom_payload`) | `NETWORK_SPAM` (probable) on that channel only, correct channel/rate | Login-phase handshake traffic (8 packets/s) is never counted as spam; the output contains **no payload** — assert it: `observatory --json report out-t20.jsonl` must contain no payload/chat/credential/address string |
| T21 | Slow disk read (region, 1200 ms, `critical_path=true`) + correlated 1250 ms server tick; async shader-cache read 900 ms | `IO_STALL` (probable, confirmed by the blocked thread) for the region read | The 900 ms async read is listed as "NOT blamed" — no blocked thread, no stall finding |
| T22 | Repeated `NullPointerException:tick_entity` log marker (240/min, nested cause, redacted message) | `LOG_SPAM` (probable), deduped by fingerprint, nested causes + redacted snippet shown | Rare WARN marker (3/min) must NOT be flagged; the message must contain `[REDACTED]` and no token/IP/e-mail |
| T23 | Deliberate Java exception + isolated OOM (crash with cause chain + 1 suppressed, confidence "probable"; OOM with partial evidence, confidence "suspected") | `CRASH_CAUSE` probable for the crash, suspected for the OOM; incident bundle manifest records truncation counts | No finding may claim "confirmed" cause; no `.hprof` in any bundle by default; OOM killer is NOT asserted |
| T24 | External forced termination of a disposable JVM (frames stop at 48 s, `session.end` exit `abrupt`, reason `unknown`, 2.0 s last-event gap) | Durable trace recovered; exit shown as abrupt/unknown with the gap noted | **No** `CRASH_CAUSE` finding — an unknown exit reason stays unknown |
| T25 | Heartbeat freeze (45 s frame, deadlock cycle Render ↔ Server, UI disconnected) | `DEADLOCK` (confirmed — the wait cycle was observed) + `CRASH_CAUSE` probable for the freeze; watchdog state `captured` | No automatic kill/restart is ever claimed; idle workers are not a deadlock cycle |
| T33 | Same B03 scenario run twice, same seed (fixed session ids) | Both comparison artefacts identical (overall, gates, invariants); seed recorded in both | A run with a different seed still passes its own gates (reproducibility is determinism, not forcing a regression away) |
| T34 | Baseline vs candidate with every frame ×1.25 and tick ×1.20 | B03 run **FAILs** on the frametime gate (frame median +25.0% > 5% tolerance); artefact records the regression | Baseline vs an identical copy **PASSes** — the gate must not fire on identical runs |
| T35 | Bisect dry run: 8 candidate mods, culprit `examplemod-c` requires `examplelib` | ddmin converges to exactly `["examplelib", "examplemod-c"]`, add-back confirmed, deterministic (13 tests, 6 INVALID skips) | A different culprit (`examplemod-d`) converges to a different set (`["examplemod-d"]`) — the reduction follows the oracle, not the manifest |
| T36 | MCP read-only (lab/test_mcp.py stdio harness) | 22/22 checks PASS: handshake, exactly 5 read-only tools, 12 known findings on the incidents example, unknown session → JSON-RPC error, traversal rejected | A write-like tool (`write_session`) and a delete method are rejected with JSON-RPC errors; stdout stays a clean protocol channel |
| T37 | Soak session generator (deterministic, seed 1337): 60 frames/s + 20 ticks/s + 1 memory.sample/s + GC/30 s + worldgen chunks, streamed to file | 60-min session: 295,323 events, 216,000 frames, 72,000 ticks; CLI `report` parses it with 0 malformed lines; re-running with the same seed is byte-identical | A 10-min session is NOT a 60-min soak — the accelerated file tests content scale, not wall-clock endurance (see `scripts/soak.py`) |

> **Note on fixture IDs (resolved 2026-12-09):** the prompt's §8.2 table assigns T29 to a
> bisect-dependency fixture, T30 to a baseline/candidate speed difference, T31 to cross-process clock
> offset and T32 to API auth/CORS/traversal — that mapping is canonical and implemented as
> `T29_bisect_dependency.py`, `T30_baseline_candidate.py`, `T31_clock_offset.py`, `T32_api_safety.py`
> (rows at the end of the table below). The M7-lab fixtures that briefly used T29–T32 were renumbered
> to T33 (reproducibility), T34 (comparison artefact), T35 (bisect convergence), T36 (MCP read-only);
> each ID now has exactly one meaning. The earlier claim that clock-offset/PID-reuse "remains open"
> is superseded: `T31_clock_offset.py` implements it (synthetic session + a live PID-identity check
> against real `sleep` processes).

## Lab session pairs (M7)

`fixtures/build_lab_sessions.py` builds deterministic baseline/candidate
pairs (`out-lab-bXX-{base,cand}.jsonl`, fixed seeds and session ids) for
`lab/run_all.py`, which runs all 18 scenarios B01–B18 and writes one
comparison artefact per scenario to `examples/lab-runs/BXX.json`.
B17 reuses `out-b17-{baseline,candidate}.jsonl`. B10's candidate is a
worldgen session with `lod=True, lod_chunks=4`: the first 4 chunks are
`lod:true` with FEATURES omitted by design (compared under
LOD_APPROXIMATION), the other 60 under FULL. `gen_synthetic.py`
`make_worldgen_session(..., lod_chunks=N)` implements that split.
| T29 | Bisect: culprit `examplemod-b` crashes only WITH mandatory dep `examplelib` (absent from the manifest) | `bisect plan` flags the missing mandatory dependency; runs classify as PASS / **INVALID** (subset without the dep) / FAIL (pair reproduces); minimal failing set is the interaction pair, never the culprit alone | The INVALID subset is never counted as a reproduction |
| T30 | Baseline/candidate known speed difference (same seed 1337, candidate frame durations ×1.5625 ≈ 40 fps) | Lab runner B03 → overall **FAIL**, `frame_median_ms` gate FAIL with change +56.25% (correct sign: candidate slower) | A candidate with a different seed (999) is excluded as **non-comparable** and never scored — the runner itself has no comparability check (known gap, see `docs/TEST_PLAN.md` T30) |
| T31 | Cross-process clock offset / process restart (segment 1 pid 1234 → segment 2 pid 5678, clock +250 ms) | Session shows two distinct process identities + `process.restart` + `clock.offset` (`uncertainty_ms` 50); cross-segment comparisons labelled uncertain | Live PID-identity check: two real `sleep` processes have distinct (pid, start_ticks); re-reading the same process is stable — a reused PID after a restart is a NEW process |
| T32 | API unauthorized / CORS / path traversal / export zip safety (live server on 127.0.0.1) | POST without token → 401; POST with token → 200; traversal `../secret` → 404; foreign Origin gets no ACAO; loopback Origin gets ACAO; unknown session → 404; export zip members are safe relative paths (9/9 checks) | A denied request leaks no session data in its body |

`gen_synthetic.py` is the shared generator (seeded, deterministic);
`make_worldgen_session()` emits the 1.20.1 ChunkStatus stage list,
features, structures, tickets, queues, LOD steps and entity samples.
`make_memory_session()` emits 1 Hz memory samples (heap/post-GC/RSS/
native/VRAM/direct), GC pauses, heap histograms (baseline + current),
weak-ref lifecycle observations, GL ledger events, timer queries and
render phases. **Event contract (M5):** memory samples accept both
the legacy `memory.sample` type and the canonical `memory.heap` /
`memory.native` / `memory.gc` types (docs/EVENT_SCHEMA.md §5);
`memory.histogram` is one event per class (`class`, `instances`,
`shallow_bytes`, optional `retained_bytes` only from a MAT/Jifa
import, `histogram_set` baseline/current); `memory.leak-suspect`
carries `weak_ref_alive`, `gc_cycles_since_release`, `grace_s`;
`gpu.query` carries `duration_ms`, `query_age_frames`, `backlog`,
`available`; `gpu.resource` carries `resource_id`, `resource_type`,
`action` (create/resize/delete), `estimated_bytes`, `owner`.
`make_m6_session()` emits 14 startup phases (cold total
~35.2 s, warm × 0.3 with `cache_hit`; `process_start`/`jvm_init`
`unobserved`), network packet + disk I/O aggregates, mixin transforms,
EventBus listeners, log markers, lock/deadlock events and
`incident.crash` / `incident.oom` / `incident.freeze` markers.
**Event contract (M6):** `startup.phase` carries `phase`,
`start_offset_s`, `duration_ms` (absent when `measurement_kind` is
`not measured` — pre-entrypoint phases are never timed),
`status` (`ok`/`warning`/`error`/`skipped`/`unobserved`),
`mod_id`, `cache_hit`; `network.packet` and `io.operation` are
aggregates only — no payload, chat, credential or address is ever
stored; `mixin.transform` carries `target_class`, `target_method`,
`injection`, `priority`, `outcome`, `error`; `eventbus.listener`
carries `owner`, `event_type`, `calls`, `total_ms`, `self_ms`;
`log.marker` carries a `fingerprint`, `rate_per_min`,
`nested_causes`, `suppressed` and a redacted snippet only;
`incident.crash`/`incident.freeze`/`incident.oom`/`incident.deadlock`
carry `kind`, `severity`, `confidence` (graded from the evidence:
complete → at most `probable`, partial → at most `suspected`,
none → `inconclusive`; `confirmed` needs a reproduced intervention),
`cause_chain`, `suppressed`, `evidence` (crash_report/hs_err/
heap_dump/truncated) and `watchdog_state`. The legacy generic
`incident` type is still accepted by the CLI/lab/dashboard.
Run `python3 cli/observatory.py report <file>` on any fixture output to
see the findings the CLI derives from it.
