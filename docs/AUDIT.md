# AUDIT — Modpack Observatory

Inventory of the real environment, repositories, and risks, recorded 2026-12-09
(UTC−03, America/Recife) by the audit/docs agent. No secrets or personal data
are included. Everything here was observed on this VM; anything not observed
is marked as such. This file is the M0 audit evidence required by the source
prompt (§0.1 step 2). The source prompt itself is preserved unchanged at
`docs/PROMPT_ORIGINAL.md`.

## 1. Audit summary

- This VM is **not** the target machine. It is a shared-vCPU Linux VM with no
  GPU, no Minecraft, no Forge instance, and no modpack. All real-game work
  (M1+) is blocked on the Windows target machine (Ryzen 7 5700X / RTX 3080 /
  32 GB RAM) or on a Forge instance being provisioned here.
- Java was absent at the start of this run; `openjdk-17-jdk-headless` was
  installing in the background (apt) while this audit ran. No Java build was
  executed by this agent. No Forge build exists yet.
- The repo `~/workspace/modpack-observatory` was created this run: `git init`,
  skeleton directories only, zero commits at audit time. No code existed to
  audit. This agent wrote only `docs/`, `schemas/`, and
  `.github/workflows/ci.yml`; other directories belong to sibling agents and
  were empty when checked.
- Upstream reference audit: 10 priority sources verified by live page reads
  on 2026-12-09 (Spark, Observable, CrashSleuth, MCMark, MCTest, Distant
  Horizons, C2ME-Forge, Forge 1.20.1 MDK/downloads, Perfetto, Systrace,
  Crash Assistant, OpenGLDebug, TaskManager). The rest of the appendix is
  preserved in `docs/REFERENCES.md` with its original V/R/I status and marked
  "not re-verified in this run".
- **Framewatch: no public code was found.** The prompt already states this;
  this audit confirms it: no repository, release, or verifiable source was
  located. No parity claim is made anywhere in this project.

## 2. Environment (this VM)

Observed 2026-12-09 ~05:46 UTC−03 via shell. JDK install was in progress;
values below are as observed at that moment.

| Item | Observed value |
|---|---|
| OS | Linux (Secure VM) |
| CPU | 4 vCPU (shared) |
| RAM | 7.8 Gi total; 7.4 Gi used, 135 Mi free, 445 Mi available at observation time; 1.0 Gi swap (195 Mi used) |
| Disk (home) | 150 G total, 3.4 G used, 146 G free (3%) |
| Java | **absent** at run start (`java: command not found`, no `/usr/lib/jvm`). Background install running: `apt-get install -y openjdk-17-jdk-headless` (PID 8593, `apt-get update` in progress at 05:46). Not verified complete by this agent. |
| Python | 3.12.3; `jsonschema` 4.10.3 and `PyYAML` present (used to validate `schemas/`) |
| Node | v24.22.1 |
| Gradle | not installed; no `gradlew` in this repo yet |
| GPU | none |
| Minecraft / Forge | **not installed anywhere on this VM** (no instance found) |
| Target hardware | **not accessible from this VM**: Windows, Ryzen 7 5700X (8C/16T), RTX 3080 10 GB, 32 GB RAM — per source prompt §2. All GPU/render/worldgen measurements must be done there. |

## 3. This repository

- Path: `~/workspace/modpack-observatory`
- Git: initialized this run; branch `master`; **no commits yet** at audit time
  (`fatal: your current branch 'master' does not have any commits yet`).
  `git status` showed only `docs/` untracked.
- Contents at audit time (before this agent wrote files): only
  `docs/PROMPT_ORIGINAL.md` plus empty skeleton directories:
  `.github/workflows/`, `cli/`, `core/src/...`, `dashboard/`, `examples/`,
  `fixtures/`, `forge/src/...`, `lab/`, `scenarios/`, `schemas/`,
  `scripts/`, `watchdog/`. No source files, no `build.gradle`, no
  `gradlew`, no `settings.gradle`, no `scripts/test-core.sh`.
