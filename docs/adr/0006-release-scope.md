# ADR 0006 — Release scope for 0.1.0 (working slice, synthetic evidence only)

- **Status:** accepted (2026-12-09)
- **Context:** M8 asks for a release. The work from M0–M7 is a working
  vertical slice verified outside the game (see
  `docs/FEATURE_STATUS.md`): a tested Java core, a complete Forge mod
  source, a CLI/watchdog/lab/MCP stack, and a 17-page offline
  dashboard — all exercised on synthetic sessions. What does not exist
  is the one thing that makes a mod releasable: a built Forge JAR and
  any run inside Minecraft, on a GPU, or in a real browser.
- **Decision:** 0.1.0 is released (when Jaime orders the commit/push)
  as a **source-only working slice, explicitly labelled synthetic**,
  not as a distributable mod:
  - What it IS: the repo tree as it stands, with `FINAL_REPORT.md`,
    `docs/FEATURE_STATUS.md` and `docs/COMPATIBILITY.md` stating
    exactly what was and was not verified.
  - What it is NOT: no Forge JAR (the build is blocked on this VM —
    see `forge/BUILD_LOG.md`), no GitHub release, no SHA-256
    distribution file, no claim of game validation, no overhead/soak
    numbers, no browser E2E.
  - The release bundle, when a Forge JAR exists (built on Windows),
    is: the repo tree + `observatory-core-0.1.0.jar` (from
    `scripts/build-core.sh`) + the Forge JAR from
    `./gradlew :forge:build`. Until then, "release" means "the repo
    is in a committable, documented state", nothing more.
- **Consequences:**
  - Jaime (or anyone) must not install 0.1.0 in a real modpack
    expecting it to work — there is no JAR to install, and the first
    Windows build is the next step (`docs/USER_GUIDE.md` §14).
  - No version number is bumped for a game release; 0.1.0 stays the
    slice version until a JAR is built and smoke-tested in-game.
  - The "O que NÃO foi feito" section of `FINAL_REPORT.md` is the
    authoritative remainder list; this ADR is the decision behind it.
- **Alternatives considered:** delaying any release until the Windows
  build exists (rejected: the slice is already useful as reviewed
  source + tested tooling, and the user asked for a complete
  application + final report by the morning); shipping a JAR built
  from stubs (rejected: a JAR compiled against stub Forge APIs is not
  a mod and must never be distributed).
