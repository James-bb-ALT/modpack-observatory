# ADR-0001: Language and runtime — Java 17, Forge 1.20.1

- **Status:** accepted
- **Date:** 2026-12-09
- **Context:** The target is Minecraft Java Edition 1.20.1 on Forge 47.x.
  The observatory needs a JVM language with direct access to JFR/JMX,
  `java.lang.instrument`, and the Forge/Mixin ecosystem, plus a watchdog
  and CLI that stay cheap to run and easy to maintain.
- **Decision:**
  - All JVM components (`observatory-core`, `observatory-forge`,
    `observatory-agent`) are **Java 17**. No newer language features; the
    Java toolchain is pinned to 17 in the build.
  - `observatory-core` has **no Minecraft dependency** where possible, so
    its clocks, schemas, buffers, and aggregation are unit-testable without
    the game.
  - The watchdog and CLI use **Python 3** for the MVP (prompt §3.1), to
    reduce complexity; Rust is considered only if measurements justify it.
  - The dashboard is a local web UI; the framework (React vs Svelte) is
    **not decided here** — it is decided at M2 and recorded in a new ADR.
  - Tests: JUnit 5 for Java; Python's standard test tooling for the
    watchdog/CLI.
- **Consequences:**
  - Java 21-only tools cannot be bundled: CrashSleuth's CLI (Java 21) is
    reference-only.
  - Forge 47.x + Java 17 is the only supported combination in v1; other
    versions/loaders are out of scope.
  - The JDK 17 install on the audit VM was still in progress at decision
    time; the first build must verify `java -version` / `javac -version`
    before proceeding.
- **Alternatives considered:** Java 21 (rejected: Forge 1.20.1 targets
  Java 17 and launchers ship Java 17 by default); Kotlin for the mod
  (rejected for v1: adds a runtime dependency and a second language for
  the core team, though Kotlin-for-Forge remains a *dependency of other
  mods*, e.g. Observable, not of the Observatory); Rust for the watchdog
  (deferred: only if Python measurements justify it).
