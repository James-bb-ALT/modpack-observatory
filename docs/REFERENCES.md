# REFERENCES — Modpack Observatory

Catalogue of references from the source prompt (research dated 09/12/2026),
preserved in full, plus the audit records produced on 2026-12-09. This file is
the §11 deliverable "preserving all useful appendix links + audit notes per
repo, licences and commits".

**Legend (from the source prompt):** V = page/documentation located in the
09/12/2026 revalidation; R = known reference preserved from earlier research,
not individually revalidated at that stage; I = conceptual reference without
confirmed code/compatibility. **V does not mean audited licence, tested build,
full compatibility, or guaranteed latest version.** The agent must open each
URL before using it, verify the canonical link, licence/SPDX, commit/tag,
Minecraft/loader/Java version, APIs, releases, and dependencies. If invalid,
locate the official source and record the replacement; do not use unknown
mirrors. Do not install conflicting tools in the same benchmark. Do not copy
code without licence permission.

**Audit status added 2026-12-09:** entries marked `AUDITED 2026-12-09` were
checked by live page reads in this run; their §G record appears in §2 below.
All other entries keep their original V/R/I status and are marked
"not re-verified in this run". Nothing in this file guarantees that a link
works, a licence permits reuse, or a version is compatible.

No link in this catalogue guarantees operation, reuse rights, or
compatibility between mods. The research performed no real execution of the
JARs nor a complete code audit. Validation is part of milestone M0.

---

## 1. Preserved appendix (complete, as researched 09/12/2026)

### A. Priority references — study first

