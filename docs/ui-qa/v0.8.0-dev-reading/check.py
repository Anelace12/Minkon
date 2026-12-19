"""Recompute the tables from anonymous records. Standard library only."""
import argparse
import csv
from collections import defaultdict
import hashlib
import io
import math
from pathlib import Path
import statistics

ROOT = Path(__file__).resolve().parent
BOOKS = {"A": (24, 2), "B": (30, 1), "C": (3, 2)}
MEMORY = ("pss", "native", "java", "graphics", "swap", "available")
KEYS = ("build", "test", "book")


def require(ok, details):
    if not ok:
        raise ValueError(details)


def read(path):
    with (ROOT / path).open(encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def groups(rows, fields=KEYS):
    result = defaultdict(list)
    for row in rows:
        result[tuple(row[f] for f in fields)].append(row)
    return result


def array(row, field):
    return [int(n) for n in row[field].split()]


def nums(rows, field):
    return [float(r[field]) for r in rows if r[field]]


def count(rows, field):
    return sum(int(r[field]) for r in rows)


def cell(value):
    if value is None:
        return ""
    return f"{value:.2f}".rstrip("0").rstrip(".")


def percentiles(values):
    if not values:
        return ["", "", ""]
    ordered = sorted(values)
    return list(map(cell, (statistics.median(ordered), ordered[math.ceil(0.95 * len(ordered)) - 1], ordered[-1])))


def times(rows):
    return [n for r in rows for n in array(r, "elapsed_ms")]


def check_turn(r):
    elapsed = array(r, "elapsed_ms")
    misses = array(r, "waits_1_based")
    sent, frames, ready = (int(r[k]) for k in ("keys", "frames", "ready"))
    require(sum(abs(step) for step in array(r, "steps")) == sent, r)
    require(len(array(r, "key_gaps_ms")) == max(0, sent - 1), r)
    require(frames == len(elapsed) == ready + len(misses), r)
    require(sorted(set(misses)) == misses and all(0 < n <= frames for n in misses), r)
    if "frame_gaps_ms" in r:
        require(len(array(r, "frame_gaps_ms")) == max(0, frames - 1), r)


def turn_stats(rows):
    events = times(rows)
    misses = [array(r, "elapsed_ms")[i-1] for r in rows for i in array(r, "waits_1_based")]
    keys, ready = count(rows, "keys"), count(rows, "ready")
    gaps = [n for r in rows for n in array(r, "key_gaps_ms")]
    return [keys, len(events), ready, cell(100 * ready / len(events)) if events else "", len(misses),
            sum(misses), *percentiles(events), *percentiles(misses), *percentiles(gaps),
            cell(count(rows, "cpu_ms") / keys) if keys else ""]


TURN_HEADER = ("keys frames ready ready_pct waits wait_total_ms median_ms p95_ms max_ms "
               "wait_median_ms wait_p95_ms wait_max_ms gap_median_ms gap_p95_ms gap_max_ms cpu_ms_per_key")


def reverse_samples(rows):
    """Only attribute an event to an individual key in one-to-one groups."""
    observed = defaultdict(list)
    for row in rows:
        if row["frames"] != row["keys"]:
            continue
        steps = array(row, "steps")
        ms = array(row, "elapsed_ms")
        missed = set(array(row, "waits_1_based"))
        start = 0
        for part, step in enumerate(steps):
            # Count a negative run once, at its start. The first key of a group
            # includes the preceding observation pause, not the programmed cadence.
            kind = None
            if step < 0 and part > 0 and steps[part-1] > 0:
                kind = "immediate"
            elif step < 0 and part == 0 and row["reversed"] == "1" and int(row["prior_gap_ms"]) >= 4000:
                kind = "pause"
            if kind is not None:
                for offset in range(min(2, abs(step))):
                    i = start + offset
                    observed[kind, offset+1].append((ms[i], i+1 in missed))
            start += abs(step)
    for key, values in sorted(observed.items()):
        waits = [value for value, missed in values if missed]
        yield [*key, len(values), len(waits), *percentiles([v for v, _ in values]), *percentiles(waits)]


def memory_stats(rows):
    result = [len(rows)]
    for name in MEMORY:
        values = [n / 1024 for n in nums(rows, name + "_kib")]
        require(len(values) == len(rows), (name, len(rows)))
        result += [cell(min(values)), *percentiles(values)]
    for name in ("activities", "views"):
        values = nums(rows, name)
        result.extend([cell(min(values)), cell(max(values))])
    return result


def device():
    states = groups(read("device/states.csv"))
    turns = groups(read("device/turns.csv"))
    opens = groups(read("device/opens.csv"))
    diagnostics = groups(read("device/telemetry.csv"))
    sessions = groups(read("device/sessions.csv"))
    require(states.keys() == opens.keys() == sessions.keys() == diagnostics.keys(), "incomplete records")
    summary, reverse, memory, opening, idle, counters, stability, pauses = [], [], [], [], [], [], [], []
    for key, samples in states.items():
        build, test, book = key
        anchor, parts = BOOKS[book]
        session, = sessions[key]
        events = {r["event"]: r for r in samples}
        require(len(samples) == len(events) == int(session["events"]), key)
        require([int(r["event"]) for r in samples] == list(range(1, len(samples) + 1)), (key, "event order"))
        require(all(r["ac"] == "1" and r["usb"] == "0" for r in samples), (key, "charging conditions"))
        require(samples[-1]["event_type"] == "shelf", (key, "no final shelf"))
        require(nums(samples, "sec") == sorted(nums(samples, "sec")), (key, "elapsed time"))
        require(nums(samples, "cpu_total_ms") == sorted(nums(samples, "cpu_total_ms")), (key, "process CPU time"))
        settled = [r for r in samples if r["event_type"] == "settled"]
        require(len(settled) == len(opens[key]) and all(int(r["page"]) == anchor for r in settled), key)
        require(settled[-1]["confirmed"] == "1", (key, "journal"))
        for r in opens[key]:
            require(int(r["page"]) == anchor and events[r["event"]]["event_type"] == "open", r)
            require((r["expect_second"] == r["saw_second"]) == (r["matched"] == "1"), r)
            require(int(r["image_ms"]) <= int(r["frame_ms"]), r)
        for scope, rs in [("all", opens[key]), ("first", opens[key][:1]), ("subsequent", opens[key][1:])]:
            if rs:
                opening.append([*key, scope, len(rs), count(rs, "matched"), *percentiles(nums(rs, "feedback_ms")),
                                *percentiles(nums(rs, "source_ms")), *percentiles(nums(rs, "frame_ms"))])
        for r in turns[key]:
            check_turn(r)
            state = events[r["event"]]
            require(state["route"] == r["route"] and state["cpu_ms"] == r["cpu_ms"], r)
            require(anchor + int(r["position"]) // parts == int(r["last_page"]) == int(state["page"]), r)
        require(len(turns[key]) == sum(r["event_type"] == "turn" for r in samples), key)
        core = [r for r in turns[key] if not r["route"].startswith(("next-", "previous-", "restore"))]
        segments = [("all", turns[key]), ("primary", core)]
        if test == "long":
            endurance = nums(samples, "continuous_s")
            require(len(endurance) == 1 and endurance[0] >= 1800, (key, endurance))
            sustained = [r for r in core if int(r["round"]) > 0]
            segments += [("initial", [r for r in core if r["round"] == "0"]),
                         ("continuous", sustained),
                         ("rounds1-40", [r for r in sustained if int(r["round"]) <= 40])]
            for cadence in ("300", "500", "3000"):
                segments.append(("cadence" + cadence, [r for r in core if r["period_ms"] == cadence]))
            chunks = groups(sustained, ("round",))
            for index in range(1, len(chunks) // 4 + 1):
                block = [r for r in sustained if (int(r["round"])-1)//4+1 == index]
                require(count(block, "keys") == 182, (key, index))
                memory.append([*key, "block", index, *memory_stats([events[r["event"]] for r in block])])
            memory.append([*key, "continuous", 0, *memory_stats([events[r["event"]] for r in sustained])])
            # Compare complete groups of four rounds so that the last incomplete
            # group cannot change the mix of consecutive and paused turns.
            complete = len(chunks) // 4
            require(complete >= 4, (key, "insufficient complete blocks"))
            def block_sample(start, stop):
                return [events[r["event"]] for r in sustained if start <= (int(r["round"]) - 1)//4 < stop]
            first, last = block_sample(0, 2), block_sample(complete - 2, complete)
            for measure in MEMORY + ("activities", "views"):
                kib = measure in MEMORY
                field = measure + ("_kib" if kib else "")
                scale = 1024 if kib else 1
                left = statistics.median(nums(first, field)) / scale
                right = statistics.median(nums(last, field)) / scale
                stability.append([*key, measure, "MiB" if kib else "count", complete, cell(left), cell(right), cell(right-left)])
        if test == "depth":
            require(len(opens[key]) == 2 and count(core, "keys") == 672, key)
            segments += [("first-range", [r for r in core if r["round"] == "1"]),
                         ("warm-range", [r for r in core if r["round"] != "1"])]
        if test == "repeat":
            require(len(opens[key]) == 20 and count(core, "keys") == 208, key)
            for phase in ("closed", "settled"):
                visits = [r for r in samples if r["event_type"] == phase]
                require(len(visits) == 20, (key, phase))
                for j in range(4):
                    memory.append([*key, phase + "-by-five", j+1, *memory_stats(visits[5*j:5*j+5])])
        for name, rows in segments:
            if rows:
                summary.append([*key, name, *turn_stats(rows)])
        reverse.extend([*key, *r] for r in reverse_samples(core))
        for event_type in ("open", "closed", "settled", "shelf"):
            rows = [r for r in samples if r["event_type"] == event_type]
            if rows:
                memory.append([*key, event_type, 0, *memory_stats(rows)])
        telemetry = diagnostics[key]
        require(count(telemetry, "faults") == 0 and session["faults"] in ("", "0"), (key, "runtime error"))
        observed = [float(n) for r in telemetry for n in r["gc_pause_ms"].split()]
        skips = [n for r in telemetry for n in array(r, "skipped_frames")]
        pauses.append([*key, len(observed), *percentiles(observed), cell(sum(observed)), len(skips), sum(skips)])
        for r in telemetry:
            st = events[r["event"]]
            if st["event_type"] in ("idle", "background"):
                request_fields = ("images", "metadata", "directories", "thumbnails", "progress", "writes")
                idle.append([*key, st["event_type"], st["interval_s"], st["cpu_ms"], st["pss_kib"],
                             sum(int(r[f]) for f in request_fields) if r["images"] else "", r["transport_failures"]])
            if r["decodes"]:
                require(int(r["decodes"]) == len(array(r, "decode_ms")), r)
                require(0 <= int(r["peak_history_bytes"]) <= 192 * 1024 * 1024, r)
                require(int(r["hits"]) <= int(r["binds"]), r)
        with_turn = [r for r in telemetry if events[r["event"]]["event_type"] == "turn"]
        if with_turn and with_turn[0]["decodes"]:
            deltas = []
            for f in ("gc", "gc_ms", "blocking_gc", "blocking_ms"):
                values = nums(telemetry, f)
                require(values == sorted(values), (key, f))
                deltas.append(int(values[-1] - values[0]) if values else "")
            counters.append([*key, *[count(with_turn, f) for f in ("decodes", "binds", "hits", "ahead", "ahead_binds")],
                             *percentiles([n for r in with_turn for n in array(r, "decode_ms")]),
                             cell(max(nums(with_turn, "peak_history_bytes")) / 1048576), *deltas])
    base = "build test book "
    mem = " ".join(f"{item}_{stat}" for item in MEMORY for stat in ("min", "median", "p95", "max"))
    return {
        "turns": (base + "subset " + TURN_HEADER, summary),
        "reverse": (base + "boundary ordinal samples waits median_ms p95_ms max_ms wait_median_ms wait_p95_ms wait_max_ms", reverse),
        "opens": (base + "subset samples matched feedback_median feedback_p95 feedback_max source_median source_p95 source_max "
                  "frame_median frame_p95 frame_max", opening),
        "memory": (base + "stage block n " + mem + " activities_min activities_max views_min views_max", memory),
        "stability": (base + "metric unit blocks first_two_median last_two_median difference", stability),
        "pauses": (base + "gc_messages median_ms p95_ms max_ms total_ms skip_messages skipped_frames", pauses),
        "idle": (base + "stage seconds cpu_ms pss_kib responses transport_failures", idle),
        "diagnostics": (base + "decodes binds cached_binds ahead ahead_binds decode_median_ms decode_p95_ms decode_max_ms "
                        "max_history_mib gc_delta gc_ms_delta blocking_gc_delta blocking_ms_delta", counters),
    }


def startup():
    rows = groups(read("device/startup.csv"), ("build", "test", "state", "art"))
    for key, entries in rows.items():
        if key[2] == "COLD":
            for pair in [("row_lo", "row_hi"), ("cover_lo", "cover_hi")]:
                for e in entries:
                    if e[pair[1]]:
                        require(0 < int(e[pair[0]]) < int(e[pair[1]]), (key, e))
        for field in ("total_ms", "predraw", "row_lo", "row_hi", "cover_lo", "cover_hi", "recent_local",
                      "recent_disk", "recent_draw", "recent", "cover_draw", "cover", "cpu_total_ms", "pss_kib"):
            series = nums(entries, field)
            if series:
                yield [*key, field, len(series), *percentiles(series)]


def simulator():
    for key, entries in groups(read("emulator/turns.csv"), ("build", "mode", "api", "volume")).items():
        for r in entries:
            check_turn(r)
            require(r["server_page"] == r["chart_page"], (key, r))
        rows = [r for r in entries if int(r["keys"])]
        yield [*key, *turn_stats(rows), *percentiles([n / 1024 for n in nums(rows, "pss_kib")]),
               *[count(rows, f) for f in ("requests", "images", "patch", "errors")],
               *[count(rows, f) if rows[0][f] else "" for f in ("decodes", "binds", "hits")]]


def first_opens():
    keys = ("build", "book")
    visits = groups(read("device/first-opens.csv"), keys)
    checks = groups(read("device/first-turns.csv"), keys)
    require(visits.keys() == checks.keys(), "incomplete fresh-process controls")
    for key, rows in visits.items():
        anchor, halves = BOOKS[key[1]]
        require([int(r["index"]) for r in rows] == list(range(1, 21)), (key, "cold launch sequence"))
        require(all(r["art"] == "verify" and r["matched"] == r["confirmed"] == "1" and
                    int(r["page"]) == anchor and int(r["frame_ms"]) >= int(r["image_ms"])
                    for r in rows), (key, "fresh reader open"))
        require(len(checks[key]) == 2, (key, "first-open checkpoint"))
        for r, step in zip(checks[key], [6, -6]):
            check_turn(r)
            require(r["index"] == "1" and array(r, "steps") == [step] and
                    int(r["last_page"]) == anchor + max(step, 0) // halves, r)
        for field in ("cold_app_ms", "feedback_ms", "page_list_ms", "source_ms", "image_ms", "frame_ms",
                      "cpu_ms", "pss_kib", "shelf_pss_kib"):
            values = nums(rows, field)
            if values:
                yield [*key, field, len(values), *percentiles(values)]


def shelf_idle():
    for (build,), rows in groups(read("device/shelf-idle.csv"), ("build",)).items():
        require([r["scene"] for r in rows] == ["recent", "background"], build)
        for r in rows:
            sequence = array(r, "cpu_samples_ms")
            require(len(sequence) == 18 and sequence == sorted(sequence) and int(r["cpu_ms"]) == sequence[-1], r)
            require(179 < float(r["seconds"]) < 182 and r["start_ac"] == r["end_ac"] == "1", r)
            require((r["scene"] == "background") == bool(r["hot_ms"]), r)
            requests = sum(int(r[k]) for k in ("images", "metadata", "directories", "thumbnails", "progress", "writes")) \
                if r["images"] else ""
            yield [build, r["scene"], r["seconds"], r["cpu_ms"], cell(sequence[-1] / float(r["seconds"])),
                   cell(int(r["start_pss_kib"]) / 1024), cell(int(r["end_pss_kib"]) / 1024),
                   requests, r["transport_failures"], r["hot_ms"]]


def generated():
    data = device()
    data["startup"] = ("build test state art metric n median p95 max", list(startup()))
    data["emulator"] = ("build mode api volume " + TURN_HEADER +
                        " pss_median_mib pss_p95_mib pss_max_mib requests images patch errors decodes binds hits", list(simulator()))
    if (ROOT / "device/first-opens.csv").is_file():
        data["first-opens"] = ("build book metric n median p95 max", list(first_opens()))
    if (ROOT / "device/shelf-idle.csv").is_file():
        data["shelf-idle"] = ("build scene seconds cpu_ms cpu_ms_per_s start_pss_mib end_pss_mib "
                              "responses transport_failures hot_ms", list(shelf_idle()))
    for name, (header, values) in data.items():
        sink = io.StringIO()
        writer = csv.writer(sink, lineterminator="\n")
        writer.writerow(header.split())
        for row in values:
            require(len(row) == len(header.split()), (name, row))
            writer.writerow(row)
        yield ROOT / "summary" / (name + ".csv"), sink.getvalue()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    files = list(generated())
    for path, contents in files:
        if args.write:
            path.parent.mkdir(exist_ok=True)
            path.write_text(contents, encoding="utf-8")
        require(contents == path.read_text(encoding="utf-8"), path.name)
    print("Verified", len(files), "summary tables")
    manifest = ROOT / "SHA256SUMS.txt"
    if not args.write and manifest.exists():
        for line in manifest.read_text(encoding="utf-8").splitlines():
            digest, relative = line.split("  ", 1)
            file = ROOT / relative
            require(ROOT in file.resolve().parents and hashlib.sha256(file.read_bytes()).hexdigest() == digest, relative)
        print("Verified evidence checksums")


if __name__ == "__main__":
    main()
