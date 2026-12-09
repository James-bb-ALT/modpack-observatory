# observatory-forge — Modpack Observatory, Forge 1.20.1 module

Minecraft **1.20.1**, Forge **47.2.0** (pinned exactly), Java **17**,
official mappings (mojmap 1.20.1), ForgeGradle **6.0.21**, Gradle wrapper **8.5**.

> ForgeGradle 6.0.21 is applied via the buildscript classpath (see
> `forge/build.gradle` header): its plugins-DSL marker artifact is no
> longer published anywhere (both the Plugin Portal and
> `maven.minecraftforge.net` list only 7.0.x markers as of 2026-12-09),
> while the main `ForgeGradle:6.0.21` artifact still is. Same pinned
> version, different resolution path.

This module is the in-game collector of Modpack Observatory (milestone M1
of the master prompt, `docs/PROMPT_ORIGINAL.md` §§3–5, 8.1, 9). It is
observational only: **no auto-fix, no mutation of other mods' configs, no
network, no telemetry**. Session data is written to local disk only
(`<gameDir>/observatory/sessions/<session-id>/`).

## Build

Requirements: JDK 17, internet access (first build downloads Forge,
Minecraft, mappings and decompiles them — allow 10–30 min on a slow
machine; later builds are incremental).

```bash
cd <repo root>
./gradlew :forge:build          # compile, test, build reobfuscated JAR
./gradlew :forge:test            # unit tests only (pure-Java Stats tests)
./gradlew :forge:runClient       # dev client
./gradlew :forge:runServer       # dev dedicated server
```

The built JAR lands in `forge/build/libs/observatory-forge-0.1.0.jar`.
Install it like any Forge mod (client and/or dedicated server, no hard
dependencies).

> **Note on the root `settings.gradle`:** no settings file existed when
> this module was written (checked 2026-12-09; `core/` had no build file
> either), so the forge agent created the root `settings.gradle` including
> `:core` and `:forge`. The core agent owns `core/build.gradle`. If the
> core agent replaces the root settings file, keep both `include` lines.
> If that ever conflicts, `forge/` can also build standalone with its own
> `settings.gradle` (`rootProject.name = 'observatory-forge'`,
> no `include` lines) — the forge `build.gradle` does not depend on `:core`.

## What is implemented (M1 slice + M4 worldgen/LOD slice + M5 memory/GPU slice + M6 startup/network/I-O/EventBus/mixins/incidents)

| Area | Implementation |
|---|---|
| Frame timing | `client/FrameTracker` — frame interval from successive `RenderLevelStageEvent.Stage.AFTER_LEVEL` events; level-render CPU time from `AFTER_SKY` → `AFTER_LEVEL`; FPS, p50/p95/p99/max, 1% low (mean of slowest 1%), over-budget count |
| Tick timing | `TickTracker` — `ServerTickEvent` + `ClientTickEvent` START/END, MSPT p50/p95/p99/max, TPS per window, ticks > 50 ms; client and server tracked independently |
| Memory/GC | `MemoryTracker` — `MemoryMXBean` heap/non-heap, GC beans, direct buffers, allocation rate via `com.sun.management.ThreadMXBean` (guarded; `n/a` when unavailable, never 0). M5 adds: metaspace/code-cache/class-loading, mapped buffers, GC causes (JMX notifications), GC overhead %, RSS from Linux `/proc` (`VmRSS`), system total/free, NMT status; events are canonical `memory.sample` + `memory.gc` (keys match `core/MemoryStats`) |
| Lifecycle / leak suspects | M5 `LifecycleWatcher` — weak-ref sentinels on level/chunk unload + entity removal; suspect only after grace period AND GC threshold; reload counting. `HeapDumpGate` — opt-in/cooldown/quota/disk preflight for manual heap dumps |
| GPU / GL | M5 `client/GpuTimerQueries` — `GL_TIME_ELAPSED` pool (LWJGL 3.3.1, verified symbols), non-blocking delayed reads, no `glFinish`; `client/GlLedgerTracker` — ledger engine + reflective texture count (per-object GL events not measured, no mixin); `adapters/RenderAdapters` — Embeddium + Oculus detection-only (`PARTIAL` when installed). VRAM is **not measured** (no NVML/WDDM API bundled) |
| Mod attribution | `ModAttribution` — Forge mod list → modId, display name, version, jar path, SHA-256, top-level packages; owner lookup only by exact code-source jar match, else `unknown`/`vanilla`/`framework`/`shared` |
| Session recorder | `SessionRecorder` — JSONL events (schema_version 1, field names per prompt §3.3) on a background writer thread, bounded 4096-event queue with drop counter, `session.json` manifest + `mod_index.json`; M4 adds generic `recordEvent()` and `recordCapability()` (the latter with `measurement_kind="not measured"`); M5 emits `memory.sample`/`memory.gc`/`memory.leak-suspect`/`gpu.query`/`gpu.resource` |
| Startup | M6 `StartupTracker` + `StartupWaterfall` — real FML/Forge lifecycle phases, pre-entrypoint phases `unobserved`, client menu/first-frame markers; events `startup.phase` / `startup.waterfall` / `startup.registry` |
| Network | M6 `NetworkTracker` + `PacketStats` — custom-payload counts + bytes only (no payload field anywhere), per-second rates, login separated, sampling, 1 Hz `network.aggregate`; per-channel attribution **not measured** |
| I/O | M6 `IoTracker` + `IoStats` — chunk/level save-load counts + dispatch time; disk latency/bytes **not measured**; log-spam fingerprinting (normalise after 5 repeats, secrets redacted, bounded 1024) |
| EventBus | M6 `EventBusProfiler` — self-reported timings of this mod's own handlers only, heaviest ranking, profiling windows; listener enumeration **unverified** (probe reports `unsupported`) |
| Mixins | M6 `MixinIndexCollector` + `MixinIndex` — config-level index from mods.toml + jar scan, no Mixin classes loaded; overlap is an **indicator only**, injection detail `unsupported` |
| Incidents | M6 `IncidentRecorder` + `IncidentRing` — chained uncaught handler, heartbeat freeze detection (PLAYING only), deadlock probe on freeze, rate-limited thread dumps, bounded T-minus ring; never restarts/kills the game |
| Commands | `ObservatoryCommands` — `/observatory status\|start\|stop\|mark\|snapshot\|export\|open\|help` plus `/observatory worldgen <status\|heatmap\|tickets\|completeness>` (read-only, level 0) plus M5 `/observatory memory <status\|histogram\|leaks\|dump>` and `/observatory gpu <status\|ledger>` (`dump` is opt-in + operator level 2) plus M6 `/observatory startup\|network\|mixins [target]\|incidents <list\|show <id>>` (read-only, level 0); mutating commands need operator level 2 |
| HUD | `client/ObservatoryHud` — FPS, frametime p50/p95, 1% low, MSPT/TPS, heap, allocation rate, GC, recording status, frametime sparkline with budget line; M4 adds worldgen chunks/s, loaded/duplicate/at-FULL counts, top live entity type, LOD backlog and adapter statuses; M5 adds post-GC live set, RSS, GC overhead, GPU level-render time (p95), GL ledger totals, active renderer, lifecycle suspects; M6 adds startup phase, packet rate, I/O ops, incident count, mixin overlaps, heaviest EventBus listener (16 lines); refreshes at 4 Hz (configurable 1–10 Hz), in-world only |
| Keybinds | `client/ObservatoryKeybinds` — F9 toggle HUD, F8 mark event (rebindable, "Modpack Observatory" category) |
| Config | `ObservatoryConfig` — mode `OFF`/`PASSIVE`/`STANDARD`/`INVESTIGATION` (default `PASSIVE`), slow-frame/tick thresholds, frame budget, session size cap, HUD toggle/rate, auto-record flag; M4 adds worldgen/ticket/completeness/LOD settings (see below); M5 adds lifecycle/heap-dump settings (common) and GL/timer-query/render-adapter settings (client); M6 adds 14 startup/network/I-O/EventBus/mixin/incident settings (common, see below) |
| Tests | `StatsTest` — JUnit 5 tests for percentile/ring-buffer math (pure Java); `FeatureTrackerTest` + `WorldgenStatsTest` — M4 pure-logic tests; M5 adds `MemoryTrackerTest` + `LifecycleWatcherTest` + `HeapDumpGateTest` + `GlLedgerTest` + `GpuTimerPoolTest` (28 tests); M6 adds `StartupWaterfallTest` + `PacketStatsTest` + `IoStatsTest` + `MixinIndexTest` + `IncidentRingTest` + `EventBusProfilerTest` (35 tests) — total 83/83 |