| Project | Links | Status and recommended use |
|---|---|---|
| Lucas Willuweit / Modpack Engineer | [Site](https://modpackengineer.com/) · [Author](https://modpackengineer.com/about/lucas-willuweit) · [Networks](https://linktr.ee/modpackengineer) | V for author, I for Framewatch. No public Framewatch repository confirmed; inspiration, not dependency. |
| TaskManager | [GitHub](https://github.com/Wueffi/TaskManager) · [Modrinth](https://modrinth.com/mod/taskmanager/) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/taskmanager) · [Video](https://www.youtube.com/watch?v=YeJJnLdL9i0) | V; Fabric client profiler, modern versions. Audit attribution, data model, UI and render buckets; selective port if licensed, do not install directly on Forge. |
| What's Laggin? | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/whats-laggin) · [1.20.1 files](https://www.curseforge.com/minecraft/mc-mods/whats-laggin/files/all?page=1&pageSize=20&showAlphaFiles=hide&version=1.20.1) | V; Forge 1.20.1 build located. Inspect reports/hooks and licence; use as an independent profiler. Specific version must be confirmed, as research results diverge between releases. |
| GradleMC | [GitHub](https://github.com/SoumyajitXD/GradleMC) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/gradlemc) · [Forge 1.20.1 build](https://www.curseforge.com/minecraft/mc-mods/gradlemc/files/8608438) | V; documentation states v1.1.0 Forge 1.20.1 and Kotlin for Forge; evaluate UI, reports and integrated diagnostics. |
| Spark | [GitHub](https://github.com/lucko/spark) · [Docs](https://spark.lucko.me/docs/) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/spark) · [Example Forge build](https://www.curseforge.com/minecraft/mc-mods/spark/files/4738952) | V for Forge build; profiling engine, commands, formats/offline integration, sampling and tick health. **AUDITED 2026-12-09 — see §2.** |
| Systrace | [GitHub](https://github.com/AweiMC/Systrace) · [Modrinth](https://modrinth.com/mod/systrace) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/systrace) | V; Forge 1.20.1 builds; study mixin/thread/JFR export. **AUDITED 2026-12-09 — see §2.** |
| Observable | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/observable) · [Modrinth](https://modrinth.com/mod/observable) | V for CurseForge/Forge 1.20.1 build; follow the project's code link. Entity/block-entity profiling and location. **AUDITED 2026-12-09 — see §2.** |
| MangoHudMC | [GitLab](https://gitlab.com/AltRossell/mangohudmc) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/mangohudmc) | V; Forge 1.20.1 builds; HUD, frametime, 1%/0.1% lows, GC markers, CSV benchmarks. |
| FrameGuard | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/frameguard) | V; Forge 1.20.1; stutters/monitoring. Optimisations may confuse the baseline; disable when possible or test separately. |
| Crash Assistant | [GitHub](https://github.com/KostromDan/Crash-Assistant) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/crash-assistant) · [Modrinth](https://modrinth.com/mod/crash-assistant) | V for repo and CurseForge; post-crash GUI, logs/hs_err/modlist, classification; confirm 1.20.1 branch. **AUDITED 2026-12-09 — see §2.** |
| CrashSleuth | [GitHub](https://github.com/Holo795/CrashSleuth) · [Docs](https://holo795.github.io/CrashSleuth/) | V; analysis rules, prelaunch, bisect, read-only MCP and real cases. Verify specific Forge target support; reference even without direct port. **AUDITED 2026-12-09 — see §2.** |
| MCMark | [GitHub](https://github.com/Camawama/MCMark) · [README](https://github.com/Camawama/MCMark/blob/main/README.md) | V; Forge 1.20.1, Forge 47.4+ documented. Benchmark workload, environment, comparability and hashes. **AUDITED 2026-12-09 — see §2.** |
| MCTest | [Site](https://mctest.coolerpromc.com/) · [Getting Started](https://mctest.coolerpromc.com/guide/getting-started) · [Tips](https://mctest.coolerpromc.com/guide/tips) · [Maven](https://maven.coolerpromc.com/releases/) | V; Forge 1.20.1 artefact documented; test client automation, camera, freeze/step and GameTests. Use the project's instructions/versions. **AUDITED 2026-12-09 — see §2.** |
| Why Loaded | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/why-loaded) · [Forge 1.20.1 build](https://www.curseforge.com/minecraft/mc-mods/why-loaded/files/9640445) | V; reason chunks are loaded/tickets; reference for retention diagnostics. |
| OpenGLDebug | [GitHub](https://github.com/Drullkus/OpenGLDebug) · [1.20.1 branch](https://github.com/Drullkus/OpenGLDebug/tree/1.20.1) | V; debug labels/annotations for RenderDoc; confirm loader and real integration. **AUDITED 2026-12-09 — see §2.** |
| Perfetto | [Site](https://perfetto.dev/) · [GitHub](https://github.com/google/perfetto) · [Docs](https://perfetto.dev/docs/) · [Chrome JSON trace](https://perfetto.dev/docs/getting-started/other-formats) · [UI](https://ui.perfetto.dev/) | R; format and temporal visualisation, offline/local analysis. Avoid sending sensitive traces; prefer local UI. **AUDITED 2026-12-09 — see §2.** |
| Modpack Dev Wiki | [Profiling/debug Forge 1.20.1 list](https://modpack-dev-knowledgebase.github.io/modpack-dev-wiki/wiki/useful-mods/profiling/1.20.1/forge/) | V; additional catalogue of mods and canonical sources. |

### B. CPU / JVM / memory / GC

| Project / resource | Link | Status / use |
|---|---|---|
| async-profiler | https://github.com/async-profiler/async-profiler | R; native CPU, alloc and lock sampling as supported by the OS; do not assume Windows. |
| Oracle JDK 17 Troubleshooting | https://docs.oracle.com/en/java/javase/17/troubleshoot/diagnostic-tools.html | R; JVM diagnostics. |
| jcmd JDK 17 | https://docs.oracle.com/en/java/javase/17/docs/specs/man/jcmd.html | R; commands, impact and syntax. |
| JFR Java 17 API | https://docs.oracle.com/en/java/javase/17/docs/api/jdk.jfr/module-summary.html | R; custom events, recording and consumers. |
| JMX / management | https://docs.oracle.com/en/java/javase/17/docs/api/java.management/module-summary.html | R; ThreadMXBean, MemoryMXBean, BufferPoolMXBean, GC. |
| Java Instrumentation | https://docs.oracle.com/en/java/javase/17/docs/api/java.instrument/module-summary.html | R; optional agent and transformer. |
| Java attach | https://docs.oracle.com/en/java/javase/17/docs/api/jdk.attach/module-summary.html | R; availability and limitations. |
| VisualVM | https://visualvm.github.io/ | R; independent validation. |
| JDK Mission Control | https://github.com/openjdk/jmc | R; JFR analysis. |
| Eclipse MAT | https://eclipse.dev/mat/ | R; dominator tree/retained size/GC roots. |
| Eclipse Jifa | https://eclipse-jifa.github.io/jifa/ | R; JVM and heap analysis. |
| AllTheLeaks | https://github.com/pietro-lopes/AllTheLeaks | R; real leak patterns and fixes; audit compatibility/licence. |
| ModernFix | https://github.com/embeddedt/ModernFix | R; startup, memory, deadlock patterns and optimisations. |
| Memory Leak Fix Modern Port | https://www.curseforge.com/minecraft/mc-mods/memory-leak-fix-modern-port | R; validate page/build; leak patterns. |
| YourKit | https://www.yourkit.com/ | R; optional commercial profiler. |
| JProfiler | https://www.ej-technologies.com/jprofiler | R; optional commercial profiler. |
| OSHI | https://github.com/oshi/oshi | R; multiplatform telemetry; check metrics/process APIs. |
| Forge Profiler | https://modrinth.com/mod/forgeprofiler | R; verify existence, version and coverage before recommending. |
| More Profiling | https://modrinth.com/mod/more-profiling | R; startup profiling, verify loader/version. |
| Loading Profiler | https://www.curseforge.com/minecraft/mc-mods/loading-profiler-forge-neoforge | V; 1.20.1 build located; startup timings. |
| Performance Analyzer | https://www.curseforge.com/minecraft/mc-mods/performance-analyzer | V; phenomenon/load diagnostics, verify target file and limitations. |

### C. Rendering / GPU / frame

| Project / resource | Link | Status / use |
|---|---|---|
| RenderDoc | https://github.com/baldurk/renderdoc | R; frame capture and draw calls. |
| RenderDoc docs | https://renderdoc.org/docs/ | R; debug/capture. |
| NVIDIA Nsight Graphics | https://developer.nvidia.com/nsight-graphics | R; GPU analysis, verify OpenGL/driver support. |
| NVML | https://developer.nvidia.com/management-library-nvml | R; NVIDIA telemetry, WDDM/process limitations. |
| NVML API | https://docs.nvidia.com/deploy/nvml-api/ | R; metrics and availability. |
| LWJGL | https://www.lwjgl.org/ | R; Java/OpenGL APIs available in the game version. |
| OpenGL Timer Query | https://www.khronos.org/registry/OpenGL/extensions/ARB/ARB_timer_query.txt | R; non-blocking temporal queries. |
| KHR_debug | https://registry.khronos.org/OpenGL/extensions/KHR/KHR_debug.txt | R; debug labels/groups. |
| Frame Profiler | https://www.curseforge.com/minecraft/mc-mods/frame-profiler | V; Fabric 26.3 per located page; inspiration only for render buckets/API. |
| BenchBurner | https://modrinth.com/project/benchburner | R; overlay/bench export, verify version. |
| Embeddium | https://github.com/embeddedt/embeddium | R; renderer adapter; inspect installed branch/build. |
| Oculus | https://github.com/Asek3/Oculus | R; shader adapter, verify branch. |
| Iris | https://github.com/IrisShaders/Iris | R; shader reference; do not assume Forge compatibility. |
| Sodium | https://github.com/CaffeineMC/sodium | R; renderer reference; use the version/port actually installed. |

### D. Worldgen / chunks / LOD / network

| Project / resource | Link | Status / use |
|---|---|---|
| Chunk Loading Profiler | https://www.curseforge.com/minecraft/mc-mods/chunk-loading-profiler | V for 1.20.1 reference found; verify official artefact/loader and command. |
| Cyanide | https://modrinth.com/mod/cyanide · https://github.com/alcatrazEscapee/cyanide | R; feature/codec/datapack errors. |
| ChunkDebug | https://github.com/senseiwells/ChunkDebug | R; Fabric reference/tickets and visualisation, do not install directly without a proper build. |
| LagMap | https://modrinth.com/mod/lagmap | R; chunk heatmaps, validate version. |
| ChunkSense | https://modrinth.com/mod/chunksense | V; smart chunk loading/watchdog; do not mix optimisations with baseline. |
| Distant Horizons | https://modrinth.com/mod/distanthorizons/ · https://gitlab.com/distant-horizons-team/distant-horizons | V for pages/repo, confirm exact commit of the installed version. LOD, queue, DB, rendering. **AUDITED 2026-12-09 — see §2.** |
| C2ME upstream | https://github.com/RelativityMC/C2ME-fabric | R; concurrency architecture, do not install on Forge. |
| C2ME Forge candidate | https://github.com/SebastianDanielFrenz/c2me-forge/tree/forge/1.20.1 | V; documented candidate port, do not assume it is the user's. **AUDITED 2026-12-09 — see §2 (note: a different, more active port was found; see record).** |
| Packet Profiler | https://www.curseforge.com/minecraft/mc-mods/packet-profiler | V; Forge 1.20.1 located, validate features. |
| PacketProbe | https://www.curseforge.com/minecraft/mc-mods/packetprobe | V; Forge 1.20.1 client-side. |
| Network Analyzer | https://www.curseforge.com/minecraft/mc-mods/network-analyzer | R; confirm build/features. |
| Forge ChunkEvent.Load docs | https://lexxie.dev/forge/1.20.1/net/minecraftforge/event/level/ChunkEvent.Load.html | V; 1.20.1 API reference, confirm in source/mappings. |
| Forge ChunkDataEvent.Load docs | https://mcstreetguy.github.io/ForgeJavaDocs/1.20.1-latest/net/minecraftforge/event/level/ChunkDataEvent.Load.html | V; async event during deserialisation; do not touch world/thread improperly. |

**Custom mods and local forks:** DH Turbo, Branched, SuperChunk, Voxe CDGen,
DH CDGen, Seedgen Vox/Volcanite, Terra/Hydrogen and Opticore Living Horizons
Lux GPU Generator. There are no confirmed URLs/commits in this catalogue for
the user's specific versions; the agent must discover the real repos/folders
in the workspace and record them in the audit. Do not substitute a homonymous
project without validation.

Local status found 2026-12-09 (see `docs/AUDIT.md` §4): SuperChunk local
copies exist (`~/workspace/corner-hoist/superchunk-forge`, branch
`forge-1.20.1`, HEAD `b7b03d2`; `~/workspace/corner-hoist/superchunk-main`,
branch `main`, HEAD `9fd7682`). No local copies of DH Turbo, Branched,
Seedgen, Voxe CDGen, DH CDGen, Terra/Hydrogen, or Opticore were found.
gpu-pregenerator (Forge 1.20.1, MIT clean-room) exists at
`~/workspace/corner-hoist/gpu-pregenerator`, HEAD `37c58c7`.

### E. Crash / mixin / isolation

| Project / resource | Link | Status / use |
|---|---|---|
| Not Enough Crashes Forge | https://www.curseforge.com/minecraft/mc-mods/not-enough-crashes-forge | R; verify branch and version. |
| Mixin Conflict Helper | https://github.com/isXander/MixinConflictHelper | R; failure explanation and presentation. |
| Too Many Crashes | https://www.curseforge.com/minecraft/mc-mods/too-many-crashes | R; validate existence/loader and functions. |
| MC Crash Doctor | https://github.com/pop1022/mc-crash-doctor | R; rules, validate source/licence. |
| Mod Bisect Tool | https://github.com/Qendolin/mod-bisect-tool | R; isolation techniques. |
| Binary Search Mod Manager | https://github.com/RoarkCats/binary-search-mod-manager | R; dependency-aware bisect, verify code. |
| Minecraft Binary Search Tool | https://github.com/Redwood4413/MinecraftBinarySearchTool | R; isolation. |
| SpongePowered Mixin | https://github.com/SpongePowered/Mixin | R; transforms/configs, use the version embedded by Forge. |
| Mixin wiki | https://github.com/SpongePowered/Mixin/wiki | R; injection, debugging, refmaps. |
| MixinExtras | https://github.com/LlamaLad7/MixinExtras | R; optional dependency, verify compatibility. |
| ASM | https://asm.ow2.io/ | R; bytecode inspection and selective instrumentation. |
| ModLauncher | https://github.com/McModLauncher/modlauncher | R; transforms and lifecycle. |
| Forge EventBus | https://github.com/MinecraftForge/EventBus | R; dispatch/listener instrumentation, study exact version. |
| Delta Debugging | https://www.st.cs.uni-saarland.de/dd/ | R; ddmin and combination isolation. |

### F. Build, tests and benchmarking

| Project / resource | Link | Status / use |
|---|---|---|
| Forge 1.20.1 docs | https://docs.minecraftforge.net/en/1.20.1/ | R; target documentation. |
| Forge source | https://github.com/MinecraftForge/MinecraftForge | R; select branch/tag 1.20.1/47.x. |
| Forge MDK | https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html | R; exact MDK/build. **AUDITED 2026-12-09 — see §2.** |
| ForgeGradle | https://github.com/MinecraftForge/ForgeGradle | R; toolchain, mappings, reobf. |
| Forge GameTest | https://docs.minecraftforge.net/en/1.20.x/misc/gametest/ | R; verify exact 1.20.1 docs. |
| Forge Debug Profiler | https://docs.minecraftforge.net/en/latest/misc/debugprofiler/ | V for current docs; confirm 1.20.1 differences. |
| Parchment | https://parchmentmc.org/ | R; optional mappings, pin version. |
| MC Runtime Test | https://github.com/headlesshq/mc-runtime-test | V; boot CI, select Java 17-compatible version. |
| MC Runtime Test Mod | https://github.com/headlesshq/mc-runtime-test-mod | V; runtime test across loaders. |
| HeadlessMC | https://headlesshq.github.io/headlessmc/launch/ · https://github.com/headlesshq/headlessmc | V; headless CI launcher, do not use to measure GPU performance. |
| Benchmark Mod | https://github.com/youyiMC/Benchmark-Mod | R; NeoForge reference, verify existence/version. |
| JUnit 5 | https://junit.org/junit5/ | R; Java unit tests. |
| Playwright | https://playwright.dev/ | R; dashboard E2E. |
| Vitest | https://vitest.dev/ | R; frontend tests. |
| SQLite | https://sqlite.org/ | R; local index, not a synchronous writer on the hot path. |
| React | https://react.dev/ | R; frontend option. |
| Svelte | https://svelte.dev/ | R; frontend alternative, choose one. |
| OpenAPI | https://spec.openapis.org/ | R; API contract. |
| MCP | https://modelcontextprotocol.io/ | R; optional API for agents, read-only by default. |
| Gradle Wrapper | https://docs.gradle.org/current/userguide/gradle_wrapper.html | R; reproducible build. |
| GitHub Actions | https://docs.github.com/en/actions | R; CI. |

---

## 2. Audit records (§G format) — verified 2026-12-09

Checked by live page reads (`browser.open` / `browser.search`) on
2026-12-09. "Commit/tag/release" is the HEAD commit reported by the hosting
page at check time, unless stated otherwise. No code was copied; no repository
was cloned. Decisions are recommendations for the Observatory, not final
architecture — they are revisited when an adapter is actually designed.

### Spark

```text
Project: Spark (lucko/spark)
Canonical URL: https://github.com/lucko/spark
Checked at: 2026-12-09
Commit/tag/release: not pinned in this run; last push reported 2026-10-07 (one source) / 2026-09-12 (another). No commit hash recorded — pin before use.
License + file/link: GNU GPL-3.0 (LICENSE.txt); spark-api submodule MIT (spark-api/LICENSE.txt)
Minecraft / loader / Java: Minecraft clients, servers and proxies; Forge 1.20.1 build exists on CurseForge (file 4738952 per prompt). Java version not re-verified here.
Relevant modules/classes: CPU profiler, memory inspection, server health; spark API; .proto profile format (vendored by spark-profiler-mcp, MIT)
Verified capabilities: CPU profiling (built-in Java engine, WarmRoast-based; async-profiler engine), heap summary / heap dump, GC monitor, tick health, /spark profiler commands, offline profile import.
Unverified assumptions: exact Forge 1.20.1 file version and its behaviour on the target pack; async-profiler availability on Windows (platform-dependent).
Decision: reference-only (primary) — use as an optional external backend / import format, not as a bundled dependency. Do not copy GPL-3.0 code into this repo. The MIT-licensed spark-api may be evaluated for integration in M3.
Compatibility evidence: CurseForge Forge 1.20.1 file exists; docs at https://spark.lucko.me/docs/ reachable. No in-game test performed here.
Tests required: M3 — import a Spark profile offline; run /spark profiler alongside Observatory passive mode and compare attribution; verify no upload happens.
Attribution / NOTICE requirements: GPL-3.0 attribution if redistributed; MIT notice for spark-api.
```

### Observable

```text
Project: Observable (tasgon/observable)
Canonical URL: https://github.com/tasgon/observable
Checked at: 2026-12-09
Commit/tag/release: HEAD 8348c793144653f45954f05da370b4bd02169553 (default branch 1.21 at check time; 1.20.1 branch/tag NOT confirmed here — pin before use)
License + file/link: Mozilla Public License 2.0 (LICENSE file)
Minecraft / loader / Java: 1.16–1.21, (Neo)Forge and Fabric; Forge 1.20.1 build on CurseForge (updated 2025-06-26 per listing). Requires Kotlin for Forge / Fabric Language Kotlin.
Relevant modules/classes: common/fabric/forge modules; entity and block-entity tick profiling, 3D overlay, web results list.
Verified capabilities: profiles (tile) entities, shows tick time and location, operator-gated commands (/observable profile, /observable run <duration>), keybind R GUI.
Unverified assumptions: exact 1.20.1 file version; behaviour with the target pack's NPC/entity mods; whether the 1.20.1 branch still receives fixes.
Decision: reference-only — study its per-entity tick attribution model for the M4 entity/tick design; run it side-by-side as an independent profiler. Do not copy code without MPL-2.0 compliance (file-level copyleft).
Compatibility evidence: CurseForge lists 1.20.1 + Forge; GitHub repo live with 25 releases. No in-game test performed here.
Tests required: M4 — compare Observatory entity rankings against Observable on the same session; T19 fixture.
Attribution / NOTICE requirements: MPL-2.0 notices per file if reused.
```

### CrashSleuth

```text
Project: CrashSleuth (Holo795/CrashSleuth)
Canonical URL: https://github.com/Holo795/CrashSleuth
Checked at: 2026-12-09
Commit/tag/release: HEAD a92a20e4b434e09c540ca73485946adbf244bd8a (main, 99 commits, 1 release/tag). Created 2026-09-21.
License + file/link: MIT (LICENSE file)
Minecraft / loader / Java: 1.19–latest, vanilla/Paper/Fabric/NeoForge/Forge servers and clients. CLI requires Java 21 (NOT Java 17) — see note below.
Relevant modules/classes: core-engine, core-logs, core-bisect, core-runner, cli, desktop, lab/corpus, signatures.json (partly adapted from codex-minecraft, MIT, Aternos GmbH).
Verified capabilities: log/crash/hs_err/spark-profile analysis, pre-launch checks, dependency-aware bisect with real launches, readable (deobfuscated) traces, read-only MCP (analyze, inventory, compare, readable, config_read, known_settings), local-first (nothing leaves the machine unless asked).
Unverified assumptions: Forge 1.20.1-specific behaviour was claimed in its platform table but not exercised here; no run was performed.
Decision: reference-only — the strongest reference for the M6/M7 crash rules and bisect design. Do NOT bundle: it needs Java 21 while the Observatory targets Java 17, and its bisect launches real games. Study signatures.json structure and its "what it refuses to say" false-positive discipline.
Compatibility evidence: README platform table lists Forge clients/servers 1.19–latest; lab/corpus approach documented. No execution here.
Tests required: M6 — cross-check Observatory CRASH_CAUSE findings against CrashSleuth on the same crash reports; M7 — compare bisect outcomes on a disposable instance.
Attribution / NOTICE requirements: MIT; NOTICE file exists in repo; codex-minecraft attribution for adapted signatures.
```

### MCMark

```text
Project: MCMark (Camawama/MCMark)
Canonical URL: https://github.com/Camawama/MCMark
Checked at: 2026-12-09
Commit/tag/release: HEAD 067f84a74402e1a457444dcf9a4de2c822fc1c76 (main, 5 commits, 0 releases/tags). Created 2026-11-05 — very young project.
License + file/link: GNU GPL-3.0 (LICENSE.txt)
Minecraft / loader / Java: Forge 1.20.1, Forge 47.4+ documented; Java 17 (build per README). Mod id mcmark.
Relevant modules/classes: BenchmarkSpec (versioned workload constants), result schema docs/SPEC.md, /mcmark commands, environment fingerprint, PURE/OPTIMIZED classification.
Verified capabilities: deterministic 8-phase benchmark (~5 min: warmup, idle tick, chunk generation, entity stress, item stress, redstone, fluids, client render/FPS), overall + server/client sub-scores, JSON results under <instance>/mcmark/results/, -Dmcmark.autorun for servers, upload off by default.
Unverified assumptions: no independent run exists; leaderboard not open; score comparability across machines unproven here.
Decision: reference-only (primary) / integrate (candidate, M7) — do not bundle GPL-3.0 code. Candidate: run MCMark as an external benchmark and import its JSON results into the Observatory lab for comparison; or reimplement a compatible scenario runner from its SPEC.md. Decide at M7 after reading docs/SPEC.md.
Compatibility evidence: README documents Forge 1.20.1 + Java 17 build; no run performed here.
Tests required: M7 — run B-scenarios against MCMark on the same instance and compare scores; verify its JSON schema matches docs/SPEC.md.
Attribution / NOTICE requirements: GPL-3.0; CREDITS.txt exists in repo.
```

### MCTest

```text
Project: MCTest (CoolerProMC)
Canonical URL: https://mctest.coolerpromc.com/
Checked at: 2026-12-09
Commit/tag/release: not pinned in this run; docs state 1.20.1 is supported for Fabric and Forge; Maven https://maven.coolerpromc.com/releases/ publishes com.coolerpromc.mctest artifacts. No commit hash recorded — pin before use.
License + file/link: not verified in this run — check the repository/docs before any reuse. (Docs site and Maven repo reachable; licence not stated on the pages read.)
Minecraft / loader / Java: 1.20.1 (Fabric + Forge), 1.21.1/26.x (Fabric + NeoForge). Java version per docs (not re-verified here).
Relevant modules/classes: dev-only client mod + MCP server (Node) over WebSocket JSON-RPC on 127.0.0.1:25599; mc_* tools (world create/join, click, screenshot, player state, crash report).
Verified capabilities: drives a running client like Playwright (open worlds, click GUIs, walk/mine/place/craft, run commands, screenshots), loopback-only control, dev-runtime dependency only (never shipped).
Unverified assumptions: licence; exact Forge 1.20.1 artifact coordinates for the current release; MCP server behaviour on Windows.
Decision: integrate (candidate, M7) — evaluate as the lab's client-automation driver for reproducible scenarios (B03–B11). Dev-only, loopback-only design matches the Observatory's offline/local stance. Do not ship it in the production jar.
Compatibility evidence: docs site live; getting-started and tools reference reachable; 1.20.1 Forge explicitly listed. No run performed here.
Tests required: M7 — drive a dev client through a B05 flight scenario; verify determinism and that no MCTest code ships in the production jar.
Attribution / NOTICE requirements: unknown — verify licence before reuse.
```

### Distant Horizons

```text
Project: Distant Horizons (distant-horizons-team/distant-horizons)
Canonical URL: https://gitlab.com/distant-horizons-team/distant-horizons
Checked at: 2026-12-09
Commit/tag/release: not pinned in this run; releases verified: 3.3.3-1.20.1 (forge/fabric) published 2026-09-29; 3.3.0-1.20.1 on Modrinth. No commit hash recorded — pin the installed version's commit before adapter work.
License + file/link: LGPL-3.0-only
Minecraft / loader / Java: 1.20.1 Forge + Fabric in one jar (1.20.4 and older); 1.20.6+ is Fabric + NeoForge. Java version per release (not re-verified here).
Relevant modules/classes: LOD generation pipeline (request -> queue -> generation -> LOD data -> DB -> mesh -> GPU upload -> render). Exact class names NOT verified here — inspect the pinned source at M4.
Verified capabilities: LOD terrain far beyond render distance; DH 3.3.x for 1.20.1 exists on Modrinth/CurseForge; Turbo for DH (MIT, by Pocky) targets DH 3.3 on 1.20.1 Forge but its 1.20.1 build (1.4.0) is behind the newer versions.
Unverified assumptions: API surface for an Observatory adapter; DB format; queue/task IDs; behaviour with the user's worldgen mods.
Decision: reference-only (M4) — design the LOD adapter against the pinned installed version only; never assume APIs from the mod's name. LGPL-3.0: do not copy code into MIT components.
Compatibility evidence: Modrinth 3.3.3-1.20.1 file (forge/fabric, client+server) confirmed by secondary sources. No in-game test here.
Tests required: M4 — B10/B11 scenarios; LOD backlog and completeness checks against a pinned DH build.
Attribution / NOTICE requirements: LGPL-3.0 attribution.
```

### C2ME-Forge (candidate port)

```text
Project: C2ME-Forge — IMPORTANT: the appendix's candidate (SebastianDanielFrenz/c2me-forge, branch forge/1.20.1) was NOT the most active port found. Two distinct projects exist; do not confuse them.
Canonical URL (appendix candidate): https://github.com/SebastianDanielFrenz/c2me-forge/tree/forge/1.20.1
Canonical URL (active port found 2026-12-09): https://www.curseforge.com/minecraft/mc-mods/concurrent-chunk-management-engine-forge (by Makki132; also on Modrinth as c2mef)
Checked at: 2026-12-09
Commit/tag/release: appendix candidate — not verified in this run (branch existence not confirmed). Active port: c2meforge-0.2.0-forge.9.9.2-all.jar, build 2026-10-23, CurseForge file 9292977 (updated 2026-10-31). No commit hash recorded.
License + file/link: upstream C2ME (RelativityMC/C2ME-fabric) is MIT; the Forge port redistributes under the same MIT licence with the full notice in the jar (per its CurseForge page). The SebastianDanielFrenz candidate's licence was not verified.
Minecraft / loader / Java: 1.20.1, Forge 47.x, Java 17+ (active port). Upstream C2ME-fabric is Fabric-only — do not install on Forge.
Relevant modules/classes: concurrent chunk generation/loading/saving; c2me.toml settings. Exact class names NOT verified here.
Verified capabilities: active port claims 4.3x faster /chunky radius 1000 pregen (3:28 -> 0:48, 3 runs each, vanilla dedicated server) — a vendor claim, NOT verified here. Multiple freeze/crash fixes shipped in the 9.x series (server freeze next to never-finishing chunks, Twilight Forest crash, chunk-save retries).
Unverified assumptions: stability with the target pack; whether the SebastianDanielFrenz candidate or the Makki132 port is the one the user runs (if either); interaction with ModernFix's chunk-deadlock fix (noted as conflicting on the port's page).
Decision: reference-only — the Observatory must observe C2ME-Forge as an installed mod, never assume its internals. Adapter design (M4) only after the installed build is inventoried. Upstream C2ME-fabric remains architecture reference only.
Compatibility evidence: CurseForge 1.20.1 files exist for the active port. No in-game test here.
Tests required: M4 — B05/B11 with and without the port in a disposable instance; duplicate-work and completeness checks.
Attribution / NOTICE requirements: MIT (upstream); full notice in the port's jar.
```

### Forge 1.20.1 docs / MDK

```text
Project: Minecraft Forge 1.20.1 (MinecraftForge/MinecraftForge)
Canonical URL: https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html
Docs: https://docs.minecraftforge.net/en/1.20.1/
Checked at: 2026-12-09
Commit/tag/release: latest 1.20.1 build listed at check time: 47.4.29 (2026-11-08); MDK SHA1 0a91a83a68da191fdee768c517437139897e4d6a, MD5 37227eebd536111f949fd339af1243ca. Recommended build 47.4.0 (2025-01-04). Source repo default branch 1.20.x, HEAD ed2ba0f52cab918f4a9aee66b4dfe1737e5d5f5f (mirror listing; not verified as canonical).
License + file/link: Forge is LGPL-2.1 (project licence; MDK ships the licence text). Verify in the MDK before redistribution.
Minecraft / loader / Java: Minecraft 1.20.1, Forge 47.x, Java 17.
Relevant modules/classes: ModLauncher, EventBus, registries, ChunkEvent/ChunkDataEvent (see §D links), GameTest support.
Verified capabilities: MDK download page live; 47.4.29 is the newest 1.20.1 build at check time; 47.4.0 is the recommended build.
Unverified assumptions: none material — but no MDK was downloaded and no build was run here.
Decision: integrate — this is the target platform. Pin Forge 47.4.0 (recommended) or a newer 47.4.x with a recorded reason; record the MDK SHA1 in the build docs when the Forge module is created.
Compatibility evidence: official downloads page; changelog for 47.4.x available.
Tests required: M0/M1 — build the MDK skeleton, runClient/runServer, reobfuscated jar smoke test.
Attribution / NOTICE requirements: LGPL-2.1; Forge is a dependency, not redistributed code.
```

### Perfetto

```text
Project: Perfetto (google/perfetto)
Canonical URL: https://github.com/google/perfetto
Checked at: 2026-12-09
Commit/tag/release: not pinned in this run; latest release reported 59.1 (2026-10-27). No commit hash recorded — pin before vendoring anything.
License + file/link: Apache-2.0 (LICENSE)
Minecraft / loader / Java: n/a — external tracing suite (Android/Chromium default). No Minecraft dependency.
Relevant modules/classes: Trace Processor (SQL over traces), Perfetto UI (ui.perfetto.dev, fully local/offline), Chrome JSON trace import, TrackEvent proto format.
Verified capabilities: UI opens Chrome JSON traces locally with no upload; Trace Processor queries traces as SQLite; JSON trace format is legacy/best-effort — TrackEvent is the recommended native format.
Unverified assumptions: that a Chrome-JSON export from the Observatory opens cleanly in the current UI (must be tested at M2 with a real export).
Decision: integrate (format + viewer) — export Perfetto/Chrome Trace JSON from the Observatory (M2) and validate it opens at ui.perfetto.dev; do not vendor Perfetto code. Prefer the local UI; never upload traces containing personal data.
Compatibility evidence: GitHub repo live, Apache-2.0 confirmed; docs at https://perfetto.dev/docs/ reachable.
Tests required: M2 — export a real session as Chrome JSON, open in the Perfetto UI, verify pid/tid/us conversion, counters and flows; T31 clock-offset handling.
Attribution / NOTICE requirements: Apache-2.0 attribution if any code is vendored (none planned).
```

### Systrace

```text
Project: Systrace (AweiMC/Systrace)
Canonical URL: https://github.com/AweiMC/Systrace
Checked at: 2026-12-09
Commit/tag/release: HEAD af298dafd233109a2cfd57ee9f92aaccbf9a9881 (main, 17 commits, 1 release/tag). Created 2025-05-20.
License + file/link: GNU AGPL-3.0 (LICENSE)
Minecraft / loader / Java: modules common/fabric/neoforge — NO Forge module in the repo listing at check time. CurseForge/Modrinth list Forge 1.20.1 builds per the prompt, but this was not confirmed from the repo. Java version not verified.
Relevant modules/classes: /ste (mixin states, thread details, system diagnostics), /ste jfr start|stop (JFR recording to ./systrace).
Verified capabilities: mixin-state export, thread dump, JFR start/stop commands, server-only or client-only install.
Unverified assumptions: whether a Forge 1.20.1 build actually exists and works; AGPL-3.0 network clause implications for any integration.
Decision: reference-only — study its JFR/mixin export approach for M3/M6. Do NOT bundle AGPL-3.0 code. If a Forge 1.20.1 build is confirmed, it may be run side-by-side as an independent tool.
Compatibility evidence: repo live; README documents the commands; Forge support claimed by the prompt but not confirmed from the repo layout.
Tests required: M3 — confirm the Forge 1.20.1 artefact exists before recommending it; compare its JFR export with the Observatory's.
Attribution / NOTICE requirements: AGPL-3.0; do not redistribute without compliance review.
```

### Crash Assistant

```text
Project: Crash Assistant (KostromDan/Crash-Assistant)
Canonical URL: https://github.com/KostromDan/Crash-Assistant
Checked at: 2026-12-09
Commit/tag/release: HEAD ac17774c09d606c40a845e287162a2701937c168 (default branch app-common-config, 1,621 commits). Version branches exist per Minecraft range (e.g. 1.20.6-1.21.4); a 1.20.1 branch was NOT confirmed here.
License + file/link: UNCLEAR — GitHub reports NOASSERTION; a LICENSE.md exists in the repo but its content was not read. Modrinth 1.6.0 changelog states "License MIT -> LGPL". Do NOT assume a licence; read LICENSE.md before any reuse.
Minecraft / loader / Java: Fabric/Forge/NeoForge per version branch; 1.20.1 support claimed by the prompt (CurseForge) but the branch was not confirmed in this run.
Relevant modules/classes: app (post-crash GUI), common_config, jar_generation, forge_coremod/neoforge_coremod; log analysis, known-crash reasons, upload/copy link, integrated-GPU warning, auto-fixes.
Verified capabilities: post-crash GUI showing logs/crash reports/hs_err, log analysis for known reasons, one-click upload.
Unverified assumptions: licence; 1.20.1 branch existence; auto-fix behaviour (the Observatory must never auto-fix — see ADR-0003).
Decision: reference-only — study its post-crash UX and log-analysis rules for the M6 incident view. Do not reuse code until the licence is resolved. Never adopt its auto-fix behaviour.
Compatibility evidence: repo live with extensive history; Modrinth lists 1.21.1–1.21.4 for 1.6.0 (NeoForge) — 1.20.1 not confirmed in this run.
Tests required: M6 — compare incident UX against Crash Assistant on the same crash; resolve licence first.
Attribution / NOTICE requirements: unresolved — verify LICENSE.md.
```

### OpenGLDebug

```text
Project: OpenGLDebug (Drullkus/OpenGLDebug)
Canonical URL: https://github.com/Drullkus/OpenGLDebug
Checked at: 2026-12-09
Commit/tag/release: HEAD cc885b11f619fc2ab7a140fab7e07f71a550afda (default branch 1.20.1, 25 commits, 0 releases/tags). Created 2023-09-09.
License + file/link: UNCLEAR — GitHub reports NOASSERTION; a LICENSE file exists in the repo but its content was not read. Read it before any reuse.
Minecraft / loader / Java: 1.20.1; modules common/fabric/forge. Java version not verified.
Relevant modules/classes: KHR_debug annotation of Minecraft graphics internals for RenderDoc capture; launch instructions for RenderDoc on Windows.
Verified capabilities: annotates GL internals for external capture tools (RenderDoc); Forge module exists.
Unverified assumptions: licence; whether annotations cover Embeddium/Oculus/DH pipelines (prompt warns a LevelRenderer mixin does not cover them).
Decision: reference-only (M5) — study its annotation approach for the Observatory's GL debug-label support; run it side-by-side with RenderDoc on the target machine. Do not copy code until the licence is read.
Compatibility evidence: default branch is 1.20.1 with a Forge module; README documents RenderDoc launch. No run here.
Tests required: M5 — capture a RenderDoc frame with and without the mod; verify labels appear.
Attribution / NOTICE requirements: unresolved — read LICENSE first.
```

### TaskManager

```text
Project: TaskManager (Wueffi/TaskManager)
Canonical URL: https://github.com/Wueffi/TaskManager
Checked at: 2026-12-09
Commit/tag/release: not pinned in this run. CurseForge shows 1.2.0 for 1.21.9–1.21.10 (Mar 2026) and a 1.0-SNAPSHOT for 1.21.8 (Feb 2026). No 1.20.1 build was found in the results read.
License + file/link: not verified in this run — check the repository before any reuse. (A similarly named web app is CC BY 4.0; that is NOT this mod. Do not conflate them.)
Minecraft / loader / Java: Fabric, client-only, modern versions (1.21.8–1.21.11 in the listings read). NOT Forge, NOT 1.20.1 as far as verified here.
Relevant modules/classes: per-mod startup times, CPU/GPU time and memory; render buckets; in-game UI. Exact classes not verified.
Verified capabilities: configurable task-manager-style profiler for Fabric clients; known issue: allocation rate increase on 1.21.11 reported in issue #3, fixed in 1.2.0 per maintainer.
Unverified assumptions: licence; data model; whether any 1.20.1 or Forge build exists.
Decision: reference-only — the closest conceptual sibling to the Observatory's "task manager" goal, but Fabric-only and modern-version-only. Study its UI/data model from the repo; a selective port would need a licence check and a full Forge 1.20.1 reimplementation. Do not install it in the Forge 1.20.1 instance.
Compatibility evidence: CurseForge/Modrinth list Fabric 1.21.x only in the results read. No 1.20.1/Forge evidence found.
Tests required: none until a licence and a 1.20.1 path are confirmed; revisit at M3 if a port is considered.
Attribution / NOTICE requirements: unknown — verify licence first.
```

### Framewatch (Lucas Willuweit / Modpack Engineer)

```text
Project: Framewatch (concept by Lucas Willuweit, Modpack Engineer)
Canonical URL: https://modpackengineer.com/ (author site; no Framewatch repository found)
Checked at: 2026-12-09
Commit/tag/release: none — no public code was located by the source research or by this audit.
License + file/link: n/a — no code.
Minecraft / loader / Java: n/a.
Relevant modules/classes: none inspected.
Verified capabilities: none — the concept (a frame/tick debugger for modpacks) is the inspiration for this project only.
Unverified assumptions: everything about its implementation.
Decision: unavailable — inspiration only. No parity claim is made anywhere in this project, and none may be added without inspected code.
Compatibility evidence: none.
Tests required: none.
Attribution / NOTICE requirements: credit the concept's author (Lucas Willuweit) where the inspiration is mentioned; do not imply endorsement.
```

### Local workspace references (SuperChunk / gpu-pregenerator)

```text
Project: SuperChunk (TheProKnightGamer/SuperChunk) — local copies
Canonical URL: https://github.com/TheProKnightGamer/SuperChunk
Checked at: 2026-12-09 (local clones, read-only)
Commit/tag/release: forge-1.20.1 branch HEAD b7b03d29629ed34bb72fc29f690784f641b8b6e3; main HEAD 9fd7682138b0728be7c81692b3679e59b693bd46
License + file/link: LGPL-3.0 (per project history and MEMORY.md; licence file not re-read in this run — verify in the local copy before reuse)
Minecraft / loader / Java: forge-1.20.1 branch targets Forge 1.20.1; main targets NeoForge 1.21.1
Relevant modules/classes: chunk dependency tables, tick/unload/queue optimisation (see local PORT-NOTES.md). Not inspected in depth by this agent.
Verified capabilities: local clones exist and are clean; branch names and HEADs verified by git.
Unverified assumptions: everything about runtime behaviour; no build or run was performed.
Decision: reference-only — study for the M4 worldgen adapter; never copy LGPL-3.0 code into MIT components.
Compatibility evidence: local git metadata only.
Tests required: M4 — adapter design against the pinned forge-1.20.1 commit.
Attribution / NOTICE requirements: LGPL-3.0.
```

```text
Project: gpu-pregenerator (James-bb-ALT/gpu-pregenerator) — local clone
Canonical URL: https://github.com/James-bb-ALT/gpu-pregenerator
Checked at: 2026-12-09 (local clone, read-only)
Commit/tag/release: HEAD 37c58c7c0a6d6ce338c700a40bf2b83e19c507ae ("corner hoist defaults to OFF")
License + file/link: MIT clean-room (per project history; licence file not re-read in this run)
Minecraft / loader / Java: Forge 1.20.1 (per project history)
Relevant modules/classes: OpenCL AST compiler, DH/dhTurbo coordination, corner-hoist density work. Not inspected in depth by this agent.
Verified capabilities: local clone exists, clean tree, Forge 1.20.1 Gradle project present.
Unverified assumptions: runtime behaviour; no build or run was performed.
Decision: reference-only — adjacent worldgen work; a future Observatory adapter for its pregen pipeline is a candidate for M4, designed against a pinned commit.
Compatibility evidence: local git metadata only.
Tests required: M4 — only after the real modpack inventory confirms it is installed.
Attribution / NOTICE requirements: MIT.
```

---

## 3. Sources not re-verified in this run

Every appendix entry in §1 without an "AUDITED 2026-12-09" marker was not
re-opened in this run. Their V/R/I status is the one from the 09/12/2026
research. Before any of them is used for a decision, open the URL, verify the
licence/commit/version, and add a §G record here. Priority order for the next
audit pass: What's Laggin?, GradleMC, MangoHudMC, Why Loaded, Chunk Loading
Profiler, Packet Profiler, Embeddium, Oculus, Mixin Conflict Helper,
MC Runtime Test / HeadlessMC, OSHI, async-profiler.
