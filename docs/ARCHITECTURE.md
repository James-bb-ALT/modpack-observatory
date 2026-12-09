# ARCHITECTURE — Modpack Observatory

Reference architecture for the platform described in the source prompt §3.
Status: **design document, 2026-12-09**. No component is implemented yet;
this file records the intended shape so that sibling agents build against one
contract. Where the prompt leaves a choice open, the choice is recorded here
with its reason; undecided items are marked as such and must not be treated
as decided.

## 1. Goals and non-goals

Goals (from the prompt §1): answer which mod/method/listener/mixin/resource/
entity/chunk/shader/thread is associated with a problem; its absolute and
relative cost; what happened immediately before/during/after a slow frame,
tick, freeze, deadlock, or crash; whether the bottleneck is one task or the
concurrence of subsystems; what grew in memory and why it is still referenced;
whether worldgen/LOD executed the stages it should; which patch/config
improves the result without regression; and how to reproduce, test, and
export evidence for a fix.

Non-goals: the suite is **observational by default** (ADR-0003). It does not
auto-fix, auto-tune, alter other mods' configs, remove mods, or patch jars.
It does not replace Spark/JFR/Perfetto/MAT/RenderDoc — it integrates with or
imports from them. It does not claim 100% attribution of resource use to
mods when the data does not support it.

## 2. Components

| Component | Runtime | Responsibility | Status |
|---|---|---|---|
| `observatory-core` | Java 17, no Minecraft dependency where possible | Clocks, event schema, bounded buffers, aggregation, anomaly detection, adapter contracts | not implemented |
| `observatory-forge` | Forge 1.20.1 mod | Entrypoints, commands, configs, events, mixins; hooks split by physical/logical side; client-only classes never loaded on a dedicated server | not implemented |
| `observatory-agent` | Java Instrumentation / ASM or JFR integration (optional) | Selective instrumentation and provenance | not implemented |
| `observatory-watchdog` | External process, Windows/Linux; Python preferred for MVP | PID tracking, heartbeat, incremental persistence, crash bundles, OS/GPU metrics | not implemented |
| `observatory-dashboard` | Local web UI, packaged assets, offline | Session/frame/CPU/memory/worldgen/incident views; Perfetto for detailed traces | not implemented; framework choice open (React vs Svelte — decide at M2, record in an ADR) |
| `observatory-cli` | Shares the watchdog runtime | Session inspection, import/export, reports, local control, benchmarks, bisect, compare | not implemented |
| `observatory-lab` | Scenario executor | Reproducible scenarios, mod isolation, MCTest/GameTest/MCMark/HeadlessMC integration after audit | not implemented |
| `observatory-fixtures` | Dev-only test mod | Controlled synthetic faults T01–T32; off by default; never shipped in production builds | not implemented |
| `observatory-integrations` | Optional versioned adapters | Spark, JFR, renderers, DH, custom worldgen; capability detection, compatibility, fallback | not implemented |

Topology (from the prompt §3.1):

```mermaid
flowchart TD
    M[Minecraft Forge: client / integrated server / dedicated server] --> C[Collectors + optional adapters]
    C --> B[Bounded queues and ring buffers]
    B --> E[Aggregation / correlation / anomaly engine]
    B --> W[External watchdog / durable writer]
    W --> S[(Trace files + SQLite index)]
    E --> U[In-game overlay + local API]
    S --> D[Local dashboard + Perfetto + CLI]
    E --> D
    L[Benchmark and isolation lab] --> M
    L --> S
    D --> R[Evidence packages for developers]
```

## 3. Design invariants

1. **The collector never depends on the UI, the network, or a helper app
   for the game to work.** Passive mode works with no other mod installed.
   If the UI dies, the collector continues. If an adapter fails, it is
   disabled in isolation and the limitation is recorded.
2. **A non-critical Observatory failure must never crash Minecraft.**
   Fail-soft everywhere; hooks are optional and version-specific.
3. **Bounded everything.** Queues, ring buffers, memory budget
   (32–64 MiB passive, 128–256 MiB investigation — design goals, not
   measurements), disk quota (2 GiB rotating for light traces; dumps
   separate, opt-in), sample rates, cardinality limits. Backpressure sheds
   low-priority data first and counts the loss; incident/control metadata is
   preserved when possible. Never block the render/server thread to persist.