- **Concurrent-work note:** sibling agents were working in the same repo
  in parallel. By the end of this run, files had appeared in `core/`,
  `forge/`, `watchdog/`, `cli/`, `dashboard/`, `lab/`, `scripts/` (incl.
  `scripts/test-core.sh`), `settings.gradle`, and `gradle/wrapper/` that
  were **not** present at the audit snapshot above. This agent did not
  write, read in detail, or verify those files; the "not implemented"
  statuses in `docs/ROADMAP.md` reflect the audit-time snapshot and must
  be reconciled against the sibling agents' actual deliverables before
  being quoted as current.
- No modlist, no instance, no save, no config, no shader pack was found in
  this repo. There is nothing to inventory for a target modpack yet.
- Files written by this agent in this run (docs/schemas/CI only; see
  `docs/ROADMAP.md` for the full list). No code in `core/`, `forge/`,
  `watchdog/`, `cli/`, `dashboard/`, `lab/` was written by this agent.

## 4. Local workspace repositories (read-only inspection)

Nothing below was modified. These repos are context, not dependencies of
Modpack Observatory, except where noted. All paths are on this VM.

### 4.1 gpu-pregenerator — `~/workspace/corner-hoist/gpu-pregenerator`

- Remote: not recorded here (see `git remote -v` in the repo; not needed for
  this audit).
- HEAD: `37c58c7` — `feat(density): corner hoist defaults to OFF`
  (full: `37c58c7c0a6d6ce338c700a40bf2b83e19c507ae`)
- Recent log:
  - `37c58c7 feat(density): corner hoist defaults to OFF`
  - `f51404d feat(density): column-hoist y-free noise leaves (corner hoist, slice 1)`
  - `65a6fb5 feat(opencl,compat): dynamic OpenCL AST compiler, disk cache, and DH/dhTurbo/Diorama pregen coordination`
- Working tree: clean (`git status --short` empty).
- Relevance: a Forge 1.20.1 GPU pregenerator mod (own repo, MIT clean-room).
  Its worldgen/OpenCL work is adjacent to the Observatory's worldgen/LOD
  scope, but it is **not** an Observatory dependency. Any future adapter
  work must be done against a pinned commit and with the author's licence
  terms, not assumed.
- Contains `build.gradle`, `gradle.properties`, `gradlew`, `src/`,
  `native/`, `docs/`. Not built or executed by this agent.

### 4.2 SuperChunk (forge-1.20.1 branch) — `~/workspace/corner-hoist/superchunk-forge`

- Remote: `https://github.com/TheProKnightGamer/SuperChunk.git`
- Branch: `forge-1.20.1`
- HEAD: `b7b03d2` — `Keep chunk dependencies in tables by slot; cheaper
  ticks, unloads and queue (port)` (full:
  `b7b03d29629ed34bb72fc29f690784f641b8b6e3`)
- Working tree: clean.
- Relevance: **LGPL-3.0**. Do not copy its code into any MIT-licensed
  component. The Observatory may study it and reimplement ideas from its
  documentation, as the gpu-pregenerator project already does. Any
  SuperChunk adapter (M4) must be designed against this pinned commit or a
  later one recorded at that time, and must respect the LGPL.

### 4.3 SuperChunk (main) — `~/workspace/corner-hoist/superchunk-main`

- Remote: `https://github.com/TheProKnightGamer/SuperChunk.git`
  (partial clone, `blob:none`)
- Branch: `main` (NeoForge 1.21.1 line per project history)
- HEAD: `9fd7682` — `Merge pull request #41 from
  TheProKnightGamer/publish/scheduler-2026-12-04` (full:
  `9fd7682138b0728be7c81692b3679e59b693bd46`)
- Working tree: clean.
- Relevance: **not the target branch** for this project. The Observatory
  targets Forge 1.20.1, so `superchunk-forge` (§4.2) is the reference copy.
  Do not port from `main`.

### 4.4 arandu-stack — `~/workspace/arandu-stack`

- Remote: `https://github.com/James-bb-ALT/arandu-stack.git`
- HEAD: `a5df3ab` — `fix(stt/nlu): cancela no meio da frase, corrige
  'cancel' e fala 'Cancelado.'` (full:
  `a5df3ab15f467cc6456e4c17a138d1f870f97593`)
- Working tree: clean.
- Relevance: none to Modpack Observatory. It is a Home Assistant voice
  assistant project that shares the workspace. Recorded only because the
  prompt requires local repos to be noted. No files were read beyond git
  metadata.

### 4.5 Other local material

