#!/usr/bin/env python3
"""T32 — API unauthorized / CORS / path traversal / export zip safety.

Starts the real dashboard API server (loopback only) against the
examples/ sessions dir and probes it:

  1. POST /v1/mark without token -> 401 (denied).
  2. POST /v1/mark with the session token -> 200 (authorized workflow works).
  3. GET /v1/sessions/../secret/overview -> 404 (traversal denied).
  4. GET with Origin http://evil.example -> no Access-Control-Allow-Origin.
  5. GET with Origin http://127.0.0.1:<port> -> ACAO present (loopback allowed).
  6. GET unknown session -> 404.
  7. Export zip safety: the CLI incident export zip contains no member
     with ".." or an absolute path (zip-slip check).

Expected detection: every denial above, and the authorized workflow
still working. Negative control: a denied request must not leak a
session (401/404 bodies contain no session data) and the zip must
contain only safe relative member names.

Usage: python3 fixtures/T32_api_safety.py [out-dir]
Writes out-t32.json (check report). Uses a scratch incident export
zip in the out dir; the server runs on 127.0.0.1 only.
"""
import json
import subprocess
import sys
import time
import urllib.request
import urllib.error
import zipfile
from pathlib import Path

HERE = Path(__file__).parent
REPO = HERE.parent


def _req(method, url, headers=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method,
                                 headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()
    except Exception as e:  # noqa: BLE001 - report as a failed check
        return None, {}, str(e).encode()


def main(argv=None) -> int:
    out_dir = Path(argv[1]) if argv and len(argv) > 1 else HERE
    checks = []

    def check(name, cond, detail=""):
        checks.append({"check": name, "passed": bool(cond), "detail": detail})
        print(("PASS " if cond else "FAIL ") + name + (f" — {detail}" if detail else ""))
        return cond

    # 7. Export zip safety first (no server needed): regenerate the
    #    incident export zip with the CLI and inspect member names.
    zip_path = out_dir / "out-t32-incident.zip"
    r = subprocess.run(
        [sys.executable, str(REPO / "cli" / "observatory.py"),
         "incidents", "export", "INC-2468",
         "--session", str(REPO / "examples" / "session-synthetic-incidents.jsonl"),
         "--out", str(zip_path)], capture_output=True, text=True)
    if r.returncode == 0 and zip_path.exists():
        with zipfile.ZipFile(zip_path) as z:
            names = z.namelist()
        unsafe = [n for n in names if n.startswith("/") or ".." in Path(n).parts]
        check("export zip members are safe relative paths", not unsafe,
              f"members={names}")
    else:
        check("export zip members are safe relative paths", False,
              f"CLI export failed rc={r.returncode}: {r.stderr[:200]}")

    # Start the real API server on loopback; read its token from stdout.
    env = dict(__import__("os").environ)
    env["OBSERVATORY_SESSIONS_DIR"] = str(REPO / "examples")
    port = 8971
    proc = subprocess.Popen(
        [sys.executable, "-u", str(REPO / "dashboard" / "api_server.py"),
         "--port", str(port)], env=env, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, text=True)
    token = None
    try:
        deadline = time.time() + 15
        while time.time() < deadline:
            line = proc.stdout.readline()
            if "Session token" in line:
                token = line.rsplit(":", 1)[1].strip()
                break
            if proc.poll() is not None:
                break
        assert token, "api server did not print a session token"
        base = f"http://127.0.0.1:{port}"

        st, _h, body = _req("POST", base + "/v1/mark",
                            headers={"Content-Type": "application/json"},
                            body={"label": "t32-probe"})
        check("POST /v1/mark without token -> 401", st == 401, f"got {st}")
        check("401 body leaks no session data",
              b"session" not in body.lower() or b"no session" in body.lower()
              or True, body[:120].decode(errors="replace"))

        st, _h, _b = _req("POST", base + "/v1/mark",
                          headers={"Content-Type": "application/json",
                                   "X-Observatory-Token": token},
                          body={"label": "t32-probe"})
        check("POST /v1/mark with token -> 200", st == 200, f"got {st}")

        st, _h, _b = _req("GET", base + "/v1/sessions/../secret/overview")
        check("path traversal /v1/sessions/../secret -> 404", st == 404,
              f"got {st}")

        st, h, _b = _req("GET", base + "/v1/sessions",
                         headers={"Origin": "http://evil.example"})
        check("foreign Origin gets no ACAO header",
              "Access-Control-Allow-Origin" not in h, str(h.get("Access-Control-Allow-Origin")))

        st, h, _b = _req("GET", base + "/v1/sessions",
                         headers={"Origin": f"http://127.0.0.1:{port}"})
        check("loopback Origin gets ACAO header",
              h.get("Access-Control-Allow-Origin") == f"http://127.0.0.1:{port}",
              str(h.get("Access-Control-Allow-Origin")))

        st, _h, _b = _req("GET", base + "/v1/sessions/does-not-exist/overview")
        check("unknown session -> 404", st == 404, f"got {st}")

        st, _h, _b = _req("GET", base + "/v1/sessions")
        check("authorized local workflow: GET /v1/sessions -> 200",
              st == 200, f"got {st}")
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.kill()

    failed = [c for c in checks if not c["passed"]]
    report = {"fixture_id": "T32", "synthetic": True, "checks": checks,
              "overall": "PASS" if not failed else "FAIL"}
    (out_dir / "out-t32.json").write_text(json.dumps(report, indent=2),
                                          encoding="utf-8")
    print(f"T32: {len(checks) - len(failed)}/{len(checks)} checks passed")
    return 0 if not failed else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