## M4 — Worldgen / chunks / tickets / entities / LOD (prompt §4.5–§4.6)

Implemented in this slice, event-based, zero new mixins:

| Area | Implementation |
|---|---|
| Chunk lifecycle | `WorldgenTracker` — `ChunkEvent.Load` (new-chunk flag, status), `ChunkEvent.Unload`, `ChunkDataEvent.Load/Save` (async: reads only pos/status/tag presence, never touches the world), `ChunkWatchEvent.Watch/UnWatch` (counts only, never player identity). Per chunk: dimension, coords, status, generation flag. Bounded tracked set (default 8192, oldest evicted + counted), per-chunk events only in STANDARD+ with deep trace, capped at 100/s. 1 Hz `worldgen.aggregate` events carry loaded/generated/chunks-s/duplicates/at-FULL/data loads/watches. |
| Duplicate detection | `FeatureTracker.noteRequest()` — identity `(pipeline, dimension, chunk, stage, epoch)`; a load of a chunk already tracked as loaded counts as a duplicate load. Coalesced/cancelled requests are not visible at this layer, so a duplicate means "loaded twice" and needs human triage. |
| Completeness | `WorldgenStats` — highest `ChunkStatus` reached per tracked chunk vs the 12-stage 1.20.1 chain (`EMPTY … FULL`); `chunksAtFull` counts distinct chunks, never events. Policy in config: `STRICT` / `LOD_APPROXIMATION` / `LENIENT`. `/observatory worldgen completeness` reports it. |
| Heatmap | `WorldgenStats` — tiles of 32×32 chunks (configurable), top 10 by loads, via `/observatory worldgen heatmap`. |
| Tickets | `TicketTracker` — retention model: chunks loaded past the grace period (default 600 s) are **suspects** with owner `unknown`, never confirmed leaks. `/observatory worldgen tickets` lists the oldest 20. |
| Features/stages | `FeatureTracker` — aggregation (attempts/success/errors, mean/p95/max) and duplicate/completeness logic, pure Java and tested. **In-game per-feature timing is not fed** (see gaps below). |
| Entities | `EntityTracker` — joins/leaves per entity registry id (via `ForgeRegistries.ENTITY_TYPES.getKey`) and per dimension, live counts, block-entity counts per chunk at load, per-dimension level-tick duration. Position export off by default and chunk-level only. |
| LOD adapters | `adapters/` — `LodAdapters` registry + 5 adapters, reflection-only, fail-soft (see table below). |

### M4 — symbols verified (this VM, 2026-12-09)

Verified with `javap` against the real Forge 47.2.0 universal jar and
against mojmap 1.20.1 (`~/workspace/.tmp/client.txt`):

- `ChunkEvent.Load` (`getChunk()`, `isNewChunk()`), `ChunkEvent.Unload`,
  `ChunkEvent.getChunk()`; `ChunkDataEvent.Load` (`getStatus()` →
  `ChunkType` `PROTOCHUNK`/`LEVELCHUNK`, `getData()`),
  `ChunkDataEvent.Save`; `ChunkWatchEvent.Watch` (`getChunk()` →
  `LevelChunk`), `UnWatch`, base (`getPlayer()`, `getPos()`,
  `getLevel()`); `LevelEvent.getLevel()` → `LevelAccessor`.
- `ChunkAccess.getStatus()`, `getPos()`, `getBlockEntitiesPos()`,
  `isUnsaved()`, `getInhabitedTime()`; `ChunkPos` public `int x, z`;
  `Level.dimension()` → `ResourceKey`, `ResourceKey.location()` →
  `ResourceLocation`; `ServerLevel.getChunkSource()`.
- `ChunkStatus` static instances `EMPTY … FULL` (12, in registration
  order) and `getIndex()` — **`ChunkStatus` is NOT an enum in 1.20.1
  and has no `name()` method**; status names are resolved from
  `getIndex()` via the verified stage list, with a `toString()`
  fallback for mod-registered statuses.
- `TicketType` values `START, DRAGON, PLAYER, FORCED, LIGHT, PORTAL,
  POST_TELEPORT, UNKNOWN` (+ `timeout()`).
- `EntityJoinLevelEvent`/`EntityLeaveLevelEvent` (`getEntity()`,
  `getLevel()`), `EntityEvent.getEntity()`; `Entity.getType()`,
  `getUUID()`, `blockPosition()`, `isRemoved()`;
  `BlockEntity.getType()`, `getBlockPos()`, `isRemoved()`;
  `TickEvent.LevelTickEvent` (`level` field, `Phase.START`/`END`);
  `IForgeRegistry.getKey(V)`, `ForgeRegistries.ENTITY_TYPES`.
- `ForgeConfigSpec.Builder.defineEnum`, `defineInRange(int)`,
  `define(String, boolean)` → `BooleanValue`,
  `define(String, String)` → `ConfigValue<String>` — **there is no
  `ForgeConfigSpec.StringValue` class in 47.2.0** (caught during this
  slice; `LOD_DISABLED_ADAPTERS` is a `ConfigValue<String>`).
