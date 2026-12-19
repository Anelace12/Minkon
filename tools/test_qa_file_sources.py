"""Loopback smoke tests for the synthetic reader shelf."""
import http.client
import io
import threading
import unittest
import xml.etree.ElementTree as ET
import zipfile

from qa_file_sources import SECOND, serve
from qa_komga import png


class FileSourceTests(unittest.TestCase):
    def setUp(self):
        self.start()

    def start(self, **options):
        self.server = serve(0, fail_once=True, **options)
        self.addCleanup(self.server.server_close)
        thread = threading.Thread(target=self.server.serve_forever, args=(0.01,), daemon=True)
        thread.start()
        self.addCleanup(thread.join, 2)
        self.addCleanup(self.server.shutdown)

    def request(self, method, path, code, headers=None):
        connection = http.client.HTTPConnection(*self.server.server_address, timeout=3)
        try:
            connection.request(method, path, headers=headers or {})
            response = connection.getresponse()
            self.assertEqual(code, response.status)
            return response.getheaders(), response.read()
        finally:
            connection.close()

    def test_one_folder_is_missing_once_and_archive_names_are_not_identities(self):
        _, body = self.request("PROPFIND", "/Shelf/", 207)
        names = [e.text for e in ET.fromstring(body).iter("{DAV:}href")]
        self.assertEqual(["/Shelf/", "/Shelf/A/", "/Shelf/B/", "/Shelf/Marker%20Root.cbz", "/Shelf/Pages/"], names)
        self.request("PROPFIND", "/Shelf/B/", 503)
        self.request("PROPFIND", "/Shelf/B/", 207)
        for name, series in [("A", 42), ("B", 43)]:
            _, data = self.request("GET", f"/Shelf/{name}/Marker%20Vol.cbz", 200)
            with zipfile.ZipFile(io.BytesIO(data)) as cbz:
                self.assertEqual(8, len(cbz.namelist()))
                self.assertEqual(png(f"{series}-1", 2, False), cbz.read("02.png"))

    def test_byte_ranges_and_in_memory_paths_only(self):
        url = "/Shelf/Marker%20Root.cbz"
        headers, empty = self.request("HEAD", url, 200)
        self.assertEqual(b"", empty)
        length = int(dict(headers)["Content-Length"])
        headers, data = self.request("GET", url, 206, {"Range": "bytes=0-1"})
        self.assertEqual(b"PK", data)
        self.assertEqual(f"bytes 0-1/{length}", dict(headers)["Content-Range"])
        self.request("GET", url, 416, {"Range": f"bytes={length}-"})
        self.request("GET", "/Shelf/../README.md", 404)
        self.request("PUT", url, 501)

    def test_same_metadata_different_pixels_even_when_range_is_ignored(self):
        self.start(two_accounts=True)
        for login, series in [({}, 41), ({"Authorization": SECOND}, 45), ({}, 41)]:
            _, body = self.request("PROPFIND", "/Shelf/", 207, login)
            self.assertIn(b"<D:getcontentlength>110000</D:getcontentlength>", body)
            _, data = self.request("GET", "/Shelf/Marker%20Root.cbz", 200, {**login, "Range": "bytes=0-0"})
            self.assertEqual(110_000, len(data))
            with zipfile.ZipFile(io.BytesIO(data)) as cbz:
                self.assertEqual(png(f"{series}-1", 1, False), cbz.read("01.png"))


if __name__ == "__main__":
    unittest.main()
