#!/usr/bin/env python3
"""Modpack Observatory — standalone desktop window launcher.

Starts the local loopback API + static dashboard server on an ephemeral
127.0.0.1 port and opens it in a native desktop window (pywebview / WebView2)
so it runs like a standalone desktop app without a browser tab or console.
"""
from __future__ import annotations

import argparse
import mimetypes
import os
import sys
import threading
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DASHBOARD_DIR = ROOT / "dashboard"

# Default to examples/ if no local sessions/ directory with .jsonl files exists.
if not os.environ.get("OBSERVATORY_SESSIONS_DIR"):
    local_sessions = ROOT / "sessions"
    has_local = local_sessions.is_dir() and any(local_sessions.glob("*.jsonl"))
    os.environ["OBSERVATORY_SESSIONS_DIR"] = str(
        local_sessions if has_local else (ROOT / "examples")
    )

sys.path.insert(0, str(DASHBOARD_DIR))
import api_server  # noqa: E402

STATIC_FILES = {
    "/": "index.html",
    "/index.html": "index.html",
    "/app.js": "app.js",
    "/styles.css": "styles.css",
    "/icon.svg": "icon.svg",
    "/app.ico": "app.ico",
}


class DesktopHandler(api_server.Handler):
    """Serves both static dashboard assets and /v1/* API routes on one origin."""

    def do_GET(self) -> None:  # noqa: N802
        path = self.path.split("?", 1)[0]
        if path.startswith("/v1/"):
            super().do_GET()
            return
        rel = STATIC_FILES.get(path)
        if not rel:
            self.send_error(404, "Not Found")
            return
        target = (DASHBOARD_DIR / rel).resolve()
        if target.parent != DASHBOARD_DIR.resolve() or not target.is_file():
            self.send_error(404, "Not Found")
            return
        ctype, _ = mimetypes.guess_type(str(target))
        data = target.read_bytes()
        if rel == "index.html":
            html = data.decode("utf-8")
            meta_tag = f'<meta name="observatory-token" content="{api_server.TOKEN}">\n'
            if "</head>" in html:
                html = html.replace("</head>", f"{meta_tag}</head>", 1)
            data = html.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", f"{ctype or 'application/octet-stream'}; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)


def start_server() -> tuple[ThreadingHTTPServer, int]:
    server = ThreadingHTTPServer(("127.0.0.1", 0), DesktopHandler)
    port = int(server.server_address[1])
    t = threading.Thread(target=server.serve_forever, daemon=True)
    t.start()
    return server, port


def run_smoke() -> int:
    server, port = start_server()
    base = f"http://127.0.0.1:{port}"
    try:
        for route in ("/", "/app.js", "/styles.css", "/v1/capabilities", "/v1/sessions"):
            with urllib.request.urlopen(base + route, timeout=5) as resp:
                body = resp.read()
                if resp.status != 200 or not body:
                    raise RuntimeError(f"{route} returned {resp.status}")
                print(f"OK {route} ({resp.status}, {len(body)} bytes)")
        return 0
    finally:
        server.shutdown()
        server.server_close()


def main() -> int:
    parser = argparse.ArgumentParser(description="Modpack Observatory Desktop")
    parser.add_argument("--smoke", action="store_true", help="Verify server routes and exit")
    args = parser.parse_args()

    if args.smoke:
        return run_smoke()

    import webview  # imported here so --smoke needs no GUI

    if sys.platform == "win32":
        try:
            import ctypes
            ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID(
                "dev.observatory.ModpackObservatory"
            )
        except Exception:
            pass

    server, port = start_server()
    url = f"http://127.0.0.1:{port}/"
    ico = DASHBOARD_DIR / "app.ico"
    try:
        webview.create_window(
            "Modpack Observatory",
            url,
            width=1360,
            height=860,
            min_size=(900, 600),
            background_color="#0f1216",
        )
        webview.start(icon=str(ico) if ico.is_file() else None)
    finally:
        server.shutdown()
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