- Mod ids verified from source (read-only, nothing copied):
  `superchunk` (`SuperChunk.MOD_ID`), `c2me` (`C2MEConstants.MODID`).

### M4 — capability gaps (not measured, never faked)

| Gap | Why | What would close it |
|---|---|---|
| Per-`PlacedFeature`/per-stage timing | No Forge 1.20.1 event reports feature or stage durations | Mixin into `ChunkGenerator`/`PlacedFeature.place`, or a generator-specific API |
| Chunk task queue depth / worker pool state | Chunk task executor not exposed by any Forge event | Mixin / access transformer into `ServerChunkCache` |
| Ticket enumeration (owner/type/level) | No Forge event for ticket add/remove; `DistanceManager.getTickets(long)` exists but is only reachable via private-field reflection | Mixin / access transformer exposing the ticket set |
| Per-entity / per-block-entity tick cost | `LivingTickEvent` has no phase (no duration measurable); block entities have no tick event | Mixin into the entity/block-entity tick loop |
| Generation source / requester / executor | Load events do not carry them | Same as queue-depth hook, or generator APIs |
| LOD pipeline metrics (queue/DB/mesh/upload) | No verified API called (see adapters) | Per-adapter verification below |

### M4 — LOD adapters

| Adapter | Mod id | Status in this slice | Verification step (Windows machine) |
|---|---|---|---|
| Distant Horizons | `distanthorizons` | `PARTIAL` when installed (detected; no API called) | `javap` the installed DH jar; confirm `DhApi` methods in that exact build, then wire a poll |
| DH Turbo | — (none verified) | `UNTESTED` stub | Inventory the real modpack: mod id + jar first; do not guess |
| Branched | — (none verified) | `UNTESTED` stub | Same: mod id + jar first |
| SuperChunk | `superchunk` | `PARTIAL` when installed (detected; no API called) | `javap` the installed SuperChunk jar; find a public metrics/queue API, then wire a poll |
| C2ME | `c2me` | `PARTIAL` when installed (detected; no API called) | Identify which of the two C2ME-Forge ports is installed (id/version/SHA-256), then `javap` it |

All adapters are reflection-only, never import host classes, and disable
themselves (logging the reason) when the expected API is absent. The HUD
shows each adapter's status and the LOD backlog is `n/a (not measured)`
until an adapter reports one.

### M4 — config (common)

`worldgenMaxTrackedChunks` (8192), `worldgenMaxEventsPerSecond` (100),
`worldgenDeepTrace` (false), `ticketGracePeriodSeconds` (600),
`completenessPolicy` (`STRICT`), `lodAdaptersEnabled` (true),
`lodDisabledAdapters` (""), `heatmapTileSizeChunks` (32),
`exportEntityPositions` (false). All in `examples/forge-config/*.toml`.

### M4 — what was verified HERE (this VM, 2026-12-09)

- **Unit tests: 20/20 PASS** (was 5/5): `StatsTest` 5, new
  `FeatureTrackerTest` 7, new `WorldgenStatsTest` 8 — compiled with
  `javac` (JDK 17) and run with JUnit Platform Console Standalone
  1.10.1 against the pure-Java classes.
- **Compile check of all new/changed Forge classes**: every M4 class
  (trackers, adapters, `SessionRecorder`, `ObservatoryConfig`,
  `ModAttribution`, `ObservatoryMod`, `ObservatoryCommands`, HUD,
  client bootstrap) compiles with `javac` against stub API classes in
  `/tmp/m4-stubs` (now rebuilt durably as `forge/compile-stubs/` — see below) whose signatures are exactly the verified ones above
  (this catches type errors like the `ChunkStatus.name()` and
  `StringValue` mistakes found during this slice). This is **not** a
  real Forge compile — the Gradle build is still blocked (see below).
- **Lang JSON valid** (en_us + pt_br, 21 keys each, new worldgen keys
  present); **example TOML valid** (all 9 new M4 keys present).
- **Not verified here:** the Gradle build, any real Minecraft run, and
  every in-game behaviour (chunk events firing, HUD lines, commands,
  adapter probes against real mods). The first real-machine run must
  exercise `/observatory worldgen status|heatmap|tickets|completeness`
  in a world and confirm the session file has `worldgen.aggregate`
  rows.

## M5 — Memory / heap / native / lifecycle / GPU / GL (prompt §4.4, §4.2)

Implemented in this slice, event-based, zero new mixins:

| Area | Implementation |
|---|---|
| Memory/GC (extended) | `MemoryTracker` — heap/non-heap, post-GC live set, allocation rate (as before) + metaspace/committed, code-cache (summed `CodeHeap` pools), class-loading counts, direct + **mapped** buffer pools, GC **causes** via `GarbageCollectionNotificationInfo` (only causes the JVM actually reports; otherwise `unknown`), GC overhead % in the sampling window, RSS from Linux `/proc/self/status` `VmRSS` (not measured on other OS — `getCommittedVirtualMemorySize` is committed *virtual* memory, never reported as RSS), system total/free, NMT status (`off` unless the launcher sets `-XX:NativeMemoryTracking=...`). 1 Hz, MXBean reads only, no heap walk, no forced GC. Events: canonical `memory.sample` (attribute keys match `core/MemoryStats`) + `memory.gc` when a GC completed. |
| Lifecycle / leak suspects | `LifecycleWatcher` — `WeakReference` + `ReferenceQueue` sentinels for level unload (`LevelEvent.Unload`), chunk unload (`ChunkEvent.Unload`), entity removal (`EntityLeaveLevelEvent`), reload counting (`AddReloadListenerEvent`). A sentinel is a **suspect only** after BOTH the grace period (default 300 s) AND the GC threshold (default 3 GCs) — never a confirmed leak. Stores only weak references + strings/numbers (never a strong reference to a watched object), capped at 4096 sentinels. Emits `memory.leak-suspect` events with evidence. |
| Heap dumps | `HeapDumpGate` (pure decision logic) + `/observatory memory dump` — opt-in config (default off), operator level 2, disk-space preflight (dump estimate × 1.5), quota, cooldown; warns that a raw `.hprof` is not reliably anonymisable; writes to `<gameDir>/observatory/diagnostics/heap-<ts>.hprof` via `HotSpotDiagnosticMXBean.dumpHeap`. Never automatic. |
| GPU timer queries | `client/GpuTimerQueries` — `GL_TIME_ELAPSED` pool (default 8, configurable) bracketed by `RenderLevelStageEvent.AFTER_SKY` → `AFTER_LEVEL`; non-blocking reads (`GL_QUERY_RESULT_AVAILABLE`) at least one frame after the query ends; backlog/drop counters; context-teardown cleanup; optional `KHR_debug` labels (off by default). Never `glFinish()`, never a CPU call as GPU proxy; CPU submit and GPU time are reported separately. Emits `gpu.query` events. Needs OpenGL 3.3 — otherwise `unsupported`. |
| GL ledger | `client/GlLedgerTracker` — pure ledger engine (create/resize/delete, estimated bytes with the documented mipmap formula, owner, creation epoch; peak/growth; pre-reload survivors are orphan **suspects**). Fed by explicit adapter calls + a 1 Hz guarded reflective read of `TextureManager.byPath` (count only). Per-object GL create/delete is `not measured` — vanilla + Forge expose no event for it and this mod ships no mixin. Emits `gpu.resource` events. Ledger totals are estimates, never VRAM. |
| Render adapters | `adapters/RenderAdapters` + `EmbeddiumAdapter` (`embeddium`) + `OculusAdapter` (`oculus`) — reflection-free detection by mod id, fail-soft, `PARTIAL` when installed (no verified API to read rebuild/draw-call/shader-pack data), `UNSUPPORTED` otherwise. Active renderer recorded as a capability event (`embeddium` > `oculus` > `vanilla`). |
| Commands | `/observatory memory status|histogram|leaks|dump` and `/observatory gpu status|ledger`. `histogram` is a **pool** histogram, honestly labelled — a per-class histogram needs `jcmd GC.class_histogram` / MAT import (the command says so). `gpu ledger` on a dedicated server honestly reports that the ledger is client-only. |
| HUD | 14 lines now: adds post-GC live set, RSS, GC overhead, direct/mapped, GPU level-render time (p95) from timer queries, GL ledger totals (textures/est. MB/orphans/epoch), active renderer and lifecycle-suspect count. VRAM still shows `n/a`. |

