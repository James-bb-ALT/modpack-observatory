# COMPATIBILITY — Modpack Observatory

Compatibility status as of 2026-12-09 (M8). This file is the runtime
compatibility matrix the prompt §8/M8 requires. **Two kinds of evidence
exist, and they must not be confused:**

- **Verified here** — actually executed on this VM and recorded in
  `scripts/SMOKE.md` (or in a test harness it cites). A cell is
  `verified` only with that evidence.
- **Untested / blocked** — no runtime evidence exists. The exact
  command that would verify the cell is listed, so the Windows run
  can close it.

Status values: `verified` (ran here, evidence cited), `partial`
(works with documented gaps), `untested` (no runtime evidence),
`blocked` (cannot run here — needs a real machine/game/GPU),
`unsupported` (out of scope for v1).

## 1. Runtime matrix — environments actually run

Versions measured on this VM on 2026-12-09 (not copied from memory):

| Component | Version measured here | How |
|---|---|---|
| OS / kernel | Linux `htch-runtime 7.0.0-56-generic`, x86_64 | `uname -a` |
| CPU / RAM | 4 shared vCPU, ~7.8 GiB RAM, no GPU | environment inventory |
| Java | Microsoft OpenJDK **17.0.21.1** (`17.0.21.1+2-LTS`), at `/home/hatch/jdk17` | `java -version` (JAVA_HOME=/home/hatch/jdk17; not on PATH by default) |
| Python | **3.12.3** | `python3 --version` |
| Node | **v24.22.1** | `node --version` |
| Gradle | 8.5 (wrapper pinned; extracted, never ran a build) | `gradle/wrapper/gradle-wrapper.properties` |

| Environment | Status | Evidence / what was run |
|---|---|---|
| This VM — core Java (stdlib only) | **verified** | `scripts/test-core.sh`: CoreTests 143/143 + WorldgenTests 85/85 + MemoryTests 160/160 + M6Tests 133/133 PASS (521 total); `scripts/build-core.sh` builds `observatory-core-0.1.0.jar` |
| This VM — Forge mod source (compile-check + unit tests) | **verified** (compile-check only) | `javac` against stub Forge API classes + real LWJGL 3.3.1: 137 sources compile, 83/83 JUnit tests PASS (`forge/README.md`). **Not** a Forge build and **not** a game run |
| This VM — CLI / watchdog / lab / MCP | **verified** | `scripts/SMOKE.md`: `doctor` OK; `report`/`compare`/`export`/`bisect plan`/`benchmark run`/`benchmark run-all` 18/18 scenarios PASS; watchdog vs `sleep` (abrupt/normal/unknown exits); MCP stdio harness 22/22 PASS |
| This VM — dashboard + local API | **verified** (serve + DOM harness) | Served HTTP 200; API endpoints 200/400/401/404 as designed; M6 harness 65/65, M7 harness 76/76, E2E DOM harness 110/110 PASS + 1 BLOCKED (no browser — see below) |
| This VM — browser E2E (Playwright/Chromium/Firefox) | **blocked** | No browser is installed on this VM (`which chromium google-chrome firefox` finds nothing; no Playwright). DOM harness is the substitute; real browser E2E is pending — see `docs/TEST_PLAN.md` §E2E |
| This VM — ForgeGradle `:forge:build` | **blocked** | Sandbox intercepts outbound TCP from Java processes (`other_tcp: Deny`); ForgeGradle 6.0.21 cannot resolve its POM. Full diagnosis in `forge/BUILD_LOG.md`. No Forge JAR exists |
| This VM — any run inside Minecraft | **blocked** | No Minecraft, no Forge instance, no GPU, no modpack on this VM |
| Windows 11 (Ryzen 7 5700X, RTX 3080 10 GB, 32 GB RAM) + JDK 17 | **untested** | Verify with: `cd <repo> && ./gradlew :forge:build`, then `./gradlew :forge:runClient` / `:forge:runServer` in a clean Forge 1.20.1-47.2.0 instance (see `docs/USER_GUIDE.md` §14) |
| Forge 47.2.0 (pinned in `forge/build.gradle`) | **untested** | Same command as above; 47.4.0 is the recommended build per the audit, 47.4.29 the latest listed — a bump needs a recorded reason |
| Forge 47.4.0 / 47.4.29 | **untested** | Not pinned; do not assume the 47.2.0 source compiles unchanged |
| Dedicated server (no client classes) | **untested** | Verify with `./gradlew :forge:runServer` and confirm no client classes load (see `forge/README.md`) |
| Integrated server | **untested** | Same as client run |
| macOS | **untested** | Out of the priority target; no verification command run |
| Java 21 | **unsupported** for v1 | Forge 1.20.1 targets Java 17; CrashSleuth's CLI (Java 21) is reference-only |
| Python 3.11 / 3.13 | **untested** | CLI/watchdog/lab are stdlib-only and should run; verify with `python3 -m py_compile` + `python3 cli/observatory.py doctor` on the target version |
| Node < 24 | **untested** | Dashboard harness uses Node 24; `node --check dashboard/app.js` is the minimum check |

## 2. Target platform

| Item | Target | Status |
|---|---|---|
| Minecraft | 1.20.1 | target, **untested** in-game |
| Forge | 47.x — source pinned to **47.2.0**; audit recommends 47.4.0, latest listed 47.4.29 (2026-11-08), MDK SHA1 `0a91a83a68da191fdee768c517437139897e4d6a` | untested |
| Java | 17 (Microsoft 17.0.21.1 verified on this VM) | verified (tooling), untested (game) |
| Mappings | Official (Mojang) 1.20.1 — verified against `client.txt` for every symbol the Forge source uses | verified (symbols), untested (build) |
| Client | Windows (priority), Linux | untested |
| Dedicated server | supported by design (client-only classes never loaded) | untested |
| Integrated server | supported by design | untested |

