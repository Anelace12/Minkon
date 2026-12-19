#!/usr/bin/env python3
"""Loopback-only Komga subset for disposable Minkon tests. No real credentials needed.

    python3 tools/qa_komga.py --port 25600
    python3 tools/qa_komga.py --book-pages 1-3:2100 --page 1-3:1234
    python3 tools/qa_komga.py --pages 64 --scan 1-1:wide --scan 2-1:single --scan 2-2:mixed
    python3 tools/qa_komga.py --pages 64 --scan 1-1:single --scan 1-2:single:4096
    python3 tools/qa_komga.py --series 4 --pages 4 --scan 3-1:wide:3328:png --scan 4-1:wide:3328:trns
    adb -s SERIAL reverse tcp:25600 tcp:25600
    # In Minkon Debug use HTTP, host 127.0.0.1, port 25600, optional path /komga.
    python3 tools/qa_komga.py --control --page 1-1:8 --delay-ms 500
    python3 tools/qa_komga.py --control --offline 1
    python3 tools/qa_komga.py --control --offline 0 --delay-ms 0
    python3 tools/qa_komga.py --control --delay-page 1-1:6:3000
    python3 tools/qa_komga.py --control --delay-page 1-1:8,9:14000
    python3 tools/qa_komga.py --control --delay-page off
    python3 tools/qa_komga.py --control --page-list 1-1:duplicate
    python3 tools/qa_komga.py --control --page-list off
    python3 tools/qa_komga.py --control --edition 1-1:2
    python3 tools/qa_komga.py --control --mark-fault books/1-2:503
    python3 tools/qa_komga.py --control --mark-fault series/1:lost
    python3 tools/qa_komga.py --control --mark-fault off
    python3 tools/qa_komga.py --series 4 --books 3 --lists
    python3 tools/qa_komga.py --control --list-fault readlists:lost
    python3 tools/qa_komga.py --control --list-fault collections/1:missing
    python3 tools/qa_komga.py --control --fail-get series/2
    python3 tools/qa_komga.py --control --fail-get books/2-1/pages
    python3 tools/qa_komga.py --control --fail-get books/2-1/pages/8
    python3 tools/qa_komga.py --control --fail-get readlists/1/books
    python3 tools/qa_komga.py --control --fail-get off
    python3 tools/qa_komga.py --control

Book IDs are SERIES-VOLUME, both one-based. Page 0 clears progress. The last
page marks a book complete. State only lives until Ctrl-C. Start a second port
with --label B for a separate library with identical IDs. Use --series 201 or
--books 201 to exercise pagination. --offline 1 returns HTTP 503. --disconnect 1 drops the socket without headers.
Use --file-mode error, empty, truncated or corrupt to test failed replacement of a download.
--page-list alters only the selected book's page metadata. "duplicate" repeats
the previous page at the end, "short" skips the last page, "swap" reverses the
last two entries. The actual images, progress and media.pagesCount stay intact.
--scan prepares selected books before serving. JPEG (default) requires cjpeg or
ImageMagick 7. Use png for opaque grayscale or trns for indexed PNG with a
transparent paper background. The right half has a black square below the title. Mixed
books alternate single and wide pages, starting with a single page. Use fresh
book IDs for cold tests. Changing --edition at runtime encodes new pages on demand.
--mark-fault targets one read-progress endpoint. 503 rejects the write, lost applies
it then closes the connection without a response (logged as APPLIED_DROP). The
fault persists until replaced or switched off. GET and /_qa remain available.
Use --tagged at startup for label-specific tags such as A-ODD and A-EVEN.
--lists enables in-memory collections and reading lists, each starting with ID 1.
Detail GETs return strong ETags. PATCH replaces all members in the supplied order.
--list-fault affects one successful POST (kind) or PATCH (kind/id). "lost" closes
the socket after applying the write. "missing" omits the members from that reply.
--fail-get returns 503 for one GET path, leaving other lists and progress intact.
Restore with --file-mode valid --page-list off --mark-fault off --list-fault off --fail-get off --offline 0 --disconnect 0.
"""