### M5 — symbols verified (this VM, 2026-12-09)

- Forge/Minecraft (`javap` on Forge 47.2.0 + mojmap 1.20.1 `client.txt`):
  `LevelEvent$Unload`, `ChunkEvent$Unload`, `EntityLeaveLevelEvent`
  (`.getLevel()` returns `Level`), `AddReloadListenerEvent`,
  `RenderLevelStageEvent$Stage` (all 11 values, `AFTER_SKY` …
  `AFTER_LEVEL`), `ChunkAccess.getPos()`, `Entity.getType()` /
  `getUUID()`, `EntityType.getDescriptionId()`,
  `Level.dimension()` / `ResourceKey.location()`,
  `Minecraft.getInstance()` / `getTextureManager()`,
  `TextureManager.bindForSetup/getTexture/register/release` and field
  `byPath` (mojmap name; obfuscated `c` in 1.20.1),
  `RenderSystem.isOnRenderThread()` / `recordRenderCall`,
  `GlStateManager._genTextures/_deleteTexture/_bindTexture/_texImage2D`
  (verified present; not called — no mixin to observe them).
- LWJGL 3.3.1 (the version shipped with Minecraft 1.20.1, per
  `v1.20.1.json`; jars downloaded from Maven Central to
  `~/downloads/lwjgl-3.3.1.jar` + `lwjgl-opengl-3.3.1.jar` and
  inspected with `javap`): `GL15.glGenQueries/glDeleteQueries/
  glBeginQuery/glEndQuery/glGetQueryObjecti` (+ `GL_QUERY_RESULT`,
  `GL_QUERY_RESULT_AVAILABLE`), `GL33.GL_TIME_ELAPSED/GL_TIMESTAMP/
  glGetQueryObjectui64`, `GL.getCapabilities().OpenGL33`,
  `KHRDebug.glPushDebugGroup/glPopDebugGroup`,
  `GLCapabilities.GL_KHR_debug`, `GL11` texture constants.
- JDK 17 (compiled + ran a probe on this VM): `HotSpotDiagnosticMXBean`
  (`getVMOption("NativeMemoryTracking")` → `off` here, `dumpHeap`),
  `GarbageCollectionNotificationInfo.from/getGcCause`,
  `OperatingSystemMXBean` (total/free memory), GC beans as
  `NotificationEmitter`, `ClassLoadingMXBean`, memory pools
  (`Metaspace`, `CodeHeap …`, `Compressed Class Space`).

### M5 — capability gaps (not measured, never faked)

- Heap histogram **by class**: no hook (use `jcmd <pid>
  GC.class_histogram` / MAT import). Retained size / dominator tree /
  paths to GC roots: MAT/Jifa on a heap dump only. Safepoint time: no
  JDK MXBean exposes it (needs JFR or `-Xlog:safepoint`). Per-thread
  RSS: not available. NMT totals: need `-XX:NativeMemoryTracking` at
  JVM startup.
- Per-object GL create/delete/resize: no Forge event, no mixin shipped
  — the ledger records only what adapters report + the reflective
  texture count. VRAM (global or per-process): no NVML / WDDM API
  bundled; global VRAM is not Minecraft's VRAM.
- GPU hardware sensors (utilisation, clocks, temperature, power, PCIe):
  not measured — NVML is optional and unbundled; on Windows WDDM not
  every per-process metric exists.
- Embeddium rebuild/draw-call counters, Oculus shader-pack name and
  per-pass costs: no verified API (adapters are `PARTIAL`).
- Client resource-pack/shader reload completion: no safe Forge event
  observes it (server reloads are counted via
  `AddReloadListenerEvent`); the GL ledger epoch bumps on the reloads
  it can see.

### M5 — config

Common: `lifecycleGracePeriodSeconds` (300), `lifecycleGcThreshold`
(3), `heapDumpOptIn` (false), `heapDumpMaxMb` (2048),
`heapDumpCooldownSeconds` (3600). Client: `glLedgerEnabled` (true),
`timerQueriesEnabled` (true), `timerQueryPoolSize` (8),
`glDebugLabelsEnabled` (false), `renderAdaptersEnabled` (true),
`renderDisabledAdapters` (""). All in `examples/forge-config/*.toml`.

### M5 — what was verified HERE (this VM, 2026-12-09)

- **Unit tests: 48/48 PASS** (was 20/20): new `MemoryTrackerTest` 4,
  `LifecycleWatcherTest` 8, `HeapDumpGateTest` 6, `GlLedgerTest` 6,
  `GpuTimerPoolTest` 4 — compiled with `javac` (JDK 17) and run with
  JUnit Platform Console Standalone 1.10.1 against the pure-Java
  classes, with real LWJGL 3.3.1 jars on the compile classpath for the
  GL calls. One test expectation was fixed during the run (my mipmap
  arithmetic in the test, not the ledger: 349,184 not 349,525).