4. **No silent data loss.** Dropped events are counted per collector, type,
   and interval, and surfaced in the UI. Gaps in a timeline are explained,
   not hidden.
5. **Time is monotonic.** `System.nanoTime()` for durations and local
   ordering. Wall clock is never used to compute latencies. Each process has
   its own monotonic origin; cross-process ordering uses a handshake offset
   estimate with a documented error (see `docs/EVENT_SCHEMA.md`).
6. **Measurement kinds are first-class.** Every metric is `measured`,
   `estimated`, `sampled`, or `not measured`. Absence of data is never
   rendered as zero. The UI distinguishes `not available`, `disabled`,
   `unsupported`, `not measured`, `estimated`, `sampled`, and `measured`.
7. **Attribution is evidence-graded.** `executing owner`, `initiating
   owner`, `resource owner`, `transformed by`, and `candidate owners` are
   distinct. A namespace is not proof of ownership. Attribution shows
   coverage percentages and its basis; `unknown` / `shared` / `vanilla` /
   `framework` are legitimate answers. A mod is never declared guilty just
   for being at the top of a stack.
8. **Offline/local by default** (ADR-0004). No upload of logs, dumps,
   traces, configs, or telemetry without authorisation. Local API binds
   loopback only with a random per-session token.
9. **Deterministic diagnostics.** Findings carry `finding_id`, `rule_id`,
   `rule_version`, severity, confidence/status, evidence references, suspect
   mods/classes/methods, attribution basis, missing evidence, competing
   hypotheses, a reproducible scenario, and validation criteria. States are
   `confirmed`, `probable`, `suspected`, `inconclusive`; `confirmed` only
   with direct evidence or a reproducible intervention.

## 4. Data flow

1. **Collect.** Hooks (mixins, event listeners, JMX/JFR, GL queries,
   watchdog OS sampling) emit events into bounded queues. Hot-path
   emission avoids allocation: id dictionaries, preallocated buffers,
   batch writes.
2. **Buffer.** Per-process ring buffers (configurable 60–120 s black-box
   window for incidents). The watchdog drains incrementally to durable
   storage; the game never waits on the writer.
3. **Aggregate.** Streaming aggregation (histograms/reservoirs for
   percentiles; no per-frame JSON in the hot path) produces the live HUD,
   overlay, and anomaly signals.
4. **Persist.** Trace files (JSONL or versioned binary) + a SQLite index
   for sessions, metadata, anomalies, and aggregates. No synchronous INSERT
   per frame. Compression/chunks, journaling, partial recovery.
5. **Present.** In-game overlay (2–5 Hz HUD), local dashboard (loopback
   API, see `schemas/openapi.yaml`), Perfetto/Chrome JSON export for
   detailed traces, CLI for offline inspection.
6. **Export.** `session.zip` / `incident.zip` bundles with manifest,
   machine-readable findings, timeline subset, stacks, redacted log slices,
   redaction report, version/commit/hash, comparison metrics, reproduction
   scenario, and a Markdown summary. No `.hprof` in the default bundle.

## 5. Event model

The contract is `schemas/event-v1.json`, documented in
`docs/EVENT_SCHEMA.md`. Summary: one event is a span, sample, counter,
gauge, instant, async link, log marker, incident, capability notice, or
dropped-events report. Spans carry `span_id` / `parent_span_id`; async work
is linked by `correlation_id` across submit → queue → start →
complete/cancel/exception. CPU time and wall time are separate fields;
concurrent intervals are never summed as sequential time. Self vs inclusive
time is computed from the span tree, not by adding siblings.

## 6. Collection modes and overhead budgets

| Mode | Default collection | Overhead target (to be measured) |
|---|---|---|
| Off | hooks disabled, no persistent sampler | ~baseline |
| Passive | frame/tick counters, GC, memory, heartbeat, compact black box | <1% |
| Standard | CPU sampling, subsystem/mod aggregates, selected queues | <3% |
| Investigation | finer sampling, selected traces, GL queries, targeted hooks | <10% |
| Deep Trace | narrow instrumentation, time-limited, detailed data | variable; cost reported |

The percentages are **design goals, not measurements**. They are validated
by benchmark B18 (Off vs Passive/Standard/Investigation on identical
workloads, paired runs, ≥3 repetitions) on the target machine. If a goal is
missed, collection is reduced and the tradeoff is reported — data is never
cosmetically adjusted.

