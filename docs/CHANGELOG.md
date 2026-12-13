# Changelog — Modpack Observatory

## Desktop 0.1.1 — 2026-12-13

Fixed Windows console-free HTTP responses and replaced the desktop sample
fallback with automatic recording discovery. The dashboard reads new
complete JSONL lines every two seconds and keeps recorded sessions available
after game exit. Forge and core remain at 0.1.0.

## 0.1.0 — 2026-12-09 (pre-release, uncommitted, not published)

First working vertical slice. Tested on synthetic sessions only;
**nothing has run inside Minecraft, on a GPU, or against a real
modpack.** The Forge mod JAR was never built (ForgeGradle cannot
resolve on this VM — see `forge/BUILD_LOG.md`).

### Milestone status

- **M0 audit & baseline — partial.** Environment + local repos
  inventoried; 10 priority references audited with licence/commit.
  No vanilla instance or baseline (no Minecraft on this VM).
- **M1 core + basic telemetry — partial.** Core 13 classes + Forge
  mod source complete (symbols verified vs real 1.20.1 mojmap +
  Forge 47.2.0 binaries), never compiled as a mod or run in-game.
- **M2 timeline / persistence / watchdog — partial.** Batched JSONL
  writer, Perfetto/Chrome Trace export (structure-validated, never
  opened in Perfetto UI), watchdog (PID + start-time, crash bundles).
- **M3 CPU / thread / mod attribution — partial.** Aggregation,
  attribution index, 11 diagnostic rules. No flamegraph UI in M3
  itself (added in M7), no Spark/JFR adapter, no EventBus profiling
  in M3 (added in M6).
- **M4 worldgen / LOD + ticks / entities — partial.** Chunk stages,
  duplicate detection, ticket tracking, completeness verifier, LOD
  pipeline, entity stats, heatmap, 4 worldgen rules. Per-feature
  in-game timing is a documented capability gap.
- **M5 memory / GPU — partial.** Post-GC live set, heap histogram,
  retained analysis, lifecycle tracking, NMT, GL ledger, GPU timer
  queries, 3 memory rules, heap-dump guard. No real heap dump / MAT,
  no NVML validation.
- **M6 startup / network / I/O / mixins / incidents — partial.**
  18 startup phases, payload-free packet/I-O metrics, mixin/EventBus
  index, incident recorder with T-minus timeline. **All 26
  diagnostic rules are now implemented.** No real mixin configs,
  packet streams or crash reports.
- **M7 benchmark lab / bisect / UI / MCP — partial.** Lab B01–B18
  (18/18 on synthetic pairs), dependency-aware ddmin bisect,
  read-only MCP server (5 tools), 17 dashboard pages rendering real
  data incl. flamegraph. Real browser E2E still pending (no browser
  on this VM); no real-game runs; T04/T05/T17/T26/T27 have no
  fixture yet; MCMark/MCTest not integrated.
- **M8 hardening / release — partial.** Release packaging
  (`scripts/package-release.sh`, source + bundle archives with
  SHA-256 + manifest), release smoke (`scripts/release-smoke.sh`,
  verified from a clean bundle copy), `docs/RELEASE.md`,
  `docs/CHANGELOG.md` (this file), `docs/TEST_PLAN.md`,
  `docs/TROUBLESHOOTING.md`, CI fast checks. Still missing:
  overhead measurement (B18, no target machine), soak test,
  runtime compatibility matrix, full-pack evaluation, Forge JAR in
  the bundle, real GitHub release.

### Test counts (all re-run by the parent agent, 2026-12-09)

- Core: 143/143 + 85/85 + 160/160 + 133/133 (521 total)
- Forge unit tests: 83/83 — **but currently unrunnable on this VM**:
  the compile-check stubs lived in `/tmp` (tmpfs) and were lost;
  see `docs/RELEASE.md`. The real gate is the Windows ForgeGradle
  build, which has never run.
- Dashboard harnesses: M6 65/65 + M7 76/76; E2E DOM harness 110/110
  PASS + 1 BLOCKED (real browser E2E); MCP harness 22/22; lab
  run_all 18/18 scenarios PASS.
- CLI report on synthetic examples: incidents 12 findings, worldgen
  8, memory 5.

### Known limitations

See `docs/KNOWN_LIMITATIONS.md` (full list) and `docs/ROADMAP.md`
(per-milestone status). The short version: synthetic data only;
no Minecraft, no GPU, no real modpack, no real browser E2E, no
Forge JAR, no published release.
