"""Regression test for the console-free desktop server."""
import json
import os
from pathlib import Path
import runpy
import sys
import tempfile
from unittest.mock import patch
from urllib.request import urlopen


def test_recordings():
    with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {
        "APPDATA": tmp, "OBSERVATORY_SESSIONS_DIR": tmp + "/local"
    }), patch.object(sys, "stderr", None):
        desktop = runpy.run_path(str(Path(__file__).with_name("observatory-desktop.pyw")))
        server, port = desktop["start_server"]()

        def get(route):
            with urlopen(f"http://127.0.0.1:{port}/desktop/{route}", timeout=5) as response:
                return json.load(response)

        try:
            assert get("recordings") == []
            root = Path(tmp) / "ModrinthApp/profiles/Test fps/observatory/sessions"
            path = root / "one/events.jsonl"
            path.parent.mkdir(parents=True)
            first = '{"name":"ação"}\n'.encode()
            path.write_bytes(first + b'{"n":')
            key = get("recordings")[0]["id"]
            route = "events?id=" + key
            assert get(route) == {"offset": len(first), "text": first.decode()}
            with path.open("ab") as stream:
                stream.write(b"2}\n")
            assert get(route + f"&offset={len(first)}")["text"] == '{"n":2}\n'
            other = root / "two/events.jsonl"
            other.parent.mkdir()
            other.write_bytes(first)
            assert len(get("recordings")) == 2
            assert get(route)["offset"] == path.stat().st_size
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    test_recordings()
