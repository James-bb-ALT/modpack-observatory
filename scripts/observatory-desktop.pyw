#!/usr/bin/env python3
"""Modpack Observatory — standalone desktop window launcher.

Starts the local loopback API + static dashboard server on an ephemeral
127.0.0.1 port and opens it in a native desktop window (pywebview / WebView2)
so it runs like a standalone desktop app without a browser tab or console.
"""
from __future__ import annotations

import argparse
import hashlib
import time
from urllib.parse import urlsplit, parse_qs
import mimetypes
import os
import sys
import threading
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

VERSION = "0.1.1"
ROOT = Path(__file__).resolve().parent.parent
DASHBOARD_DIR = ROOT / "dashboard"

os.environ.setdefault("OBSERVATORY_SESSIONS_DIR", str(ROOT / "sessions"))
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


def recording_id(path):
    return hashlib.sha256(os.fsencode(path.resolve())).hexdigest()


def recordings():
    roots = {api_server.sessions_dir(): "Local"}
    profiles = Path(os.environ.get("APPDATA", Path.home())) / "ModrinthApp" / "profiles"
    for profile in profiles.glob("*"):
        roots[profile / "observatory" / "sessions"] = profile.name
    for game in known_games.copy():
        roots[game / "observatory" / "sessions"] = game.name
    rows = {}
    for root, name in roots.items():
        if not root.is_dir():
            continue
        for path in (*root.glob("*/events.jsonl"), *root.glob("*.jsonl")):
            try:
                if not path.resolve().is_relative_to(root.resolve()) or not path.is_file():
                    continue
                stat = path.stat()
            except OSError:
                continue
            if not stat.st_size:
                continue
            key = recording_id(path)
            label = path.parent.name if path.name == "events.jsonl" else path.stem
            rows[key] = (path, dict(id=key, label=f"{name} · {label}", size=stat.st_size,
                                    modified=stat.st_mtime_ns, recent=time.time()-stat.st_mtime < 8))
    return rows


known_games = set()


class DesktopHandler(api_server.Handler):
    """Serves both static dashboard assets and /v1/* API routes on one origin."""

    def do_GET(self) -> None:  # noqa: N802
        path = self.path.split("?", 1)[0]
        if path == "/v1/instances":
            data = api_server.mc_detector.snapshot()
            for instance in data["instances"]:
                if instance.get("game_dir"):
                    game = Path(instance["game_dir"])
                    known_games.add(game)
                    for session in instance.get("sessions", []):
                        session["recording"] = recording_id(game / session["rel"])
            return self._send(200, data)
        if path == "/desktop/recordings":
            rows = [row for _, row in recordings().values()]
            return self._send(200, sorted(rows, key=lambda r: r["modified"], reverse=True))
        if path == "/desktop/events":
            query = parse_qs(urlsplit(self.path).query)
            item = recordings().get(query.get("id", [""])[0])
            if not item:
                return self.send_error(404)
            try:
                offset = int(query.get("offset", ["0"])[0])
                if not 0 <= offset <= item[1]["size"]:
                    return self.send_error(400)
                with item[0].open("rb") as stream:
                    stream.seek(offset)
                    chunk = stream.read(4 * 1024 * 1024)
            except (OSError, ValueError):
                return self.send_error(400)
            # Leave a partial UTF-8 line for the next read.
            end = chunk.rfind(b"\n") + 1
            if not end and len(chunk) == 4 * 1024 * 1024:
                return self.send_error(413)
            return self._send(200, dict(offset=offset + end, text=chunk[:end].decode("utf8", "replace")))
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
            html = data.decode("utf-8").replace('<script src="app.js">', '<script src="app.js" data-desktop="1">')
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
            f"Modpack Observatory {VERSION}",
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
