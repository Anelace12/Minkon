#!/usr/bin/env python3
"""Loopback-only Komga subset for disposable Minkon tests. No real credentials needed.

    python3 tools/qa_komga.py --port 25600
    adb -s SERIAL reverse tcp:25600 tcp:25600
    # In Minkon Debug use HTTP, host 127.0.0.1, port 25600, optional path /komga.
    python3 tools/qa_komga.py --control --page 1-1:8 --delay-ms 500
    python3 tools/qa_komga.py --control --offline 1
    python3 tools/qa_komga.py --control --offline 0 --delay-ms 0
    python3 tools/qa_komga.py --control --delay-page 1-1:6:3000
    python3 tools/qa_komga.py --control --delay-page off
    python3 tools/qa_komga.py --control

Book IDs are SERIES-VOLUME, both one-based. Page 0 clears progress. The last
page marks a book complete. State only lives until Ctrl-C. Start a second port
with --label B for a separate library with identical IDs. Use --series 201 or
--books 201 to exercise pagination. --offline 1 returns HTTP 503. --disconnect 1 drops the socket without headers.
Use --file-mode error, empty, truncated or corrupt to test failed replacement of a download.
Set --file-mode valid and both fault switches to 0 to restore service.
"""

import argparse
import datetime as dt
import functools
import http.client
import http.server
import io
import json
import socket
import struct
import threading
import time
import urllib.parse
import zipfile
import zlib


DIGITS = ("75557", "26227", "71747", "71717", "55711", "74717",
          "74757", "71111", "75757", "75717", "00700")


