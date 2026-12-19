"""Small in-memory WebDAV fixture for Minkon backup tests. Use synthetic accounts only.

Start with python3 tools/qa_webdav.py --port 25630, reverse a test emulator's
tcp:29890 to tcp:25630, and configure http://127.0.0.1:29890 in its Debug app.
Pull before the first push, then push three times and pull again. Check the counts
in stdout. Restart with --no-move to exercise the conditional PUT fallback.
Use --reject-put-after 1 to accept the first snapshot, then return 507 on
further writes. A subsequent sync should report a local merge and a failed push.
No account or backup contents are logged or persisted.
"""
import argparse
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlsplit
from xml.sax.saxutils import escape


class Dav(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def finish_request(self, status, body=b"", mime="application/octet-stream"):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)
        keys = self.server.files.keys()
        print(self.command, status, "snapshots", sum(k.endswith((".zip", ".kmh")) for k in keys),
              "temporary", sum(k.endswith(".part") for k in keys), flush=True)

    @property
    def path_key(self):
        return urlsplit(self.path).path.rstrip("/")

    def do_PROPFIND(self):
        if self.path_key not in self.server.directories:
            return self.finish_request(404)
        prefix = self.path_key + "/"
        children = [prefix] + [key for key in self.server.files if key.startswith(prefix)]
        entries = "".join(f"<D:response><D:href>{escape(path)}</D:href>"
                          "<D:status>HTTP/1.1 200 OK</D:status></D:response>" for path in children)
        self.finish_request(207, f'<D:multistatus xmlns:D="DAV:">{entries}</D:multistatus>'.encode(),
                            "application/xml")

    def do_MKCOL(self):
        if self.path_key in self.server.directories:
            return self.finish_request(405)
        self.server.directories.add(self.path_key)
        self.finish_request(201)

    def do_GET(self):
        content = self.server.files.get(self.path_key)
        self.finish_request(404) if content is None else self.finish_request(200, content)

    def do_PUT(self):
        if self.headers.get("If-None-Match") != "*" or self.path_key in self.server.files:
            return self.finish_request(412)
        length = int(self.headers.get("Content-Length", "-1"))
        if not 0 < length <= 16 * 1024 * 1024:
            return self.finish_request(413)
        data = self.rfile.read(length)
        if len(data) != length:
            return self.finish_request(400)
        limit = self.server.reject_put_after
        if limit is not None and self.server.accepted_puts >= limit:
            return self.finish_request(507)
        self.server.files[self.path_key] = data
        self.server.accepted_puts += 1
        self.finish_request(201)

    def do_MOVE(self):
        if self.server.no_move:
            return self.finish_request(405)
        target = urlsplit(self.headers.get("Destination", "")).path
        if not target or self.headers.get("Overwrite") != "F" or target in self.server.files:
            return self.finish_request(412)
        if self.path_key not in self.server.files:
            return self.finish_request(404)
        self.server.files[target] = self.server.files.pop(self.path_key)
        self.finish_request(201)

    def do_DELETE(self):
        self.finish_request(204 if self.server.files.pop(self.path_key, None) is not None else 404)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=25630)
    parser.add_argument("--no-move", action="store_true")
    parser.add_argument("--reject-put-after", type=int, metavar="N",
                        help="return 507 after N successful PUT requests")
    args = parser.parse_args()
    if args.reject_put_after is not None and args.reject_put_after < 0:
        parser.error("--reject-put-after must be non-negative")
    with HTTPServer(("127.0.0.1", args.port), Dav) as server:
        server.files = {}
        server.directories = {""}
        server.no_move = args.no_move
        server.reject_put_after = args.reject_put_after
        server.accepted_puts = 0
        server.serve_forever()
