"""Test publishing and storage faults without a network listener or any real account."""
import contextlib
import http.client
import io
import socket
import unittest
from types import SimpleNamespace

from qa_webdav import Dav


class SnapshotFixtureTest(unittest.TestCase):
    def setUp(self):
        self.server = SimpleNamespace(files={}, directories={""}, no_move=False, accepted_puts=0, reject_put_after=1)

    def request(self, method, path, data=None, headers=None):
        left, right = socket.socketpair()
        with left, right, contextlib.redirect_stdout(io.StringIO()):
            left.settimeout(2)
            right.settimeout(2)
            conn = http.client.HTTPConnection("127.0.0.1")
            conn.sock = left
            conn.request(method, path, data, headers or {})
            Dav(right, ("127.0.0.1", 1), self.server)
            response = conn.getresponse()
            return response.status, response.read()

    def test_failed_push_keeps_the_prior_snapshot_and_creates_no_temporary_file(self):
        self.assertEqual(404, self.request("PROPFIND", "/sync")[0])
        self.assertEqual(201, self.request("MKCOL", "/sync")[0])
        create = {"If-None-Match": "*"}
        self.assertEqual(201, self.request("PUT", "/sync/one.part", b"first", create)[0])
        self.assertEqual(201, self.request("MOVE", "/sync/one.part", headers={
            "Destination": "/sync/one.kmh", "Overwrite": "F",
        })[0])
        self.assertEqual(507, self.request("PUT", "/sync/two.part", b"replacement", create)[0])
        self.assertEqual((200, b"first"), self.request("GET", "/sync/one.kmh"))
        self.assertEqual({"/sync/one.kmh": b"first"}, self.server.files)
        self.assertEqual(1, self.server.accepted_puts)

    def test_default_mode_accepts_consecutive_new_names_but_no_overwrite(self):
        self.server.reject_put_after = None
        create = {"If-None-Match": "*"}
        for key in ("/one.kmh", "/two.kmh"):
            self.assertEqual(201, self.request("PUT", key, b"ok", create)[0])
            self.assertEqual(412, self.request("PUT", key, b"bad", create)[0])
        self.assertEqual(2, self.server.accepted_puts)


if __name__ == "__main__":
    unittest.main()
