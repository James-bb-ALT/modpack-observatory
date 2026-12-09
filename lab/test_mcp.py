#!/usr/bin/env python3
"""MCP stdio harness — drives lab/mcp_server.py with real JSON-RPC messages.

Asserts: initialize handshake (protocol negotiation), tools/list
contains exactly the five read-only tools, list_findings on the
incidents example session returns the known findings, an unknown
session returns a JSON-RPC error, a traversal session id is rejected,
resources/list + resources/read work, no write-capable tool exists
(and no method outside the read-only set is accepted), and stdout
never carries a traceback.

Usage: python3 lab/test_mcp.py [--sessions-dir DIR]
Exit 0 on all checks passing, 3 on any failure.
"""
from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SERVER = REPO_ROOT / "lab" / "mcp_server.py"
DEFAULT_DIR = REPO_ROOT / "examples"

# The incidents example session id is generated per build; find it by
# scanning the examples dir for the incidents session file.
INCIDENTS_FILE = REPO_ROOT / "examples" / "session-synthetic-incidents.jsonl"
EXPECTED_FINDINGS = 12  # verified by CLI `report` on this session


def _session_id(path: Path) -> str:
    with open(path, encoding="utf-8") as fh:
        first = json.loads(fh.readline())
    return first["session_id"]


class Client:
    def __init__(self, sessions_dir: Path):
        self.proc = subprocess.Popen(
            [sys.executable, str(SERVER), "--sessions-dir", str(sessions_dir)],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, text=True)
        self._next = 1

    def send(self, method, params=None, req_id=None):
        if req_id is None:
            req_id = self._next
            self._next += 1
        msg = {"jsonrpc": "2.0", "id": req_id, "method": method}
        if params is not None:
            msg["params"] = params
        self.proc.stdin.write(json.dumps(msg) + "\n")
        self.proc.stdin.flush()
        line = self.proc.stdout.readline()
        if not line:
            raise AssertionError(f"no reply to {method} (server died?)")
        return json.loads(line)

    def notify(self, method, params=None):
        msg = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            msg["params"] = params
        self.proc.stdin.write(json.dumps(msg) + "\n")
        self.proc.stdin.flush()

    def close(self):
        self.proc.stdin.close()
        self.proc.wait(timeout=10)
        stderr = self.proc.stderr.read()
        return stderr


