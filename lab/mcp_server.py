#!/usr/bin/env python3
"""Modpack Observatory MCP server — READ-ONLY, stdio, JSON-RPC 2.0.

Model Context Protocol over stdio (newline-delimited JSON). No external
dependencies, stdlib only. Protocol versions accepted: "2025-03-26"
and "2024-11-05" (negotiated from the client's initialize request;
the newest supported version is returned).

Methods: initialize, notifications/initialized (no reply), ping,
tools/list, tools/call, resources/list, resources/read.

Tools (ALL read-only — there is no write/mutate tool and none can be
added through this server):
  list_sessions, session_summary, list_findings (severity filter),
  get_incident, compare_sessions (baseline vs candidate, same
  comparison rules as `observatory compare` — a regression verdict is
  never invented from missing data).

Resources: observatory://sessions, observatory://session/{id},
observatory://findings/{id} (findings for session {id}).

Hard rules:
- No writes, no shell, no network — only reads of *.jsonl session
  files under the sessions directory (argv --sessions-dir, env
  OBSERVATORY_SESSIONS_DIR, or ./examples by default).
- Session ids must match ^[A-Za-z0-9][A-Za-z0-9_-]*$ and the resolved
  path must stay inside the sessions directory (traversal rejected).
- Every response carries `synthetic: true` when the session is synthetic.
- Errors are JSON-RPC error objects; tracebacks go to stderr only,
  never to stdout (stdout is the protocol channel).

Usage: python3 lab/mcp_server.py [--sessions-dir DIR]
       observatory mcp [--sessions-dir DIR]
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
# lab/bisect.py shadows the stdlib `bisect` module: drop lab/ from
# sys.path (the script directory) before importing anything that pulls
# in `statistics` (see runner.py for the same guard).
sys.path = [p for p in sys.path
            if Path(p).resolve() != Path(__file__).resolve().parent] if sys.path else sys.path
sys.path.insert(0, str(REPO_ROOT / "cli"))
import observatory as cli  # noqa: E402

PROTOCOL_VERSIONS = ("2025-03-26", "2024-11-05")
SERVER_INFO = {"name": "modpack-observatory", "version": "0.1.0"}
SESSION_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]*$")
MAX_SESSIONS = 1000

# ---------------------------------------------------------------- errors


class JsonRpcError(Exception):
    def __init__(self, code: int, message: str, data=None):
        super().__init__(message)
        self.code = code
        self.message = message
        self.data = data


ERR_PARSE = -32700
ERR_INVALID_REQUEST = -32600
ERR_METHOD_NOT_FOUND = -32601
ERR_INVALID_PARAMS = -32602
ERR_INTERNAL = -32603
ERR_SESSION_NOT_FOUND = -32001


def _err_response(req_id, code, message, data=None):
    err = {"code": code, "message": message}
    if data is not None:
        err["data"] = data
    return {"jsonrpc": "2.0", "id": req_id, "error": err}


def _ok_response(req_id, result):
    return {"jsonrpc": "2.0", "id": req_id, "result": result}


# ---------------------------------------------------------------- sessions


class SessionStore:
    """Read-only index of *.jsonl sessions under one directory."""

    def __init__(self, sessions_dir: Path):
        self.dir = sessions_dir.resolve()
        if not self.dir.is_dir():
            raise JsonRpcError(ERR_INVALID_PARAMS,
                               f"sessions directory not found: {sessions_dir}")

    def _safe_path(self, session_id: str) -> Path:
        if not SESSION_ID_RE.match(session_id or ""):
            raise JsonRpcError(ERR_INVALID_PARAMS,
                               f"invalid session id: {session_id!r}")
        # Sessions are found by scanning *.jsonl files and matching the
        # session_id inside the file — never by interpolating the id
        # into a path, so traversal (../, absolute paths) is impossible.
        return self.dir  # placeholder; lookup scans the directory

    def list_sessions(self) -> list[dict]:
        out = []
        for path in sorted(self.dir.glob("*.jsonl"))[:MAX_SESSIONS]:
            try:
                sess = cli.load_session(path)
            except (OSError, ValueError):
                continue
            out.append({"session_id": sess["session_id"],
                        "synthetic": sess["synthetic"],
                        "events": sess["event_count"],
                        "path": path.name})
        return out

    def load(self, session_id: str) -> dict:
        self._safe_path(session_id)
        for path in sorted(self.dir.glob("*.jsonl")):
            try:
                sess = cli.load_session(path)
            except (OSError, ValueError):
                continue
            if sess["session_id"] == session_id:
                return sess
        raise JsonRpcError(ERR_SESSION_NOT_FOUND,
                           f"session not found: {session_id}")


# ---------------------------------------------------------------- tools


def tool_list_sessions(store: SessionStore, args: dict) -> dict:
    sessions = store.list_sessions()
    return {"sessions": sessions, "count": len(sessions),
            "sessions_dir": str(store.dir)}


def tool_session_summary(store: SessionStore, args: dict) -> dict:
    session_id = args.get("session_id")
    if not isinstance(session_id, str) or not session_id:
        raise JsonRpcError(ERR_INVALID_PARAMS, "session_id (string) is required")
    sess = store.load(session_id)
    stats = cli.session_stats(sess)
    findings = cli.derive_findings(sess)
    return {"session_id": sess["session_id"], "synthetic": sess["synthetic"],
            "events": sess["event_count"],
            "malformed_lines": sess["malformed_lines"],
            "frames": stats["frames"], "ticks": stats["ticks"],
            "memory": stats["memory"], "findings": len(findings),
            "finding_severities": _count_by(findings, "severity")}


def _count_by(items, key):
    out = {}
    for it in items:
        out[it.get(key, "unknown")] = out.get(it.get(key, "unknown"), 0) + 1
    return out


def tool_list_findings(store: SessionStore, args: dict) -> dict:
    session_id = args.get("session_id")
    if not isinstance(session_id, str) or not session_id:
        raise JsonRpcError(ERR_INVALID_PARAMS, "session_id (string) is required")
    sess = store.load(session_id)
    findings = cli.derive_findings(sess)
    severity = args.get("severity")
    if severity is not None:
        if severity not in ("critical", "high", "medium", "low"):
            raise JsonRpcError(ERR_INVALID_PARAMS,
                               f"unknown severity: {severity!r}")
        findings = [f for f in findings if f.get("severity") == severity]
    return {"session_id": sess["session_id"], "synthetic": sess["synthetic"],
            "findings": findings, "count": len(findings),
            "severity_filter": severity}


def tool_get_incident(store: SessionStore, args: dict) -> dict:
    session_id = args.get("session_id")
    incident_id = args.get("incident_id")
    if not isinstance(session_id, str) or not session_id:
        raise JsonRpcError(ERR_INVALID_PARAMS, "session_id (string) is required")
    if not isinstance(incident_id, str) or not incident_id:
        raise JsonRpcError(ERR_INVALID_PARAMS, "incident_id (string) is required")
    sess = store.load(session_id)
    inc = cli.incident_stats(sess)
    for i in inc["incidents"]:
        if i["incident_id"] == incident_id:
            return {"session_id": sess["session_id"],
                    "synthetic": sess["synthetic"], "incident": i}
    raise JsonRpcError(ERR_SESSION_NOT_FOUND,
                       f"incident not found: {incident_id}",
                       data={"session_id": session_id})


def tool_compare_sessions(store: SessionStore, args: dict) -> dict:
    base_id = args.get("baseline_session_id")
    cand_id = args.get("candidate_session_id")
    if not isinstance(base_id, str) or not base_id:
        raise JsonRpcError(ERR_INVALID_PARAMS, "baseline_session_id (string) is required")
    if not isinstance(cand_id, str) or not cand_id:
        raise JsonRpcError(ERR_INVALID_PARAMS, "candidate_session_id (string) is required")
    base = store.load(base_id)
    cand = store.load(cand_id)
    sa, sb = cli.session_stats(base), cli.session_stats(cand)

    def pct_change(old, new):
        if old is None or new is None or old == 0:
            return None
        return round((new - old) / old * 100, 2)

    rows = []
    for section, keys in (("frames", ("median_ms", "p95_ms", "p99_ms", "max_ms")),
                          ("ticks", ("median_ms", "p99_ms"))):
        a, b = sa[section] or {}, sb[section] or {}
        for key in keys:
            rows.append({"metric": f"{section} {key}",
                         "baseline": a.get(key), "candidate": b.get(key),
                         "change_pct": pct_change(a.get(key), b.get(key)),
                         "measurement_kind": ("measured" if a.get(key) is not None
                                              and b.get(key) is not None
                                              else "not measured")})
    # Same gate as the lab runner (prompt §7.1): 5% frametime/MSPT.
    # A regression verdict needs measured data on both sides; missing
    # data is "not measured", never a verdict.
    regressions = [r for r in rows
                   if r["change_pct"] is not None and r["change_pct"] > 5.0]
    measured = [r for r in rows if r["measurement_kind"] == "measured"]
    if not measured:
        verdict = "not measured"
    elif regressions:
        verdict = "regression detected"
    else:
        verdict = "no regression detected"
    return {"baseline_session_id": base["session_id"],
            "candidate_session_id": cand["session_id"],
            "synthetic": base["synthetic"] and cand["synthetic"],
            "rows": rows, "verdict": verdict,
            "regressions": [r["metric"] for r in regressions],
            "tolerance_pct": 5.0,
            "note": "change_pct is None when either side has no data; "
                    "absence of data is never treated as zero"}


TOOLS = [
    {"name": "list_sessions",
     "description": "List recorded sessions (read-only).",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "session_summary",
     "description": "Frame/tick/memory stats and finding counts for one session (read-only).",
     "inputSchema": {"type": "object",
                     "properties": {"session_id": {"type": "string"}},
                     "required": ["session_id"]}},
    {"name": "list_findings",
     "description": "Deterministic findings for one session, optional severity filter (read-only).",
     "inputSchema": {"type": "object",
                     "properties": {"session_id": {"type": "string"},
                                    "severity": {"type": "string",
                                                 "enum": ["critical", "high", "medium", "low"]}},
                     "required": ["session_id"]}},
    {"name": "get_incident",
     "description": "One incident (T-minus timeline, confidence, evidence) from a session (read-only).",
     "inputSchema": {"type": "object",
                     "properties": {"session_id": {"type": "string"},
                                    "incident_id": {"type": "string"}},
                     "required": ["session_id", "incident_id"]}},
    {"name": "compare_sessions",
     "description": "Compare baseline vs candidate session with the lab regression gate (read-only; never invents a verdict).",
     "inputSchema": {"type": "object",
                     "properties": {"baseline_session_id": {"type": "string"},
                                    "candidate_session_id": {"type": "string"}},
                     "required": ["baseline_session_id", "candidate_session_id"]}},
]

TOOL_HANDLERS = {
    "list_sessions": tool_list_sessions,
    "session_summary": tool_session_summary,
    "list_findings": tool_list_findings,
    "get_incident": tool_get_incident,
    "compare_sessions": tool_compare_sessions,
}


# ---------------------------------------------------------------- server


class McpServer:
    def __init__(self, sessions_dir: Path):
        self.store = SessionStore(sessions_dir)
        self.initialized = False

    def handle(self, msg: dict):
        """Return a response dict, or None for notifications."""
        method = msg.get("method")
        req_id = msg.get("id", None)
        params = msg.get("params") or {}
        if not isinstance(msg, dict) or "jsonrpc" not in msg:
            return _err_response(req_id, ERR_INVALID_REQUEST, "not a JSON-RPC object")
        if method == "initialize":
            requested = params.get("protocolVersion")
            version = requested if requested in PROTOCOL_VERSIONS else PROTOCOL_VERSIONS[0]
            self.initialized = True
            return _ok_response(req_id, {
                "protocolVersion": version,
                "capabilities": {"tools": {"listChanged": False},
                                 "resources": {"subscribe": False, "listChanged": False}},
                "serverInfo": SERVER_INFO,
                "instructions": "Modpack Observatory, read-only. Tools: list_sessions, "
                                "session_summary, list_findings, get_incident, compare_sessions. "
                                "No write, shell or network capability exists in this server."})
        if method in ("notifications/initialized", "notifications/cancelled"):
            return None
        if method == "ping":
            return _ok_response(req_id, {})
        if not self.initialized and method not in ("initialize",):
            return _err_response(req_id, ERR_INVALID_REQUEST,
                                 "initialize first")
        if method == "tools/list":
            return _ok_response(req_id, {"tools": TOOLS})
        if method == "tools/call":
            name = params.get("name")
            args = params.get("arguments") or {}
            if name not in TOOL_HANDLERS:
                return _err_response(req_id, ERR_METHOD_NOT_FOUND,
                                     f"unknown tool: {name!r}")
            if not isinstance(args, dict):
                return _err_response(req_id, ERR_INVALID_PARAMS,
                                     "arguments must be an object")
            try:
                result = TOOL_HANDLERS[name](self.store, args)
            except JsonRpcError as exc:
                return _err_response(req_id, exc.code, exc.message, exc.data)
            return _ok_response(req_id, {"content": [
                {"type": "text", "text": json.dumps(result, indent=2)}],
                "structuredContent": result})
        if method == "resources/list":
            resources = [{"uri": "observatory://sessions",
                          "name": "sessions",
                          "description": "Recorded sessions (read-only)",
                          "mimeType": "application/json"}]
            for s in self.store.list_sessions():
                resources.append({"uri": f"observatory://session/{s['session_id']}",
                                  "name": f"session {s['session_id']}",
                                  "mimeType": "application/json"})
                resources.append({"uri": f"observatory://findings/{s['session_id']}",
                                  "name": f"findings {s['session_id']}",
                                  "mimeType": "application/json"})
            return _ok_response(req_id, {"resources": resources})
        if method == "resources/read":
            uri = params.get("uri", "")
            try:
                if uri == "observatory://sessions":
                    text = json.dumps(tool_list_sessions(self.store, {}), indent=2)
                    mime = "application/json"
                elif uri.startswith("observatory://session/"):
                    sid = uri[len("observatory://session/"):]
                    text = json.dumps(tool_session_summary(self.store, {"session_id": sid}), indent=2)
                    mime = "application/json"
                elif uri.startswith("observatory://findings/"):
                    sid = uri[len("observatory://findings/"):]
                    text = json.dumps(tool_list_findings(self.store, {"session_id": sid}), indent=2)
                    mime = "application/json"
                else:
                    return _err_response(req_id, ERR_INVALID_PARAMS,
                                         f"unknown resource: {uri!r}")
            except JsonRpcError as exc:
                return _err_response(req_id, exc.code, exc.message, exc.data)
            return _ok_response(req_id, {"contents": [
                {"uri": uri, "mimeType": mime, "text": text}]})
        return _err_response(req_id, ERR_METHOD_NOT_FOUND,
                             f"unknown method: {method!r}")

    def serve(self, infile, outfile):
        for line in infile:
            line = line.strip()
            if not line:
                continue
            try:
                msg = json.loads(line)
            except json.JSONDecodeError:
                outfile.write(json.dumps(_err_response(None, ERR_PARSE,
                                                       "parse error")) + "\n")
                outfile.flush()
                continue
            try:
                resp = self.handle(msg)
            except JsonRpcError as exc:
                resp = _err_response(msg.get("id"), exc.code, exc.message, exc.data)
            except Exception as exc:  # never a traceback on stdout
                print(f"internal error: {exc!r}", file=sys.stderr)
                resp = _err_response(msg.get("id"), ERR_INTERNAL, "internal error")
            if resp is not None:
                outfile.write(json.dumps(resp) + "\n")
                outfile.flush()


def main(argv=None) -> int:
    import argparse
    import os
    ap = argparse.ArgumentParser(prog="mcp_server",
                                 description="Modpack Observatory MCP server (read-only, stdio).")
    ap.add_argument("--sessions-dir", default=None,
                    help="sessions directory (default: $OBSERVATORY_SESSIONS_DIR or ./examples)")
    args = ap.parse_args(argv)
    sessions_dir = args.sessions_dir or os.environ.get("OBSERVATORY_SESSIONS_DIR")
    if sessions_dir is None:
        sessions_dir = str(REPO_ROOT / "examples")
    try:
        server = McpServer(Path(sessions_dir))
    except JsonRpcError as exc:
        print(f"error: {exc.message}", file=sys.stderr)
        return 1
    server.serve(sys.stdin, sys.stdout)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
