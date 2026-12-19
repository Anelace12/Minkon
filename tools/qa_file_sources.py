"""Serve a read-only synthetic WebDAV shelf on loopback, or export it for a local emulator.

python3 -B tools/qa_file_sources.py --port 25882 --fail-once
adb -s emulator-5588 reverse tcp:25882 tcp:25882
Add http://127.0.0.1:25882/Shelf/ with fake credentials. Search for "Marker" in
subfolders. The first scan misses B, Retry shows all three archives. Both A and B
contain same-named files with distinct printed IDs. No host files are served.

With --two-accounts the synthetic login "second" / "demo" sees 45-1 in place
of 41-1. Both files have the same URL, length and modification date. Range
requests for that book return 200 to exercise the whole-book cache.
"""
import argparse
import base64
import io
import re
import threading
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import quote, unquote, urlsplit
from xml.sax.saxutils import escape

from qa_komga import png

ROOT_BOOK = "/Shelf/Marker Root.cbz"
SECOND = "Basic " + base64.b64encode(b"second:demo").decode("ascii")


def make_archive(book, pad_to=0):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as cbz:
        for page in range(1, 9):
            cbz.writestr(f"{page:02}.png", png(book, page, False))
    if pad_to:
        with zipfile.ZipFile(data, "a") as cbz:
            cbz.comment = b"." * (pad_to - data.getbuffer().nbytes)
        assert data.getbuffer().nbytes == pad_to
    return data.getvalue()


def shelf():
    return {
        ROOT_BOOK: make_archive("41-1"),
        "/Shelf/A/Marker Vol.cbz": make_archive("42-1"),
        "/Shelf/B/Marker Vol.cbz": make_archive("43-1"),
        "/Shelf/A/Reading notes.txt": b"not a book",
        **{f"/Shelf/Pages/{p:02}.png": png("44-1", p, False) for p in range(1, 5)},
    }


def listing(files, directory):
    folder = directory.rstrip("/") + "/"
    names = {key[len(folder):].split("/")[0] for key in files if key.startswith(folder)}
    if not names:
        return None
    rows = []
    for item in [""] + sorted(names):
        key = folder + item
        is_dir = key not in files
        kind = "<D:collection/>" if is_dir else ""
        href = quote(key.rstrip("/") + ("/" if is_dir else ""))
        rows.append(
            f"<D:response><D:href>{escape(href)}</D:href><D:propstat><D:prop>"
            f"<D:resourcetype>{kind}</D:resourcetype>"
            f"<D:getcontentlength>{len(files.get(key, b''))}</D:getcontentlength>"
            "<D:getlastmodified>Mon, 01 Jun 2026 12:00:00 GMT</D:getlastmodified>"
            "</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
        )
    return ('<D:multistatus xmlns:D="DAV:">' + "".join(rows) + "</D:multistatus>").encode()


class ShelfHandler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    @property
    def key(self):
        return unquote(urlsplit(self.path).path).rstrip("/")

    @property
    def files(self):
        if self.server.alternate and self.headers.get("Authorization") == SECOND:
            return self.server.alternate
        return self.server.files

    def respond(self, status, body=b"", mime="application/octet-stream", content_range=None):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Accept-Ranges", "bytes")
        if content_range:
            self.send_header("Content-Range", content_range)
        self.end_headers()
        print(self.command, status, self.key if status != 404 else "unknown", flush=True)
        if self.command != "HEAD" and body:
            self.wfile.write(body)

    def do_PROPFIND(self):
        if self.key == "/Shelf/B":
            with self.server.lock:
                if self.server.fail_once:
                    self.server.fail_once = False
                    return self.respond(503)
        data = listing(self.files, self.key)
        if data is None or not self.key.startswith("/Shelf"):
            return self.respond(404)
        self.respond(207, data, "application/xml")

    def do_GET(self):
        data = self.files.get(self.key)
        if data is None:
            return self.respond(404)
        mime = "image/png" if self.key.endswith(".png") else "application/octet-stream"
        value = self.headers.get("Range")
        if not value or (self.server.alternate and self.key == ROOT_BOOK):
            return self.respond(200, data, mime)
        match = re.fullmatch(r"bytes=(\d+)-(\d*)", value)
        if not match:
            return self.respond(416)
        start = int(match[1])
        end = min(int(match[2] or len(data)), len(data) - 1)
        if start > end:
            return self.respond(416)
        self.respond(206, data[start:end + 1], mime, f"bytes {start}-{end}/{len(data)}")

    do_HEAD = do_GET


def serve(port, fail_once=False, two_accounts=False):
    server = ThreadingHTTPServer(("127.0.0.1", port), ShelfHandler)
    server.files = shelf()
    server.alternate = {}
    if two_accounts:
        server.files[ROOT_BOOK] = make_archive("41-1", pad_to=110_000)
        server.alternate = {**server.files, ROOT_BOOK: make_archive("45-1", pad_to=110_000)}
    server.fail_once = fail_once
    server.lock = threading.Lock()
    return server


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=25882)
    parser.add_argument("--fail-once", action="store_true")
    parser.add_argument("--two-accounts", action="store_true")
    parser.add_argument("--export-local", type=Path, help="Create a new folder instead of starting HTTP")
    args = parser.parse_args()
    if args.export_local:
        args.export_local.mkdir()
        for key, value in shelf().items():
            path = args.export_local / key.removeprefix("/Shelf/")
            path.parent.mkdir(exist_ok=True)
            path.write_bytes(value)
    else:
        with serve(args.port, args.fail_once, args.two_accounts) as httpd:
            try:
                httpd.serve_forever()
            except KeyboardInterrupt:
                pass
