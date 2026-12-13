# Modpack Observatory releases

## Desktop 0.1.1 — 2026-12-13

Fixed Windows console-free HTTP responses and replaced the desktop sample
fallback with automatic recording discovery. The dashboard reads new
complete JSONL lines every two seconds and keeps recorded sessions available
after game exit. Forge and core remain at 0.1.0.

### Verification

Windows WebView2 tested with temporary live writes and a saved fixture. No live game validation.

# Release — Modpack Observatory 0.1.0

> Status 2026-12-09. This is a **pre-release (0.1.0)**: a working
> vertical slice, tested on synthetic sessions, **not** validated in a
> real game. Nothing here has been pushed to GitHub or published
> anywhere — Jaime does that, after reviewing `FINAL_REPORT.md`.

## Versioning

- `0.1.0` — pre-release. The API (event schema v1, CLI, local API) is
  provisional and may change without a migration path.
- `0.2.0` — the next feature release (real-game validation, Forge JAR
  in the bundle, real browser E2E).
- `1.0.0` — only when the full-pack evaluation on a real modpack,
  the overhead/soak measurements and the compatibility matrix exist
  and the feature status in `docs/ROADMAP.md` is no longer "partial"
  for the shipped milestones. No date is promised.

Version bump locations (all three, every release): `README.md`
(status line), `docs/CHANGELOG.md` (new entry), `core/build` jar name
in `scripts/build-core.sh` + `scripts/package-release.sh` (the
`0.1.0` literals), `forge/src/main/resources/META-INF/mods.toml`
(mod version), `docs/RELEASE.md` (this file). The Gradle wrapper is
pinned at 8.5 (`gradle/wrapper/gradle-wrapper.properties`).

## Distribution formats

Built by `scripts/package-release.sh` into `dist/` (gitignored):

| Artefact | Contents |
|---|---|
| `modpack-observatory-0.1.0-source.tar.gz` | Source tree only — no build products. Byte-reproducible when `SOURCE_DATE_EPOCH` is set (verified: two runs with the same epoch produced the identical SHA-256). |
| `modpack-observatory-0.1.0-bundle.tar.gz` | Runnable bundle: source + core jar + `README-RELEASE.txt`. **Not** byte-reproducible: the core jar embeds compile timestamps (see below). |
| `dist/stage-source/` / `dist/stage-bundle/` | The unpacked trees the archives were made from. |

Each archive contains `SHA256SUMS` (one line per file, sorted;
`SHA256SUMS` and `manifest.json` themselves are not hashed) and a
`manifest.json` with: version, build date (UTC), `SOURCE_DATE_EPOCH`,
`byte_reproducible` flag, git status (recorded honestly — at 0.1.0
the tree is **uncommitted, no commits yet**), tool versions, core-jar
SHA-256, file count, total bytes, the exclusion list, and what is
*not* included. `examples/release-artefacts.json` lists the artefacts
of the last verified packaging run; the `manifest.json` inside each
archive is authoritative for that archive.

Verify an archive after download:

```bash
tar -xzf modpack-observatory-0.1.0-bundle.tar.gz
cd modpack-observatory-0.1.0
sha256sum -c SHA256SUMS        # every line must say OK
sha256sum modpack-observatory-0.1.0-bundle.tar.gz   # compare with the release page
```

### What is NOT in the release

- **The Forge mod JAR.** It cannot be built on this VM: the sandbox
  blocks outbound TCP from Java processes, so ForgeGradle cannot
  resolve its dependencies (full diagnosis in `forge/BUILD_LOG.md`).
  Build it on Windows (below) and attach it to the GitHub release
  separately.
- Any real modpack, any real session, any heap dump (`.hprof` is
  never in a default bundle), any credentials or tokens.
- Generated fixture outputs (`fixtures/out-*`, ~56 MB — regenerable
  with the `fixtures/T*.py` generators) and generated soak data
  (`examples/benchmarks/`).

### Reproducibility limits (honest)

- The **source archive** is byte-reproducible: same tree + same
  `SOURCE_DATE_EPOCH` ⇒ same SHA-256 (verified 2026-12-09).
- The **bundle archive is not**: `scripts/build-core.sh` rebuilds
  the core jar with `jar --create`, which embeds the class files'
  compile timestamps, so the jar SHA-256 changes on every build
  (observed: three consecutive builds, three different jar SHAs).
  The jar is still verifiable — its SHA-256 is recorded in the
  bundle's `manifest.json` and in `examples/release-artefacts.json`.
  Making the jar itself reproducible (normalising class-file mtimes
  before jarring) is open work, not done in 0.1.0.
- Without `SOURCE_DATE_EPOCH`, the manifest embeds the wall-clock
  build time and neither archive is claimed byte-reproducible.

## Reproducible build instructions

Exact commands, exact tool versions. Pinned: Gradle wrapper 8.5,
Forge 47.2.0, Java 17, Python 3.12, Node 24. Not pinned: the patch
level of the JDK/Python/Node you install (recorded in
`manifest.json` at packaging time).

### On this VM (Linux, what was actually used)

