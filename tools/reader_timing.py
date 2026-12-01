"""Summarize Minkon pager timings from adb logcat -s MinkonFrame:D."""
import re
import statistics
import sys
from collections import defaultdict
from math import ceil


def main():
    samples = defaultdict(list)
    for line in sys.stdin:
        match = re.search(r"MinkonFrame\s*(?:\(.*?\))?\s*:\s*(open|ready-turn|load-turn) elapsedMs=(\d+)", line)
        if match:
            samples[match[1]].append(int(match[2]))
    if not samples:
        raise SystemExit("No MinkonFrame samples found")
    print("operation,samples,median_ms,p95_ms")
    for name, values in sorted(samples.items()):
        values.sort()
        print(f"{name},{len(values)},{statistics.median(values)},{values[ceil(len(values) * 0.95) - 1]}")


if __name__ == "__main__":
    main()