import argparse
import contextlib
import datetime as dt
import functools
import hashlib
import http.client
import http.server
import io
import json
from pathlib import Path
import re
import shutil
import socket
import struct
import subprocess
import tempfile
import threading
import time
from typing import NamedTuple
import urllib.parse
import zipfile
import zlib


DIGITS = ("75557", "26227", "71747", "71717", "55711", "74717",
          "74757", "71111", "75757", "75717", "00700")
LOG_LOCK = threading.Lock()
SCAN_LOCK = threading.Lock()
LIST_FIELDS = {"collections": "seriesIds", "readlists": "bookIds"}
scans = {}
scan_files = {}


class Scan(NamedTuple):
    layout: str
    scale: int = 13
    encoding: str = "jpeg"


def chart(book, page, scale, edition, scan=False):
    """Original grayscale test chart. Top digits show book ID, bottom digits page."""
    width, height = 192 * scale, 256 * scale
    pixels = [bytearray([255]) * width for _ in range(height)]
    if scan:
        # Deterministic paper grain exercises JPEG decoding without obscuring the markers.
        texture = hashlib.shake_256(f"{book}/{page}".encode())
        grain = texture.digest(width * 128).translate(bytes(226 + i % 30 for i in range(256)))
        for y in range(60 * scale, 224 * scale):
            x = y % 128 * width
            pixels[y][:] = grain[x:x + width]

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
        if edition:
            digits(str(edition), 65, 4, 0)
        digits(str(page), 90, 12 if page >= 1000 else 16, 0)
        box(5 + (page * 17) % 164, 192, 18, 10, 0)
    else:
        for n in range(6):
            box(20 + n * 12, 80 + n * 12, 152 - n * 24, 130 - n * 24, n * 51)
    for n in range(16):
        box(n * 12, 224, 12, 32, n * 17)
    return pixels


@functools.lru_cache(maxsize=64)
def png(book, page, thumb, edition=0):
    return encode_png(chart(book, page, 1 if thumb else 4, edition))


def encode_png(pixels, transparent=False):
    width, height = len(pixels[0]), len(pixels)

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    palette = b""
    if transparent:
        # Index 1 is unused by the chart. Keep white digits and the grayscale ramp opaque.
        colors = b"".join(bytes([255 if value == 1 else value]) * 3 for value in range(256))
        palette = chunk(b"PLTE", colors) + chunk(b"tRNS", b"\xff\x00") + chunk(b"bKGD", b"\xff")
        scale = height // 256
        for row in pixels[60 * scale:224 * scale]:
            row[:] = row.replace(b"\xff", b"\x01")
    header = struct.pack(">IIBBBBB", width, height, 8, 3 if transparent else 0, 0, 0, 0)
    raw = b"".join(b"\x00" + row for row in pixels)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + palette +
            chunk(b"IDAT", zlib.compress(raw, 1)) + chunk(b"IEND", b""))


