# EVENT_SCHEMA — Modpack Observatory event contract v1

The normative contract is `schemas/event-v1.json` (JSON Schema,
draft 2020-12). This document explains it, the clock rules, the event
registry, and the encoding guidance. If this document and the JSON Schema
disagree, the JSON Schema wins; report the discrepancy.

## 1. Clocks

- `ts_ns` and `duration_ns` use `System.nanoTime()` — the emitting process's
  monotonic clock. **Never use wall-clock time to compute latencies.**
- Each process has its own monotonic origin. The session manifest records a
  clock-offset estimate and its error (handshake with the watchdog, and
  optionally between client and server). Events that fall inside the
  uncertainty window must not be presented as exactly ordered.
- `sequence` is a per-process monotonically increasing number. A gap in a
  consumer-visible stream means events were dropped; the collector must emit
  a `session.dropped-events` event reporting the count per collector, type,
  and interval.
- `process_id` (PID) is always paired with the process start time in the
  session manifest, so PID reuse cannot silently merge two processes.

## 2. Required fields

Every event carries: `schema_version` (= 1), `session_id` (UUID),
`process_id`, `process_role`, `logical_side`, `sequence`, `ts_ns`,
`clock_domain` (= `process-monotonic`), `event_type`, `category`,
`measurement_kind`, `confidence`, `status`.

Optional but expected where applicable: `duration_ns` (spans),
`cpu_time_ns` (measured CPU time, never inferred from wall time),
`span_id` / `parent_span_id` (span hierarchy), `correlation_id` (async
links), `frame_id` / `tick_id` (only when genuinely related),
`mod_id` / `owner_candidates` / `attribution_basis`, `thread_id` /
`thread_name_id`, `name_id` / `name`, `attributes`.

## 3. Measurement kinds and confidence

`measurement_kind` is one of `measured`, `estimated`, `sampled`,
`not measured`. The UI must distinguish them and must never render missing
data as zero. `confidence` (`high` / `medium` / `low` / `unknown`) is about
the attribution/measurement, and is independent of a finding's severity.

`status` is `ok`, `error`, `cancelled`, `timeout`, or `dropped` (the last
only for dropped-events reports).

## 4. Attribution

- `mod_id` is set only when attribution is confident. When it is not,
  `mod_id` is `null` and `owner_candidates` lists candidates such as
  `unknown`, `shared`, `vanilla`, `framework`. **Never fabricate a mod id.**
- `attribution_basis` is one of `hook`, `stack-sample`, `code-source`,
  `event-listener`, `mixin-transform`, `resource-owner`, `inferred`,
  `unknown`.
- Distinguish `executing owner`, `initiating owner`, `resource owner`,
  `transformed by`, and `candidate owners`. A namespace is not proof of
  ownership. A mod at the top of a stack is a lead, not a verdict.

## 5. Event types

`event_type` is a dotted name. The registry below is the v1 set; new types
are added only with a schema-version bump or a documented minor extension,
and unknown types must be preserved (not dropped) by readers.

