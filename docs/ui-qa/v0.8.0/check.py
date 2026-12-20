"""Use the same definitions as the development baseline to check release QA."""
import importlib.util
from pathlib import Path

root = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("reading", root.parent / "v0.8.0-dev-reading" / "check.py")
reading = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reading)
reading.ROOT = root


def check_edges():
    groups = reading.groups(reading.read("edges.csv"), ("position",))
    reading.require(set(groups) == {("front",), ("middle",), ("end",)}, "missing volume position")
    for key, entries in groups.items():
        reading.require(len(entries) == 20 and reading.count(entries, "keys") == 132, key)
        for row in entries:
            reading.require(row["api"] == "35" and row["build"] == "129", row)
            reading.require(row["chart_page"] == row["hud_page"] == row["server_page"], row)
            reading.require(row["keys"] == row["frames"] == row["ready"] and not row["wait_indices"], row)
            reading.require(len(reading.array(row, "ms")) == int(row["frames"]), row)
            if row["cycle"] != "0":
                reading.require(row["images"] == row["adjacent_images"] == "0", row)


def check_opens():
    visits = reading.groups(reading.read("open.csv"), ("build", "sample"))
    samples = {(version, book) for version in ("114", "129") for book in "ABC"}
    reading.require(set(visits) == samples, "missing book")
    summary = reading.read("timings.csv")
    for key, rows in visits.items():
        reading.require(len(rows) == 20 and len({(r["source"], r["index"]) for r in rows}) == 20, key)
        for row in rows:
            reading.require(row["art"] == "verify" and int(row["page"]) == reading.BOOKS[key[1]][0], row)
            reading.require(int(row["frame"]) >= int(row["image"]) > 0, row)
        item, = [r for r in summary if r["stage"] == "first" and (r["build"], r["sample"]) == key]
        computed = reading.percentiles(reading.nums(rows, "frame"))
        reading.require(list(map(float, computed)) == [float(item[k]) for k in ("median", "p95", "max")], key)


if __name__ == "__main__":
    check_opens()
    check_edges()
    reading.main()
