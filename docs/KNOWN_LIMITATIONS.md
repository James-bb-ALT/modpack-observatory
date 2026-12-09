# KNOWN_LIMITATIONS — Modpack Observatory

Honest list of what this project cannot do yet, what it will never claim,
and where its data is incomplete. Updated 2026-12-09. Anything not listed
here as working should be assumed not working until `docs/ROADMAP.md` says
otherwise.

## 1. Nothing is implemented yet

As of 2026-12-09 the repository contains documentation, schemas, and CI
only. There is no Forge mod, no core library, no watchdog, no dashboard,
no CLI, and no lab. Every feature in the source prompt is
`not implemented` except the M0 docs/schemas work listed in
`docs/ROADMAP.md`. Do not install or run anything from this repo expecting
telemetry.

## 2. Environment limitations

- **No Minecraft / Forge / modpack on this VM.** No instance, modlist,
  save, or config was found. All game-dependent claims are untested here.
- **No GPU on this VM.** No OpenGL timer query, NVML, RenderDoc, or
  Nsight verification is possible here. GPU work must be validated on the
  Windows target machine (RTX 3080).
- **Shared 4-vCPU VM with memory pressure** (445 Mi available at audit
  time). Benchmarks measured here would not represent the target machine
  and must not be published as target-machine results.
- **JDK 17 was installing in the background** at audit time; its
  completion was not verified by this agent. No Java build has been run.
- **Target Windows machine not reachable** from this VM. Its modlist,
  configs, launcher, JVM args, and driver versions are unknown.

## 3. Unconfirmed inventory

- The prompt's §2 candidate mod list (Distant Horizons, DH Turbo,
  Branched, SuperChunk, C2ME/Forge port, Seedgen Vox/DH/Volcanite, Voxe
  CDGen, DH CDGen, Terra/Hydrogen, Opticore Living Horizons Lux GPU
  Generator, Terralith, Tectonic, Regions Unexplored, Embeddium/Rubidium/
  Sodium ports, Oculus/Iris, Mellow, dynamic lights, Cultural Ships,
  Tribes of MCA, MineColonies, Guard Villagers, Enhanced Hordes) is a
  **candidate list, not a confirmed modlist**. No local copies of these
  were found except SuperChunk (two local clones) and gpu-pregenerator.
  Adapters must be designed against the inventoried installed versions,
  never against names.
- Custom forks (DH Turbo, Branched, Seedgen, Voxe CDGen, DH CDGen,
  Terra/Hydrogen, Opticore): no URLs, commits, or local copies located.
  Recorded as `unavailable` until the user provides paths or links.

## 4. Upstream references — limits of this audit

- Only 10 priority sources were verified by live page reads on
  2026-12-09 (Spark, Observable, CrashSleuth, MCMark, MCTest, Distant
  Horizons, C2ME-Forge, Forge 1.20.1 MDK, Perfetto, Systrace, Crash
  Assistant, OpenGLDebug, TaskManager). The rest of the appendix is
  preserved with its original V/R/I status and marked "not re-verified in
  this run" in `docs/REFERENCES.md`.
- **Framewatch: no public code found.** No parity claim is made or may be
  made.
- Licences unresolved: Crash Assistant (GitHub NOASSERTION vs Modrinth
  "MIT → LGPL"), OpenGLDebug (NOASSERTION), MCTest (not stated on the
  pages read), TaskManager (not verified). No code from these may be reused
  until the licence is read.
- C2ME-Forge: two distinct ports exist (the appendix candidate
  SebastianDanielFrenz/c2me-forge and the active Makki132 port on
  CurseForge/Modrinth). Which one the user runs — if either — is unknown.
- CrashSleuth requires Java 21; the Observatory targets Java 17. It is a
  reference, not a bundlable dependency.
- Spark and MCMark are GPL-3.0; Systrace is AGPL-3.0; Distant Horizons
  and SuperChunk are LGPL-3.0. None of their code may be copied into this
  repo's MIT-licensed components. See `docs/THIRD_PARTY.md`.

## 5. Measurement limitations (by design, even when implemented)

- **Attribution is never 100%.** Shared code, vanilla code, JDK code,
  Forge code, and generated code cannot always be assigned to a mod.
  The UI shows `unknown` / `shared` / `vanilla` / `framework` with
  coverage percentages. A mod at the top of a stack is a lead, not a
  verdict.
- **CPU time and wall time are different.** A sleeping thread and a busy
  thread can have the same wall time and very different CPU time. The
  suite reports both and never infers one from the other.
- **GPU time is not CPU time.** Timer-query results arrive delayed and
  only when the context and queries are available; on a dedicated server
  there is no GL context at all. GPU utilisation alone does not prove a
  GPU bottleneck.
- **VRAM per mod is an estimate, never a measurement.** The GL resource
  ledger estimates bytes by format/mipmaps; it is not real per-process
  VRAM. Global VRAM is not Minecraft's VRAM.
- **Heap committed is not RSS; RSS is not heap.** Overlapping categories
  are never summed.
- **Retained size requires MAT/Jifa or equivalent.** The suite does not
  invent retained size from object counts. A live reference alone is
  suspicion, not confirmation of a leak; warmup growth is not a leak.
- **Cross-process ordering is approximate.** Each process has its own
  monotonic clock; the offset estimate has a documented error, and events
  inside the uncertainty window are not exactly ordered.
- **Mixin overlap is an investigation lead, not a confirmed conflict.**
  Compatible overlaps, redirects, and overwrites need a reproduction
  test before any conflict is declared.
- **A ticket, cache, or retained chunk is not a leak by itself.**
  Spawn/forceload tickets, bounded caches, and legitimate lifecycles are
  controls, not findings. Leak suspicion needs a grace period, repeated
  comparable measurements, and (where claimed) a path to a GC root.
- **Overhead targets are goals, not results.** Passive <1%, Standard
  <3%, Investigation <10% must be measured by B18 on the target machine.
  Until then they are aspirations.
- **Headless/CI cannot validate GPU performance.** Boot tests prove the
  game starts; they say nothing about FPS, frametimes, or VRAM.
- **The last seconds before a native crash or kill may be lost.** The
  incident report must say so explicitly instead of inventing a cause.
  OOM-killer/driver-reset causes are never asserted without OS evidence.

## 6. Scope exclusions

- No automatic fixes, no autotuning, no config changes to other mods, no
  mod removal, no silent jar patching (ADR-0003).
- No upload of logs, dumps, traces, configs, or telemetry without
  authorisation; operation is offline/local by default (ADR-0004).
- No redistribution of Minecraft, its assets, proprietary jars, or
  third-party code without authorisation.
- No payload logging: packets are measured by type/direction/channel,
  never stored raw; chat, credentials, addresses, and private content are
  never captured by default.
- Heap dumps are opt-in only and never in the default export bundle;
  raw heap dumps are not reliably anonymisable.

## 7. What "not tested" means here

A `SKIP` is not a `PASS`. Anything marked `blocked` or
`not implemented` in `docs/ROADMAP.md` has no test evidence. Synthetic
fixtures T01–T32 do not exist yet; when they do, synthetic ids must never
be confused with real modpack findings.
