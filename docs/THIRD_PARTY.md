# THIRD_PARTY — Modpack Observatory

Third-party notices and licence obligations. Status 2026-12-09. **No
third-party code is vendored, copied, or bundled in this repository
today** — this file records what the project depends on, references, or
plans to integrate with, and what that implies. Update it whenever a
dependency is added; a new dependency without an entry here is a defect.

## 1. Rules

- A public repository is not permission to copy. Respect licences and
  attribution.
- GPL-3.0 and AGPL-3.0 code must never be copied into this repo. LGPL-3.0
  code must never be copied into MIT-licensed components. Integration
  happens via APIs, optional adapters, side-by-side execution, or
  offline import — never by copying.
- Every vendored or bundled dependency needs: name, version/commit,
  licence (SPDX), source URL, and what it is used for. Record it here.
- The Observatory itself is MIT-licensed — see `LICENSE` (Copyright (c)
  2026 James-bb-ALT), added in M8 before the first public distribution.
  The intended licence was MIT (see the references in this file to
  MIT-licensed components); third-party licences below are unaffected.

## 2. Direct references and integrations

| Project | Licence | Use | Status |
|---|---|---|---|
| Spark (lucko/spark) | GPL-3.0; spark-api MIT | Optional profiling backend / offline profile import (M3) | Not integrated. Do not copy GPL-3.0 code. MIT spark-api may be evaluated. |
| Observable (tasgon/observable) | MPL-2.0 | Reference for entity/tick attribution model (M4) | Not integrated. File-level copyleft if reused. |
| CrashSleuth (Holo795/CrashSleuth) | MIT | Reference for crash rules + bisect (M6/M7); `signatures.json` partly adapted from codex-minecraft (MIT, Aternos GmbH) | Not integrated. |
| MCMark (Camawama/MCMark) | GPL-3.0 | Candidate: run externally, import JSON results (M7) | Not integrated. Do not copy GPL-3.0 code. |
| MCTest (CoolerProMC) | **unverified** | Candidate: lab client automation (M7) | Not integrated. Verify licence before any reuse. |
| Distant Horizons | LGPL-3.0-only | LOD adapter reference (M4), pinned version only | Not integrated. Do not copy LGPL-3.0 code into MIT components. |
| C2ME upstream (RelativityMC/C2ME-fabric) | MIT | Concurrency architecture reference; Fabric-only, do not install on Forge | Not integrated. |
| C2ME-Forge (Makki132 port) | MIT (upstream; full notice in jar) | Observe as installed mod (M4) | Not integrated. |
| Systrace (AweiMC/Systrace) | AGPL-3.0 | Reference for JFR/mixin export (M3/M6) | Not integrated. Do not bundle AGPL-3.0 code. |
| Crash Assistant (KostromDan/Crash-Assistant) | **unresolved** (GitHub NOASSERTION; Modrinth changelog says MIT → LGPL) | Reference for post-crash UX (M6) | Not integrated. Resolve licence before any reuse. |
| OpenGLDebug (Drullkus/OpenGLDebug) | **unresolved** (GitHub NOASSERTION; LICENSE file present, unread) | Reference for GL debug labels (M5) | Not integrated. Read LICENSE before any reuse. |
| TaskManager (Wueffi/TaskManager) | **unverified** | Reference for UI/data model only | Not integrated. Fabric-only; no 1.20.1/Forge build found. |
| Perfetto (google/perfetto) | Apache-2.0 | Export format + local viewer (M2) | Not vendored. Attribution if any code is ever vendored. |
| SuperChunk (TheProKnightGamer/SuperChunk) | LGPL-3.0 | Worldgen adapter reference (M4); local copy `forge-1.20.1` @ `b7b03d2` | Not integrated. Do not copy code. |
| gpu-pregenerator (James-bb-ALT/gpu-pregenerator) | MIT (clean-room) | Adjacent worldgen work; M4 adapter candidate; local clone @ `37c58c7` | Not integrated. |
| Minecraft Forge 1.20.1 | LGPL-2.1 | Target platform (dependency, not redistributed code) | Not yet used (no build). |
| SpongePowered Mixin / MixinExtras / ASM / ModLauncher / Forge EventBus | Per-project (MIT / BSD-style / LGPL — verify at build time) | Used via Forge; versions are those embedded by Forge 47.x | Not yet used. Record exact versions when the Forge module is created. |
| JUnit 5 | EPL-2.0 | Unit tests (test scope only) | Not yet used. |
| OSHI | BSD-3-Clause | Optional multiplatform telemetry (watchdog) | Not yet used. Verify at adoption. |
| async-profiler | Apache-2.0 | Optional native sampling backend | Not yet used. Windows support not assumed. |
| Eclipse MAT / Jifa | EPL-2.0 / Apache-2.0 | External heap analysis; import results, do not bundle | Not integrated. |
| RenderDoc | MIT | External frame capture | Not integrated. |
| SQLite | Public domain (blessing) | Session index | Not yet used. |
| OpenAPI / MCP | Per-spec | API contract / optional read-only agent API | Contract only (`schemas/openapi.yaml`). |

## 3. Concept attribution

- **Framewatch** (concept by Lucas Willuweit, Modpack Engineer,
  https://modpackengineer.com/): inspiration only. No public code was
  found; no parity is claimed. Credit the author where the inspiration
  is mentioned; do not imply endorsement.

## 4. Minecraft / Mojang

Minecraft, its assets, and proprietary jars are **not redistributed** by
this project. The Forge MDK and the game itself are obtained by the user
through their own launcher/installer. No Minecraft asset is included in
this repository.
