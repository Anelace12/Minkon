"""Exercise the Komga fixture's HTTP handler without binding a server port."""
import contextlib
from concurrent.futures import ThreadPoolExecutor
import hashlib
import http.client
import io
import json
import socket
import struct
import tempfile
import threading
import time
import unittest
import zipfile
import zlib
from types import SimpleNamespace
from unittest.mock import patch

import qa_komga as qa


class KomgaFixtureTest(unittest.TestCase):
    def setUp(self):
        volumes = {str(s): [f"{s}-{v}" for v in range(1, 4)] for s in range(1, 5)}
        settings = patch.multiple(
            qa, create=True, volumes=volumes, books=dict.fromkeys(b for group in volumes.values() for b in group),
            lock=threading.Lock(), progress={}, lists=qa.FixtureLists("A", volumes), scans={}, scan_files={},
            args=SimpleNamespace(label="A", long_titles=False, tagged=False, lists=False, pages=24),
            state=dict(delay_ms=0, offline=0, disconnect=0, file_mode="valid", mark_fault="off", list_fault="off"),
        )
        settings.start()
        self.addCleanup(settings.stop)
        self.log = io.StringIO()
        self.pool = ThreadPoolExecutor(max_workers=1)
        self.addCleanup(self.pool.shutdown)

    def request(self, method, path, data=None, expected=200, headers=None):
        # A socket pair exercises real response framing and EOF. No TCP listener or external traffic.
        client, server = socket.socketpair()
        with client, server, contextlib.redirect_stdout(self.log):
            client.settimeout(2)
            server.settimeout(2)
            conn = http.client.HTTPConnection("127.0.0.1")
            conn.sock = client
            # Consume both sides concurrently even when a long readlist exceeds the socket buffer.
            handler = self.pool.submit(qa.Handler, server, ("127.0.0.1", 0), None)
            payload = json.dumps(data) if data is not None and not isinstance(data, bytes) else data
            conn.request(method, path, payload, headers or {})
            if expected == "lost":
                with self.assertRaises(http.client.RemoteDisconnected):
                    conn.getresponse()
                handler.result()
                return
            with conn.getresponse() as response:
                self.assertEqual(response.status, expected)
                body = response.read()
                handler.result()
                self.etag = response.getheader("ETag")
                self.mime = response.getheader("Content-Type")
                if self.mime != "application/json":
                    return body
                return json.loads(body) if body else None

    def control(self, **settings):
        return self.request("POST", "/_qa", settings)

    def test_scan_layout_is_per_book_and_part_of_file_identity(self):
        qa.args.pages = 3
        qa.scans = qa.scan_layouts(["1-1:single", "1-2:wide", "1-3:mixed"])
        for book, widths in (("1-1", [2496] * 3), ("1-2", [4992] * 3), ("1-3", [2496, 4992, 2496])):
            pages = self.request("GET", f"/api/v1/books/{book}/pages")
            for number, (page, width) in enumerate(zip(pages, widths), 1):
                self.assertEqual(page, dict(fileName=f"{number:03}.jpg", mediaType="image/jpeg",
                                            number=number, width=width, height=3328))
        original = qa.book_data("1-3")["fileHash"]
        self.control(page="1-3:2", page_list="1-3:swap")
        self.assertEqual(qa.book_data("1-3")["fileHash"], original)
        self.assertEqual([p["width"] for p in self.request("GET", "/api/v1/books/1-3/pages")],
                         [2496, 2496, 4992])
        qa.scans["1-3"] = qa.Scan("single")
        self.assertNotEqual(qa.book_data("1-3")["fileHash"], original)
        self.assertNotIn("fileHash", qa.book_data("2-1"))
        self.assertEqual(self.request("GET", "/api/v1/books/2-1/pages/1"), qa.png("2-1", 1, False))
        for invalid in (["1-1"], ["1-1:other"], ["5-1:wide"], ["1-1:single", "1-1:wide"]):
            with self.assertRaises(ValueError):
                qa.scan_layouts(invalid)

    def test_high_resolution_scans_are_isolated_and_invalidate_old_page_images(self):
        qa.scans = qa.scan_layouts(["1-1:single", "1-2:mixed:4608"])
        original = qa.book_data("1-1")["fileHash"]
        qa.scans["1-1"] = qa.scan_layouts(["1-1:single:3328"])["1-1"]
        self.assertEqual(qa.book_data("1-1")["fileHash"], original)
        qa.scans.update(qa.scan_layouts(["1-1:single:4096"]))
        self.assertNotEqual(qa.book_data("1-1")["fileHash"], original)
        for book, page, width, height in (("1-1", 1, 3072, 4096), ("1-2", 2, 6912, 4608)):
            info = qa.page_info(book, page)
            self.assertEqual((info["width"], info["height"]), (width, height))
        for height in ("", "0", "4096:0", "100000"):
            with self.assertRaises(ValueError):
                qa.scan_layouts(["1-1:wide:" + height])

    def test_png_selection_changes_only_the_selected_books_identity(self):
        hashes = set()
        for encoding in ("jpeg", "png", "trns"):
            qa.scans = qa.scan_layouts([f"1-1:wide:3328:{encoding}", "1-2:mixed:4096"])
            info = qa.page_info("1-1", 2)
            self.assertEqual((info["width"], info["height"]), (4992, 3328))
            hashes.add(qa.book_data("1-1")["fileHash"])
            self.assertEqual(qa.book_data("1-2")["fileHash"], hashlib.sha256(b"1-2/24/0/scan-v1/mixed/16").hexdigest())
        self.assertEqual(len(hashes), 3)
        self.assertIn(hashlib.sha256(b"1-1/24/0/scan-v1/wide").hexdigest(), hashes)
        for invalid in ("png", "3328:", "3328:gif", "3328:png:extra", ":trns"):
            with self.assertRaises(ValueError):
                qa.scan_layouts(["1-1:wide:" + invalid])

    def png_scan_pixels(self, image, transparent):
        # The fixture uses one unfiltered byte per pixel. Decode without Pillow or ImageMagick.
        self.assertEqual(image[:8], b"\x89PNG\r\n\x1a\n")
        offset = 8
        chunks = {}
        while offset < len(image):
            size, kind = struct.unpack_from(">I4s", image, offset)
            data = image[offset + 8:offset + 8 + size]
            self.assertEqual(struct.unpack_from(">I", image, offset + 8 + size)[0], zlib.crc32(kind + data))
            chunks[kind] = data
            offset += size + 12
        self.assertEqual(offset, len(image))
        self.assertEqual(struct.unpack(">IIBBBBB", chunks[b"IHDR"]), (384, 256, 8, 3 if transparent else 0, 0, 0, 0))
        if transparent:
            self.assertEqual(list(chunks), [b"IHDR", b"PLTE", b"tRNS", b"bKGD", b"IDAT", b"IEND"])
            self.assertEqual(chunks[b"tRNS"], b"\xff\x00")
            self.assertEqual(chunks[b"PLTE"][0:6], b"\x00\x00\x00\xff\xff\xff")
            self.assertEqual(chunks[b"PLTE"][-3:], b"\xff\xff\xff")
            self.assertEqual(chunks[b"bKGD"], b"\xff")
        else:
            self.assertEqual(list(chunks), [b"IHDR", b"IDAT", b"IEND"])
        raw = zlib.decompress(chunks[b"IDAT"])
        self.assertEqual(len(raw), 385 * 256)
        self.assertEqual(raw[::385], bytes(256))
        return [raw[i + 1:i + 385] for i in range(0, len(raw), 385)]

    def test_png_scans_keep_transparency_markers_and_downloads_across_editions(self):
        qa.args.pages = 2
        qa.scans = {"3-1": qa.Scan("wide", 1, "png"), "4-1": qa.Scan("wide", 1, "trns")}
        with tempfile.TemporaryDirectory() as directory, patch.object(qa, "scan_jpeg", side_effect=AssertionError):
            qa.prepare_scans(directory)
            for book, transparent in (("3-1", False), ("4-1", True)):
                path = f"/api/v1/books/{book}"
                pages = self.request("GET", path + "/pages")
                self.assertEqual(pages[1], dict(fileName="002.png", mediaType="image/png", number=2,
                                                width=384, height=256))
                original = self.request("GET", path + "/pages/2")
                self.assertEqual(self.mime, "image/png")
                rows = self.png_scan_pixels(original, transparent)
                for x in (0, 192):
                    self.assertEqual(rows[18][x + 66], 255)  # Opaque white title digit.
                    self.assertEqual(rows[98][x + 96], 0)  # Page 2.
                    self.assertEqual(rows[197][x + 48], 0)  # Page-specific marker.
                    self.assertEqual(rows[240][x + 184], 255)  # Opaque ramp.
                    if transparent:
                        self.assertEqual(rows[114][x + 96], 1)
                self.assertEqual(rows[70][207], 0)
                self.assertTrue(rows[70][15] == 1 if transparent else rows[70][15] > 200)
                self.assertEqual(self.request("GET", path + "/pages/2/thumbnail"), qa.png(book, 2, True))
                fingerprint = qa.book_data(book)["fileHash"]
                with patch.object(qa, "encode_scan", wraps=qa.encode_scan) as encode:
                    self.control(edition=book + ":2")
                    self.assertNotEqual(qa.book_data(book)["fileHash"], fingerprint)
                    self.assertEqual(self.request("GET", path + "/pages"), pages)
                    replacement = self.request("GET", path + "/pages/2")
                    self.assertEqual(self.png_scan_pixels(replacement, transparent)[67][96], 0)
                    self.assertNotEqual(original, replacement)
                    with zipfile.ZipFile(io.BytesIO(self.request("GET", path + "/file"))) as archive:
                        self.assertEqual(archive.namelist(), ["001.png", "002.png"])
                        self.assertEqual(archive.read("002.png"), replacement)
                    self.control(edition="off")
                    self.assertEqual(self.request("GET", path + "/pages/2"), original)
                    self.assertEqual(encode.call_count, 2)

    def test_prepared_scans_match_download_and_leave_thumbnails_small(self):
        qa.args.pages = 2
        qa.scans = {"1-3": qa.Scan("mixed")}
        path = "/api/v1/books/1-3"
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(qa, "scan_jpeg", side_effect=[b"single", b"spread"]):
                qa.prepare_scans(directory)
            with patch.object(qa, "scan_jpeg", return_value=b"replacement") as encode:
                self.assertEqual(self.request("GET", path + "/pages/2"), b"spread")
                self.assertEqual(self.mime, "image/jpeg")
                self.assertEqual(self.request("GET", path + "/pages/2/thumbnail"), qa.png("1-3", 2, True))
                self.assertEqual(self.mime, "image/png")
                with zipfile.ZipFile(io.BytesIO(self.request("GET", path + "/file"))) as archive:
                    self.assertEqual(archive.read("001.jpg"), b"single")
                    self.assertEqual(archive.read("002.jpg"), b"spread")
                self.control(file_mode="corrupt")
                with zipfile.ZipFile(io.BytesIO(self.request("GET", path + "/file"))) as archive:
                    self.assertEqual(archive.read("002.jpg"), b"bad")
                encode.assert_not_called()
                self.control(edition="1-3:2")
                self.assertEqual(self.request("GET", path + "/pages/2"), b"replacement")
                encode.assert_called_once_with("1-3", 2, 2)

    def test_spread_preserves_chart_and_marks_only_the_right_half(self):
        qa.scans = {"1-3": qa.Scan("mixed", 1)}
        with patch.object(qa.subprocess, "check_output") as encode:
            qa.scan_jpeg("1-3", 2, 0)
            pgm = encode.call_args.kwargs["input"]
        header, pixels = pgm.split(b"\n255\n", 1)
        self.assertEqual(header, b"P5\n384 256")
        self.assertEqual(len(pixels), 384 * 256)
        self.assertGreater(pixels[70 * 384 + 15], 200)
        self.assertEqual(pixels[70 * 384 + 192 + 15], 0)
        for y in (21, 145, 197, 239):
            row = pixels[y * 384:(y + 1) * 384]
            self.assertEqual(row[:192], row[192:])

    def test_same_length_edition_changes_only_selected_book_and_pixels(self):
        base = "/api/v1/books/4-2"
        original = self.request("GET", base)
        pages = self.request("GET", base + "/pages")
        for version in (1, 2):
            self.control(edition=f"4-2:{version}")
            book = self.request("GET", base)
            fingerprint = book.pop("fileHash")
            self.assertEqual(book, original)
            self.assertNotIn("fileHash", self.request("GET", "/api/v1/books/4-1"))
            self.assertEqual(self.request("GET", base + "/pages"), pages)
            pixels = self.request("GET", base + "/pages/6")
            self.assertEqual(pixels, qa.png("4-2", 6, False, version))
            if version == 1:
                first_hash, first_pixels = fingerprint, pixels
            else:
                self.assertNotEqual(first_hash, fingerprint)
                self.assertNotEqual(first_pixels, pixels)
        for invalid in ("4-2:10", "4-2:0", "5-1:1"):
            self.request("POST", "/_qa", {"edition": invalid}, 400)
        self.control(edition="off")
        self.assertEqual(self.request("GET", base), original)
        self.assertEqual(self.request("GET", base + "/pages/6"), qa.png("4-2", 6, False))

    def test_inconsistent_page_metadata_is_scoped_and_reversible(self):
        qa.args.pages = 4
        expected = [1, 2, 3, 4]

        def numbers(book):
            return [item["number"] for item in self.request("GET", "/api/v1/books/" + book + "/pages")]

        for mode, result in (("duplicate", [1, 2, 3, 3]), ("short", [1, 2, 3]), ("swap", [1, 2, 4, 3])):
            self.control(page_list="4-1:" + mode)
            self.assertEqual(numbers("4-1"), result)
            self.assertEqual(numbers("4-2"), expected)
            self.assertEqual(self.request("GET", "/api/v1/books/4-1")["media"]["pagesCount"], 4)
        for invalid in ("4-1:bad", "4-1", "5-3:swap"):
            self.request("POST", "/_qa", {"page_list": invalid, "page": "4-2:3"}, 400)
            self.assertEqual(numbers("4-1"), [1, 2, 4, 3])
        self.assertEqual(self.control(page_list="off")["progress"], {})
        self.assertEqual(numbers("4-1"), expected)

    def test_book_rejection_and_lost_reply_are_distinct_and_scoped(self):
        path = "/komga/api/v1/books/4-3/read-progress"
        self.control(page="4-3:5", mark_fault="books/4-3:503")
        self.request("PATCH", path, {"page": 12}, 503)
        self.request("DELETE", path, expected=503)
        self.request("PATCH", "/api/v1/books/4-2/read-progress", {"page": 8}, 204)
        self.assertEqual(self.control()["progress"]["4-3"]["page"], 5)
        self.control(mark_fault="books/4-3:lost")
        self.request("PATCH", path, {"page": 12}, "lost")
        self.assertEqual(self.request("GET", "/api/v1/books/4-3")["readProgress"]["page"], 12)
        self.request("DELETE", path, expected="lost")
        self.assertIsNone(self.request("GET", "/api/v1/books/4-3")["readProgress"])
        self.assertEqual(self.log.getvalue().count("APPLIED_DROP"), 2)
        self.assertEqual(self.control(mark_fault="off")["progress"]["4-2"]["page"], 8)
        self.request("PATCH", path, {"page": 9}, 204)

    def test_series_fault_applies_only_to_the_target_endpoint(self):
        path = "/api/v1/series/4/read-progress"
        self.control(mark_fault="series/4:503")
        self.request("POST", path, expected=503)
        self.assertEqual(self.control()["progress"], {})
        self.control(mark_fault="series/4:lost")
        self.request("POST", path, expected="lost")
        progress = self.control()["progress"]
        self.assertEqual(set(progress), set(qa.volumes["4"]))
        self.assertTrue(all(item["completed"] for item in progress.values()))
        self.request("DELETE", "/api/v1/books/4-1/read-progress", expected=204)
        self.request("POST", "/api/v1/series/1/read-progress", expected=204)
        self.request("DELETE", path, expected="lost")
        self.assertEqual(set(self.control()["progress"]), set(qa.volumes["1"]))
        self.assertIn("DELETE /api/v1/series/4/read-progress APPLIED_DROP", self.log.getvalue())

    def test_invalid_target_does_not_mutate_state_or_break_existing_controls(self):
        initial = self.control(page="1-1:6", delay_page="1-1:3:50", file_mode="corrupt", mark_fault="series/1:503")
        for target in ("books/99-1:lost", "series/8:503", "books/1-1:other", "all:lost"):
            self.request("POST", "/_qa", {"mark_fault": target, "page": "1-1:8"}, 400)
            self.assertEqual(self.control(), initial)
        self.control(offline=1, mark_fault="off")
        self.request("GET", "/api/v1/series/1", expected=503)
        self.assertEqual(self.control(offline=0)["mark_fault"], "off")

    def test_long_volume_has_its_own_page_range_progress_and_padding(self):
        for args in (["4-2:9", "4-2:10"], ["4-2:10000"], ["4-4:12"], ["2-2:1"]):
            with self.assertRaises(ValueError):
                qa.page_limits(args)
        qa.books.update(qa.page_limits(["4-2:2100", "4-3:3"]))
        path = "/api/v1/books/4-2"
        self.assertEqual(self.request("GET", path)["media"]["pagesCount"], 2100)
        self.assertEqual(self.request("GET", "/api/v1/books/4-1")["media"]["pagesCount"], 24)
        pages = self.request("GET", path + "/pages")
        self.assertEqual(len(pages), 2100)
        self.assertEqual([pages[i]["fileName"] for i in (0, 998, -1)], ["0001.png", "0999.png", "2100.png"])
        self.assertEqual(self.request("GET", path + "/pages/1234"), qa.png("4-2", 1234, False))
        self.request("GET", path + "/pages/2101", expected=404)
        self.request("POST", "/_qa", {"delay_page": "4-3:4:80"}, 400)
        self.control(page="4-2:1234", delay_page="4-2:1234:50")
        self.assertFalse(self.control()["progress"]["4-2"]["completed"])
        self.request("POST", "/api/v1/series/4/read-progress", expected=204)
        self.assertEqual([qa.progress["4-" + str(i)]["page"] for i in (1, 2, 3)], [24, 2100, 3])
        with zipfile.ZipFile(io.BytesIO(qa.archive("4-3"))) as cbz:
            self.assertEqual(cbz.namelist(), ["001.png", "002.png", "003.png"])

    def test_delay_two_previous_pages_without_delaying_thumbnails_or_other_books(self):
        self.assertEqual(self.control(delay_page="2-3:9:12000")["delay_page"], ["2-3", 9, 12000])
        pair = self.control(delay_page="2-3:8,9:14000")
        for value in ("2-3:8,25:100", "2-3:0,8:100", "2-3:9,:100"):
            self.request("POST", "/_qa", {"delay_page": value, "page": "2-3:2"}, 400)
            self.assertEqual(self.control(), pair)
        for path, delayed in (("2-3/pages/8", True), ("2-3/pages/9", True), ("2-3/pages/10", False),
                              ("2-3/pages/9/thumbnail", False), ("2-2/pages/8", False)):
            with patch.object(qa.time, "sleep") as wait:
                self.request("GET", "/api/v1/books/" + path)
                self.assertEqual([c.args[0] for c in wait.call_args_list if c.args[0]], [14] if delayed else [])
        self.assertIsNone(self.control(delay_page="off")["delay_page"])

    def test_optional_tags_are_scoped_and_filtered_before_pagination(self):
        self.assertNotIn("tags", self.request("GET", "/api/v1/series/4")["metadata"])
        self.assertEqual(self.request("GET", "/api/v1/tags/series"), [])
        qa.args.tagged = True
        self.assertEqual(self.request("GET", "/api/v1/tags/series"), ["A-EVEN", "A-ODD"])
        self.assertEqual(self.request("GET", "/api/v1/series/4")["metadata"]["tags"], ["A-EVEN"])
        path = "/api/v1/series?tag=A-EVEN&library_id=1&size=1&page=1"
        page = self.request("GET", path)
        self.assertEqual(page["totalElements"], 2)
        self.assertEqual([s["id"] for s in page["content"]], ["4"])
        qa.args.label = "B"
        self.assertEqual(self.request("GET", path)["totalElements"], 0)
        self.assertEqual(self.request("GET", path.replace("A-EVEN", "B-EVEN"))["totalElements"], 2)

    def test_page_list_and_image_failures_are_independent_of_progress_and_previews(self):
        base = "/api/v1/books/2-1"
        self.control(fail_get="books/2-1/pages")
        self.request("GET", base + "/pages", expected=503)
        self.assertEqual(len(self.request("GET", "/api/v1/books/2-2/pages")), 24)
        self.assertEqual(self.request("GET", base)["id"], "2-1")
        self.control(fail_get="books/2-1/pages/8")
        self.assertEqual(len(self.request("GET", base + "/pages")), 24)
        self.request("GET", base + "/pages/8?convert=png", expected=503)
        self.assertTrue(self.request("GET", base + "/pages/8/thumbnail").startswith(b"\x89PNG"))
        self.assertTrue(self.request("GET", base + "/pages/7").startswith(b"\x89PNG"))
        self.request("PATCH", base + "/read-progress", {"page": 7}, 204)
        self.assertEqual(qa.progress["2-1"]["page"], 7)
        self.control(fail_get="off")
        self.assertTrue(self.request("GET", base + "/pages/8").startswith(b"\x89PNG"))

    def test_rejected_page_fault_keeps_the_previous_target(self):
        qa.books["2-1"] = 3
        self.control(fail_get="books/2-1/pages/3")
        for path in ("books/9-1/pages", "books/2-1", "books/2-1/pages/3/thumbnail",
                     "books/2-1/pages/0", "books/2-1/pages/4", "books/2-1/pages/03", "books/2-1/pages/-1"):
            with self.subTest(path=path):
                self.request("POST", "/_qa", {"fail_get": path}, 400)
                self.request("GET", "/api/v1/books/2-1/pages/3", expected=503)
        self.control(fail_get="off")
        self.assertEqual(len(self.request("GET", "/api/v1/books/2-1/pages")), 3)

    def test_optional_lists_can_fail_detail_independently_and_keep_order(self):
        self.assertEqual(self.request("GET", "/api/v1/collections")["content"], [])
        qa.args.lists = True
        self.control(fail_get="series/2")
        collection = self.request("GET", "/api/v1/collections?unpaged=true")["content"][0]
        self.assertEqual(collection, self.request("GET", "/api/v1/collections/1"))
        self.assertEqual(collection["seriesIds"], ["3", "2", "1"])
        self.request("GET", "/api/v1/series/2", expected=503)
        self.assertEqual(self.request("GET", "/api/v1/series/3")["id"], "3")
        self.control(fail_get="readlists/1/books")
        self.assertEqual(self.request("GET", "/api/v1/series/2")["id"], "2")
        self.request("GET", "/api/v1/readlists/1/books?unpaged=true", expected=503)
        reading = self.request("GET", "/api/v1/readlists/1")
        self.assertEqual(reading["bookIds"], ["3-1", "2-1", "1-1"])
        self.request("POST", "/_qa", {"fail_get": "series/9"}, 400)
        self.control(fail_get="off")
        books = self.request("GET", "/api/v1/readlists/1/books?unpaged=true")["content"]
        self.assertEqual([book["id"] for book in books], reading["bookIds"])

    def test_lists_are_opt_in_and_fixture_instances_are_isolated(self):
        path = "/api/v1/readlists"
        data = dict(name="Draft", bookIds=["1-3"])
        self.request("POST", path, data, 404)
        self.request("GET", path + "/1", expected=404)
        self.request("PATCH", path + "/1", data, 404)
        self.request("DELETE", path + "/1", expected=404)
        self.request("POST", "/_qa", {"list_fault": "readlists:lost"}, 400)
        self.assertEqual(self.request("GET", path)["totalElements"], 0)
        qa.args.lists = True
        self.assertEqual(self.request("POST", path, data, 201)["id"], "2")
        with patch.object(qa, "lists", qa.FixtureLists("B", qa.volumes)):
            self.assertEqual(self.request("GET", path)["totalElements"], 1)
            self.assertEqual(self.request("GET", path + "/1")["name"], "B-Reading")
            self.request("GET", path + "/2", expected=404)
        self.assertEqual(self.request("GET", path + "/2")["name"], "Draft")

    def test_list_create_replace_delete_and_stale_preconditions(self):
        qa.args.lists = True
        for kind, field, members in (
            ("collections", "seriesIds", ["4", "2", "1"]),
            ("readlists", "bookIds", ["4-2", "2-1", "3-3"]),
        ):
            with self.subTest(kind=kind):
                path = "/komga/api/v1/" + kind
                data = {"name": "合成测试", "ordered": kind == "readlists", field: members}
                if kind == "readlists":
                    data["summary"] = ""
                item = self.request("POST", path, data, 201)
                self.assertEqual(item, dict(data, id="2"))
                self.assertEqual(self.request("GET", path + "/index?page=1&size=1")["content"], [item])
                detail = path + "/2"
                self.assertEqual(self.request("GET", detail), item)
                etag = self.etag
                self.assertRegex(etag, '^"[^"]+"$')
                self.request("PATCH", detail, {field: members[1:]}, 412, {"If-Match": "W/" + etag})
                updated = self.request("PATCH", detail, {field: members[::-2]}, headers={"If-Match": etag})
                self.assertEqual(updated, {**item, field: members[::-2]})
                self.assertEqual(self.request("GET", detail), updated)
                newer = self.etag
                self.assertNotEqual(etag, newer)
                self.request("GET", detail, expected=412, headers={"If-Match": etag})
                self.request("PATCH", detail, data, 412, {"If-Match": etag})
                self.request("DELETE", detail, expected=412, headers={"If-Match": etag})
                self.assertEqual(self.request("GET", detail), updated)
                self.assertEqual(self.etag, newer)
                if kind == "readlists":
                    contents = self.request("GET", detail + "/books?unpaged=true")["content"]
                    self.assertEqual([b["id"] for b in contents], updated[field])
                self.request("DELETE", detail, expected=204, headers={"If-Match": newer})
                self.request("GET", detail, expected=404)
                self.assertEqual(self.request("GET", path)["totalElements"], 1)
                self.assertEqual(self.request("POST", path, data, 201)["id"], "3")
        self.assertEqual(self.control()["progress"], {})

    def test_only_one_writer_can_replace_the_same_list_version(self):
        qa.args.lists = True
        path = "/api/v1/collections/1"
        self.request("GET", path)
        tag = self.etag
        start = threading.Barrier(2, timeout=2)

        def replace(member):
            client, server = socket.socketpair()
            with client, server:
                client.settimeout(2)
                server.settimeout(2)
                conn = http.client.HTTPConnection("127.0.0.1")
                conn.sock = client
                conn.request("PATCH", path, json.dumps({"seriesIds": [member]}), {"If-Match": tag})
                start.wait()
                qa.Handler(server, ("127.0.0.1", 0), None)
                with conn.getresponse() as response:
                    response.read()
                    return response.status

        with contextlib.redirect_stdout(self.log), ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(replace, ["2", "4"]))
        self.assertCountEqual(results, [200, 412])
        self.assertEqual(self.request("GET", path)["seriesIds"], [["2"], ["4"]][results.index(200)])

    def test_malformed_or_foreign_list_writes_leave_members_and_tags_unchanged(self):
        qa.args.lists = True
        path = "/api/v1/readlists"
        detail = path + "/1"
        original = self.request("GET", detail)
        tag = self.etag
        valid = dict(name="Draft", bookIds=["1-1"])
        for data in (None, {}, [], True, b'{"bookIds":', b'{"bookIds":[],"bookIds":["1-1"],"name":"x"}',
                     dict(valid, name=" "), dict(valid, ordered=1), dict(valid, libraryId="2"),
                     dict(valid, id="999"), dict(valid, seriesIds=["1"]), dict(valid, summary=[]),
                     *(dict(valid, bookIds=ids) for ids in
                       ([], None, "1-1", [1], [""], ["1-1", "1-1"], ["1-1", "9-9"], ["B/1-1"], ["1"]))):
            with self.subTest(payload=data):
                self.request("POST", path, data, 400)
                self.request("PATCH", detail, data, 400)
        self.request("POST", path + "?library_id=2&library_id=1", valid, 400)
        self.request("PATCH", detail + "?libraryId=2", valid, 400)
        self.request("DELETE", detail, valid, 400)
        for bad_id in ("0", "01", "1%2F2", "999", "..", "B-1"):
            self.request("PATCH", path + "/" + bad_id, valid, 404)
        self.request("POST", detail + "/books", valid, 405)
        self.request("POST", "/api/v1/collections", dict(name="Draft", seriesIds=["1-1"]), 400)
        self.assertEqual(self.request("GET", path)["content"], [original])
        self.assertEqual(self.request("GET", detail), original)
        self.assertEqual(self.etag, tag)
        self.assertEqual(self.request("POST", path, valid, 201)["id"], "2")

    def test_long_readlist_replaces_all_members_and_paginates_in_declared_order(self):
        qa.args.lists = True
        members = [f"4-{i}" for i in range(999, 0, -1)]
        qa.volumes["4"] = members[::-1]
        qa.books.update(dict.fromkeys(members))
        path = "/api/v1/readlists"
        data = dict(name="Long", bookIds=members)
        self.assertGreater(len(json.dumps(data)), 8192)
        self.request("POST", path, data, 201)
        detail = path + "/2"
        page = self.request("GET", detail + "/books?size=200&page=1")
        self.assertEqual((page["totalElements"], page["totalPages"]), (999, 5))
        self.assertEqual([b["id"] for b in page["content"]], members[200:400])
        self.request("PATCH", detail, dict(bookIds=members[::-1]))
        self.assertEqual(self.request("GET", detail)["bookIds"], members[::-1])
        self.control(fail_get="readlists/2/books")
        self.request("GET", detail + "/books", expected=503)
        self.control(fail_get="off")
        all_books = self.request("GET", detail + "/books?unpaged=true")["content"]
        self.assertEqual([b["id"] for b in all_books], members[::-1])

    def test_list_fault_only_consumed_by_matching_applied_write(self):
        qa.args.lists = True
        path = "/api/v1/readlists"
        data = dict(name="PrivateTestName", bookIds=["2-2"])
        self.control(list_fault="readlists:lost")
        self.request("POST", path, {}, 400)
        self.request("POST", "/api/v1/collections", dict(name="Other", seriesIds=["1"]), 201)
        self.request("POST", path + "?token=Sensitive", data, "lost", {"Authorization": "Basic Hidden"})
        self.assertEqual(self.control()["list_fault"], "off")
        self.assertEqual(self.request("GET", path)["totalElements"], 2)
        self.assertEqual(self.request("POST", path, dict(data, name="Next"), 201)["id"], "3")
        self.control(list_fault="readlists/2:missing")
        self.request("PATCH", path + "/2", data, 412, {"If-Match": '"stale"'})
        changed = {"bookIds": ["1-2", "3-3"]}
        response = self.request("PATCH", path + "/2", changed)
        self.assertNotIn("bookIds", response)
        self.assertEqual(self.request("GET", path + "/2")["bookIds"], changed["bookIds"])
        self.assertEqual(self.request("PATCH", path + "/2", data)["bookIds"], data["bookIds"])
        self.control(list_fault="readlists/2:lost")
        self.request("PATCH", path + "/2", changed, "lost")
        self.assertEqual(self.request("GET", path + "/2")["bookIds"], changed["bookIds"])
        self.assertEqual(self.control()["list_fault"], "off")
        self.control(list_fault="collections:missing")
        created = self.request("POST", "/api/v1/collections", dict(name="Incomplete", seriesIds=["2"]), 201)
        self.assertNotIn("seriesIds", created)
        self.assertEqual(self.request("GET", "/api/v1/collections/" + created["id"])["seriesIds"], ["2"])
        self.assertEqual(self.control()["list_fault"], "off")
        for invalid in ("readlists/999:lost", "readlists/2/books:lost", "books:lost", "collections:other"):
            self.request("POST", "/_qa", {"list_fault": invalid}, 400)
        log = self.log.getvalue()
        self.assertEqual(log.count("APPLIED_DROP"), 2)
        for value in ("PrivateTestName", "Sensitive", "Hidden"):
            self.assertNotIn(value, log)

    def test_concurrent_log_lines_are_complete_and_omit_query_and_authority(self):
        class SlowLog(io.StringIO):
            def write(self, text):
                time.sleep(0.0001)
                return super().write(text)

        def write(index):
            url = f"http://user:secret@127.0.0.1/api/v1/readlists/{index}?token=secret"
            qa.Handler.log_request(SimpleNamespace(command="PATCH", path=url), 200)

        output = SlowLog()
        with contextlib.redirect_stdout(output), ThreadPoolExecutor(max_workers=8) as pool:
            list(pool.map(write, range(40)))
        self.assertCountEqual(output.getvalue().splitlines(), [f"PATCH /api/v1/readlists/{i} 200" for i in range(40)])


if __name__ == "__main__":
    unittest.main()
