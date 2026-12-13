#!/usr/bin/env python3
"""Modpack Observatory — local API server (stdlib http.server only).

Loopback 127.0.0.1 only, random per-process session token printed to the
console (never in URLs or logs). CORS restricted to the loopback origin.
GET endpoints are read-only and need no token; POST endpoints (capture /
mark / export) require the token in the X-Observatory-Token header.
Path traversal is denied; only session ids matching [A-Za-z0-9._-]+ are
accepted and only files under the sessions dir are served.

Endpoints:
  GET  /v1/capabilities
  GET  /v1/sessions
  GET  /v1/sessions/{id}/overview
  GET  /v1/sessions/{id}/worldgen    (M4; ?limit=&cursor= paginate features)
  GET  /v1/sessions/{id}/entities   (M4; ?limit=&cursor= paginate entities)
  GET  /v1/sessions/{id}/memory     (M5; ?limit=&cursor= paginate samples)
  GET  /v1/sessions/{id}/gpu        (M5; ?limit=&cursor= paginate queries)
  GET  /v1/sessions/{id}/startup    (M6; ?limit=&cursor= paginate phases)
  GET  /v1/sessions/{id}/network    (M6; ?limit=&cursor= paginate channels)
  GET  /v1/sessions/{id}/mixins     (M6; ?limit=&cursor= paginate transforms)
  GET  /v1/sessions/{id}/incidents  (M6; ?limit=&cursor= paginate incidents)
  GET  /v1/findings?session=<id>
  POST /v1/capture | /v1/mark | /v1/export   (token required)

NOTE (docs): the M4/M5 endpoints are implemented here but
schemas/openapi.yaml is docs-owned — the OpenAPI file still needs the
matching update for /memory and /gpu (worldgen/entities were updated
by the docs owner in M4; see scripts/SMOKE.md M5 section). The same
applies to the M6 endpoints /startup, /network, /mixins and
/incidents (see scripts/SMOKE.md M6 section) — do not edit
schemas/openapi.yaml from this slice.

Usage:
  OBSERVATORY_SESSIONS_DIR=./examples python3 dashboard/api_server.py [--port 8765]
"""
from __future__ import annotations

import argparse
import json
import os
import re
import secrets
import sys
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "cli"))
sys.path.insert(0, str(Path(__file__).resolve().parent))
import observatory as cli  # noqa: E402
import mc_detector  # noqa: E402

TOKEN = secrets.token_urlsafe(24)
ID_RE = re.compile(r"^[A-Za-z0-9._-]+$")


def sessions_dir() -> Path:
    env = os.environ.get("OBSERVATORY_SESSIONS_DIR")
    if env:
        return Path(env)
    cand = REPO_ROOT / "sessions"
    return cand if cand.exists() else REPO_ROOT / "examples"


def session_files() -> list[Path]:
    d = sessions_dir()
    if not d.is_dir():
        return []
    return sorted(d.glob("*.jsonl"))