- `~/workspace/corner-hoist/` also holds `pr2-slice1/`, `pr2-slice2/`,
  `pr2-slice3/`, `superchunk-main`, `superchunk-forge`, and snapshot/path
  files for the SuperChunk port work. Not inspected in detail; not
  Observatory dependencies.
- No Distant Horizons, DH Turbo, Branched, C2ME, Seedgen, Voxe CDGen,
  Terra/Hydrogen, Terralith, Tectonic, or target-modpack instance was found
  in the local workspace. The prompt's §2 candidate list is therefore
  **unconfirmed inventory**, not a modlist. See `docs/KNOWN_LIMITATIONS.md`.

## 5. What was NOT found / NOT verified here

- No Forge 1.20.1 MDK, no Gradle wrapper, no `runClient`/`runServer` run.
- No Minecraft instance, no modpack copy, no `mods/` folder, no saves.
- No JVM on PATH at audit time, so no `jcmd`/`jfr`/`jps` verification.
- No GPU, so no NVML / OpenGL / RenderDoc / Nsight verification.
- No heap dump, no JFR file, no Spark profile, no session data — the
  example events in `schemas/example-session.jsonl` are **synthetic** and
  labelled as such.
- Target Windows machine not reachable from this VM; its modlist, configs,
  and versions are unknown.
- Custom forks named in the prompt (DH Turbo, Branched, Seedgen Vox/DH/
  Volcanite, Voxe CDGen, DH CDGen, Terra/Hydrogen, Opticore Living Horizons
  Lux GPU Generator): no URLs, commits, or local copies were located. They
  are recorded as **unavailable** in `docs/REFERENCES.md` §D until the user
  provides paths or links.

## 6. Risks

| # | Risk | Impact | Mitigation / status |
|---|---|---|---|
| R1 | No Forge/Minecraft environment on this VM | M1–M8 cannot be validated here | Provision a Forge 1.20.1 dev instance, or run validation on the Windows target machine; record which |
| R2 | JDK install in progress, unverified | Builds may fail or use a wrong JDK | Verify `java -version` / `javac -version` before any build; pin Java 17 toolchain |
| R3 | Shared 4-vCPU VM, ~8 GB RAM, memory pressure observed (445 Mi available) | Benchmarks here are not representative; OOM risk for Gradle/Forge | Do not publish benchmarks measured on this VM as target-machine results; use it only for unit/contract tests |
| R4 | Upstream licences vary (GPL-3.0 Spark/MCMark, AGPL-3.0 Systrace, LGPL-3.0 DH/SuperChunk, MPL-2.0 Observable, MIT CrashSleuth) | Copying code can violate licences | Integrate via APIs/optional adapters only; never copy GPL/AGPL code into this repo; see `docs/THIRD_PARTY.md` |
| R5 | Framewatch has no public code | Any parity claim would be fabricated | No parity claim anywhere; inspiration only |
| R6 | Prompt's mod list is unconfirmed | Adapters may target mods/versions that are not installed | Inventory the real modpack before writing adapters (M0 gate) |
| R7 | C2ME-Forge is an unofficial community port | Stability/compatibility unknown; multiple forks exist | Treat as reference-only until a pinned build is tested in a disposable instance |
| R8 | Crash Assistant licence unclear (GitHub: NOASSERTION; Modrinth changelog: MIT → LGPL) | Reuse risk | Reference-only; re-check licence before any reuse |
| R9 | Heap dumps / logs can contain personal data | Privacy leak in exports | Redaction by default; heap dumps opt-in only; see `docs/SECURITY.md` |
| R10 | Profiler overhead targets (<1% passive, <3% standard) are design goals, not measurements | False confidence | Measure B18 on the target machine; report actuals, never the goals as results |

## 7. How this audit was produced

- Commands: `git log --oneline -3`, `git status --short`, `git rev-parse
  HEAD`, `git remote -v`, `find`, `ls`, `java -version`, `python3
  --version`, `node --version`, `nproc`, `free -h`, `df -h`, `ps aux`
  (read-only; no files, configs, or saves were modified).
- Web verification: `browser.search` and `browser.open` on 2026-12-09 for
  the priority references listed in §1. Full per-source records are in
  `docs/REFERENCES.md`.
- No code was copied from any upstream repository. No upstream repository
  was cloned.
