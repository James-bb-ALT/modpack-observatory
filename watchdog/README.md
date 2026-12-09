# observatory-watchdog

External watchdog for Modpack Observatory (prompt §4.10). Python 3.12,
stdlib only, no network use at all.

## What it does

- Tracks a game process by **PID + process start time** (`/proc/<pid>/stat`
  field 22), so PID reuse is detected instead of silently following a new
  process. A zombie child (dead but not yet reaped) still has a `/proc`
  entry — it is treated as exited, not as alive.
- Tails a heartbeat JSONL file incrementally (handles rotation/truncation)
  and forwards heartbeat events into a durable session JSONL file.
- Writes the session incrementally with periodic `fsync`; counts dropped
  writes instead of failing silently.
- On process exit, builds a **crash bundle** (`crash-<session-id>/`):
  `manifest.json` (exit kind, truncation/dropped counts, modlist SHA-256,
  redacted JVM args, heartbeat state, thread-dump placeholder note),
  `last_events.jsonl` (last N seconds of events, default 120 s),
  `modlist.json` (copy, when supplied).
- Distinguishes `normal` (game recorded `session.end` with `exit: normal`),
  `abrupt` (process disappeared without a clean-shutdown marker) and
  `unknown` (PID reuse, timeout, operator interrupt). It never claims a
  cause (e.g. OOM killer) without OS evidence.

## What it never does

- Never kills or restarts the game. Never attaches to the JVM. Never
  uploads anything. Never binds a socket.

## Usage

```sh
python3 watchdog/observatory_watchdog.py --pid 1234 \
  --heartbeat /path/to/heartbeat.jsonl \
  --out-dir ./sessions \
  --modlist /path/to/modlist.json \
  --jvm-args-file /path/to/jvm.args
```

Flags: `--pid` (required), `--heartbeat`, `--out-dir` (default `sessions`),
`--session-id`, `--interval` (seconds, default 1.0), `--duration`,
`--tail-seconds` (default 120), `--modlist`, `--jvm-args-file`,
`--once` (single poll pass, for smoke tests).

Exit codes: `0` normal exit, `1` abrupt exit, `2` unknown exit / watchdog
error, `3` usage error.

## JVM args redaction

Args containing `token`, `password`, `secret`, `auth`, `accesskey`,
`sessionid`, `oauth` or `credential` have their value replaced with
`<redacted>` in the bundle manifest. Raw JVM args are never written to
the bundle.