Other Minecraft versions, NeoForge, and Fabric are **out of scope**
for v1. Do not assume any 1.21.x or NeoForge behaviour from this
document.

## 3. Mod-compatibility table (adapters)

Every adapter below is **detection-only in this slice**: it can report
that a mod is present, but **no third-party API method is ever called**
and no third-party metric is read. Real API verification needs the
modpack's exact jar on the Windows machine (`javap` against the
installed jar, then wire the poll — see `forge/README.md` "M4 — LOD
adapters").

| Mod / integration | Adapter | Status | Evidence |
|---|---|---|---|
| Distant Horizons 3.3.3-1.20.1 (LGPL-3.0-only) | `DistantHorizonsAdapter` (`distanthorizons`) | **partial** — reflection-only detection; `DhApi` class name taken from another project's stub, **not** the real DH jar | `forge/src/main/java/dev/observatory/forge/adapters/DistantHorizonsAdapter.java` |
| SuperChunk `forge-1.20.1` (LGPL-3.0) | `SuperChunkAdapter` (`superchunk`) | **partial** — detection only; no API calls | adapter source; mod id verified |
| C2ME-Forge (Makki132 port, MIT upstream) | `C2meAdapter` | **partial** — detection only; a second, distinct C2ME-Forge port exists and is unresolved — do not assume which port the target pack uses | adapter source; `docs/REFERENCES.md` |
| DH Turbo / Branched | `DhTurboAdapter` / `BranchedAdapter` | **untested** — explicit `UNTESTED` stubs; mod ids not guessed | adapter sources |
| Embeddium | `EmbeddiumAdapter` | **partial** — detection by mod id only | adapter source |
| Oculus | `OculusAdapter` | **partial** — detection by mod id only | adapter source |
| Spark (GPL-3.0, API MIT) | none — reference-only / optional offline import | **not implemented** | `docs/REFERENCES.md`; no adapter code exists |
| Observable (MPL-2.0) | none — reference-only (M4 entity model) | **not implemented** | `docs/REFERENCES.md` |
| CrashSleuth (MIT; CLI needs Java 21) | none — reference-only (M6/M7 rules + bisect) | **not implemented** | `docs/REFERENCES.md` |
| MCMark (GPL-3.0) | none — candidate: run externally, import JSON (M7) | **not implemented** | `docs/REFERENCES.md` |
| MCTest (licence unverified) | none — candidate: lab client automation (M7) | **not implemented** | `docs/REFERENCES.md` |
| Systrace (AGPL-3.0) | none — reference-only (M3/M6) | **not implemented** | `docs/REFERENCES.md` |
| Crash Assistant | none — reference-only (M6 UX); licence unresolved, 1.20.1 branch not confirmed | **not implemented** | `docs/REFERENCES.md` |
| OpenGLDebug | none — reference-only (M5 GL labels); licence unresolved | **not implemented** | `docs/REFERENCES.md` |
| TaskManager | none — Fabric 1.21.x only as verified; no 1.20.1/Forge build found | **unsupported** for target | `docs/REFERENCES.md` |
| Perfetto (Apache-2.0) | export format (M2) | **partial** — export is structurally valid; never opened in the Perfetto UI | `scripts/SMOKE.md` (M2) |
| Framewatch | none | **unsupported** — no public code found; inspiration only, no parity claim | `docs/AUDIT.md` |
| gpu-pregenerator (local, MIT) | none — reference-only (M4 candidate) | **not implemented** | `docs/AUDIT.md` |

## 4. Renderers / shader adapters

No renderer adapter exists. The prompt warns: never assume a mixin in
`LevelRenderer` covers Embeddium/Oculus/DH. Each adapter must detect
the active pipeline and report coverage per phase. Status for
Embeddium, Oculus (detection only, §3) and Iris (not Forge-compatible
— reference only): **untested in-game**. Test with shaders on/off and
with a fallback without GL on a dedicated server (M5).

## 5. JDK / tooling

| Tool | Required | Status on this VM |
|---|---|---|
| JDK 17 (`javac`, `jcmd`, `jfr`) | yes | **verified** — Microsoft JDK 17.0.21.1 at `/home/hatch/jdk17` (apt install failed on `/tmp` tmpfs; see `docs/TROUBLESHOOTING.md`) |
| Gradle Wrapper | yes (pinned 8.5) | present; build **blocked** by the sandbox (see §1) |
| Python 3 (watchdog/CLI/lab/MCP) | yes | **verified** — 3.12.3, stdlib only |
| Node 24 (dashboard harness) | yes | **verified** — v24.22.1 |
| JFR | yes (built into JDK 17) | **untested** — no JFR recording taken (needs a game process) |
| async-profiler | optional | untested; Windows support not assumed |
| NVML | optional (NVIDIA telemetry) | untested; no GPU here; WDDM per-process metrics limited |
| RenderDoc / Nsight | optional (external capture) | untested; no GPU here |

## 6. What "supported" means

An adapter is `supported` only after: the pinned upstream version is
recorded; the adapter boots with the target present **and** absent; the
relevant fixtures pass (see prompt §8.2, T01–T36, in
`docs/TEST_PLAN.md`); and the limitation is documented. `partial`
means it works with documented gaps. `untested` means no runtime
evidence exists. **Nothing in §3 is `supported` yet** — the highest
status any adapter holds today is `partial` (detection only).