def find_session(sid: str) -> Path | None:
    if not ID_RE.match(sid):
        return None
    for p in session_files():
        if p.stem == sid or p.name == sid or p.stem == f"session-{sid}":
            return p
    # Also accept the session_id recorded inside the file.
    for p in session_files():
        try:
            sess = cli.load_session(p)
        except OSError:
            continue
        if sess["session_id"] == sid:
            return p
    return None


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # keep stdout clean; no tokens logged
        if sys.stderr is not None:  # pythonw has no console
            sys.stderr.write(f"[api] {self.address_string()} {fmt % args}\n")

    def _cors(self):
        origin = self.headers.get("Origin", "")
        # Restricted CORS: only loopback origins.
        if origin.startswith("http://127.0.0.1") or origin.startswith("http://localhost"):
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Vary", "Origin")

    def _send(self, status: int, obj: dict):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self._cors()
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _send_text(self, status: int, text: str, content_type: str = "text/plain; charset=utf-8"):
        body = text.encode("utf-8")
        self.send_response(status)
        self._cors()
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _require_token(self) -> bool:
        if self.headers.get("X-Observatory-Token") != TOKEN:
            self._send(401, {"error": "unauthorized",
                             "detail": "POST endpoints require the session token "
                                       "in the X-Observatory-Token header"})
            return False
        return True

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        query = {}
        if "?" in self.path:
            for kv in self.path.split("?", 1)[1].split("&"):
                if "=" in kv:
                    k, v = kv.split("=", 1)
                    query[k] = v
        if path == "/v1/capabilities":
            return self._send(200, {"api_version": "v1", "capabilities": {
                "frames": "measured", "ticks": "measured", "memory": "measured",
                "gpu": "measured when gpu.* events exist (M5)",
                "worldgen": "measured when worldgen.* events exist (M4)",
                "entities": "measured when entity.sample events exist (M4)",
                "cpu_threads": "not measured",
                "network_io": "measured when network.packet/io.operation "
                              "events exist (M6)",
                "startup": "measured when startup.phase events exist (M6)",
                "mixins_events": "measured when mixin.transform/eventbus.* "
                                 "events exist (M6)",
                "incidents": "measured when incident.* events or a "
                             "session.end exist (M6)",
                "instances": "live local process scan (/v1/instances)",
                "benchmark_lab": "available via CLI", "bisect": "available via CLI"}})
        if path == "/v1/instances":
            return self._send(200, mc_detector.snapshot())
        if path == "/v1/instances/session":
            try:
                pid = int(query.get("pid", ""))
            except ValueError:
                return self._send(400, {"error": "pid must be an integer"})
            rel = urllib.parse.unquote(query.get("file", "")) if "urllib.parse" in globals() else query.get("file", "")
            p = mc_detector.resolve_instance_session(pid, rel)
            if p is None:
                return self._send(404, {"error": "instance session not found"})
            return self._send_text(200, p.read_text(encoding="utf-8", errors="replace"))
        if path == "/v1/sessions":
            rows = []
            for p in session_files():
                try:
                    sess = cli.load_session(p)
                    rows.append({"id": sess["session_id"] or p.stem, "file": p.name,
                                 "events": sess["event_count"],
                                 "synthetic": sess["synthetic"]})
                except OSError:
                    continue
            return self._send(200, {"sessions": rows})
        m_ev = re.match(r"^/v1/sessions/([^/]+)/events$", path)
        if m_ev:
            p = find_session(m_ev.group(1))
            if p is None:
                return self._send(404, {"error": "session not found"})
            return self._send_text(200, p.read_text(encoding="utf-8", errors="replace"))
        m = re.match(r"^/v1/sessions/([^/]+)/overview$", path)
        if m:
            p = find_session(m.group(1))
            if p is None:
                return self._send(404, {"error": "session not found"})
            sess = cli.load_session(p)
            return self._send(200, {"session_id": sess["session_id"],
                                    "synthetic": sess["synthetic"],
                                    "stats": cli.session_stats(sess)})
        m = re.match(r"^/v1/sessions/([^/]+)/(worldgen|entities|memory|gpu|startup|network|mixins|incidents)$", path)
        if m:
            p = find_session(m.group(1))
            if p is None:
                return self._send(404, {"error": "session not found"})
            sess = cli.load_session(p)
            try:
                limit = int(query.get("limit", "50"))
                cursor = int(query.get("cursor", "0"))
            except ValueError:
                return self._send(400, {"error": "limit/cursor must be integers"})
            limit = max(1, min(limit, 500))
            cursor = max(0, cursor)
            kind = m.group(2)

            def _page(obj: dict, rows: list, key: str) -> dict:
                obj = dict(obj)
                obj[key] = rows[cursor:cursor + limit]
                obj["pagination"] = {"limit": limit, "cursor": cursor,
                                     "total": len(rows),
                                     "next_cursor": cursor + limit if cursor + limit < len(rows) else None}
                return obj

            if kind == "startup":
                st = cli.startup_stats(sess)
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "startup": _page(st, st["phases"], "phases")})
            if kind == "network":
                net = cli.network_stats(sess)
                io = cli.io_stats(sess)
                logs = cli.log_stats(sess)
                net = _page(net, net["channels"], "channels")
                net["io"] = _page(io, io["operations"], "operations")
                net["log_markers"] = logs
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "network": net})
            if kind == "mixins":
                mx = cli.mixin_stats(sess)
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "mixins": _page(mx, mx["transforms"], "transforms")})
            if kind == "incidents":
                inc = cli.incident_stats(sess)
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "incidents": _page(inc, inc["incidents"], "incidents")})
            if kind == "memory":
                mem = cli.memory_stats(sess)
                series = mem.get("series", [])
                mem = {k: v for k, v in mem.items() if k != "series"}
                mem["series"] = series[cursor:cursor + limit]
                mem["pagination"] = {"limit": limit, "cursor": cursor,
                                     "total": len(series),
                                     "next_cursor": cursor + limit if cursor + limit < len(series) else None}
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "memory": mem})
            if kind == "gpu":
                gpu = cli.gpu_stats(sess)
                rows = gpu.get("query_rows", [])
                gpu = {k: v for k, v in gpu.items() if k != "query_rows"}
                gpu["queries_rows"] = rows[cursor:cursor + limit]
                gpu["pagination"] = {"limit": limit, "cursor": cursor,
                                     "total": len(rows),
                                     "next_cursor": cursor + limit if cursor + limit < len(rows) else None}
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "gpu": gpu})
            if kind == "worldgen":
                wg = cli.worldgen_stats(sess)
                feats = wg["features"]
                wg = dict(wg)
                wg["features"] = feats[cursor:cursor + limit]
                wg["pagination"] = {"limit": limit, "cursor": cursor,
                                    "total": len(feats),
                                    "next_cursor": cursor + limit if cursor + limit < len(feats) else None}
                return self._send(200, {"session_id": sess["session_id"],
                                        "synthetic": sess["synthetic"],
                                        "worldgen": wg})
            ent = cli.entity_stats(sess)
            rows = ent["entities"]
            ent = dict(ent)
            ent["entities"] = rows[cursor:cursor + limit]
            ent["pagination"] = {"limit": limit, "cursor": cursor,
                                 "total": len(rows),
                                 "next_cursor": cursor + limit if cursor + limit < len(rows) else None}
            return self._send(200, {"session_id": sess["session_id"],
                                    "synthetic": sess["synthetic"],
                                    "entities": ent})
        if path == "/v1/findings":
            sid = query.get("session")
            if not sid:
                return self._send(400, {"error": "missing ?session=<id>"})
            p = find_session(sid)
            if p is None:
                return self._send(404, {"error": "session not found"})
            sess = cli.load_session(p)
            return self._send(200, {"session_id": sess["session_id"],
                                    "findings": cli.derive_findings(sess)})
        return self._send(404, {"error": "unknown endpoint"})

    def do_POST(self):
        path = self.path.split("?", 1)[0]
        if path not in ("/v1/capture", "/v1/mark", "/v1/export", "/v1/sessions/clear"):
            return self._send(404, {"error": "unknown endpoint"})
        if not self._require_token():
            return
        length = int(self.headers.get("Content-Length") or 0)
        if length > 1_000_000:
            return self._send(413, {"error": "payload too large"})
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw.decode("utf-8")) if raw else {}
        except json.JSONDecodeError:
            return self._send(400, {"error": "invalid JSON"})
        if path == "/v1/sessions/clear":
            deleted_files = 0
            deleted_dirs = 0
            errors: list[str] = []
            if body.get("delete_files") is True:
                pid = body.get("pid")
                if pid is not None and not isinstance(pid, int):
                    return self._send(400, {"error": "pid must be an integer"})
                inst_res = mc_detector.clear_instance_sessions(pid)
                deleted_files += inst_res["deleted_files"]
                deleted_dirs += inst_res["deleted_dirs"]
                errors.extend(inst_res["errors"])
                sdir = sessions_dir().resolve()
                examples_dir = (REPO_ROOT / "examples").resolve()
                if sdir != examples_dir and sdir.is_dir():
                    for jf in list(sdir.glob("*.jsonl")):
                        try:
                            jf.resolve().relative_to(sdir)
                            jf.unlink()
                            deleted_files += 1
                        except (ValueError, OSError) as exc:
                            errors.append(f"{jf.name}: {exc}")
            return self._send(200, {
                "status": "cleared",
                "deleted_files": deleted_files,
                "deleted_dirs": deleted_dirs,
                "errors": errors,
            })
        if path == "/v1/capture":
            return self._send(501, {"error": "not implemented",
                                    "detail": "capture needs a live heartbeat file; "
                                              "use the CLI: observatory capture --heartbeat <file> --out <file>"})
        if path == "/v1/mark":
            return self._send(200, {"status": "accepted", "mark": body.get("label"),
                                    "note": "marks are recorded by the CLI/watchdog "
                                            "into the session file; this endpoint "
                                            "acknowledges receipt only"})
        if path == "/v1/export":
            sid = body.get("session")
            p = find_session(sid) if isinstance(sid, str) else None
            if p is None:
                return self._send(404, {"error": "session not found"})
            return self._send(200, {"status": "accepted",
                                    "detail": "use the CLI export for files: "
                                              "observatory export <session> --format zip --out <file>"})

    def do_OPTIONS(self):
        self.send_response(204)
        self._cors()
        self.send_header("Access-Control-Allow-Headers", "X-Observatory-Token, Content-Type")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Content-Length", "0")
        self.end_headers()


def main() -> int:
    ap = argparse.ArgumentParser(description="Observatory local API (loopback only).")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--host", default="127.0.0.1")
    args = ap.parse_args()
    if args.host not in ("127.0.0.1", "localhost"):
        print("error: refusing non-loopback bind", file=sys.stderr)
        return 2
    srv = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"Observatory API listening on http://{args.host}:{args.port} (loopback only)")
    print(f"Session token (keep private, do not share): {TOKEN}")
    print(f"Sessions dir: {sessions_dir()}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
