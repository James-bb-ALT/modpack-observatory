# ADR-0004: Offline by default — no telemetry leaves the machine

- **Status:** accepted
- **Date:** 2026-12-09
- **Context:** The Observatory handles the most sensitive artefacts a
  player has: logs, crash reports, heap dumps, configs, traces, and
  session data. Any of those can contain usernames, paths, chat, server
  addresses, and credentials. The prompt (§0.2, §5.4) requires
  offline/local operation by default, and the audit found no reason to
  weaken that.
- **Decision:**
  - **Offline/local by default.** No upload of logs, dumps, traces,
    configs, or telemetry without explicit authorisation per action.
    Upload-capable features (e.g. a future leaderboard upload) are off by
    default.
  - The local API binds **loopback only** (`127.0.0.1` / `::1`), never
    `0.0.0.0` by default, with a random per-session token for mutations
    (see `schemas/openapi.yaml` and `docs/SECURITY.md`).
  - The dashboard is served from **bundled offline assets** — no external
    CDN, fonts, or scripts at runtime. Perfetto traces are opened in the
    local Perfetto UI; traces are never uploaded to a hosted viewer.
  - Exports redact sensitive data by default and include a redaction
    report. Heap dumps are opt-in only, never in the default bundle,
    because raw heap dumps are not reliably anonymisable.
  - The token never appears in URLs or shared logs. Tokens and credentials
    never appear in logs at all; JVM args are logged redacted.
- **Consequences:**
  - Sharing a session means sharing a file the user explicitly exported,
    after the redaction pass — not a link to a hosted service.
  - Features that inherently need a network (update checks, leaderboard
    upload, remote assistance) are separate, explicit, and off by
    default; each needs its own approval.
  - The MCP surface (if added at M7) is read-only by default.
- **Alternatives considered:** A hosted viewer / cloud upload for
  convenience (rejected for v1: it contradicts the threat model and the
  prompt's explicit requirement; revisit only with a separate ADR, a
  privacy review, and per-action consent).