def run(sessions_dir: Path) -> tuple[int, list[str]]:
    checks: list[tuple[str, bool, str]] = []

    def check(name, ok, detail=""):
        checks.append((name, bool(ok), detail))

    incidents_id = _session_id(INCIDENTS_FILE)
    client = Client(sessions_dir)
    try:
        # 1. initialize handshake + negotiation
        r = client.send("initialize", {
            "protocolVersion": "2025-03-26",
            "capabilities": {},
            "clientInfo": {"name": "mcp-harness", "version": "0.1.0"}})
        check("initialize handshake", "result" in r
              and r["result"]["protocolVersion"] == "2025-03-26"
              and r["result"]["serverInfo"]["name"] == "modpack-observatory",
              json.dumps(r.get("result", r))[:200])
        client.notify("notifications/initialized")
        # Unknown protocol version -> server falls back to its newest.
        r2 = client.send("initialize", {"protocolVersion": "1999-01-01",
                                        "capabilities": {}, "clientInfo": {}})
        check("protocol negotiation fallback",
              r2.get("result", {}).get("protocolVersion") == "2025-03-26",
              json.dumps(r2.get("result", r2))[:200])
        # 2. ping
        r = client.send("ping")
        check("ping", r.get("result") == {}, json.dumps(r)[:200])
        # 3. tools/list — exactly the five read-only tools
        r = client.send("tools/list")
        names = sorted(t["name"] for t in r.get("result", {}).get("tools", []))
        check("tools/list exactly 5 read-only tools",
              names == ["compare_sessions", "get_incident", "list_findings",
                        "list_sessions", "session_summary"],
              f"got {names}")
        check("no write-capable tool",
              not any(w in n for n in names
                      for w in ("write", "delete", "update", "create", "exec",
                                "run", "mutate", "set_")),
              f"got {names}")
        # 4. list_sessions contains the incidents session
        r = client.send("tools/call", {"name": "list_sessions", "arguments": {}})
        sessions = r["result"]["structuredContent"]["sessions"]
        check("list_sessions finds incidents session",
              any(s["session_id"] == incidents_id for s in sessions),
              f"{len(sessions)} sessions")
        # 5. list_findings on the incidents session — known findings
        r = client.send("tools/call", {"name": "list_findings",
                                       "arguments": {"session_id": incidents_id}})
        findings = r["result"]["structuredContent"]["findings"]
        check(f"list_findings returns {EXPECTED_FINDINGS} known findings",
              len(findings) == EXPECTED_FINDINGS,
              f"got {len(findings)}")
        check("findings carry synthetic flag",
              r["result"]["structuredContent"].get("synthetic") is True, "")
        r = client.send("tools/call", {"name": "list_findings",
                                       "arguments": {"session_id": incidents_id,
                                                     "severity": "critical"}})
        crit = r["result"]["structuredContent"]["findings"]
        check("severity filter (critical)",
              len(crit) >= 1 and all(f["severity"] == "critical" for f in crit),
              f"got {len(crit)}")
        # 6. session_summary
        r = client.send("tools/call", {"name": "session_summary",
                                       "arguments": {"session_id": incidents_id}})
        summary = r["result"]["structuredContent"]
        check("session_summary events + findings count",
              summary.get("events") == 2471 and summary.get("findings") == EXPECTED_FINDINGS,
              json.dumps(summary)[:200])
        # 7. get_incident
        r = client.send("tools/call", {"name": "get_incident",
                                       "arguments": {"session_id": incidents_id,
                                                     "incident_id": "INC-2468"}})
        check("get_incident INC-2468",
              "result" in r and r["result"]["structuredContent"]["incident"]["incident_id"] == "INC-2468",
              json.dumps(r)[:200])
        # 8. compare_sessions — same session vs itself: no regression
        r = client.send("tools/call", {"name": "compare_sessions",
                                       "arguments": {"baseline_session_id": incidents_id,
                                                     "candidate_session_id": incidents_id}})
        check("compare_sessions identical pair: no regression detected",
              r["result"]["structuredContent"]["verdict"] == "no regression detected",
              json.dumps(r["result"]["structuredContent"])[:200])
        # 9. unknown session -> JSON-RPC error
        r = client.send("tools/call", {"name": "list_findings",
                                       "arguments": {"session_id": "no-such-session"}})
        check("unknown session returns JSON-RPC error",
              "error" in r and r["error"]["code"] == -32001,
              json.dumps(r)[:200])
        # 10. traversal rejected
        r = client.send("tools/call", {"name": "list_findings",
                                       "arguments": {"session_id": "../../etc/passwd"}})
        check("traversal session id rejected",
              "error" in r and r["error"]["code"] == -32602,
              json.dumps(r)[:200])
        r = client.send("tools/call", {"name": "list_findings",
                                       "arguments": {"session_id": "/abs/path"}})
        check("absolute path session id rejected",
              "error" in r, json.dumps(r)[:200])
        # 11. unknown tool / method rejected as JSON-RPC errors
        r = client.send("tools/call", {"name": "write_session", "arguments": {}})
        check("unknown (write-like) tool rejected",
              "error" in r and r["error"]["code"] == -32601,
              json.dumps(r)[:200])
        r = client.send("tools/delete", {})
        check("unknown method rejected",
              "error" in r and r["error"]["code"] == -32601,
              json.dumps(r)[:200])
        # 12. resources
        r = client.send("resources/list")
        uris = [x["uri"] for x in r.get("result", {}).get("resources", [])]
        check("resources/list includes sessions + session + findings",
              "observatory://sessions" in uris
              and f"observatory://session/{incidents_id}" in uris
              and f"observatory://findings/{incidents_id}" in uris,
              f"{len(uris)} resources")
        r = client.send("resources/read", {"uri": f"observatory://findings/{incidents_id}"})
        text = r["result"]["contents"][0]["text"]
        check("resources/read findings",
              len(json.loads(text)["findings"]) == EXPECTED_FINDINGS,
              text[:200])
        r = client.send("resources/read", {"uri": "observatory://nope"})
        check("unknown resource rejected",
              "error" in r, json.dumps(r)[:200])
        # 13. malformed JSON -> parse error, server stays alive
        client.proc.stdin.write("{not json\n")
        client.proc.stdin.flush()
        line = client.proc.stdout.readline()
        resp = json.loads(line)
        check("malformed JSON returns parse error",
              resp.get("error", {}).get("code") == -32700,
              line[:200])
        r = client.send("ping")
        check("server alive after malformed input", r.get("result") == {}, "")
    finally:
        stderr = client.close()
    # Every stdout line was parsed as JSON above — a traceback on stdout
    # would have failed parsing, so stdout stayed a clean protocol channel.
    failed = [c for c in checks if not c[1]]
    for name, ok, detail in checks:
        print(f"  {'PASS' if ok else 'FAIL'} {name}" + (f" — {detail}" if detail and not ok else ""))
    print(f"MCP harness: {len(checks) - len(failed)}/{len(checks)} checks PASS")
    if stderr.strip():
        print(f"(server stderr, for the record: {stderr.strip()[:500]})")
    return (0 if not failed else 3), checks


if __name__ == "__main__":
    import argparse
    ap = argparse.ArgumentParser(prog="test_mcp")
    ap.add_argument("--sessions-dir", default=str(DEFAULT_DIR))
    args = ap.parse_args()
    rc, _ = run(Path(args.sessions_dir))
    raise SystemExit(rc)