@functools.lru_cache(maxsize=64)
def png(book, page, thumb):
    """Original grayscale test chart. Top digits show book ID, bottom digits page."""
    scale = 1 if thumb else 4
    width, height = 192 * scale, 256 * scale
    pixels = [bytearray([255]) * width for _ in range(height)]

    def box(x, y, w, h, gray):
        fill = bytes([gray]) * (w * scale)
        for row in pixels[y * scale:(y + h) * scale]:
            row[x * scale:(x + w) * scale] = fill

    def digits(value, y, size, gray):
        left = (192 - (4 * len(value) - 1) * size) // 2
        for i, char in enumerate(value):
            pattern = DIGITS[10 if char == "-" else int(char)]
            for j, bits in enumerate(pattern):
                for k in range(3):
                    if int(bits) & (4 >> k):
                        box(left + size * (4 * i + k), y + j * size, size, size, gray)

    box(0, 0, 192, 60, 0)
    digits(book, 15, min(6, 46 // len(book)), 255)
    if page:
        digits(str(page), 90, 16, 0)
        box(5 + (page * 17) % 164, 192, 18, 10, 0)
    else:
        for n in range(6):
            box(20 + n * 12, 80 + n * 12, 152 - n * 24, 130 - n * 24, n * 51)
    for n in range(16):
        box(n * 12, 224, 12, 32, n * 17)

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    raw = b"".join(b"\x00" + row for row in pixels)
    header = struct.pack(">IIBBBBB", width, height, 8, 0, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 1)) + chunk(b"IEND", b"")


def archive(book):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as cbz:
        for page in range(1, args.pages + 1):
            cbz.writestr(f"{page:03}.png", png(book, page, False))
    return out.getvalue()


def mark(book, page, completed=False):
    if book not in books:
        raise ValueError("unknown book ID")
    if not 0 <= page <= args.pages:
        raise ValueError("page out of range")
    if page == 0 and not completed:
        progress.pop(book, None)
    else:
        now = dt.datetime.now(dt.timezone.utc).isoformat(timespec="microseconds")
        progress[book] = dict(page=args.pages if completed else page,
                              completed=completed or page == args.pages, readDate=now)


def configure(update):
    if "delay_page" in update:
        item = update["delay_page"]
        if item == "off":
            state["delay_page"] = None
        else:
            book, page, milliseconds = item.split(":")
            if book not in books or not 1 <= int(page) <= args.pages or not 0 <= int(milliseconds) <= 120000:
                raise ValueError("invalid delay target")
            state["delay_page"] = (book, int(page), int(milliseconds))
    if "page" in update:
        book, page = update["page"].split(":")
        mark(book, int(page))
    if "file_mode" in update:
        if update["file_mode"] not in ("valid", "error", "empty", "corrupt", "truncated"):
            raise ValueError
        state["file_mode"] = update["file_mode"]
    for option in ("delay_ms", "offline", "disconnect"):
        if option in update:
            state[option] = max(0, min(120000, int(update[option])))
    return dict(**state, progress=progress.copy())


def status(book):
    if book not in progress:
        return "UNREAD"
    return "READ" if progress[book]["completed"] else "IN_PROGRESS"


def title(series):
    if args.long_titles:
        names = ("北港列车与消失的第七站 · 第一部", "北港列车与消失的第七站 · 第二部",
                 "北港列车与消失的第七站 · 番外集", "雨夜食堂", "光线事务所", "雾之城")
        index = int(series) - 1
        return names[index] if index < len(names) else f"绘本档案 · 第{int(series):03}辑"
    return f"{args.label}-SERIES-{int(series):03}"


def book_data(book):
    series, volume = book.split("-")
    name = f"{args.label}-VOL-{int(series):03}-{volume}"
    if args.long_titles:
        subtitles = ("回到灯塔的路", "沉没的月台", "向海而行的最后一班车")
        name = f"第{int(volume):02}卷 · {subtitles[int(volume) % len(subtitles)]}"
    return dict(id=book, name=name + ".cbz", number=int(volume), libraryId="1",
                seriesId=series, seriesTitle=title(series), readProgress=progress.get(book),
                metadata=dict(title=name, number=volume),
                media=dict(mediaType="application/zip", pagesCount=args.pages, status="READY"))


def series_data(series):
    counts = [status(b) for b in volumes[series]]
    return dict(id=series, name=title(series), libraryId="1", booksCount=len(counts),
                booksReadCount=counts.count("READ"), booksUnreadCount=counts.count("UNREAD"),
                booksInProgressCount=counts.count("IN_PROGRESS"),
                metadata=dict(title=title(series), titleSort=title(series), status="ONGOING"))


def paginate(ids, query, convert):
    page = max(0, int(query.get("page", 0)))
    size = max(1, int(query.get("size", 60)))
    if query.get("unpaged") == "true":
        page, size = 0, max(1, len(ids))
    start = page * size
    return dict(content=[convert(i) for i in ids[start:start + size]], number=page, size=size,
                totalElements=len(ids), totalPages=(len(ids) + size - 1) // size)


def listing(path, query):
    sort = query.get("sort", "")
    selected = query.get("read_status")
    if path[0] == "series" and len(path) <= 2:
        if len(path) == 2 and path[1] != "updated":
            return series_data(path[1])
        search = query.get("search", "").casefold()
        ids = [s for s in volumes if search in title(s).casefold() and
               (not selected or any(status(b) == selected for b in volumes[s]))]
        if query.get("library_id", "1") != "1":
            ids.clear()
        if sort.endswith(",desc"):
            ids.reverse()
        return paginate(ids, query, series_data)
    if path == ["books", "ondeck"]:
        ids = [b for group in volumes.values() for a, b in zip(group, group[1:])
               if status(a) == "READ" and status(b) == "UNREAD"]
    else:
        ids = volumes[path[1]] if path[0] == "series" else books
    ids = [b for b in ids if not selected or status(b) == selected]
    if sort.startswith("readProgress.readDate"):
        ids.sort(key=lambda b: progress.get(b, {}).get("readDate", ""))
    if sort.endswith(",desc"):
        ids.reverse()
    return paginate(ids, query, book_data)


class Handler(http.server.BaseHTTPRequestHandler):
    def log_request(self, code="-", size="-"):
        print(self.command, self.path.partition("?")[0], code, flush=True)

    def send(self, payload, mime="application/json", code=200):
        if not isinstance(payload, bytes):
            payload = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(payload)

    def handle_api(self):
        try:
            self.dispatch()
        except (BrokenPipeError, ConnectionResetError):
            pass  # A cancelled prefetch closes its HTTP request.
        except (KeyError, IndexError):
            self.send({}, code=404)
        except (ValueError, TypeError, AttributeError):
            self.send({"error": "invalid fixture request"}, code=400)

    do_GET = do_PATCH = do_DELETE = do_POST = handle_api

    def dispatch(self):
        url = urllib.parse.urlsplit(self.path)
        query = dict(urllib.parse.parse_qsl(url.query))
        size = int(self.headers.get("Content-Length", 0))
        if not 0 <= size <= 8192:
            raise ValueError
        body = json.loads(self.rfile.read(size)) if size else {}
        if url.path == "/_qa" and self.command == "POST":
            with lock:
                return self.send(configure(body))
        with lock:
            delay = state["delay_ms"]
            offline = state["offline"]
            mode = state["file_mode"]
            disconnect = state["disconnect"]
            delay_page = state.get("delay_page")
        if disconnect:
            self.log_request("DROP")
            self.close_connection = True
            self.connection.shutdown(socket.SHUT_RDWR)
            return
        if offline:
            return self.send({}, code=503)
        time.sleep(delay / 1000)
        path = url.path.removeprefix("/komga").strip("/").split("/")
        if path[:2] != ["api", "v1"]:
            return self.send({}, code=404)
        path = path[2:]
        if self.command != "GET":
            kind, key, action = path
            if action != "read-progress":
                return self.send({}, code=404)
            with lock:
                if kind == "books" and self.command == "PATCH":
                    mark(key, int(body["page"]), body.get("completed", False))
                elif kind == "books" and self.command == "DELETE":
                    mark(key, 0)
                elif kind == "series" and self.command in ("POST", "DELETE"):
                    for book in volumes[key]:
                        mark(book, args.pages if self.command == "POST" else 0)
                else:
                    return self.send({}, code=405)
            return self.send(b"", code=204)

        if path == ["login"]:
            return self.send({"id": "qa"})
        if path == ["libraries"]:
            return self.send([dict(id="1", name=f"{args.label}-Library")])
        if path[0] in ("tags", "genres", "authors"):
            return self.send([])
        if path[0] in ("collections", "readlists"):
            return self.send(paginate([], query, str))
        if path[0] == "series" and path[-1] == "thumbnail":
            return self.send(png(volumes[path[1]][0], 0, True), "image/png")
        if path[0] == "series" or path in (["books"], ["books", "ondeck"]):
            with lock:
                result = listing(path, query)
            return self.send(result)
        if path[0] != "books" or path[1] not in books:
            return self.send({}, code=404)
        book = path[1]
        tail = path[2:]
        if not tail or tail in (["next"], ["previous"]):
            group = volumes[book.split("-")[0]]
            index = group.index(book) + (0 if not tail else (1 if tail == ["next"] else -1))
            if 0 <= index < len(group):
                with lock:
                    result = book_data(group[index])
                return self.send(result)
        elif tail == ["file"]:
            if mode == "error":
                return self.send(b"<html>Login required</html>", "text/html")
            if mode in ("empty", "corrupt"):
                buffer = io.BytesIO()
                with zipfile.ZipFile(buffer, "w") as out:
                    out.writestr("notes.txt", "No pages")
                    if mode == "corrupt":
                        for page in range(1, args.pages + 1):
                            out.writestr(f"{page:03}.png", png(book, page, False) if page != 2 else b"bad")
                return self.send(buffer.getvalue(), "application/zip")
            payload = archive(book)
            return self.send(payload[:len(payload)//2] if mode == "truncated" else payload,
                             "application/vnd.comicbook+zip")
        elif tail == ["thumbnail"]:
            return self.send(png(book, 0, True), "image/png")
        elif tail == ["pages"]:
            return self.send([dict(number=p, fileName=f"{p:03}.png", mediaType="image/png",
                                   width=768, height=1024) for p in range(1, args.pages + 1)])
        elif tail[0] == "pages" and 1 <= int(tail[1]) <= args.pages:
            if delay_page and delay_page[:2] == (book, int(tail[1])) and tail[-1] != "thumbnail":
                time.sleep(delay_page[2] / 1000)
            return self.send(png(book, int(tail[1]), tail[-1] == "thumbnail"), "image/png")
        return self.send({}, code=404)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--port", type=int, default=25600)
    parser.add_argument("--label", default="A")
    parser.add_argument("--long-titles", action="store_true", help="Chinese series with identical prefixes and numbered volumes")
    parser.add_argument("--series", type=int, default=2)
    parser.add_argument("--books", type=int, default=3, help="volumes per series")
    parser.add_argument("--pages", type=int, default=24)
    parser.add_argument("--control", action="store_true", help="change running fixture and report current state")
    parser.add_argument("--page", metavar="SERIES-VOLUME:PAGE")
    parser.add_argument("--delay-ms", type=int)
    parser.add_argument("--delay-page", metavar="SERIES-VOLUME:PAGE:MS|off",
                        help="delay only the selected full page to test partial spreads")
    parser.add_argument("--offline", type=int, choices=(0, 1))
    parser.add_argument("--disconnect", type=int, choices=(0, 1))
    parser.add_argument("--file-mode", choices=("valid", "error", "empty", "corrupt", "truncated"))
    args = parser.parse_args()
    settings = ("page", "delay_ms", "delay_page", "offline", "disconnect", "file_mode")
    update = {k: v for k, v in vars(args).items() if k in settings and v is not None}
    if args.control:
        client = http.client.HTTPConnection("127.0.0.1", args.port, timeout=5)
        client.request("POST", "/_qa", json.dumps(update))
        response = client.getresponse()
        print(response.read().decode())
        raise SystemExit(0 if response.status == 200 else 1)
    if not (1 <= args.series <= 999 and 1 <= args.books <= 999 and 2 <= args.pages <= 999):
        parser.error("series and books must be 1..999, pages 2..999")
    volumes = {str(s): [f"{s}-{v}" for v in range(1, args.books + 1)] for s in range(1, args.series + 1)}
    books = dict.fromkeys(b for group in volumes.values() for b in group)
    lock = threading.Lock()
    progress = {}
    state = dict(delay_ms=0, offline=0, disconnect=0, file_mode="valid")
    if args.books >= 2:
        mark("1-2", args.pages)
    if args.series >= 2:
        mark("2-1", 1)
    mark("1-1", min(3, args.pages - 1))
    configure(update)
    with http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler) as server:
        print(f"Serving synthetic library at http://127.0.0.1:{args.port}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
