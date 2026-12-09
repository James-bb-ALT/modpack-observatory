# SECURITY — Modpack Observatory

Security policy for the project as specified in the source prompt §0.2 and
§5.4. Status 2026-12-09: **policy document; no code exists yet**. Every rule
below binds the implementation; anything that cannot be satisfied must be
recorded as a limitation, not silently dropped.

## 1. Threat model

- The Observatory runs inside the user's game process and alongside an
  external watchdog. It reads logs, crash reports, heap data, thread dumps,
  configs, and mod metadata. That data can contain personal information
  (usernames, paths, chat, server addresses, session data).
- The local API and dashboard run on the user's machine. Other local
  processes and other users on shared machines are untrusted for the
  purposes of mutation endpoints.
- Exported bundles (`session.zip`, `incident.zip`) are routinely shared
  with other people (mod authors, other agents). Anything in a bundle must
  be safe to share after the default redaction pass.
- The game instance itself is untrusted input in one direction: corrupt
  traces, logs, schemas, and ZIPs must fail safely (see §6).

## 2. Offline / local by default (ADR-0004)

- No upload of logs, dumps, traces, configs, or telemetry without explicit
  authorisation. Upload features (e.g. MCMark leaderboard) are off by
  default and require an explicit opt-in per action.
- The local API binds loopback only (`127.0.0.1` / `::1`). Never `0.0.0.0`
  by default. No remote access by default; no path traversal, no arbitrary
  command execution, no arbitrary filesystem reads.
- The dashboard is served from bundled offline assets; no external CDN,
  fonts, or scripts at runtime.

## 3. Local API authentication and authorisation

- A random per-session token is generated at startup. Mutations (POST)
  require it via the `X-Observatory-Token` header. The token never appears
  in URLs, shared logs, or exported bundles.
- CORS/origin is restricted to the bundled dashboard origin. Mutations are
  protected against CSRF and against connections from other local
  third-party processes to the extent the platform allows; the token is
  the primary control and must be treated as a secret.
- Read endpoints are read-only by default. Expensive or mutating actions
  (heap dump, Deep Trace, benchmark start/abort, export) require the token
  **and** an explicit user confirmation in the UI/CLI where the prompt
  requires it.
- Rate and payload limits apply to ranges, payload sizes, clients, and
  streams. IPC is preferred over HTTP where practical.

## 4. Data handling and redaction

- **Redact by default.** Exports apply a redaction pass (usernames, paths,
  tokens, credentials, addresses, chat content, session data) and include a
  redaction report listing what was removed. Redaction is best-effort and
  the report says so.
- **Never log credentials.** No launcher credentials, OAuth tokens,
  passwords, or session data in logs. JVM args are logged redacted.
- **Heap dumps are opt-in only** and never in the default bundle. Raw heap
  dumps are not reliably anonymisable — the UI must warn the user of this
  before capture, with a disk-space preflight, a pause warning, a
  cooldown, and a quota.
- **No payload logging.** Packet metrics are by type/direction/channel
  only. Raw payloads, chat, credentials, addresses, and private content
  are never stored by default.
- **Positions are optional/redactable.** Exported entity/block-entity
  positions can be redacted; the export records that they were.
- **Local retention.** Traces rotate (2 GiB suggested for light traces);
  dumps are separate with their own quota. No unbounded retention.

## 5. Operational safety (game and instance)

- **Never modify the original instance.** No mod in the user's original
  directory is modified or removed; no original saves, configs, shaders,
  caches, or JVM args are changed without authorisation. Work on
  independent copies, never writable hardlinks to saves/configs.
- **Never disable** registry validation, world integrity, checksums,
  network security, or synchronisation mechanisms to get better metrics.
- **Observational by default** (ADR-0003). No automatic fixes, no config
  changes to other mods, no silent autotuning, no mod removal, no silent
  jar patching. A future fix step presents a separate patch and a
  validation benchmark.
- **Never restart the game or kill a process automatically** by default.
  In a freeze, offer an external capture if attach works; do not kill.
- **OOM handler must not allocate.** The OOM path prepares minimal buffers
  in advance and must not require new large allocations.
- **Rate-limit** thread dumps and captures; never trigger a full GC
  continuously.

## 6. Input safety

- Fuzz/corrupt inputs must fail safely: corrupt or incomplete traces and
  logs, huge lines, unknown schema versions, invalid timestamps, malicious
  ZIP paths (zip-slip), and oversized payloads. Imports validate the schema
  version and quarantine unknown major versions; ZIP extraction rejects
  absolute paths and `..` traversal.
- Config validation: invalid mode names, thresholds, paths, and retention
  values are rejected with an error, never silently coerced into an unsafe
  default.
- The lab/bisect runner operates only on cloned isolated instances with
  separate config/saves/logs/cache, and never deletes originals. Cleanup of
  isolated data requires explicit permission.

## 7. Dependencies and supply chain

- Pin tool versions and action refs in CI; review licences and
  dependencies; avoid secrets in outputs (see `.github/workflows/ci.yml`
  and `docs/THIRD_PARTY.md`).
- Respect licences and attribution. A public repository is not permission
  to copy. GPL-3.0 (Spark, MCMark), AGPL-3.0 (Systrace), and LGPL-3.0
  (Distant Horizons, SuperChunk) code must not be copied into this
  project's components; integrate via APIs or run side-by-side.
- Do not redistribute Minecraft, its assets, proprietary jars, or
  third-party code without authorisation.
- Never require external services for basic tests (CI must pass offline
  for the fast checks).

## 8. Incident handling

- The watchdog distinguishes normal exit / abrupt exit / unknown, using
  PID + process start time (never PID alone, to avoid PID reuse).
- Incident bundles preserve the last durable window and a manifest with
  truncation/dropped counts. A missing tail is reported as a gap, never
  filled in.
- Do not assert an OOM-killer or driver-reset cause without OS evidence.
- Post-crash GUI/flows (if implemented) must not upload anything without
  an explicit user action.

## 9. Reporting a vulnerability

Until a security contact is published with the first release: report
issues through the repository's issue tracker, marked as security
sensitive, without including personal data, credentials, or heap dumps.
Do not publish exploit details before a fix is available.