- **Compile check of all new/changed Forge classes** with `javac`
  against stub API classes in `/tmp/m4-stubs` (now `forge/compile-stubs/`; extended with only
  verified symbols: full `RenderLevelStageEvent.Stage` enum,
  `LevelEvent$Unload`, `AddReloadListenerEvent`,
  `TextureManager.byPath`, `RenderSystem.isOnRenderThread`,
  `KeyMapping`/`KeyConflictContext`/`InputConstants` for the
  pre-existing keybinds, Log4j2 `debug`/`trace`). This is **not** a
  real Forge compile — the Gradle build is still blocked (see below).
  Two real bugs were caught by this check: `ChunkAccess` has no
  `getLevel()` (dimension now comes from the event) and
  `EntityLeaveLevelEvent.getLevel()` already returns `Level`.
- **Bug found and fixed during this slice:** capability events emitted
  in common setup were silently dropped because no session is recording
  yet at setup time — they are now emitted after a recording starts
  (`onServerStarting` / manual `/observatory start`).
- **Lang JSON valid** (en_us + pt_br, 27 keys each, new memory/gpu keys
  present); **example TOML valid** (all M5 keys present in both files).
- **Core tests still green:** `scripts/test-core.sh` → CoreTests
  143/143 + WorldgenTests 85/85 (the M5 core agent works in parallel;
  nothing in `core/` was touched by this slice).
- **Not verified here:** the Gradle build, any real Minecraft run,
  GPU timer queries on a real GL context, the reflective texture count
  against a production (obfuscated) client, heap dumps, or any adapter
  probe against real Embeddium/Oculus installs. First real-machine run
  must open a world, run `/observatory memory status|leaks` and
  `/observatory gpu status`, confirm `memory.sample` / `memory.gc` /
  `gpu.query` / `gpu.resource` rows in the session file, and confirm
  the HUD GPU line stops showing `n/a` on the client.

## M6 — Startup / network / I/O / EventBus / mixins / incidents (prompt §4.7–§4.10, §5.1; fixtures T18/T20–T25)

Implemented in this slice, event-based, zero new mixins. The Forge side
emits the events the T18/T20–T25 fixtures consume; the fixture files
themselves live in `fixtures/` and are owned by another agent (not
touched here).

| Area | Implementation |
|---|---|
| Startup | `StartupTracker` + pure `StartupWaterfall` — per-phase start/end from real FML/Forge lifecycle events (construct = mod constructor timestamp; common/client/dedicated setup; intermod enqueue/process; load-complete; registry counts; server lifecycle; reload markers; game-shutting-down). Phases before the mod's own entrypoint (`mod-discovery`, `dependency-resolution`, `class-loading`, `mixins-transformers`) are recorded `unobserved`, never invented. Per-mod timings for other mods are `not measured`. Cold/warm flag is set from a heuristic basis string (no warm-cache detection in this slice — currently always cold). Client markers: menu-ready / first-playable-frame / first-stable-interval (5 s in-world), all labelled approximations. Emits `startup.phase` + `startup.waterfall` + `startup.registry`. |
| Network | `NetworkTracker` + pure `PacketStats` — custom-payload events only (`ServerCustomPayloadEvent` / `ClientCustomPayloadEvent` + login variants). Per channel/direction/phase: counts + bytes only, per-second buckets (60 s window), spam suspects by sustained rate. **No payload field exists anywhere** — only `readableBytes()` is read, never the bytes; no chat, credentials or addresses. Login traffic separated. Sampling 1:N (default 1, labelled `sampled`). Integrated vs dedicated server distinguished by `FMLEnvironment.dist`. 1 Hz `network.aggregate`. |
| I/O | `IoTracker` + pure `IoStats` — chunk load/save + level save via `ChunkDataEvent` / `LevelEvent.Save` (counts + event-dispatch time only). Disk latency and bytes are `not measured`. Log-spam fingerprinting: two-stage (hash counting, normalise after 5 repeats — numbers/UUIDs/long-hex collapse, password/token/key/bearer redacted), bounded 1024 fingerprints, raw lines never stored. No Log4j appender is installed in-game (its API is unverified on this VM) — the fingerprinter is fed by explicit calls and the CLI analyses exported logs. 1 Hz `io.aggregate`. |
| EventBus | `EventBusProfiler` — self-reported registry for Observatory's own handlers (`record`/`time`, heaviest-listener ranking, exception counts, profiling windows with a max-seconds limit). A fail-soft reflective probe looks for `getListeners()` on the bus and reports `unsupported` when absent (it is absent here). Dispatch order, cancellation, return, thread and lifecycle semantics are never altered — the profiler only times code this mod already runs. |
| Mixins | `MixinIndexCollector` + pure `MixinIndex` — index from `mods.toml` `[[mixins]]` (`IModFileInfo.getConfig().getConfigList("mixins")` / `getConfigElement("config")`, verified in forgespi-7.0.1) + `*.mixins.json` jar scan with a minimal string scanner (no JSON library, no Mixin classes loaded at compile time or runtime). Overlap detection is config-level only (`DUPLICATE_MIXIN_CLASS`, `DUPLICATE_CONFIG`) — an **indicator, never a confirmed conflict**; injection-level/target detail is `unsupported` (`TARGET_OVERLAP_SUPPORTED=false`). Never fails the game if collection fails (fail-soft, `skipped` list). |
| Incidents | `IncidentRecorder` + pure `IncidentRing` — chained uncaught-exception handler (previous handler still called), OOM → `incident.oom`, cross-thread heartbeat (server tick ↔ render tick) checked by a 500 ms daemon monitor thread, freeze only while `PLAYING` (menu/loading/paused/suspended = `EXPECTED`, never an incident), deadlock probe via `ThreadMXBean.findDeadlockedThreads` on the freeze trigger, rate-limited thread dumps (cooldown + per-hour cap) into the session directory, bounded frame/tick ring with T-minus context (last 10 s: counts + worst frame/tick), incident list capped at 64 (dropped counted). Never restarts or kills the game. Emits `incident.*` events. |
| Commands | `/observatory startup` (waterfall), `/observatory network` (aggregates, counts + bytes only), `/observatory mixins [target]` (config-level index), `/observatory incidents [list\|show <id>]` (ring + T-minus; thread dumps are automatic on freeze triggers only, rate-limited). Read-only, level 0; autocomplete via Brigadier; parameter errors return a message (non-numeric incident id, unknown id). |
| HUD | 16 lines now: adds current startup phase (or `done`), packet rate + bytes/s, I/O op count, incident count, mixin configs/overlaps, heaviest self-reported EventBus listener. Same 2–5 Hz refresh, toggleable (F9), in-world only, lightweight (no allocation-heavy work on the render path). |
| Config | Common: `startupTrackingEnabled` (true), `networkTrackingEnabled` (true), `networkSamplingRate` (1), `networkChannelAllowlist` ("" — documented no-op until channel attribution exists), `ioTrackingEnabled` (true), `ioLogSpamEnabled` (false), `eventbusProfileEnabled` (true), `eventbusProfileAllowlist` (""), `eventbusProfileMaxSeconds` (0 = unlimited), `mixinIndexEnabled` (true), `incidentFreezeThresholdMs` (5000), `incidentRingSeconds` (120), `incidentDumpCooldownSeconds` (300), `incidentDumpMaxPerHour` (6). All Passive-compatible; no payload capture is possible via config. |

