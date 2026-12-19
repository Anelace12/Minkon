"""Pixel checks for local device QA. Run with ImageMagick 7 on PATH."""
import shutil
import subprocess
import unittest
from unittest.mock import patch

import qa_komga
from check_qa_chart import check_chart
from qa_komga import png


@unittest.skipUnless(shutil.which("magick"), "Requires ImageMagick 7")
class ChartTest(unittest.TestCase):
    def test_split_scan_half_is_independent_of_page_and_edition(self):
        with patch.object(qa_komga, "scans", {"25-1": qa_komga.Scan("wide", 3)}):
            spread = qa_komga.scan_jpeg("25-1", 8, 2)
        for x, half, other in ((0, "left", "right"), (576, "right", "left")):
            frame = subprocess.check_output(
                ["magick", "jpeg:-", "-crop", f"576x768+{x}+0", "+repage", "png:-"], input=spread,
            )
            self.assertIsNone(check_chart(frame, "25-1", 8, 2, half))
            self.assertEqual("Split half mismatch", check_chart(frame, "25-1", 8, 2, other))

    def test_correct_page_and_volume(self):
        for book, page in (("5-8", 1), ("5-10", 64), ("201-11", 128)):
            with self.subTest(book=book, page=page):
                self.assertIsNone(check_chart(png(book, page, False), book, page))

    def test_same_page_in_a_new_edition(self):
        old = png("18-1", 8, False, 1)
        new = png("18-1", 8, False, 2)
        self.assertIsNone(check_chart(old, "18-1", 8, 1))
        self.assertIsNone(check_chart(new, "18-1", 8, 2))
        self.assertEqual("Edition mismatch", check_chart(old, "18-1", 8, 2))
        self.assertEqual("Edition mismatch", check_chart(png("18-1", 8, False), "18-1", 8, 2))

    def test_previous_page_or_different_volume_fails(self):
        frame = png("5-10", 63, False)
        self.assertEqual("Page mismatch", check_chart(frame, "5-10", 64))
        self.assertEqual("Volume mismatch", check_chart(frame, "5-11", 63))

    def test_four_digit_pages_fit_and_remain_distinguishable(self):
        for page in (999, 1000, 1234, 9999):
            frame = png("27-4", page, False)
            self.assertIsNone(check_chart(frame, "27-4", page))
            self.assertIsNotNone(check_chart(frame, "27-4", page - 1))
        self.assertIsNotNone(check_chart(frame, "27-4", 10000))

    def test_cover_or_invalid_image_fails(self):
        self.assertIsNotNone(check_chart(png("5-10", 0, True), "5-10", 1))
        self.assertIsNotNone(check_chart(b"", "5-10", 1))


if __name__ == "__main__":
    unittest.main()
