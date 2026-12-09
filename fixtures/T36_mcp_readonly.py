#!/usr/bin/env python3
"""T36 — MCP read-only: session read via MCP, write attempt refused.

Runs lab/test_mcp.py (the stdio harness) and records its verdict.
Expected: 22/22 checks PASS — initialize handshake, exactly the five
read-only tools, list_findings on the incidents example returns the 12
known findings, unknown session -> JSON-RPC error, traversal rejected,
no write-capable tool or method exists, stdout stays a clean protocol
channel (no tracebacks).

Negative control: the harness itself asserts that a write-like tool
name (write_session) and a delete method are rejected with JSON-RPC
errors — a server that accepted either would fail this fixture.

Usage: python3 fixtures/T36_mcp_readonly.py [out.json]
Writes out-t36.json to fixtures/ by default.
"""
import json
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent


if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t36.json"
    proc = subprocess.run([sys.executable, str(REPO_ROOT / "lab" / "test_mcp.py")],
                          capture_output=True, text=True)
    result = {"fixture": "T36", "synthetic": True,
              "harness_exit": proc.returncode,
              "harness_output": proc.stdout.strip(),
              "harness_stderr": proc.stderr.strip()[:500],
              "verdict": "PASS" if proc.returncode == 0 else "FAIL"}
    out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if result["verdict"] == "PASS" else 3)