### M6 — symbols verified (this VM, 2026-12-09)

All with `javap` on Forge 47.2.0 jars (forge-47.2.0-universal.jar,
fmlcore-47.2.0.jar, forgespi-7.0.1.jar) unless noted:

- FML lifecycle: `FMLClientSetupEvent`, `FMLDedicatedServerSetupEvent`,
  `FMLLoadCompleteEvent`, `InterModEnqueueEvent`, `InterModProcessEvent`
  (all extend `ParallelDispatchEvent`, which has `enqueueWork`).
- `RegisterEvent` (**`net.minecraftforge.registries`**, not
  `.event`): `getRegistryKey()`, `getForgeRegistry()`;
  `ResourceKey.location()` (mojmap `client.txt`).
- `GameShuttingDownEvent`; `AddReloadListenerEvent.getListeners()`;
  `ServerAboutToStartEvent`, `ServerStartedEvent`,
  `ServerStoppedEvent` (all extend `ServerLifecycleEvent`, which has
  `getServer()` — not used by this mod).
- Network (**`net.minecraftforge.network`**, not `.event.network`):
  `NetworkEvent.getPayload()` (returns `FriendlyByteBuf`),
  `getSource()` (returns `Supplier<Context>`), `getLoginIndex()`;
  `ServerCustomPayloadEvent`, `ClientCustomPayloadEvent`,
  `ServerCustomPayloadLoginEvent`, `ClientCustomPayloadLoginEvent`;
  `ChannelRegistrationChangeEvent.getRegistrationChangeType()`;
  `RegistrationChangeType` has **only** `REGISTER` / `UNREGISTER`
  (there is no `REGISTER_LOGIN` — see "bugs caught" below);
  `NetworkEvent$Context.getDirection()`; `ICustomPacket.getName()` /
  `getInternalData()` / `getIndex()`; `NetworkDirection`
  (`PLAY_TO_SERVER`, `PLAY_TO_CLIENT`, `LOGIN_TO_SERVER`,
  `LOGIN_TO_CLIENT`).
- `ModList.get()` / `getMods()` / `getModFiles()` /
  `getModFileById(String)` / `isLoaded(String)`;
  `IModFileInfo.getConfig()` → `IConfigurable.getConfigList("mixins")`
  / `getConfigElement("config")`; `IModFile.getFilePath()`.
- Minecraft (mojmap `client.txt`): `Minecraft.isPaused()`,
  `Minecraft.screen`, `Minecraft.player`, `Minecraft.level`.
- `FriendlyByteBuf.readableBytes()` — mojmap name; it is inherited
  Netty `ByteBuf` API, **not javap-verified here** (no Netty jar on
  this VM).
- `StringArgumentType.string()` — canonical Brigadier API, **not
  javap-verified here** (no brigadier jar on this VM; only the 1.20.1
  version manifest naming `com.mojang:brigadier:1.1.8`). Re-verify on
  Windows before trusting it.
- **Correction to the correction (2026-12-09, stub rebuild):**
  `NetworkEvent$Context` **does** have `getSender()` and
  `getNetworkManager()` in 47.2.0 — re-running `javap` against
  `forge-47.2.0-universal.jar` during the stub rebuild shows both,
  alongside `getDirection()`, `getPacketDispatcher()`, `attr()`,
  `setPacketHandled()`, `getPacketHandled()`, `enqueueWork()`. The
  earlier M6 claim that they do not exist was wrong (it was based on
  an incomplete javap read). The mod still never calls them (it uses
  `getSource().get().getDirection()` only); the stub
  `forge/compile-stubs/net/minecraftforge/network/NetworkEvent.java`
  includes them as verified.

### M6 — capability gaps (not measured, never faked)

- Startup: pre-entrypoint phases unobserved (needs a prelaunch/JFR
  integration); per-mod timings for other mods not measured; cold/warm
  is a heuristic, not a cache measurement; menu-ready / first-playable
  / first-stable are client-tick approximations.
- Network: per-channel attribution not measured (`NetworkEvent`
  exposes no channel — all traffic is `unknown`; the
  `networkChannelAllowlist` config is a documented no-op until a
  verified attribution hook exists); encode/decode time, vanilla
  (non-custom-payload) packets and per-packet handler time not
  measured (no Netty pipeline hook is installed).
- I/O: disk latency/bytes not measured; no live Log4j hook (Log4j2
  appender API absent on this VM — no log4j jars); log-spam analysis
  on live lines only via explicit `noteLogLine` calls.
- EventBus: listener enumeration **unverified** — the EventBus API jar
  (`net.minecraftforge:eventbus`) is absent on this VM, so no
  enumeration method was verified and none is called; only this mod's
  own handlers are timed.
- Mixins: injection-level/target detail `unsupported` (no verified ASM
  API; no Mixin classes in the fmlloader jar); overlap is an indicator
  only.
- Incidents: no Forge event exists for crash-report generation — a
  native crash / hard kill is only visible to the external watchdog
  (see `watchdog/`); in-game capture covers uncaught exceptions
  (incl. OOM), heartbeat freezes and deadlocks-on-freeze only.
  Thread dumps are text dumps of all threads (`ThreadMXBean`), not
  native crash reports.

### M6 — config

Common: see the table above (14 keys). All in
`examples/forge-config/*.toml` (both files). Client: no new keys.
Server: no new keys (the M6 keys are common — they apply to both
sides; they were first placed in the server spec by mistake and moved
to common during this slice).

### M6 — what was verified HERE (this VM, 2026-12-09)

- **Unit tests: 83/83 PASS** (was 48/48): new `StartupWaterfallTest`
  6, `PacketStatsTest` 6, `IoStatsTest` 6, `MixinIndexTest` 6,
  `IncidentRingTest` 6, `EventBusProfilerTest` 5 — compiled with
  `javac` (JDK 17) and run with JUnit Platform Console Standalone
  1.10.1 against the pure-Java classes. Two test expectations were
  fixed during the run (both mine, not production code): the ring
  capacity minimum is 16 (not 10), and log-spam fingerprints collapse
  numbers by design, so distinct fingerprint lines must differ in
  letters, not digits.