def scan_layouts(specs):
    layouts = {}
    for spec in specs:
        book, _, options = spec.partition(":")
        layout, sep, height = options.partition(":")
        height, explicit, encoding = height.partition(":")
        if book not in books or book in layouts or layout not in ("single", "wide", "mixed"):
            raise ValueError("expected one --scan SERIES-VOLUME:single|wide|mixed per selected book")
        if sep and height not in ("3328", "4096", "4608"):
            raise ValueError("expected scan height 3328, 4096 or 4608")
        if explicit and encoding not in ("jpeg", "png", "trns"):
            raise ValueError("expected scan encoding jpeg, png or trns")
        layouts[book] = Scan(layout, int(height) // 256 if sep else 13, encoding or "jpeg")
    return layouts


def page_count(book):
    return books[book] or args.pages


def page_limits(options):
    limits = {}
    for spec in options:
        book, count = spec.split(":")
        if book not in books or book in limits or not 2 <= int(count) <= 9999:
            raise ValueError("expected one --book-pages SERIES-VOLUME:2..9999 per selected book")
        limits[book] = int(count)
    return limits


def wide_page(scan, page):
    return scan.layout == "wide" or (scan.layout == "mixed" and page % 2 == 0)


def page_info(book, page):
    scan = scans.get(book)
    digits = max(3, len(str(page_count(book))))
    if not scan:
        return dict(number=page, fileName=f"{page:0{digits}}.png", mediaType="image/png", width=768, height=1024)
    wide = wide_page(scan, page)
    ext, mime = ("jpg", "image/jpeg") if scan.encoding == "jpeg" else ("png", "image/png")
    return dict(number=page, fileName=f"{page:0{digits}}.{ext}", mediaType=mime,
                width=(384 if wide else 192) * scan.scale, height=256 * scan.scale)


def scan_rows(book, page, edition):
    scan = scans[book]
    scale = scan.scale
    rows = chart(book, page, scale, edition, scan=scan.encoding != "trns")
    if wide_page(scan, page):
        for row in rows:
            row.extend(bytes(row))
        left = (192 + 10) * scale
        for row in rows[65 * scale:75 * scale]:
            row[left:left + 10 * scale] = bytes(10 * scale)
    return rows


def scan_jpeg(book, page, edition):
    rows = scan_rows(book, page, edition)
    header = f"P5\n{len(rows[0])} {len(rows)}\n255\n".encode()
    cmd = (["cjpeg", "-quality", "85"] if shutil.which("cjpeg") else
           ["magick", "pgm:-", "-quality", "85", "jpg:-"])
    return subprocess.check_output(cmd, input=header + b"".join(rows))


def encode_scan(book, page, edition):
    encoding = scans[book].encoding
    if encoding == "jpeg":
        return scan_jpeg(book, page, edition)
    return encode_png(scan_rows(book, page, edition), transparent=encoding == "trns")


def prepare_scans(directory):
    for book in scans:
        edition = edition_for(book)
        for page in range(1, page_count(book) + 1):
            path = Path(directory) / f"{book}-{page_info(book, page)['fileName']}"
            path.write_bytes(encode_scan(book, page, edition))
            scan_files[book, page] = edition, path


def full_page(book, page, edition):
    if book not in scans:
        return png(book, page, False, edition)
    prepared = scan_files.get((book, page))
    if not prepared:
        return encode_scan(book, page, edition)
    original, path = prepared
    if edition != original:
        # Concurrent page and CBZ requests must share one complete replacement image.
        path = path.with_name(f"v{edition}-{path.name}")
        with SCAN_LOCK:
            if not path.exists():
                path.write_bytes(encode_scan(book, page, edition))
    return path.read_bytes()


def archive(book, edition=0, corrupt=False):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as cbz:
        if corrupt:
            cbz.writestr("notes.txt", "No pages")
        for page in range(1, page_count(book) + 1):
            image = b"bad" if corrupt and page == 2 else full_page(book, page, edition)
            cbz.writestr(page_info(book, page)["fileName"], image)
    return out.getvalue()


def mark(book, page, completed=False):
    if book not in books:
        raise ValueError("unknown book ID")
    if not 0 <= page <= page_count(book):
        raise ValueError("page out of range")
    if page == 0 and not completed:
        progress.pop(book, None)
    else:
        now = dt.datetime.now(dt.timezone.utc).isoformat(timespec="microseconds")
        progress[book] = dict(page=page_count(book) if completed else page,
                              completed=completed or page == page_count(book), readDate=now)


def configure(update):
    pending = {}
    if "fail_get" in update:
        path = update["fail_get"]
        parts = path.split("/")
        page = re.fullmatch(r"books/([^/]+)/pages(?:/([1-9][0-9]*))?", path)
        page_path = page and page[1] in books and (page[2] is None or int(page[2]) <= page_count(page[1]))
        if path != "off" and not (
            (len(parts) == 2 and parts[0] == "series" and parts[1] in volumes) or
            page_path or
            (args.lists and lists.valid_path(parts))
        ):
            raise ValueError("invalid GET target")
        pending["fail_get"] = path
    if "list_fault" in update:
        fault = update["list_fault"]
        if fault != "off":
            target, mode = fault.split(":")
            if not args.lists or mode not in ("lost", "missing") or not lists.valid_path(target.split("/"), write=True):
                raise ValueError("invalid list fault target")
        pending["list_fault"] = fault
    if "mark_fault" in update:
        fault = update["mark_fault"]
        if fault != "off":
            target, mode = fault.split(":")
            kind, key = target.split("/")
            if mode not in ("503", "lost") or not (
                (kind == "books" and key in books) or (kind == "series" and key in volumes)
            ):
                raise ValueError("invalid mark fault target")
        pending["mark_fault"] = fault
    if "edition" in update:
        item = update["edition"]
        if item == "off":
            pending["edition"] = None
        else:
            book, version = item.split(":")
            if book not in books or len(version) != 1 or version not in "123456789":
                raise ValueError("invalid edition")
            pending["edition"] = (book, int(version))
    if "page_list" in update:
        item = update["page_list"]
        if item == "off":
            pending["page_list"] = None
        else:
            book, mode = item.split(":")
            if book not in books or mode not in ("duplicate", "short", "swap"):
                raise ValueError("invalid page list target")
            pending["page_list"] = (book, mode)
    if "delay_page" in update:
        item = update["delay_page"]
        if item == "off":
            pending["delay_page"] = None
        else:
            book, raw_pages, milliseconds = item.split(":")
            pages = [int(page) for page in raw_pages.split(",")]
            if (book not in books or any(not 1 <= page <= page_count(book) for page in pages)
                    or not 0 <= int(milliseconds) <= 120000):
                raise ValueError("invalid delay target")
            # Preserve the original single-target control response.
            pending["delay_page"] = (book, pages[0] if len(pages) == 1 else pages, int(milliseconds))
    if "file_mode" in update:
        if update["file_mode"] not in ("valid", "error", "empty", "corrupt", "truncated"):
            raise ValueError
        pending["file_mode"] = update["file_mode"]
    for option in ("delay_ms", "offline", "disconnect"):
        if option in update:
            pending[option] = max(0, min(120000, int(update[option])))
    if "page" in update:
        book, page = update["page"].split(":")
        mark(book, int(page))
    state.update(pending)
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


def edition_for(book):
    selected = state.get("edition")
    return selected[1] if selected and selected[0] == book else 0


def book_data(book):
    series, volume = book.split("-")
    name = f"{args.label}-VOL-{int(series):03}-{volume}"
    if args.long_titles:
        subtitles = ("回到灯塔的路", "沉没的月台", "向海而行的最后一班车")
        name = f"第{int(volume):02}卷 · {subtitles[int(volume) % len(subtitles)]}"
    edition = edition_for(book)
    # Synthetic identity changes only with content, never with read progress.
    identity = f"{book}/{page_count(book)}/{edition}".encode()
    if book in scans:
        scan = scans[book]
        identity += f"/scan-v1/{scan.layout}".encode()
        if scan.scale != 13:  # Keep the original charts' identities stable.
            identity += f"/{scan.scale}".encode()
        if scan.encoding != "jpeg":
            identity += f"/{scan.encoding}".encode()
    extra = {"fileHash": hashlib.sha256(identity).hexdigest()} if edition or book in scans else {}
    return dict(**extra, id=book, name=name + ".cbz", number=int(volume), libraryId="1",
                seriesId=series, seriesTitle=title(series), readProgress=progress.get(book),
                metadata=dict(title=name, number=volume),
                media=dict(mediaType="application/zip", pagesCount=page_count(book), status="READY"))


def series_tag(series):
    return f"{args.label}-{'ODD' if int(series) % 2 else 'EVEN'}"


def series_data(series):
    counts = [status(b) for b in volumes[series]]
    metadata = dict(title=title(series), titleSort=title(series), status="ONGOING")
    if args.tagged:
        metadata["tags"] = [series_tag(series)]
    return dict(id=series, name=title(series), libraryId="1", booksCount=len(counts),
                booksReadCount=counts.count("READ"), booksUnreadCount=counts.count("UNREAD"),
                booksInProgressCount=counts.count("IN_PROGRESS"),
                metadata=metadata)


def paginate(ids, query, convert):
    page = max(0, int(query.get("page", 0)))
    size = max(1, int(query.get("size", 60)))
    if query.get("unpaged") == "true":
        page, size = 0, max(1, len(ids))
    start = page * size
    return dict(content=[convert(i) for i in ids[start:start + size]], number=page, size=size,
                totalElements=len(ids), totalPages=(len(ids) + size - 1) // size)


class FixtureLists:
    """One store per synthetic library. Access under the fixture lock, including If-Match."""

    def __init__(self, label, series):
        # Deliberately differ from library order so sorting bugs are visible.
        ids = list(reversed(list(series)[:3]))
        self.rows = {
            "collections": {"1": dict(id="1", name=f"{label}-Collection", ordered=True, seriesIds=ids)},
            "readlists": {"1": dict(id="1", name=f"{label}-Reading", ordered=True,
                                    bookIds=[series[s][0] for s in ids])},
        }
        self.next_id = {kind: 2 for kind in self.rows}

    def valid_path(self, path, write=False):
        kind = path[0]
        if kind not in self.rows:
            return False
        if len(path) == 1 or (not write and path[1:] == ["index"]):
            return True
        return path[1] in self.rows[kind] and (
            len(path) == 2 or (not write and kind == "readlists" and path[2:] == ["books"])
        )

    @staticmethod
    def etag(item):
        return '"' + hashlib.sha256(json.dumps(item).encode()).hexdigest() + '"'

    def handle(self, method, path, query, body, match):
        kind = path[0]
        rows = self.rows[kind]
        field = LIST_FIELDS[kind]
        if not self.valid_path(path):
            raise KeyError(path)
        if method == "GET" and (len(path) == 1 or path[1:] == ["index"]):
            return 200, paginate(list(rows.values()), query, lambda item: item), None
        if method == "GET" and len(path) == 3:
            return 200, paginate(rows[path[1]][field], query, book_data), None
        creating = method == "POST"
        if len(path) > 2 or path[1:] == ["index"] or creating != (len(path) == 1):
            return 405, {}, None
        key = str(self.next_id[kind]) if creating else path[1]
        previous = {} if creating else rows[key]
        if match is not None:
            tags = [tag.strip() for tag in match.split(",")]
            if creating or (tags != ["*"] and self.etag(previous) not in tags):
                return 412, {}, None
        if method == "GET":
            return 200, previous, self.etag(previous)
        if method == "DELETE":
            del rows[key]
            return 204, b"", None

        allowed = {"name", "ordered", field}
        if kind == "readlists":
            allowed.add("summary")
        if not isinstance(body, dict) or set(body) - allowed:
            raise ValueError
        name = body.get("name", previous.get("name"))
        ordered = body.get("ordered", previous.get("ordered", kind == "readlists"))
        members = body.get(field)
        library = books if kind == "readlists" else volumes
        if (not isinstance(name, str) or not name.strip() or not isinstance(ordered, bool) or
                not isinstance(body.get("summary", ""), str) or
                not isinstance(members, list) or not members or
                any(not isinstance(member, str) or member not in library for member in members) or
                len(set(members)) != len(members)):
            raise ValueError
        # Replace rather than mutate: an earlier response may still be serializing.
        item = dict(previous, id=key, name=name, ordered=ordered)
        item.update(body)
        rows[key] = item
        if creating:
            self.next_id[kind] += 1
        code = 201 if creating else 200
        target, _, mode = state.get("list_fault", "off").partition(":")
        if target == "/".join(path):
            state["list_fault"] = "off"
            if mode == "lost":
                return "APPLIED_DROP", None, None
            return code, {k: v for k, v in item.items() if k != field}, None
        return code, item, self.etag(item)


def listing(path, query):
    sort = query.get("sort", "")
    selected = query.get("read_status")
    if path[0] == "series" and len(path) <= 2:
        if len(path) == 2 and path[1] != "updated":
            return series_data(path[1])
        search = query.get("search", "").casefold()
        ids = [s for s in volumes if search in title(s).casefold() and
               (not args.tagged or "tag" not in query or series_tag(s) == query["tag"]) and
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


def unique_fields(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("duplicate JSON field")
    return result


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        # BaseHTTPRequestHandler may otherwise log a raw request line on malformed input.
        pass

    def log_request(self, code="-", size="-"):
        try:
            path = urllib.parse.urlsplit(getattr(self, "path", "")).path
        except ValueError:
            path = "-"
        with LOG_LOCK:
            print(f"{getattr(self, 'command', '-')} {path} {code}", flush=True)

    def send(self, payload, mime="application/json", code=200, etag=None):
        if not isinstance(payload, bytes):
            payload = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        if etag is not None:
            self.send_header("ETag", etag)
        self.end_headers()
        self.wfile.write(payload)

    def drop(self, reason):
        self.log_request(reason)
        self.close_connection = True
        self.connection.shutdown(socket.SHUT_RDWR)

    def handle_api(self):
        try:
            self.dispatch()
        except (BrokenPipeError, ConnectionResetError):
            pass  # A cancelled prefetch closes its HTTP request.
        except (KeyError, IndexError):
            self.send({}, code=404)
        except (ValueError, TypeError, AttributeError, RecursionError):
            self.send({"error": "invalid fixture request"}, code=400)

    do_GET = do_PATCH = do_DELETE = do_POST = handle_api

    def dispatch(self):
        url = urllib.parse.urlsplit(self.path)
        query = dict(urllib.parse.parse_qsl(url.query))
        path = url.path.removeprefix("/komga").strip("/").split("/")
        list_route = path[:2] == ["api", "v1"] and len(path) > 2 and path[2] in LIST_FIELDS
        # A full replacement may contain up to 999 x 999 synthetic book IDs.
        large_list = args.lists and list_route and self.command in ("POST", "PATCH")
        size = int(self.headers.get("Content-Length", 0))
        if (not 0 <= size <= (16 * 1024 * 1024 if large_list else 8192) or
                len(self.headers.get_all("Content-Length", [])) > 1 or "Transfer-Encoding" in self.headers):
            raise ValueError
        raw = self.rfile.read(size)
        if len(raw) != size:
            raise ValueError
        body = json.loads(raw, object_pairs_hook=unique_fields) if size else {}
        if url.path == "/_qa" and self.command == "POST":
            with lock:
                result = configure(body)
            return self.send(result)
        with lock:
            delay = state["delay_ms"]
            offline = state["offline"]
            mode = state["file_mode"]
            disconnect = state["disconnect"]
            delay_page = state.get("delay_page")
            page_list = state.get("page_list")
            mark_fault = state["mark_fault"]
            fail_get = state.get("fail_get", "off")
        if disconnect:
            return self.drop("DROP")
        if offline:
            return self.send({}, code=503)
        time.sleep(delay / 1000)
        if path[:2] != ["api", "v1"]:
            return self.send({}, code=404)
        path = path[2:]
        if list_route:
            if not args.lists:
                if self.command == "GET" and path[1:] in ([], ["index"]):
                    return self.send(paginate([], query, str))
                return self.send({}, code=404)
            if any(value != "1" for key, value in urllib.parse.parse_qsl(url.query, keep_blank_values=True)
                   if key in ("library_id", "libraryId")):
                raise ValueError
            if self.command == "GET" and "/".join(path) == fail_get:
                return self.send({}, code=503)
            if len(self.headers.get_all("If-Match", [])) > 1 or (self.command == "DELETE" and size):
                raise ValueError
            with lock:
                code, result, etag = lists.handle(self.command, path, query, body, self.headers.get("If-Match"))
            if code == "APPLIED_DROP":
                return self.drop(code)
            return self.send(result, code=code, etag=etag)
        if self.command != "GET":
            kind, key, action = path
            if action != "read-progress":
                return self.send({}, code=404)
            if not ((kind == "books" and self.command in ("PATCH", "DELETE")) or
                    (kind == "series" and self.command in ("POST", "DELETE"))):
                return self.send({}, code=405)
            if mark_fault == f"{kind}/{key}:503":
                return self.send({}, code=503)
            with lock:
                if kind == "books" and self.command == "PATCH":
                    mark(key, int(body["page"]), body.get("completed", False))
                elif kind == "books" and self.command == "DELETE":
                    mark(key, 0)
                else:
                    for book in volumes[key]:
                        mark(book, page_count(book) if self.command == "POST" else 0)
            if mark_fault == f"{kind}/{key}:lost":
                return self.drop("APPLIED_DROP")
            return self.send(b"", code=204)

        if path == ["login"]:
            return self.send({"id": "qa"})
        if fail_get != "off" and "/".join(path) == fail_get:
            return self.send({}, code=503)
        if path == ["libraries"]:
            return self.send([dict(id="1", name=f"{args.label}-Library")])
        if args.tagged and path == ["tags", "series"] and query.get("library_id", "1") == "1":
            return self.send(sorted({series_tag(s) for s in volumes}))
        if path[0] in ("tags", "genres", "authors"):
            return self.send([])
        if path[0] == "series" and path[-1] == "thumbnail":
            return self.send(png(volumes[path[1]][0], 0, True), "image/png")
        if path[0] == "series" or path in (["books"], ["books", "ondeck"]):
            with lock:
                result = listing(path, query)
            return self.send(result)
        if path[0] != "books" or path[1] not in books:
            return self.send({}, code=404)
        book = path[1]
        edition = edition_for(book)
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
            if mode == "empty":
                buffer = io.BytesIO()
                with zipfile.ZipFile(buffer, "w") as out:
                    out.writestr("notes.txt", "No pages")
                return self.send(buffer.getvalue(), "application/zip")
            if mode == "corrupt":
                return self.send(archive(book, edition, corrupt=True), "application/zip")
            payload = archive(book, edition)
            return self.send(payload[:len(payload)//2] if mode == "truncated" else payload,
                             "application/vnd.comicbook+zip")
        elif tail == ["thumbnail"]:
            return self.send(png(book, 0, True), "image/png")
        elif tail == ["pages"]:
            numbers = list(range(1, page_count(book) + 1))
            if page_list and page_list[0] == book:
                if page_list[1] == "duplicate":
                    numbers[-1] = numbers[-2]
                elif page_list[1] == "short":
                    numbers.pop()
                elif page_list[1] == "swap":
                    numbers[-2], numbers[-1] = numbers[-1], numbers[-2]
            return self.send([page_info(book, p) for p in numbers])
        elif tail[0] == "pages" and 1 <= int(tail[1]) <= page_count(book):
            page = int(tail[1])
            if tail[-1] == "thumbnail":
                return self.send(png(book, page, True, edition), "image/png")
            if delay_page and delay_page[0] == book:
                targets = delay_page[1]
                if page in (targets if isinstance(targets, list) else [targets]):
                    time.sleep(delay_page[2] / 1000)
            return self.send(full_page(book, page, edition), page_info(book, page)["mediaType"])
        return self.send({}, code=404)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--port", type=int, default=25600)
    parser.add_argument("--label", default="A")
    parser.add_argument("--long-titles", action="store_true", help="Chinese series with identical prefixes and numbered volumes")
    parser.add_argument("--tagged", action="store_true", help="add label-specific odd and even series tags")
    parser.add_argument("--lists", action="store_true", help="enable writable collections and reading lists in memory")
    parser.add_argument("--series", type=int, default=2)
    parser.add_argument("--books", type=int, default=3, help="volumes per series")
    parser.add_argument("--pages", type=int, default=24)
    parser.add_argument("--book-pages", action="append", default=[], metavar="SERIES-VOLUME:COUNT",
                        help="override the page count of one volume, e.g. 1-3:2100 (repeatable)")
    parser.add_argument("--scan", action="append", default=[], metavar="SERIES-VOLUME:LAYOUT[:HEIGHT[:FORMAT]]",
                        help="prebuild single, wide or mixed scans at height 3328 (default), 4096 or 4608 "
                             "as jpeg (default), png or trns (repeatable)")
    parser.add_argument("--control", action="store_true", help="change running fixture and report current state")
    parser.add_argument("--page", metavar="SERIES-VOLUME:PAGE")
    parser.add_argument("--edition", metavar="SERIES-VOLUME:1..9|off",
                        help="change fileHash and show a small edition number above the page number for one book")
    parser.add_argument("--page-list", metavar="SERIES-VOLUME:MODE|off",
                        help="return a duplicate, short or swapped page list for one book")
    parser.add_argument("--delay-ms", type=int)
    parser.add_argument("--delay-page", metavar="SERIES-VOLUME:PAGE:MS|off",
                        help="delay selected full pages, e.g. 1-1:8,9:14000 for two successive reverse turns")
    parser.add_argument("--offline", type=int, choices=(0, 1))
    parser.add_argument("--disconnect", type=int, choices=(0, 1))
    parser.add_argument("--file-mode", choices=("valid", "error", "empty", "corrupt", "truncated"))
    parser.add_argument("--mark-fault", metavar="TARGET:503|TARGET:lost|off",
                        help="target a single write, e.g. books/4-3:503 or series/4:lost")
    parser.add_argument("--list-fault", metavar="TARGET:lost|TARGET:missing|off",
                        help="affect one applied POST or PATCH, e.g. readlists:lost or collections/1:missing")
    parser.add_argument("--fail-get", metavar="PATH|off", help="reply 503 to one list, series, page list or page image GET path")
    args = parser.parse_args()
    settings = ("edition", "page", "page_list", "delay_ms", "delay_page", "offline", "disconnect", "file_mode",
                "mark_fault", "list_fault", "fail_get")
    update = {k: v for k, v in vars(args).items() if k in settings and v is not None}
    if args.control:
        if args.scan or args.book_pages:
            parser.error("--scan and --book-pages are startup options")
        client = http.client.HTTPConnection("127.0.0.1", args.port, timeout=5)
        client.request("POST", "/_qa", json.dumps(update))
        response = client.getresponse()
        print(response.read().decode())
        raise SystemExit(0 if response.status == 200 else 1)
    if not (1 <= args.series <= 999 and 1 <= args.books <= 999 and 2 <= args.pages <= 9999):
        parser.error("series and books must be 1..999, pages 2..9999")
    volumes = {str(s): [f"{s}-{v}" for v in range(1, args.books + 1)] for s in range(1, args.series + 1)}
    books = dict.fromkeys(b for group in volumes.values() for b in group)
    try:
        books.update(page_limits(args.book_pages))
    except ValueError as error:
        parser.error(str(error))
    lock = threading.Lock()
    progress = {}
    lists = FixtureLists(args.label, volumes) if args.lists else None
    state = dict(delay_ms=0, offline=0, disconnect=0, file_mode="valid", mark_fault="off", list_fault="off")
    if args.books >= 2:
        mark("1-2", page_count("1-2"))
    if args.series >= 2:
        mark("2-1", 1)
    mark("1-1", min(3, page_count("1-1") - 1))
    try:
        scans = scan_layouts(args.scan)
        configure(update)
    except ValueError as error:
        parser.error(str(error) or "invalid fixture settings")
    if any(scan.encoding == "jpeg" for scan in scans.values()) and not (shutil.which("cjpeg") or shutil.which("magick")):
        parser.error("JPEG scans require cjpeg or ImageMagick 7")
    with contextlib.ExitStack() as stack:
        if scans:
            prepare_scans(stack.enter_context(tempfile.TemporaryDirectory(prefix="qa-komga-")))
        server = stack.enter_context(http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler))
        print(f"Serving synthetic library at http://127.0.0.1:{args.port}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