```bash
export JAVA_HOME=/home/hatch/jdk17 PATH=/home/hatch/jdk17/bin:$PATH
java -version    # Microsoft JDK 17.0.21.1 (installed at ~/jdk17;
                 # apt install failed: /tmp is a 512 MB tmpfs)
python3 --version  # Python 3.12.3
node --version     # v24.22.1

bash scripts/test-core.sh          # core tests 143+85+160+133
bash scripts/release-smoke.sh      # full release smoke (see below)
SOURCE_DATE_EPOCH=1765298400 bash scripts/package-release.sh
```

`SOURCE_DATE_EPOCH=1765298400` is 2026-12-09 12:00:00 UTC (the 0.1.0
build epoch). Use a new epoch per release (the release date, UTC).

### On Windows (first real Forge build — still pending)

```bash
# JDK 17 + internet required. From a clean checkout:
.\gradlew :forge:build
.\gradlew :forge:runClient
.\gradlew :forge:runServer
```

Then exercise `/observatory worldgen status|heatmap|tickets|completeness`,
`/observatory memory status|leaks`, `/observatory gpu status` in a
clean Forge 1.20.1-47.2.0 instance and confirm the `worldgen.*`,
`memory.sample`, `memory.gc`, `gpu.query`, `gpu.resource` rows in the
session files. A dedicated-server boot must confirm no client classes
load. None of this has been done yet — see `docs/KNOWN_LIMITATIONS.md`.

## Release smoke

`scripts/release-smoke.sh` runs, in order: core-tests, forge-tests,
cli-report, api-smoke, dashboard-harness, e2e-dom, mcp-harness,
lab-runall, schemas. Each step reports PASS / FAIL / SKIP with a
reason; exit code is 0 only when nothing FAILs. `--skip <step>` skips
explicitly; `--list-steps` lists the steps.

Verified 2026-12-09, from a **clean copy of the bundle**
(`~/workspace/release-smoke-scratch`, not the repo):

| Step | Result |
|---|---|
| core-tests | PASS (143/143 + 85/85 + 160/160 + 133/133) |
| forge-tests | **SKIP** — compile-check stubs unavailable (see below) |
| cli-report | PASS (incidents 12, worldgen 8, memory 5 findings) |
| api-smoke | PASS (all endpoints 200; POST without token 401; traversal 404) |
| dashboard-harness | PASS (M6 65/65 + M7 76/76) |
| e2e-dom | PASS (110 PASS, 0 FAIL, 1 BLOCKED — real browser E2E) |
| mcp-harness | PASS (22/22) |
| lab-runall | PASS (18/18 scenarios) |
| schemas | PASS (OpenAPI + event schema parse) |

**forge-tests SKIP, and why it is not hidden:** the Forge unit tests
compile the mod sources against hand-written stub Forge API classes.
Those stubs lived in `/tmp/m4-stubs` (a 512 MB tmpfs) and were lost
on a VM restart; only 10 early stubs survive in `~/workspace/.tmp/`
and they do not cover the M4–M6 symbols. The smoke step runs
automatically when `FORGE_STUBS` points at a complete stub tree
(must contain `NetworkEvent.java`) and LWJGL 3.3.1 jars are present.
The real gate is the Windows ForgeGradle build, which has never run.

Two harness bugs found by running the smoke from a clean bundle copy
(fixed in 0.1.0, in `scripts/`): `m6-dashboard-harness.js` read its
warm session from `/tmp/m6-warm.jsonl` (volatile — now regenerated
from `fixtures/B17_sessions.py`), and `e2e-dom-harness.js` read
generated fixture artefacts (`fixtures/out-t30-comparison.json`,
`fixtures/out-t29-plan.json`) that are not shipped (now regenerated
by the harness when missing). `release-smoke.sh` also rebuilds the
lab pairs before `lab/run_all.py`, for the same reason.

## Release checklist (for Jaime)

1. Review `FINAL_REPORT.md` and this file.
2. Bump the version in the locations listed above; add a
   `docs/CHANGELOG.md` entry (no invented dates — use the real date).
3. `bash scripts/release-smoke.sh` from a clean bundle copy — must
   say `RELEASE SMOKE: PASS`.
4. `SOURCE_DATE_EPOCH=<release date UTC> bash scripts/package-release.sh`
   — record the two archive SHA-256s in `examples/release-artefacts.json`.
5. Create the GitHub repo (provisional name `modpack-observatory`,
   check collisions first), commit, push (commands in
   `FINAL_REPORT.md` — nothing is pushed by any agent without an
   explicit order).
6. On GitHub: create the release, attach the two `.tar.gz` files
   (the Forge JAR separately, once it exists), paste the SHA-256s
   and the "what is NOT in the release" list into the release notes.
7. Tag `v0.1.0`.

## Licence

The project's own code and docs are MIT — see `LICENSE`
(Copyright (c) 2026 James-bb-ALT). Third-party licences are recorded
in `docs/THIRD_PARTY.md`; nothing third-party has been copied into
this repository. The project name `modpack_observatory` is
provisional; check for collisions before fixing it in a public release.
