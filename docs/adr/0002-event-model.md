# ADR-0002: Event model — one contract, monotonic clocks, graded attribution

- **Status:** accepted
- **Date:** 2026-12-09
- **Context:** The suite is a task manager + frame debugger + flight
  recorder + profiler + crash analyzer + benchmark runner + regression
  lab. All of those need one common event model, or every view invents
  its own. The model must survive multi-process capture (client,
  integrated server, watchdog), async work across executors, and missing
  data without lying about it.
- **Decision:**
  - One event contract, versioned: `schemas/event-v1.json` (JSON Schema),
    documented in `docs/EVENT_SCHEMA.md`. `schema_version` is 1; breaking
    changes bump it and readers reject/quarantine unknown majors.
  - **Monotonic clocks only.** `System.nanoTime()` for durations and local
    ordering. Wall clock is never used for latencies. Each process has its
    own origin; cross-process ordering uses a handshake offset estimate
    with a documented error, and events inside the uncertainty window are
    not presented as exactly ordered.
  - Spans nest via `parent_span_id`; async work links via
    `correlation_id` across submit → queue → start →
    complete/cancel/exception. CPU time and wall time are separate fields;
    concurrent intervals are never summed as sequential time.
  - **Measurement kinds are first-class:** `measured`, `estimated`,
    `sampled`, `not measured`. Missing data is never rendered as zero.
  - **Attribution is graded, not asserted:** `mod_id` is set only when
    confident; otherwise `owner_candidates` (`unknown` / `shared` /
    `vanilla` / `framework`) with an `attribution_basis` (`hook`,
    `stack-sample`, `code-source`, `event-listener`, `mixin-transform`,
    `resource-owner`, `inferred`, `unknown`). A namespace is not proof of
    ownership.
  - The JSON Schema is the contract, not the hot-path encoding. In
    process, id dictionaries, compact/binary encodings, and batched writes
    are used; the writer resolves ids at export.
  - Exports: JSON/JSONL (v1), versioned binary later if needed; SQLite
    index for sessions/metadata/anomalies/aggregates (never a synchronous
    INSERT per frame); Perfetto/Chrome Trace JSON for detailed traces.
- **Consequences:**
  - Every consumer (dashboard, CLI, Perfetto export, findings engine)
    reads the same fields; a field missing in one place is missing
    everywhere, visibly.
  - Attribution coverage must be computed and shown; "unknown" is a
    legitimate, common answer.
  - The Perfetto export must convert ns → µs correctly and set pid/tid;
    validated at M2.
- **Alternatives considered:** One schema per subsystem (rejected: the
  whole point is correlation across subsystems); wall-clock timestamps
  with NTP sync (rejected: wall clock is not monotonic and NTP is not
  guaranteed on the target machine); per-frame JSON allocation
  (rejected: allocation churn in the profiler would distort the
  measurement).
