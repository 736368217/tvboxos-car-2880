#!/usr/bin/env python3
"""TVBox car diagnostics + cabin-audio receiver (R2-compatible PUT/GET protocol)."""
import http.server
import os
import posixpath
import socketserver
import time
from pathlib import Path

ROOT = Path(os.environ.get("DIAG_ROOT", "/var/lib/tvbox-diag")).resolve()
TOKEN = os.environ.get("DIAG_UPLOAD_TOKEN", "").strip()
PREFIX = "/logs/tvboxos-car-2880/"
MAX_BYTES = int(os.environ.get("DIAG_MAX_BYTES", str(4 * 1024 * 1024)))
PORT = int(os.environ.get("DIAG_PORT", "7081"))
BIND = os.environ.get("DIAG_BIND", "127.0.0.1")


def safe_path(raw_path: str):
    clean = raw_path.split("?", 1)[0]
    if not clean.startswith(PREFIX):
        return None
    norm = posixpath.normpath(clean)
    if not norm.startswith(PREFIX) or ".." in norm.split("/"):
        return None
    target = (ROOT / norm.lstrip("/")).resolve()
    if not str(target).startswith(str(ROOT) + os.sep):
        return None
    return target


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _send(self, code: int, body: bytes, ctype: str = "text/plain; charset=utf-8"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def do_GET(self):
        if self.path.split("?", 1)[0] == "/healthz":
            self._send(200, b'{"ok":true}', "application/json; charset=utf-8")
            return
        target = safe_path(self.path)
        if target is None or not target.is_file():
            self._send(404, b"not found")
            return
        ext = target.suffix.lower()
        ctype = (
            "application/json; charset=utf-8" if ext == ".json" else
            "application/gzip" if ext == ".gz" else
            "audio/mp4" if ext == ".m4a" else
            "application/octet-stream"
        )
        self._send(200, target.read_bytes(), ctype)

    def do_HEAD(self):
        self.do_GET()

    def do_PUT(self):
        if not TOKEN or self.headers.get("X-Upload-Token", "").strip() != TOKEN:
            self._send(403, b"forbidden")
            return
        target = safe_path(self.path)
        if target is None:
            self._send(400, b"bad path")
            return
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if length <= 0 or length > MAX_BYTES:
            self._send(413, b"invalid length")
            return
        data = self.rfile.read(length)
        if len(data) != length:
            self._send(400, b"incomplete body")
            return
        target.parent.mkdir(parents=True, exist_ok=True)
        tmp = target.with_name(target.name + ".tmp.%d.%d" % (os.getpid(), time.time_ns()))
        tmp.write_bytes(data)
        tmp.replace(target)
        self._send(200, b'{"accepted":true}', "application/json; charset=utf-8")

    def log_message(self, fmt, *args):
        pass


class ThreadedServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


if __name__ == "__main__":
    (ROOT / "logs/tvboxos-car-2880").mkdir(parents=True, exist_ok=True)
    ThreadedServer((BIND, PORT), Handler).serve_forever()