| event_type | category | Meaning |
|---|---|---|
| `render.phase` | render | A render phase span (terrain, culling, upload, entities, …). `attributes.phase` names it. |
| `render.frame` | render | One observed frame: start/end, interval, CPU/GPU work when measured. |
| `tick.client` / `tick.server` | tick | A client or server tick span; hierarchical sub-spans carry stages. |
| `tick.entity` / `tick.block-entity` | tick | Sampled per-entity / per-block-entity tick cost (sampling, never every entity every tick in passive mode). |
| `worldgen.stage` | worldgen | A `ChunkStatus` stage span for a chunk (coord + dimension in `attributes`). |
| `worldgen.feature` | worldgen | A placed/configured feature span (registry id in `attributes`). |
| `worldgen.chunk` | worldgen | Chunk request/load/unload/promote lifecycle event. |
| `worldgen.ticket` | worldgen | Ticket create/refresh/expire/release (owner, type, level). |
| `lod.pipeline` | worldgen | A Distant Horizons / custom LOD pipeline stage (request → queue → generation → LOD data → DB → mesh → upload → render). |
| `cpu.sample` | cpu | A stack sample (sampling profiler). |
| `cpu.lock` | cpu | Lock/monitor wait with owner/waiter. |
| `cpu.deadlock` | cpu | Observed wait cycle. |
| `memory.gc` | memory | A GC pause / GC event (counts, duration, cause when known). |
| `memory.heap` | memory | A heap sample (used/committed/max, post-GC live set). |
| `memory.native` | memory | A native/RSS sample. |
| `memory.leak-suspect` | memory | A leak-suspect observation (weak-ref lifecycle), never a confirmation on its own. |
| `gpu.query` | gpu | An OpenGL timer-query result (delayed, non-blocking). |
| `gpu.resource` | gpu | GL resource ledger event (create/resize/delete, estimated bytes, owner). |
| `network.packet` | network | Per packet-type aggregate (count/bytes, no payload). Never store raw payloads, chat, credentials, or addresses. |
| `io.operation` | io | Disk I/O aggregate (region files, save, DH database, …). |
| `startup.phase` | startup | A startup phase span (mod discovery, class loading, registry init, …). Phases before the mod's entrypoint are `not measured` / `unobserved`. |
| `eventbus.listener` | eventbus | An EventBus listener invocation aggregate (owner, event type, calls, time). |
| `mixin.transform` | mixin | A mixin/transformer application record (target, injection point, priority, outcome). |
| `incident.crash` / `incident.freeze` / `incident.oom` / `incident.deadlock` | incident | An incident marker with T-minus context. Confidence is graded; cause is never asserted without evidence. |
| `session.start` / `session.stop` / `session.mark` | session | Session lifecycle and user markers. |
| `session.dropped-events` | session | Dropped-event report (`dropped_collector`, `dropped_count`, interval in `attributes`). |
| `session.capability` | session | A capability notice: a collector/adapter is `available`, `disabled`, `unsupported`, or `not measured`. |
| `log.marker` | system | A log marker / parsed log line reference (fingerprint, frequency; private data redacted). |
| `lab.scenario` | lab | A benchmark-lab scenario event (start/stop/assertion outcome). |

## 6. Spans, async links, and time accounting

- Spans nest via `parent_span_id`. Self time vs inclusive time is computed
  from the span tree. **Concurrent intervals are never summed as sequential
  time**, and inclusive time is never double-counted.
- Async work is linked by `correlation_id` across
  `submit → queue → start → complete/cancel/exception`. Do not retain full
  tasks or stack traces indefinitely.
- CPU time (`cpu_time_ns`) and wall time (`duration_ns`) are separate.
  A span may have wall time without CPU time (e.g. a sleep) — that
  distinction is the point of fixtures T01/T02.
- Frame/tick ids are attached only when genuinely related. Workers are
  associated by flows and windows, not by mere proximity.

## 7. Encoding guidance

- The JSON Schema is the **contract**, not the hot-path encoding. In
  process, use id dictionaries (`name_id`, `thread_name_id`), compact or
  binary encodings, batched writes, and no string allocation on the hot
  path. The writer resolves ids at export.
- Export formats: JSON/JSONL (v1, this schema) or a versioned binary format
  that maps losslessly onto these fields; SQLite for the session index,
  metadata, anomalies, and aggregates — never a synchronous INSERT per
  frame.
- Perfetto/Chrome Trace JSON export converts `ts_ns`/`duration_ns` to
  microseconds, sets `pid`/`tid` correctly, and includes counter events and
  task flows. Validate that the export opens in the Perfetto UI (M2).
- Cardinality limits apply: bound the number of distinct entity ids,
  chunk coords, stacks, resource ids, and classes retained per session.
  When a limit is hit, aggregate the tail into an `other` bucket and count
  it — do not grow unboundedly and do not silently drop it.

## 8. Example

`schemas/example-session.jsonl` contains three events that validate against
this schema. They are **synthetic** (labelled in the file): a
`render.phase` span, a `tick.server` span with unattributed ownership, and
an `incident.freeze` marker. Real sessions must never be confused with
synthetic fixtures; synthetic ids are namespaced separately in the lab.

## 9. Versioning

`schema_version` is 1. A breaking change bumps the major version and readers
must reject or quarantine unknown major versions. Additive optional fields
may be introduced as a minor extension, documented here, without breaking
v1 readers.
