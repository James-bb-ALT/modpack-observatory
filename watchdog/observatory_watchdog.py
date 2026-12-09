"""Modpack Observatory — external watchdog (stdlib only).

Monitors a Minecraft/Forge process by PID + process start time (guards
against PID reuse), tails a heartbeat file incrementally, writes a durable
JSONL session file, and on process exit builds a crash bundle.

The watchdog NEVER kills or restarts the game (prompt §4.10).
Loopback only: it makes no network connections at all.

Usage:
    python3 watchdog/observatory_watchdog.py --pid 1234 \
        --heartbeat /path/to/heartbeat.jsonl \
        --out-dir ./sessions --session-id <uuid> \
        --modlist /path/to/modlist.json --jvm-args-file /path/to/jvm.args

Exit codes: 0 = watched process exited normally, 1 = abrupt exit,
2 = unknown exit / watchdog error, 3 = usage error.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import signal
import sys
import time
import uuid
from pathlib import Path

SCHEMA_VERSION = 1
HEARTBEAT_STALL_S = 30.0
DEFAULT_TAIL_SECONDS = 120


def log(msg: str) -> None:
    print(f"[watchdog] {msg}", file=sys.stderr, flush=True)


def read_proc_start_time(pid: int) -> int | None:
    """Process start time in clock ticks since boot (/proc/<pid>/stat field 22).

    Returns None when the process does not exist, is a zombie (a dead
    child not yet reaped still has a /proc entry — it has exited), or
    /proc is unavailable.
    """
    try:
        with open(f"/proc/{pid}/stat", "rb") as fh:
            data = fh.read()
    except (FileNotFoundError, PermissionError, OSError):
        return None
    # comm may contain spaces/parens; state is the first field after the
    # closing paren, starttime is field 22 overall (index 19 here).
    try:
        rparen = data.rfind(b")")
        fields = data[rparen + 2:].split()
        if fields[0] == b"Z":
            return None  # zombie: process has exited, awaiting reap
        return int(fields[19])
    except (IndexError, ValueError):
        return None


def read_proc_exit_info(pid: int) -> dict:
    """Best-effort exit classification helpers while the process is gone."""
    return {"pid": pid, "start_time_ticks": read_proc_start_time(pid)}


def redact_jvm_args(args: list[str]) -> list[str]:
    """Redact secrets from JVM args (tokens, passwords, auth values)."""
    sensitive = ("token", "password", "secret", "auth", "accesskey",
                 "sessionid", "oauth", "credential")
    out = []
    for arg in args:
        low = arg.lower()
        if any(s in low for s in sensitive):
            # Keep the key, redact the value after '=' or ':'.
            for sep in ("=", ":"):
                if sep in arg:
                    k, _ = arg.split(sep, 1)
                    out.append(f"{k}{sep}<redacted>")
                    break
            else:
                out.append("<redacted>")
        else:
            out.append(arg)
    return out


class DurableJsonlWriter:
    """Incremental, durable JSONL writer with drop accounting."""

    def __init__(self, path: Path, fsync_every: int = 100):
        self.path = path
        self.fsync_every = fsync_every
        self.written = 0
        self.dropped = 0
        self._fh = open(path, "a", encoding="utf-8", buffering=1)
        self._since_fsync = 0

    def write(self, event: dict) -> bool:
        try:
            self._fh.write(json.dumps(event, ensure_ascii=False) + "\n")
            self.written += 1
            self._since_fsync += 1
            if self._since_fsync >= self.fsync_every:
                self._fh.flush()
                os.fsync(self._fh.fileno())
                self._since_fsync = 0
            return True
        except OSError as exc:
            self.dropped += 1
            log(f"write failed, dropping event: {exc}")
            return False

    def flush(self) -> None:
        try:
            self._fh.flush()
            os.fsync(self._fh.fileno())
        except OSError:
            pass

    def close(self) -> None:
        try:
            self.flush()
            self._fh.close()
        except OSError:
            pass


class HeartbeatTail:
    """Incremental tail of a heartbeat file (handles rotation/truncation)."""

    def __init__(self, path: Path):
        self.path = path
        self.offset = 0
        self.inode = None
        self.last_seen_ns: int | None = None
        self.last_line: str | None = None
        self.lines_seen = 0

    def poll(self) -> list[dict]:
        events = []
        try:
            st = self.path.stat()
        except OSError:
            return events
        if self.inode is not None and st.st_ino != self.inode:
            self.offset = 0  # rotated
        if st.st_size < self.offset:
            self.offset = 0  # truncated
        self.inode = st.st_ino
        try:
            with open(self.path, "rb") as fh:
                fh.seek(self.offset)
                data = fh.read()
                self.offset = fh.tell()
        except OSError:
            return events
        for raw in data.splitlines():
            if not raw.strip():
                continue
            self.lines_seen += 1
            self.last_line = raw.decode("utf-8", "replace")
            try:
                ev = json.loads(self.last_line)
                if isinstance(ev, dict):
                    events.append(ev)
                    ts = ev.get("ts_ns")
                    if isinstance(ts, int):
                        self.last_seen_ns = ts
            except json.JSONDecodeError:
                pass
        return events


def build_crash_bundle(*, out_dir: Path, session_id: str, session_path: Path,
                       exit_kind: str, exit_detail: str, writer: DurableJsonlWriter,
                       modlist_path: Path | None, jvm_args: list[str],
                       tail_seconds: int, heartbeat: HeartbeatTail) -> Path:
    """Write crash bundle dir: manifest + last-N-seconds events + modlist."""
    bundle_dir = out_dir / f"crash-{session_id}"
    bundle_dir.mkdir(parents=True, exist_ok=True)

    # Last N seconds of events, from the durable session file.
    cutoff_ns = None
    events: list[dict] = []
    try:
        with open(session_path, encoding="utf-8") as fh:
            for line in fh:
                try:
                    ev = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if isinstance(ev, dict):
                    events.append(ev)
    except OSError as exc:
        log(f"could not re-read session for bundle: {exc}")
    if events:
        last_ts = max((e.get("ts_ns") or 0 for e in events if isinstance(e.get("ts_ns"), int)), default=0)
        cutoff_ns = last_ts - tail_seconds * 1_000_000_000
        tail_events = [e for e in events
                       if isinstance(e.get("ts_ns"), int) and e["ts_ns"] >= cutoff_ns]
    else:
        tail_events = []

    tail_path = bundle_dir / "last_events.jsonl"
    with open(tail_path, "w", encoding="utf-8") as fh:
        for ev in tail_events:
            fh.write(json.dumps(ev, ensure_ascii=False) + "\n")

    modlist = None
    modlist_sha = None
    if modlist_path and modlist_path.exists():
        try:
            raw = modlist_path.read_bytes()
            modlist_sha = hashlib.sha256(raw).hexdigest()
            modlist = json.loads(raw.decode("utf-8"))
            (bundle_dir / "modlist.json").write_bytes(raw)
        except (OSError, json.JSONDecodeError) as exc:
            log(f"modlist unreadable, recording as unavailable: {exc}")

    manifest = {
        "schema_version": SCHEMA_VERSION,
        "bundle_kind": "crash-bundle",
        "session_id": session_id,
        "exit_kind": exit_kind,  # normal | abrupt | unknown
        "exit_detail": exit_detail,
        "generated_at_unix": time.time(),
        "session_file": str(session_path),
        "events_total_in_session": len(events),
        "events_in_tail": len(tail_events),
        "tail_seconds": tail_seconds,
        "tail_cutoff_ts_ns": cutoff_ns,
        "writer_written": writer.written,
        "writer_dropped": writer.dropped,
        "truncation": {
            "tail_truncated_to_seconds": tail_seconds,
            "events_omitted_before_tail": len(events) - len(tail_events),
            "dropped_by_writer": writer.dropped,
        },
        "modlist_sha256": modlist_sha,
        "modlist": modlist if isinstance(modlist, (list, dict)) else "not available",
        "jvm_args_redacted": redact_jvm_args(jvm_args),
        "heartbeat": {
            "lines_seen": heartbeat.lines_seen,
            "last_line": heartbeat.last_line,
            "last_seen_ts_ns": heartbeat.last_seen_ns,
        },
        "thread_dump": "not available — thread dump requires a live JVM "
                       "(jcmd Thread.print) or a hs_err_pid file; none was "
                       "captured by the watchdog",
        "notes": [
            "Watchdog never kills or restarts the game.",
            "If the process was killed externally (SIGKILL/OOM killer), the "
            "last seconds of events may be lost; that gap is explicit here, "
            "not inferred as a cause.",
        ],
    }
    (bundle_dir / "manifest.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    return bundle_dir


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="observatory_watchdog",
        description="External watchdog for Modpack Observatory (never kills/restarts the game).")
    ap.add_argument("--pid", type=int, required=True, help="PID of the Minecraft process")
    ap.add_argument("--heartbeat", type=Path, default=None,
                    help="Heartbeat JSONL file tailed by the watchdog")
    ap.add_argument("--out-dir", type=Path, default=Path("sessions"),
                    help="Directory for session JSONL + crash bundles")
    ap.add_argument("--session-id", default=None, help="Session id (default: random uuid)")
    ap.add_argument("--interval", type=float, default=1.0, help="Poll interval in seconds")
    ap.add_argument("--duration", type=float, default=0,
                    help="Max watch time in seconds (0 = until process exits)")
    ap.add_argument("--tail-seconds", type=int, default=DEFAULT_TAIL_SECONDS,
                    help="Seconds of events kept in the crash bundle tail")
    ap.add_argument("--modlist", type=Path, default=None, help="Modlist JSON file to copy into the bundle")
    ap.add_argument("--jvm-args-file", type=Path, default=None,
                    help="File with JVM args, one per line (redacted in bundle)")
    ap.add_argument("--once", action="store_true",
                    help="Single poll pass (smoke test): check liveness and exit")
    args = ap.parse_args(argv)

    if args.pid <= 0:
        ap.error("--pid must be a positive integer")

    session_id = args.session_id or str(uuid.uuid4())
    start_ticks = read_proc_start_time(args.pid)
    if start_ticks is None:
        log(f"pid {args.pid} not running (or /proc unavailable)")
        return 2

    args.out_dir.mkdir(parents=True, exist_ok=True)
    session_path = args.out_dir / f"session-{session_id}.jsonl"
    writer = DurableJsonlWriter(session_path)
    heartbeat = HeartbeatTail(args.heartbeat) if args.heartbeat else None

    jvm_args: list[str] = []
    if args.jvm_args_file and args.jvm_args_file.exists():
        jvm_args = [l.strip() for l in args.jvm_args_file.read_text(encoding="utf-8").splitlines() if l.strip()]

    seq = 0

    def emit(event_type: str, **kw) -> None:
        nonlocal seq
        seq += 1
        ev = {"schema_version": SCHEMA_VERSION, "session_id": session_id,
              "process_id": args.pid, "sequence": seq,
              "ts_ns": time.time_ns(), "event_type": event_type,
              "measurement_kind": "measured", **kw}
        writer.write(ev)

    emit("session.start", attributes={"watchdog": "observatory_watchdog",
                                      "process_start_time_ticks": start_ticks})
    log(f"watching pid {args.pid} (start_ticks={start_ticks}) session={session_id}")
    log(f"session file: {session_path}")

    exit_kind = "unknown"
    exit_detail = "watch loop ended without observing process exit"
    deadline = time.monotonic() + args.duration if args.duration > 0 else None
    heartbeat_stall_reported = False

    try:
        while True:
            current_ticks = read_proc_start_time(args.pid)
            if current_ticks is None:
                # Process gone. Distinguish normal vs abrupt only via the
                # last heartbeat/session evidence; without an exit code we
                # cannot claim a signal, so report honestly.
                exit_kind = "abrupt"
                exit_detail = ("process disappeared from /proc; exit code not "
                               "observable by the watchdog (no waitpid parent). "
                               "See heartbeat stall / last events for evidence.")
                break
            if current_ticks != start_ticks:
                exit_kind = "unknown"
                exit_detail = ("PID reused: start time changed "
                               f"({start_ticks} -> {current_ticks}); original "
                               "process exit not observed, new process ignored.")
                log("PID reuse detected — stopping watch on the original process")
                break
            if heartbeat is not None:
                for ev in heartbeat.poll():
                    # Forward heartbeat events into the durable session file.
                    ev.setdefault("session_id", session_id)
                    writer.write(ev)
                if heartbeat.last_seen_ns is not None:
                    age_s = (time.time_ns() - heartbeat.last_seen_ns) / 1e9
                    if age_s > HEARTBEAT_STALL_S and not heartbeat_stall_reported:
                        heartbeat_stall_reported = True
                        emit("incident", name="heartbeat.stall",
                             attributes={"stall_seconds": round(age_s, 1),
                                         "threshold_seconds": HEARTBEAT_STALL_S})
                        log(f"heartbeat stall: {age_s:.1f}s without heartbeat")
            if args.once:
                exit_kind = "unknown"
                exit_detail = "--once smoke pass: process alive, watch ended by request"
                break
            if deadline is not None and time.monotonic() >= deadline:
                exit_kind = "unknown"
                exit_detail = "watch duration elapsed; process still running"
                break
            time.sleep(args.interval)
    except KeyboardInterrupt:
        exit_kind = "unknown"
        exit_detail = "watchdog interrupted by operator (SIGINT); game untouched"
    finally:
        if exit_kind == "unknown" and exit_detail.startswith("watch loop"):
            pass
        # A clean exit can only be asserted if the game itself recorded a
        # session.end / normal shutdown marker in the heartbeat.
        if heartbeat is not None and heartbeat.last_line:
            try:
                last = json.loads(heartbeat.last_line)
                if isinstance(last, dict) and last.get("event_type") == "session.end" \
                        and last.get("attributes", {}).get("exit") == "normal":
                    exit_kind = "normal"
                    exit_detail = "game recorded normal shutdown (session.end)"
            except json.JSONDecodeError:
                pass
        emit("watchdog.stop", attributes={"exit_kind": exit_kind, "exit_detail": exit_detail})
        writer.close()

    bundle = build_crash_bundle(
        out_dir=args.out_dir, session_id=session_id, session_path=session_path,
        exit_kind=exit_kind, exit_detail=exit_detail, writer=writer,
        modlist_path=args.modlist, jvm_args=jvm_args,
        tail_seconds=args.tail_seconds,
        heartbeat=heartbeat or HeartbeatTail(Path("/nonexistent")))
    log(f"exit_kind={exit_kind}; crash bundle: {bundle}")
    return {"normal": 0, "abrupt": 1, "unknown": 2}[exit_kind]


if __name__ == "__main__":
    raise SystemExit(main())
