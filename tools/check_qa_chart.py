"""Verify a full-page portrait PNG from qa_komga.py. Requires ImageMagick 7.

The checks use the pixels inside the synthetic book, independent of the reader's
page counter. Cropped pages, spreads, inverted colors and menus are unsupported.
"""

import argparse
import re
import struct
import subprocess
from pathlib import Path

from qa_komga import DIGITS


def check_chart(png, book, page, edition=None, half=None):
    """Return an explanation for a mismatch or None for the expected chart."""
    if not re.fullmatch(r"[0-9]+-[0-9]+", book) or len(book) > 11 or not 1 <= page <= 9999:
        return "Expected a numeric series-volume and a page from 1 through 9999"
    if len(png) < 24 or not png.startswith(b"\x89PNG\r\n\x1a\n"):
        return "Not a PNG screenshot"
    width, height = struct.unpack(">II", png[16:24])
    if not 192 <= width < height <= 8192:
        return "Expected a full portrait screenshot"
    gray = subprocess.check_output(["magick", "png:-", "-depth", "8", "gray:-"], input=png)
    if len(gray) != width * height:
        return "Unexpected grayscale dimensions"

    # The page may be centered with margins. Find the dark header below the clock.
    for y in range(height // 50, height // 3, 4):
        row = gray[y * width:(y + 1) * width]
        if row.count(0) >= width * 0.82:
            ink = [x for x, pixel in enumerate(row) if pixel < 96]
            break
    else:
        return "No chart header"
    left, right = ink[0], ink[-1]
    scale = (right - left + 1) / 192
    if 192 * scale < width * 0.85:
        return "Header too narrow"
    top = y
    while top > 0 and gray[(top - 1) * width + width // 4] < 96:
        top -= 1

    def sample(x, y):
        col, row = round(left + x * scale), round(top + y * scale)
        if not (0 <= col < width and 0 <= row < height):
            return 128
        return gray[row * width + col]

    def matches(value, base, size, white):
        start = (192 - (4 * len(value) - 1) * size) // 2
        for i, char in enumerate(value):
            for j, row in enumerate(DIGITS[10 if char == "-" else int(char)]):
                for k in range(3):
                    pixel = sample(start + (4 * i + k + 0.5) * size, base + (j + 0.5) * size)
                    ink = bool(int(row) & (4 >> k))
                    if (ink == white and pixel < 172) or (ink != white and pixel > 84):
                        return False
        return True

    if not matches(book, 15, min(6, 46 // len(book)), True):
        return "Volume mismatch"
    if edition is not None and (not 1 <= edition <= 9 or not matches(str(edition), 65, 4, False)):
        return "Edition mismatch"
    if not matches(str(page), 90, 12 if page >= 1000 else 16, False):
        return "Page mismatch"
    if sample(14 + (page * 17) % 164, 197) > 84:
        return "Page marker mismatch"
    if half is not None:
        # A wide --scan JPEG has a dark square only on its right half.
        marker = sample(15, 70)
        if not ((half == "right" and marker < 84) or (half == "left" and marker > 172)):
            return "Split half mismatch"
    return None


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("screenshot", type=Path)
    parser.add_argument("book", help="Series and volume, for example 5-8")
    parser.add_argument("page", type=int)
    parser.add_argument("--edition", type=int, choices=range(1, 10))
    parser.add_argument("--half", choices=("left", "right"), help="expected half of a split wide --scan JPEG")
    args = parser.parse_args()
    problem = check_chart(args.screenshot.read_bytes(), args.book, args.page, args.edition, args.half)
    if problem:
        raise SystemExit(problem)
    print("Verified", args.book, args.page)