## 7. Mod attribution / provenance

Index: `mod ID → JAR SHA-256 → mod metadata → code source →
package/class → transformed method → mixin/transformer`. Forge metadata and
manifests are extracted; jar-in-jar, shared libraries, vanilla classes, JDK
classes, Forge classes, and generated code are handled explicitly. Resources
are associated by resource location and pack of origin when possible.

Provenance combines stack sampling, code source, transformation metadata,
event listeners, and submission/execution instrumentation. Task lifecycle is
captured as `submit → queue → start → complete/cancel/exception` with ids;
full stacks and tasks are not retained indefinitely. Adapters for a pool's
own queues precede riskier global hooks. Executor semantics, priorities, and
exception propagation are never altered.

## 8. Failure modes

- Adapter failure → adapter disabled in isolation, limitation recorded,
  session continues.
- UI/dashboard failure → collector and watchdog continue; data remains on
  disk for later import.
- Watchdog failure → game continues; the gap is recorded in the session
  manifest (durable tail may be incomplete; the incident report says so).
- Disk full / slow writer → backpressure sheds low-priority data, counts
  drops, never blocks the game thread, never silently corrupts.
- Process killed / native crash → last durable window is preserved; the
  manifest records truncation and dropped counts; the reason is `unknown`
  unless OS evidence says otherwise.
- Clock offset / PID reuse → offset error is documented; PID is always
  paired with process start time.

## 9. Technology choices (minimal set)

| Need | Choice | Status |
|---|---|---|
| Language/runtime | Java 17 (Forge 1.20.1 requirement) | decided (ADR-0001) |
| Core tests | JUnit 5 | decided (prompt §8.1); no test code exists yet |
| Watchdog/CLI runtime | Python 3 (MVP) | decided in principle (prompt §3.1); no code yet |
| Dashboard framework | React **or** Svelte | **undecided** — choose at M2, record in an ADR |
| Trace visualisation | Perfetto (Chrome JSON export + local UI) | decided; validate at M2 |
| Session index | SQLite | decided; not a synchronous hot-path writer |
| Local API | HTTP + optional WebSocket/SSE, loopback only | contract in `schemas/openapi.yaml`; not implemented |
| Build | ForgeGradle / MDK, Gradle Wrapper pinned, Java toolchain 17, official or Parchment 1.20.1 mappings pinned | decided; no build exists yet |
| Profiling backends | Spark (optional adapter/import), JFR/JMX (built-in) | decided in principle; see `docs/REFERENCES.md` |

Do not reinvent Spark/JFR, Perfetto, MAT, or graphical capture tools. Use
them, import from them, or link to them.

## 10. Repository layout

```
modpack-observatory/
  gradlew / gradlew.bat / settings.gradle[.kts]   # not yet created
  core/src/{main,test}/        # observatory-core (Java 17, no MC dep)
  forge/src/{main,test}/       # observatory-forge (Forge 1.20.1)
  agent/src/{main,test}/       # observatory-agent (optional instrumentation)
  integrations/                # spark/ jfr/ forge-eventbus/ rendering/
                               # distant-horizons/ dh-turbo/ branched/
                               # superchunk/ c2me/ generic-worldgen/ networking/
  watchdog/ cli/ dashboard/ lab/ fixtures/
  schemas/                     # versioned contracts, examples, validation
  scenarios/                   # seed, route, workload, assertions
  scripts/                     # build, start, capture, benchmark, package
  docs/                        # incl. adr/
  .github/workflows/           # CI
```

Do not create 20 empty Gradle subprojects to replicate the structure. Adapt
to real volume; preserve separation of responsibilities.

## 11. Open decisions

- Dashboard framework (React vs Svelte) — M2.
- Compact/binary trace encoding format (JSONL is the v1 export; a binary
  format is a later optimisation, not a v1 requirement).
- Exact Forge patch version: pin 47.4.0 (recommended) or a newer 47.4.x
  with a recorded reason when the Forge module is created.
- Parchment vs official mappings: pin at M0/M1 build time.
- Whether MCMark is run externally and imported, or a compatible scenario
  runner is reimplemented — M7.
- Whether the Spark API (MIT) is integrated or Spark stays external-only
  — M3.