- **Compile check of all Forge sources** with `javac` against stub
  API classes in `forge/compile-stubs/` (see "Compile-check stubs"
  below; previously `/tmp/m4-stubs`, lost on a VM restart and rebuilt
  durably in the repo 2026-12-09). This is **not** a real Forge
  compile — the Gradle build is still blocked (see below).
  Real bugs caught by this check: `RegistrationChangeType` has no
  `REGISTER_LOGIN` (fixed to `REGISTER`/`UNREGISTER`, login split
  dropped); `JarFile.entries()` returns `Enumeration<JarEntry>`, not
  `Enumeration<ZipEntry>`; a multi-catch listed a subclass of another
  alternative; and the new command handlers called five pure-class
  APIs that do not exist (`totalLoginPackets`, `ChannelStats.packets()`,
  `Overlap.className()`, `IncidentRing.maxSamples()`,
  `IncidentRing.tMinus(...)`, `StartupWaterfall.cold()`) — all fixed
  to the real APIs.
- **Lang JSON valid** (en_us + pt_br, 31 keys each, sets equal; 4 new
  M6 keys); **example TOML valid** (all 14 M6 keys present in both
  files).
- **Core tests not re-run by this agent** (nothing in `core/` was
  touched by this slice; previous totals from M5: core 143/143 +
  85/85 + 160/160, Forge 48/48).

## Compile-check stubs (durable tree, rebuilt 2026-12-09)

The stub tree that used to live in `/tmp/m4-stubs` (512 MB tmpfs) was
lost on a VM restart, which broke the Forge compile-check and made
`scripts/release-smoke.sh` SKIP the `forge-tests` step. It was rebuilt
durably inside the repo at `forge/compile-stubs/` (120 stub files +
`README.md`, committed with the code — `.gitignore` does not exclude
it) and the release-smoke `forge-tests` step now defaults to it
(`FORGE_STUBS` still overrides).

- **Result of the rebuild: `javac` exit 0 (12 deprecation warnings
  only, all genuine — the real `TickEvent.phase` field is deprecated
  for removal) and 83/83 Forge unit tests PASS**, same as before the
  loss. No test was weakened to fit a stub.
- **Seed reused:** the genuine Forge sources `TickEvent.java` and
  `RegisterCommandsEvent.java` from `~/workspace/.tmp/` (LGPL headers
  intact). `RenderGuiEvent.java` and `RegisterKeyMappingsEvent.java`
  from the same seed were replaced by minimal stubs — the genuine
  sources need `org.jetbrains.annotations` / `org.apache.commons.lang3`,
  which are not on this VM. The other 5 seed files were 14-byte
  `404: Not Found` downloads and were useless.
- **Symbols:** 51 stub files carry a VERIFIED marker (javap against
  the real Forge 47.2.0 jars), 70 carry UNVERIFIED (eventbus jar,
  Minecraft jar, Brigadier, Log4j2, joml absent from this VM — see
  `forge/compile-stubs/README.md` for the full table). `IModInfo.getVersion()`
  is stubbed as `Object` (real type `ArtifactVersion`, maven-artifact
  jar absent; the mod only calls `toString()` on it).
- **Correction found during the rebuild:** `NetworkEvent$Context`
  **does** have `getSender()` and `getNetworkManager()` in 47.2.0
  (javap) — the M6 claim above that it does not was wrong. The mod
  still never calls them.
- **Not verified here:** the Gradle build, any real Minecraft run,
  any M6 command/HUD output in-game, the mixin index against real
  mod jars, network counts against real traffic, freeze detection
  during a real stall, or a thread dump written in-game. First
  real-machine run must open a world, run `/observatory startup`,
  `/observatory network`, `/observatory mixins`, `/observatory
  incidents list`, confirm `startup.*` / `network.aggregate` /
  `io.aggregate` / `incident.*` rows in the session file, and confirm
  the HUD's two M6 lines stop showing `n/a` on the client.

## What was verified HERE (this VM, 2026-12-09)

**Build outcome: BLOCKED — no JAR was produced.** See
`forge/BUILD_LOG.md` for the exact attempt history. The sandbox blocks
outbound TCP from Java processes (`other_tcp: Deny`), so Gradle cannot
download ForgeGradle/MDK here; every `:forge:build` attempt failed at
the ForgeGradle 6.0.21 POM download. The build was **not** faked and
must be run once on a real machine (Windows, JDK 17, internet).

What *was* verified here:

- **Unit tests: 48/48 PASS.** `Stats` + `StatsTest` compiled with
  `javac` and run with real JUnit Platform Console Standalone 1.10.1:
  5 tests found, 5 successful, 0 failed. (M4 added 15 more pure-Java
  tests — `FeatureTrackerTest` 7 + `WorldgenStatsTest` 8; M5 added 28
  more — `MemoryTrackerTest` 4 + `LifecycleWatcherTest` 8 +
  `HeapDumpGateTest` 6 + `GlLedgerTest` 6 + `GpuTimerPoolTest` 4 — for a
  total of 48/48; see "M4 — what was verified HERE" and "M5 — what was
  verified HERE" below.)
- **Every Forge/Minecraft API symbol the code uses was verified**
  against Mojang's official 1.20.1 mojmap mappings and the real
  Forge 47.2.0 binaries (checked with `javap`): the 5-arg Forge
  `KeyMapping` constructor, `DistExecutor.unsafeRunWhenOn`,
  `RegisterKeyMappingsEvent`, `RenderGuiEvent.Post` +
  `GuiGraphics.drawString`/`fill`, `TickEvent` client/server +
  `Phase.START`/`END`, `RegisterCommandsEvent`,
  `ForgeConfigSpec` (`defineEnum`, `defineInRange(int)` →
  `IntValue`, `define(boolean)`), `ModList`/`IModInfo`/
  `IModFileInfo.getFile()`/`IModFile.getFilePath()`,
  `ModLoadingContext.registerConfig`,
  `FMLJavaModLoadingContext`/`getModEventBus()`,
  `FMLPaths.GAMEDIR.get()`, `FMLEnvironment.dist`,
  `ModConfig.Type` COMMON/CLIENT/SERVER,
  `ServerStartingEvent`/`ServerStoppingEvent`,
  `FMLCommonSetupEvent`, `RenderLevelStageEvent.Stage.AFTER_LEVEL`
  (added in Forge 46.0.13, present in 47.2.0).
- Gradle 8.5 distribution downloaded and verified (132,519,731 bytes,
  valid ZIP). The wrapper files (`gradlew`, `gradlew.bat`,
  `gradle-wrapper.jar` with `GradleWrapperMain`) were fetched from the
  upstream Gradle v8.5.0 tag — byte-identical to what `gradle wrapper`
  generates — but the wrapper itself was not executed here (it needs
  the same blocked Java networking to fetch the distribution).
- **Dedicated-server isolation** verified by code structure: no file
  outside `forge/client/` imports `net.minecraft.client.*` or
  `net.minecraftforge.client.*`; the session recorder takes frame data
  as primitives, never as the client-only `FrameTracker` type.
- **Not verified here:** the Gradle build itself, a real Minecraft
  run (`runClient`/`runServer`), and the reobfuscated JAR in a real
  game. See `forge/BUILD_LOG.md`.

## What still needs a real machine (Windows, JDK 17, internet)

1. `./gradlew :forge:build` — must pass; fix any ForgeGradle/mappings
   drift if the pinned versions behave differently there.
2. `./gradlew :forge:runClient` — open a world, check the HUD (F9),
   run `/observatory start`, walk around, `/observatory stop`, confirm
   `observatory/sessions/<id>/events.jsonl` has frame/tick/memory rows.
3. `./gradlew :forge:runServer` — confirm the mod loads on a dedicated
   server with no client classes loaded (see below) and `/observatory
   status` works from the console.
4. Drop the built JAR into a clean Forge 1.20.1-47.2.0 instance and
   repeat (2)–(3) outside the dev environment.

## No mixins

This module ships **zero mixins** — there is no
`META-INF/mixins.observatory.json` and no refmap. Rationale: every
frame/tick metric in the M1 slice is obtainable from Forge events, and
inventing a mixin target without verifying it against 1.20.1 mojmap
would risk a broken or mis-attributed hook. Consequences, stated
plainly:

- Frame data is **event-based**: frame interval and level-render CPU
  time come from `RenderLevelStageEvent`; per-phase render breakdown
  (terrain, entities, chunk rebuild, uploads) is **not measured** in
  this slice — that needs verified `LevelRenderer`/`GameRenderer`
  hooks (M4/M5) and possibly mixins.
- GPU time is now measured on the client via OpenGL timer queries (M5)
  — the HUD shows it when a sample exists, `n/a` before the first
  sample or when the context cannot do timer queries. VRAM is still
  **not measured**.
- Renderers that replace the vanilla pipeline (Embeddium, Oculus/DH)
  are detected as present in the mod index and reported as the active
  renderer (M5); per-phase coverage is still not claimed for them.

## Dedicated-server safety

- Client-only classes live in `dev.observatory.forge.client`
  (`ObservatoryClient`, `FrameTracker`, `ObservatoryHud`,
  `ObservatoryKeybinds`, `GpuTimerQueries`, `GlLedgerTracker`) and
  reference `net.minecraft.client.*` / `net.minecraftforge.client.*` /
  LWJGL. The `LifecycleWatcher` event handlers and the render adapters
  are common code and reference no client class.
- The common entry point (`ObservatoryMod`) references them only inside
  a `DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
  ObservatoryClient.init(...))` lambda, which Forge only executes on
  the physical client. No client class is referenced from common code
  paths, static initializers, config, or method signatures — the session
  recorder takes frame data as primitives, never as the client-only
  `FrameTracker.Snapshot` type.
- Verification performed here: code-structure review only (grep that no
  file outside `client/` imports `net.minecraft.client` or
  `net.minecraftforge.client`). A dedicated-server boot test on a real
  machine is still required (item 3 above) — that is the real proof.

## Config files

Copy from `examples/forge-config/` to `<gameDir>/config/`:

- `observatory-client.toml` — client defaults (Passive, HUD on).
- `observatory-server.toml` — server defaults (Passive, auto-record off).

The live files are generated by Forge as `observatory-client.toml` /
`observatory-common.toml` / `observatory-server.toml` in `config/`.

## Commands

```
/observatory status                  — mode, recording state, MSPT/TPS, memory, mods
/observatory start | stop             — start/stop a session (op level 2)
/observatory mark <text>              — timestamped mark in the session
/observatory snapshot                 — write a status snapshot file (op level 2)
/observatory export                   — print the session folder path (op level 2)
/observatory open                     — print the session folder path
/observatory help                     — list commands
/observatory worldgen status          — chunk loads/generated/chunks-s/duplicates, per-status, LOD adapter statuses
/observatory worldgen heatmap         — top 10 heatmap tiles by chunk loads
/observatory worldgen tickets         — chunks retained past the ticket grace period (suspects, owner unknown)
/observatory worldgen completeness   — chunks at FULL vs loaded, expected stages, policy
/observatory memory status            — heap/post-GC live set, metaspace, code cache, classes, direct/mapped, RSS, NMT, GC causes
/observatory memory histogram          — memory-pool histogram (NOT a class histogram; the command says how to get one)
/observatory memory leaks              — retention suspects (grace period + GC threshold; suspect only, never confirmed)
/observatory memory dump               — manual heap dump, opt-in + operator level 2 + disk preflight + cooldown (warns: .hprof not anonymisable)
/observatory gpu status                — active renderer, adapter statuses, GPU/VRAM measurement state
/observatory gpu ledger                — GL ledger totals (client only; on a dedicated server it says so)
/observatory startup                  — startup waterfall: per-phase durations, unobserved phases, cold/warm
/observatory network                  — packet aggregates (counts + bytes only, never payload; login separated)
/observatory mixins [target]           — mixin config index; overlaps are indicators, never confirmed conflicts
/observatory incidents list            — incidents in the ring (kind, confidence, severity, summary)
/observatory incidents show <id>      — one incident with evidence + T-minus context
```

In single-player without cheats, the op-gated commands refuse with a
permission message — intended behaviour.

## Known limitations

- `profile` from prompt §5.1 is **not** implemented; it is not listed
  in `/observatory help` and must not be promised. (`incidents` **is**
  implemented since M6 as `/observatory incidents <list|show <id>>`.)
- M6 gaps: pre-entrypoint startup phases, per-channel packet
  attribution, disk latency/bytes, EventBus listener enumeration,
  mixin injection-level detail and crash-report hooks are **not
  measured** — see "M6 — capability gaps" above for exactly why and
  what would close each gap. The HUD/commands say so instead of
  showing invented numbers.
- M4 gaps: per-feature/per-stage timing, chunk queue depth, ticket
  enumeration, per-entity tick cost and LOD pipeline metrics are **not
  measured** — see "M4 — capability gaps" above for exactly why and
  what would close each gap. The HUD/commands say so instead of
  showing invented numbers.
- Session JSON writing duplicates the minimal event schema in stdlib
  Java (`SessionRecorder`) instead of depending on `observatory-core`
  at runtime — deliberate, to keep the Forge jar reobf-safe and
  server-safe. When core ships a shared writer, delegate to it without
  changing the on-disk field names.
- 1% low = mean of the slowest 1% of frametimes; FPS = frames / elapsed
  second. Neither is `1000 / p99`.
- The HUD draws only in-world (not in menus) and only on the client.
- Heap "live set" reported is heap-used right after a GC cycle, not a
  retained-size/dominator analysis (that needs MAT/Jifa import, M5).
