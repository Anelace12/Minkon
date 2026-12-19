"""Recompute the tables from anonymous records. Standard library only."""
import argparse
import csv
from collections import defaultdict
import hashlib
import io
import math
from pathlib import Path
import re
import statistics
import subprocess
import sys
import tempfile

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


def split_stats(rows):
    if not rows[0]["decodes"]:
        return [""] * 4
    for r in rows:
        require(0 <= int(r["bitmap_results"]) <= int(r["decodes"]), r)
        require(0 <= int(r["ahead_binds"]) <= int(r["binds"]), r)
        require((int(r["bitmap_results"]) > 0) == (int(r["bitmap_bytes"]) > 0), r)
    return [count(rows, "bitmap_results"), cell(count(rows, "bitmap_bytes") / 1048576),
            count(rows, "ahead_binds"), cell(max(nums(rows, "peak_history_bytes")) / 1048576)]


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


def cadence():
    """Preserve callback gaps and dropped/coalesced turns, including groups without a 1:1 mapping."""
    for key, rows in groups(read("device/turns.csv"), (*KEYS, "period_ms")).items():
        period = int(key[-1])
        measures = [r for r in rows if not r["route"].startswith(("next-", "previous-", "restore"))]
        if not measures:
            continue
        for row in measures:
            require(period > 0 and int(row["keys"]) > 0, row)
            require(int(row["frames"]) <= int(row["keys"]), row)
        gaps = [g for row in measures for g in array(row, "frame_gaps_ms")]
        require(all(t >= 0 for t in gaps), key)
        total, frames = count(measures, "keys"), count(measures, "frames")
        yield [*key, len(measures), sum(r["frames"] != r["keys"] for r in measures),
               total - frames, cell(100 * frames / total), cell(100 * count(measures, "ready") / total),
               *turn_stats(measures), *percentiles(gaps), sum(g > 1.5 * period for g in gaps)]


def device():
    states = groups(read("device/states.csv"))
    turns = groups(read("device/turns.csv"))
    opens = groups(read("device/opens.csv"))
    diagnostics = groups(read("device/telemetry.csv"))
    sessions = groups(read("device/sessions.csv"))
    require(states.keys() == opens.keys() == sessions.keys() == diagnostics.keys(), "incomplete records")
    summary, reverse, memory, opening, idle, counters, stability, pauses = [], [], [], [], [], [], [], []
    by_period = []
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
        if test in ("depth", "keys"):
            require(len(opens[key]) == 2 and count(core, "keys") == 672, key)
            segments += [("first-range", [r for r in core if r["round"] == "1"]),
                         ("warm-range", [r for r in core if r["round"] != "1"])]
        if test == "reversal":
            require(len(opens[key]) == 2 and count(core, "keys") == (780 if book == "B" else 1420), key)
            require(len(core) == 40, key)
            for i, r in enumerate(core):
                length, period = [(36, 300), (35, 500), (35, 300), (36, 500)][(i // 2) % 4]
                if book == "B":
                    length -= 16  # Similar physical range. Disk pressure is a separate 36–40 page run.
                signed = -length if i % 2 else length
                require(array(r, "steps") == [signed] and int(r["period_ms"]) == period, r)
                require(int(r["position"]) == max(signed, 0), r)
                if i % 2:
                    require(int(r["prior_gap_ms"]) >= 8000 and r["reversed"] == "1", r)
            for phase in ("outbound", "after-pause"):
                segments.append((phase, [r for r in core if r["route"] == phase]))
        if test == "repeat":
            require(len(opens[key]) == 20 and count(core, "keys") == 208, key)
            require(all(r["confirmed"] == "1" for r in settled), (key, "unconfirmed visit"))
            require([int(r["round"]) for r in core] == [i for i in (1, 6, 11, 16) for _ in range(4)], key)
            require([array(r, "steps") for r in core] == [[10], [-10], [10, -10], [6, -6]] * 4, key)
            for phase in ("closed", "settled"):
                visits = [r for r in samples if r["event_type"] == phase]
                require(len(visits) == 20, (key, phase))
                for j in range(4):
                    memory.append([*key, phase + "-by-five", j+1, *memory_stats(visits[5*j:5*j+5])])
        if test == "render":
            require(len(opens[key]) == 2 and count(core, "keys") == 276, key)
            expect = [[16], [-16], [15], [-15], [16], [-16], [15], [-15], [36, -36], [40, -40]]
            require([array(r, "steps") for r in core] == expect, key)
            rests = [r for r in samples if r["event_type"] == "idle"]
            require(len(rests) == 4 and all(float(t["interval_s"]) >= delay - 0.1
                                            for t, delay in zip(rests, (15, 45, 60, 90))), key)
            for phase in ("ahead", "reverse", "immediate"):
                segments.append((phase, [r for r in core if r["route"] == phase]))
        for name, rows in segments:
            if rows:
                summary.append([*key, name, *turn_stats(rows)])
        reverse.extend([*key, *r] for r in reverse_samples(core))
        for (period,), rs in groups(core, ("period_ms",)).items():
            by_period.extend([*key, period, *r] for r in reverse_samples(rs))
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
            counters.append([*key, *[count(with_turn, f) for f in ("decodes", "binds", "hits", "ahead")],
                             *percentiles([n for r in with_turn for n in array(r, "decode_ms")]),
                             *split_stats(with_turn), *deltas])
    base = "build test book "
    mem = " ".join(f"{item}_{stat}" for item in MEMORY for stat in ("min", "median", "p95", "max"))
    return {
        "turns": (base + "subset " + TURN_HEADER, summary),
        "reverse": (base + "boundary ordinal samples waits median_ms p95_ms max_ms wait_median_ms wait_p95_ms wait_max_ms", reverse),
        "reverse-tempo": (base + "period_ms boundary ordinal samples waits median_ms p95_ms max_ms "
                          "wait_median_ms wait_p95_ms wait_max_ms", by_period),
        "opens": (base + "subset samples matched feedback_median feedback_p95 feedback_max source_median source_p95 source_max "
                  "frame_median frame_p95 frame_max", opening),
        "memory": (base + "stage block n " + mem + " activities_min activities_max views_min views_max", memory),
        "stability": (base + "metric unit blocks first_two_median last_two_median difference", stability),
        "pauses": (base + "gc_messages median_ms p95_ms max_ms total_ms skip_messages skipped_frames", pauses),
        "idle": (base + "stage seconds cpu_ms pss_kib responses transport_failures", idle),
        "diagnostics": (base + "decodes binds cached_binds ahead decode_median_ms decode_p95_ms decode_max_ms "
                        "bitmap_results bitmap_total_mib ahead_binds max_history_mib gc_delta gc_ms_delta "
                        "blocking_gc_delta blocking_ms_delta", counters),
    }


def tail_growth():
    """Match the same four-round routes, then summarize changes between complete blocks."""
    for (build, test, book), states in groups(read("device/states.csv")).items():
        if test != "long":
            continue
        turns = [s for s in states if s["event_type"] == "turn" and int(s["round"]) > 0
                 and not s["route"].startswith(("next-", "previous-", "restore"))]
        count_blocks = max(int(r["round"]) for r in turns) // 4
        blocks = [[r for r in turns if (int(r["round"]) - 1) // 4 == i] for i in range(count_blocks)]
        require(all(len(block) == 10 for block in blocks), (build, book, "four-round routes"))
        for period, part in (("first10", blocks[:10]), ("late", blocks[count_blocks // 2:])):
            stamps = [statistics.median(nums(block, "sec")) for block in part]
            require(len(stamps) >= 5 and stamps == sorted(set(stamps)), (build, book, period))
            for field in MEMORY + ("activities", "views", "contexts"):
                divisor = 1024 if field in MEMORY else 1
                name = field + "_kib" if field in MEMORY else field
                values = [statistics.median(nums(block, name)) / divisor for block in part]
                slopes = [(values[j] - values[i]) * 600 / (stamps[j] - stamps[i])
                          for j in range(1, len(values)) for i in range(j)]
                rises = sum(later > earlier for earlier, later in zip(values, values[1:]))
                yield [build, book, period, field, "MiB" if field in MEMORY else "count",
                       len(part), cell(stamps[-1] - stamps[0]), *map(cell, (values[0], values[-1],
                       min(values), statistics.median(values), max(values), statistics.median(slopes))), rises]


def startup():
    rows = groups(read("device/startup.csv"), ("build", "test", "state", "art"))
    for key, entries in rows.items():
        for e in entries:
            if key[2] != "COLD":
                require(not (e["predraw"] or e["recent"] or e["cover"] or e["cpu_total_ms"]), e)
            for pair in [("row_lo", "row_hi"), ("cover_lo", "cover_hi")]:
                if e[pair[1]]:
                    # On a hot return the first sample can already contain the app snapshot.
                    lower = 0 if key[2] != "COLD" else 1
                    require(lower <= int(e[pair[0]]) < int(e[pair[1]]), (key, e))
            if key[1].endswith("-pixels"):
                require(e["row_hi"] and e["cover_hi"], e)
        for field in ("total_ms", "predraw", "row_lo", "row_hi", "cover_lo", "cover_hi", "recent_local",
                      "recent_disk", "recent_draw", "recent", "cover_draw", "cover", "cpu_total_ms",
                      "cpu_delta_ms", "pss_kib"):
            series = nums(entries, field)
            if series:
                yield [*key, field, len(series), *percentiles(series)]


def simulator():
    for key, entries in groups(read("emulator/turns.csv"), ("build", "mode", "api", "volume")).items():
        lag = 0
        for r in entries:
            check_turn(r)
            if r["server_page"] != r["chart_page"]:
                # The first short observation on API 26 preceded the deferred sync.
                # Keep those rows and their differences visible, including the final read.
                require(key[2] == "26" and key[1].endswith("-brief"), (key, r))
                lag += 1
        require(entries[-1]["server_page"] == entries[-1]["chart_page"], key)
        rows = [r for r in entries if int(r["keys"])]
        yield [*key, *turn_stats(rows), *percentiles([n / 1024 for n in nums(rows, "pss_kib")]),
               *[count(rows, f) for f in ("requests", "images", "patch", "errors")],
               *[count(rows, f) if rows[0][f] else "" for f in ("decodes", "binds", "hits")], lag, *split_stats(rows)]


def latency():
    fields = ("build", "api", "delay_ms", "volume")
    totals = groups(read("emulator/latency-requests.csv"), fields)
    trials = groups(read("emulator/latency.csv"), fields)
    require(trials.keys() == totals.keys(), "incomplete latency tests")
    for key, rows in trials.items():
        whole, = totals[key]
        require([r["route"] for r in rows] == ["start", "forward", "reverse", "medium", "return"], key)
        for r, page, steps in zip(rows, [8, 16, 8, 16, 8], [[], [16], [-16], [16], [-16]]):
            check_turn(r)
            require(int(r["expected_page"]) == page and r["expected_half"] == "right", r)
            require(array(r, "steps") == steps, r)
        pages = array(whole, "image_pages")
        require(8 in pages and int(whole["requests"]) >= len(pages) + int(whole["patch"]), whole)
        for period in [300, 650]:
            pair = [r for r in rows if int(r["period_ms"]) == period]
            require(len(pair) == 2 and count(pair, "keys") == 32, key)
            mismatches = sum(r["chart_matched"] != "1" or r["expected_page"] != r["hud"] for r in pair)
            lag = sum(r["hud"] != r["server_page"] for r in pair)
            yield [*key, period, *turn_stats(pair), mismatches, lag,
                   *[whole[f] for f in ("hud", "server_page", "requests", "patch", "errors")],
                   len(pages), len(set(pages)), max(pages)]


def cache_pressure():
    keys = ("build", "mode", "volume")
    turns = groups(read("emulator/turns.csv"), keys)
    for key, phases in groups(read("emulator/cache.csv"), keys).items():
        require([r["phase"] for r in phases] == ["open", "reading", "reopen"], key)
        first, all_reads, again = phases
        for phase in phases:
            pages = array(phase, "pages")
            require(all(1 <= n <= 64 for n in pages), key)
            require(len(pages) == int(phase["images"]) and len(set(pages)) == int(phase["unique_pages"]), key)
            require(phase["errors"] == "0", phase)
        require(8 in array(first, "pages") and first["page_lists"] == all_reads["page_lists"] == "1", key)
        # The reading interval contains the first open. Marker requests at either
        # end of a key group can be outside the per-turn sampling intervals.
        require(array(all_reads, "pages")[:int(first["images"])] == array(first, "pages"), key)
        actual = [r for r in turns[key] if int(r["keys"])]
        require([array(r, "steps") for r in actual] == [[36], [-36], [36, -36]] * 2, key)
        require(all(int(r["period_ms"]) == 300 for r in actual), key)
        require(count(actual, "images") + int(first["images"]) <= int(all_reads["images"]), key)
        require(actual[-1]["chart_page"] == actual[-1]["server_page"] == "8", key)
        repeated = int(all_reads["images"]) - int(all_reads["unique_pages"])
        yield [*key, first["delay_ms"], first["limit_mib"], *turn_stats(actual), all_reads["images"],
               all_reads["unique_pages"], repeated, all_reads["patch"], again["page_lists"], again["images"]]


def png_regions():
    fields = ("build", "mode", "volume")
    turns = groups(read("emulator/turns.csv"), fields)
    for key, samples in groups(read("emulator/regions.csv"), fields).items():
        _, mode, volume = key
        cases = {"png": "11-1", "trns": "12-1", "png4608": "17-3", "trns4608": "17-4"}
        require(len(samples) > 20 and volume == cases[mode.split("-")[0]], key)
        require(all(a < b for a, b in zip(nums(samples, "seconds"), nums(samples, "seconds")[1:])), key)
        images, = set(int(r["images"]) for r in samples)
        missed, = {int(r["missed_polls"]) for r in samples}
        interrupted, = {int(r["interrupted"]) for r in samples}
        require((images > 0) == (mode.endswith("-cold") or "-partial-" in mode), key)
        require(interrupted == int(mode.endswith("-incomplete")), key)
        require(all(int(s["hwm_kib"]) >= int(s["rss_kib"]) > 0 for s in samples), key)
        rows = turns[key]
        require([array(r, "steps") for r in rows] ==
                [[], [10], [-10], [1], [-1], [6, -6], [8, -8], [], [6, -6]], key)
        require(rows[-2]["route"] == "trim" and rows[-1]["route"] == "aftertrim", key)
        for i, r in enumerate(rows):
            require(r["chart_page"] == ("13" if i == 1 else "8"), r)
            require(r["chart_half"] == ("left" if i == 3 else "right"), r)
        actual = [r for r in rows if int(r["keys"])]
        require(all(r["period_ms"] == "500" for r in actual), key)
        peak = [cell(max(nums(samples, f + "_kib")) / 1024)
                for f in ("pss", "native", "java", "graphics", "swap", "hwm")]
        yield [*key, images, len(samples), missed, interrupted, *turn_stats(actual), *peak,
               cell(min(nums(samples, "available_kib")) / 1024)]


def warm_regions():
    fields = ("build", "volume", "mode")
    turns = groups(read("emulator/turns.csv"), fields)
    runs = groups(read("emulator/regions.csv"), fields)
    by_volume = defaultdict(list)
    for (build, volume, mode), samples in runs.items():
        if re.fullmatch(r"(png|trns)-warm[23]?", mode):
            require(count(samples, "images") == count(samples, "interrupted") == 0, mode)
            by_volume[build, volume].append(mode)
    for (build, volume), modes in by_volume.items():
        peaks, rows, total = defaultdict(list), [], 0
        for mode in modes:
            tag = build, volume, mode
            samples = runs[tag]
            total += len(samples)
            for k in ("pss", "native", "hwm"):
                peaks[k].append(max(nums(samples, k + "_kib")) / 1024)
            actual = [r for r in turns[tag] if int(r["keys"])]
            require(count(actual, "keys") == 62, tag)
            rows.extend(actual)
        yield [build, volume, modes[0].split("-")[0], len(modes), total, *turn_stats(rows),
               *(cell(fn(a)) for a in peaks.values() for fn in (statistics.median, max))]


def series_errors():
    for (build,), visits in groups(read("emulator/series.csv"), ("build",)).items():
        require([r["cycle"] for r in visits] == ["1", "1", "2", "2", "3", "3"], build)
        for failed, retry in zip(visits[::2], visits[1::2]):
            require(failed["event"] == "refresh" and retry["event"] == "retry", build)
            require(failed["books"] == retry["books"] == "1", build)
            require(failed["retry_shown"] == retry["successful"] == "1", build)
            require(retry["retry_shown"] == failed["successful"] == retry["failures"] == "0", build)
            require(int(failed["failures"]) > 0, build)
        yield [build, len(visits) // 2, count(visits, "books"), count(visits, "failures"),
               count(visits, "successful"), count(visits, "retry_shown")]


def cache_windows(path):
    # These are observations at selection or layout, not a timer or a per-bitmap lifetime trace.
    limits = {"OFF": (0, 0), "SMALL": (6, 16), "FULL": (12, 192)}
    for key, rows in groups(read(path)).items():
        windows, tiers, entries, sizes = [], [], [], []
        evictions, previous, changes = [], None, 0
        for row in rows:
            if row["stage"] == "open" or (row["stage"] == "emulator" and not evictions):
                evictions.append(0)
                previous = None
            require(evictions, row)
            evictions[-1] = max(evictions[-1], int(row["evicted"]))
            require(int(row["left"]) + int(row["right"]) == int(row["decodes"]), row)
            require(0 <= int(row["bitmap_count"]) <= int(row["decodes"]), row)
            require(0 <= int(row["hits"]) <= int(row["binds"]), row)
            windows.extend(array(row, "windows"))
            snapshot = row["tiers"].split()
            counts, budget = array(row, "history_entries"), array(row, "history_bytes")
            require(len(snapshot) == len(counts) == len(budget), row)
            for tier, n, used in zip(snapshot, counts, budget):
                require(tier in limits, row)
                changes += int(previous is not None and previous != tier)
                previous = tier
                items, mib = limits[tier]
                require(0 <= n <= items and 0 <= used <= mib * 1048576, row)
                require(bool(n) == bool(used), row)
            tiers.extend(snapshot)
            entries.extend(counts)
            sizes.extend(budget)
        require(set(windows) <= {1, 2}, (key, set(windows)))
        yield [
            *key, len(evictions), len(rows), len(windows), windows.count(1), windows.count(2),
            count(rows, "original_scan"), len(tiers), *(tiers.count(tier) for tier in limits),
            max(entries, default=""), cell(max(sizes) / 1048576) if sizes else "",
            changes, sum(evictions) if sizes else "",
            *(count(rows, field) for field in ("left", "right", "bitmap_count", "ahead", "binds", "hits",
                                               "ahead_binds", "tile_fallback", "error_fallback")),
        ]


def opening_recovery():
    path = "emulator/open-recovery.csv"
    for key, events in groups(read(path), ("build", "api", "scenario", "book")).items():
        version, api, scenario, _ = key
        require(api in ("26", "35") and scenario in ("failure", "cancel", "strip"), key)
        failed = scenario != "cancel"
        stages = ["image", "again", "restored"] if failed else ["waiting", "reopened"]
        if scenario == "failure":
            stages.insert(0, "table")
        require([r["stage"] for r in events] == stages, key)
        for field in ("requests", "list_503", "image_503", "image_ok"):
            values = nums(events, field)
            require(values == sorted(values) and values[0] >= 0, (key, field, values))
        for row in events:
            stage = row["stage"]
            visible = stage in ("restored", "reopened")
            require(row["server"] == "8" and row["writes"] == "0", row)
            require(row["hud"] == ("8" if visible else ""), row)
            require((int(row["image_ok"]) > 0) == visible, row)
            require(int(row["opening"]) == int(stage == "waiting"), row)
            require(int(row["retries"]) == int(failed and not visible), row)
            require(int(row["webview"]) == int(version == "127" and stage in ("image", "again")), row)
        if failed:
            first, again, restored = events[-3:]
            if scenario == "failure":
                table = events[0]
                require(int(table["list_503"]) > 0 and table["image_503"] == "0", table)
            else:
                require(restored["list_503"] == "0", key)
            require(0 < int(first["image_503"]) < int(again["image_503"]), key)
            require(restored["image_ok"] == "1", restored)
        else:
            require(events[-1]["list_503"] == events[-1]["image_503"] == "0", key)
        last = events[-1]
        yield [*key, len(events), last["server"], last["hud"], last["requests"], last["list_503"],
               last["image_503"], last["image_ok"], int(max(nums(events, "webview"))), last["writes"]]


def cached_opening():
    """On the emulators, compare two batches per build in reversed order."""
    for (api,), samples in groups(read("emulator/opening.csv"), ("api",)).items():
        visits = groups(samples, ("build", "group"))
        require(list(visits) == [("126", "first"), ("127", "first"),
                                 ("127", "last"), ("126", "last")], list(visits))
        for key, records in visits.items():
            require([int(r["index"]) for r in records] == list(range(1, 11)), key)
            for r in records:
                require(r["page"] == r["server"] == "8" and r["chart"] == "1" and
                        r["book"] == "3-1" and r["side"] == "right", r)
                require(r["images"] == r["errors"] == "0", r)
                stages = [int(r[name + "_ms"]) for name in ("click", "launch", "page_list", "source", "image", "frame")]
                require(stages == sorted(stages), r)
        for (build,), combined in groups(samples, ("build",)).items():
            for sample, rows in (("all", combined), ("first", visits[build, "first"]),
                                 ("last", visits[build, "last"]),
                                 ("repeat", [r for r in combined if r["index"] != "1"])):
                for field in ("launch_ms", "feedback_ms", "page_list_ms", "source_ms", "image_ms", "frame_ms",
                              "cpu_ms", "requests", "transport_failures", "reader_views", "shelf_views", "reader_pss_kib"):
                    yield [api, build, sample, field, len(rows), *percentiles(nums(rows, field))]


def fresh_sample_size(key):
    # Collection ended on the shelf after eight confirmed visits to C.
    # The ninth process launched but the reader was never opened.
    return 8 if key == ("114", "C") else 20


def opening_segments():
    """Subtract timestamps within one visit, then compute percentiles across visits."""
    cohorts = {"repeat": [r for r in read("device/opens.csv") if r["test"] == "repeat"]}
    if (ROOT / "device/first-opens.csv").is_file():
        cohorts["fresh"] = read("device/first-opens.csv")
    markers = ("click", "launch", "page_list", "source", "image", "frame")
    for test, visits in cohorts.items():
        for key, rows in groups(visits, ("build", "book")).items():
            expected = fresh_sample_size(key) if test == "fresh" else 20
            require(len(rows) == expected, (test, key))
            # Entry one of the repeated-open series can include the first reader
            # activity in the process. Show its value separately from entries 2–20.
            for start, end in zip(markers, markers[1:]):
                field, following = start + "_ms", end + "_ms"
                values = [int(r[following]) - int(r[field]) for r in rows if r[field] and r[following]]
                require(len(values) == len(rows) and min(values) >= 0, (key, test, start, end, values))
                yield [*key, test, start, end, len(rows), values[0],
                       *percentiles(values[1:]), *percentiles(values)]


def first_opens():
    keys = ("build", "book")
    visits = groups(read("device/first-opens.csv"), keys)
    checks = groups(read("device/first-turns.csv"), keys)
    require(visits.keys() == checks.keys(), "incomplete fresh-process controls")
    for key, rows in visits.items():
        anchor, halves = BOOKS[key[1]]
        require([int(r["index"]) for r in rows] == list(range(1, fresh_sample_size(key) + 1)), (key, "cold launch sequence"))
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


def rendering():
    fields = ("build", "book")
    turns = groups([t for t in read("device/turns.csv") if t["test"] == "render"], fields)
    observed = groups(read("device/render.csv"), fields)
    require(observed.keys() == turns.keys(), "incomplete rendering samples")
    for key, windows in observed.items():
        require([w["action"] for w in windows] == ["ahead", "idle", "reverse"] * 4 + ["immediate"] * 2, key)
        require([int(w["event"]) for w in windows] == list(range(1, 15)), key)
        for t, window in zip(turns[key], [r for r in windows if r["action"] != "idle"]):
            require(t["round"] == window["round"] and t["route"] == window["action"], t)
        for (name,), samples in groups(windows, ("action",)).items():
            histogram = []
            for r in samples:
                total = int(r["frames"])
                bins, amounts = array(r, "bin_ms"), array(r, "counts")
                require(total == int(r["to_frames"]) - int(r["from_frames"]) == sum(amounts), r)
                require(0 <= int(r["jank"]) <= total and all(c > 0 for c in amounts), r)
                require(len(bins) == len(amounts) and sorted(set(bins)) == bins, r)
                histogram.extend(t for t, c in zip(bins, amounts) for _ in range(c))
            frames = len(histogram)
            late = count(samples, "jank")
            yield [*key, name, len(samples), frames, late, cell(late * 100 / frames if frames else None),
                   *percentiles(histogram), *[count(samples, f) for f in ("vsync", "input", "ui", "bitmaps", "draw", "late")]]


def network():
    for key, observations in groups(read("device/network.csv")).items():
        build, test, book = key
        require(len(observations) == 1 and build.isdecimal(), key)
        sample = observations[0]
        reader = test in ("long", "depth", "keys", "reversal", "repeat", "first", "render")
        require(reader or test in ("recent", "background", "initial", "launch", "probe", "resume"), key)
        require(book in BOOKS if reader else book == "-", key)
        duration = float(sample["seconds"])
        require(duration > 0 and sample["valid"] in ("0", "1"), sample)
        if sample["valid"] == "0":
            # A failed poll or a counter reset has no useful delta.
            yield [*key, sample["seconds"], "0", "", "", "", ""]
            continue
        rx, tx, incoming, outgoing = (int(sample[f]) for f in ("rx_bytes", "tx_bytes", "rx_packets", "tx_packets"))
        require(min(rx, tx, incoming, outgoing) >= 0, sample)
        yield [*key, sample["seconds"], "1", cell(rx / 1024), cell(tx / 1024),
               cell((rx + tx) / duration), incoming + outgoing]


def emulator_startup(fresh=False):
    path = "emulator/uncached.csv" if fresh else "emulator/startup.csv"
    by = ("build", "art", "latency_ms" if fresh else "mode")
    seen = set()
    for key, rows in groups(read(path), by).items():
        require([int(r["index"]) for r in rows] == list(range(1, 21)), key)
        for r in rows:
            if fresh:
                require(r["verified"] == "1" and r["same_row"] == r["same_cover"] == "0", r)
                require(r["new_cover_requests"] == "1" and r["new_volume"] not in seen, r)
                require(r["response"] == "200" and int(r["marker_bad"]) < 6 and float(r["marker_mean"]) < 4, r)
                seen.add(r["new_volume"])
            elif key[2] == "system":
                require(r["target_get"] == "0" and r["probe"] == "0" and not r["row_hi"] and not r["cover_hi"], r)
                continue
            else:
                require(r["probe"] == "1" and r["target_get"] == "0", r)
                require((key[2] == "offline") == (r["offline"] == "1"), r)
                require((key[2] == "slow") == (r["latency_ms"] == "900"), r)
            for axis in ("row", "cover"):
                require(0 < int(r[axis + "_lo"]) < int(r[axis + "_hi"]), r)
        for metric in rows[0]:
            if metric in {"build", "art", "mode", "index", "latency_ms", "old_volume", "new_volume",
                          "offline", "probe", "verified", "same_row", "same_cover"}:
                continue
            values = nums(rows, metric)
            if metric in ("old_lo", "old_hi", "old_cover_lo", "old_cover_hi"):
                values = [v for v in values if v > 0]
            if values:
                yield [*key, metric, len(values), *percentiles(values)]


def windows():
    """Read the selection before any turn. An empty log alone cannot prove a layout change."""
    for r in read("emulator/window.csv"):
        direction = "forward" if int(r["delta"]) > 0 else "back"
        checks = array(r, "raw_checks")
        views = [int(r[f"views_{stage}"]) for stage in ("start", "quant", "raw", "final")]
        # Compare against the settled return to the same page. The initial
        # snapshot may include transient views left over from entering the book.
        restored = checks[-1:] == [2] and views[2] == views[3]
        require(min(views[0], views[3]) > views[1] and int(r["server"]) == 8, r)
        require(array(r, "subsequent_checks")[-1:] == [2], r)
        if int(r["build"]) >= 124:
            require(restored, r)
        else:
            require(not checks and views[2] == views[1], r)
        for phase, prefix, field in (("out", "", "elapsed_ms"), ("return", "return_", "return_ms")):
            ms = array(r, field)
            loads = array(r, prefix + "waits_1_based")
            require(len(ms) == int(r[prefix + "keys"]) == 6, r)
            require(len(ms) - len(loads) == int(r[prefix + "ready"]), r)
            yield [r["build"], r["run"], r["volume"], r["cycle"], direction, phase, int(restored),
                   *views, cell(int(r["native_raw_kib"]) / 1024), len(ms), len(loads),
                   ms[0], ms[1], *percentiles(ms)]


def device_timing():
    """Only pair keys to callbacks for complete sequences, including both directions."""
    fields = ("build", "book")
    source = groups([r for r in read("device/turns.csv") if r["test"] == "keys"], fields)
    marked = groups(read("device/input.csv"), fields)
    require(source.keys() == marked.keys(), "mismatched device input runs")
    for key, runs in marked.items():
        require(len(source[key]) == len(runs) == 15, key)
        by_phase = defaultdict(list)
        totals = defaultdict(list)
        complete = []
        for r, original in zip(runs, source[key]):
            require(r["group"] == original["route"], r)
            for field in ("round", "event", "period_ms", "steps", "keys", "frames", "ready",
                          "elapsed_ms", "waits_1_based"):
                require(r[field] == original[field], (field, r))
            sent, end, selected, shown, elapsed = [array(r, f) for f in (
                "send_ms", "release_ms", "selected_ms", "presented_ms", "elapsed_ms")]
            require(len(sent) == len(end) == int(r["keys"]) and sent[0] == 0, r)
            require(all(a <= b for a, b in zip(sent, end)), r)
            require(all(a <= b for a, b in zip(end, sent[1:])), r)
            require(len(selected) == len(shown) == int(r["frames"]), r)
            require([b - a for a, b in zip(selected, shown)] == elapsed, r)
            orders = array(r, "steps")
            route = "immediate" if len(orders) > 1 else ("pause" if orders[0] < 0 else "outbound")
            bucket = (r["period_ms"], route)
            totals[bucket].append(r)
            if len(sent) != len(shown):
                continue
            require(all(a <= b <= c for a, b, c in zip(sent, selected, shown)), (key, r["event"]))
            complete.extend((b-a, c-a, d-c, d-a) for a, b, c, d in zip(sent, end, selected, shown))
            start = abs(orders[0]) if route == "immediate" else 0
            for i in range(start, len(sent)):
                phase = ("first", "second")[i - start] if i - start < 2 else "later"
                by_phase[bucket, phase].append((end[i] - sent[i], selected[i] - sent[i],
                                                elapsed[i], shown[i] - sent[i]))
        for bucket, rows in totals.items():
            for phase in ("first", "second", "later"):
                values = by_phase[bucket, phase]
                yield [*key, *bucket, phase, len(rows), count(rows, "keys"), count(rows, "frames"),
                       sum(r["frames"] == r["keys"] for r in rows), len(values),
                       *(p for i in range(4) for p in percentiles([v[i] for v in values]))]
        yield [*key, "all", "all", "paired", len(runs), count(runs, "keys"), count(runs, "frames"),
               sum(r["frames"] == r["keys"] for r in runs), len(complete),
               *(p for i in range(4) for p in percentiles([v[i] for v in complete]))]


def input_timing():
    """Use only 1:1 sequences for per-key timings. Keep all sequences in the raw table."""
    for key, rows in groups(read("emulator/input.csv"), ("build", "run", "volume")).items():
        values = defaultdict(list)
        for r in rows:
            sent, end, selected, presented, elapsed = [
                array(r, k) for k in ("send_ms", "release_ms", "selected_ms", "presented_ms", "elapsed_ms")
            ]
            require(len(sent) == len(end) == int(r["keys"]) and sent[0] == 0, r)
            require(all(a <= b for a, b in zip(sent, end)), r)
            require(len(selected) == len(presented) == int(r["frames"]), r)
            require([b - a for a, b in zip(selected, presented)] == elapsed, r)
            require(len(array(r, "scan_times_ms")) == len(array(r, "windows")), r)
            if len(sent) != len(selected):
                continue
            for i in range(len(sent)):
                phase = ("first", "second", "third")[i] if i < 3 else "later"
                values[phase].append((end[i] - sent[i], selected[i] - sent[i], elapsed[i], presented[i] - sent[i]))
        for phase, matched in values.items():
            yield [*key, phase, len(rows), len(matched), count(rows, "keys") - count(rows, "frames"),
                   *(p for sample in zip(*matched) for p in percentiles(sample))]


def positions():
    for r in read("device/position.csv"):
        page, width = BOOKS[r["book"]]
        expect_back = int(width == 2 and int(r["build"]) != 114)
        require(int(r["split"]) == width - 1 and int(r["page"]) == page and int(r["bits"]) == 512, r)
        largest = max(int(r[k]) for k in ("before", "adjacent", "restored"))
        smallest = min(int(r[k]) for k in ("wrong_side", "between"))
        require(largest <= 64 and smallest > 128 and int(r["reopened"]) == expect_back, r)
        yield [r["build"], r["tag"], r["book"], page, int(width == 2), r["reopened"], largest, smallest]


def layout():
    counters = {}
    for key, rows in groups(read("emulator/layout.csv"), ("build", "scenario")).items():
        w, h = int(rows[0]["width"]), int(rows[0]["height"])
        bands = groups(rows, ("area",))
        fields = {"header": ["series", "counter", "volume"], "footer": ["time", "counter", "progress", "battery"]}
        for band, items in fields.items():
            cells = sorted(bands[band,], key=lambda r: int(r["left"]))
            require([r["item"] for r in cells] == items, (key, cells))
            boxes = [tuple(int(r[f]) for f in ("left", "top", "right", "bottom")) for r in cells]
            require(all(0 <= l < r <= w and 0 <= t < b <= h for l, t, r, b in boxes), (key, boxes))
            minimum = min(b[0] - a[2] for a, b in zip(boxes, boxes[1:]))
            require(minimum > 0, (key, boxes))
            center_offset = (boxes[1][0] + boxes[-2][2] - w) / 2
            require(abs(center_offset) <= 1, (key, band, center_offset))
            counter = boxes[1]
            # The same "8 / 64" counter is configured to 36 sp above and 8 sp below.
            # Checking only the string and anchor missed the shrink after a resize in 122.
            if int(key[0]) >= 124:
                width = counter[2] - counter[0]
                require(170 <= width <= 196 if band == "header" else 40 <= width <= 54, (key, band, counter))
            counters[key, band] = counter
            yield [*key, w, h, band, len(cells), minimum, cell(center_offset), *counter]
    for (key, band), box in counters.items():
        build, scenario = key
        if scenario.endswith("-actual"):
            require(counters[(build, scenario.replace("-actual", "-preview")), band] == box, (key, band))


def placements():
    """The real clock and battery can be wider than their preview equivalents."""
    samples = read("emulator/slots.csv")
    for (build, api), rows in groups(samples, ("build", "api")).items():
        sets = groups(rows, ("target", "stage"))
        require(api == "35" and len(sets) == 12, (build, sets.keys()))
        for target in ("tl", "tc", "tr", "bl", "bc", "br"):
            boxes = []
            for stage in ("preview", "actual"):
                elements = sets[target, stage]
                bounds = {r["item"]: tuple(int(r[k]) for k in ("left", "top", "right", "bottom"))
                          for r in elements}
                require(len(elements) == 3 and set(bounds) == {"time", "page", "battery"}, elements)
                for x, y, right, bottom in bounds.values():
                    require(0 <= x < right <= 1440 and 0 <= y < bottom <= 1920, bounds)
                x, y, right, bottom = bounds["page"]
                require(bottom < 120 if target[0] == "t" else y > 1800, bounds)
                require({"l": right < 360, "c": abs(x + right - 1440) <= 3, "r": x > 1080}[target[1]], bounds)
                for other in ("battery", "time"):
                    left, top, end, _ = bounds[other]
                    require(bottom <= top or x >= end + 6 or right + 6 <= left, bounds)
                boxes.append(bounds["page"])
            diff = max(abs(a - b) for a, b in zip(*boxes))
            expected = {"bl": 30, "br": 14} if int(build) == 125 else {}
            require(diff == expected.get(target, 0), (target, boxes))
            yield [build, api, target, *boxes[0], *boxes[1], diff]


def actions():
    for (build, api), records in groups(read("emulator/actions.csv"), ("build", "api")).items():
        stages = groups(records, ("stage",))
        for stage, controls in [("entry", ["move", "hide"]), ("move-undo", ["undo"]),
                                ("move-scrolled", ["undo"]), ("hide-undo", ["undo"]),
                                ("details", ["decrease", "increase"]), ("bottom", [])]:
            expected = {"done", "preview", "style", *controls}
            hits = [r for r in stages[stage,] if r["item"] in expected]
            require({r["item"] for r in hits} == expected and len(hits) == len(expected), (build, api, stage, hits))
            dims = [int(min(nums(hits, field))) for field in ("width_dp", "height_dp")]
            require(min(dims) >= 48, (build, api, stage, hits))
            yield [build, api, stage, len(hits), *dims]


def touch():
    for key, rows in groups(read("emulator/touch.csv"), ("build", "scenario")).items():
        cells = [r for r in rows if r["item"] == "slot"]
        if cells:
            require(len(cells) == 6 and count(cells, "selected") == 1, (key, cells))
        small = [r for r in rows if min(int(r[f]) for f in ("width_dp", "height_dp")) < 48]
        if int(key[0]) >= 124 and key[1] == "cases-short":
            # UI Automator clips the next row of the scrolling form at the fold.
            # Retain it in below_48 and enforce full targets on all primary controls.
            primary = {"move", "hide", "style", "previewTab", "done"}
            require(len(cells) == 6 and primary <= {r["item"] for r in rows}, (key, rows))
            require(all(r["item"] == "order" for r in small), (key, small))
        yield [*key, len(rows), len(cells), len(small),
               *[int(min(nums(rows, f))) for f in ("width_dp", "height_dp")],
               max((int(r["height_dp"]) for r in rows if r["item"] == "move"), default="")]


def hud():
    for (build, book), rows in groups(read("device/hud.csv"), ("build", "book")).items():
        items = {r["item"]: r for r in rows}
        require(len(items) == len(rows), build)
        def coords(row):
            return tuple(int(row[k]) for k in ("x1", "y1", "x2", "y2"))
        actual = coords(items["current_page"])
        for key, r in items.items():
            if key.endswith("_counter"):
                require(actual == coords(r), r)
            x1, y1, x2, y2 = coords(r)
            require(0 <= x1 < x2 <= 1440 and 0 <= y1 < y2 <= 1920, r)
            if key.startswith(("editor-", "choice-")):
                continue
            scale = 160 / int(r["dpi"])
            yield [build, book, key, x1, y1, cell((x2 - x1) * scale), cell((y2 - y1) * scale)]


def generated():
    data = device()
    data["trend"] = ("build book range metric unit blocks elapsed_between_centers_s first last min median max "
                     "median_slope_per_10min rising_steps", list(tail_growth()))
    data["cadence"] = ("build test book period_ms groups unpaired_groups keys_without_callback callback_pct"
                       " ready_per_key_pct " + TURN_HEADER +
                       " callback_gap_median_ms callback_gap_p95_ms callback_gap_max_ms gaps_above_1_5_periods",
                       list(cadence()))
    data["startup"] = ("build test state art metric n median p95 max", list(startup()))
    if (ROOT / "device/position.csv").is_file():
        data["position"] = ("build run book page expect_second reopened_second "
                            "largest_same_distance smallest_different_distance", list(positions()))
    if (ROOT / "device/hud.csv").is_file():
        data["hud"] = ("build book item x_px y_px width_dp height_dp", list(hud()))
    if (ROOT / "emulator/layout.csv").is_file():
        data["layout"] = ("build scenario width height area fields min_gap_px center_offset_px "
                          "page_left page_top page_right page_bottom", list(layout()))
    if (ROOT / "emulator/touch.csv").is_file():
        data["touch"] = ("build scenario controls slots below_48 min_width_dp min_height_dp move_height_dp", list(touch()))
    if (ROOT / "emulator/input.csv").is_file():
        data["input"] = ("build run volume phase groups paired_samples run_missing_callbacks "
                         "shell_median shell_p95 shell_max select_median select_p95 select_max "
                         "display_median display_p95 display_max total_median total_p95 total_max", list(input_timing()))
    data["opening-segments"] = ("build book test start end n first_ms later_median_ms later_p95_ms "
                                "later_max_ms all_median_ms all_p95_ms all_max_ms", list(opening_segments()))
    if (ROOT / "device/input.csv").is_file():
        data["device-input"] = ("build book period_ms route phase groups keys frames complete_groups paired_samples "
                                "shell_median shell_p95 shell_max select_median select_p95 select_max "
                                "display_median display_p95 display_max total_median total_p95 total_max",
                                list(device_timing()))
    if (ROOT / "emulator/window.csv").is_file():
        data["window"] = ("build run volume cycle direction phase restored_before_turn "
                          "views_start views_quant views_raw views_final native_raw_mib "
                          "frames waits first_ms second_ms median_ms p95_ms max_ms", list(windows()))
    for target in ("device", "emulator"):
        measurements = f"{target}/cache-window.csv"
        if (ROOT / measurements).is_file():
            data[f"{target}-cache-window"] = (
                "build test book opens groups windows one_each_side two_each_side original_scan "
                "snapshots off small full max_entries max_history_mib changes observed_evictions "
                "left right bitmap_count ahead binds hits ahead_binds tile_fallback error_fallback",
                list(cache_windows(measurements)),
            )
    if (ROOT / "emulator/open-recovery.csv").is_file():
        data["open-recovery"] = ("build api scenario book observations server hud requests list_503 image_503 "
                                 "image_ok webview_visible writes", list(opening_recovery()))
    if (ROOT / "emulator/opening.csv").is_file():
        data["opening"] = ("api build sample metric n median p95 max", list(cached_opening()))
    if (ROOT / "emulator/slots.csv").is_file():
        data["slots"] = ("build api target preview_left preview_top preview_right preview_bottom "
                         "left top right bottom max_delta_px", list(placements()))
    if (ROOT / "emulator/actions.csv").is_file():
        data["actions"] = ("build api stage controls min_width_dp min_height_dp", list(actions()))
    if (ROOT / "emulator/startup.csv").is_file():
        data["emulator-startup"] = ("build art mode metric n median p95 max", list(emulator_startup()))
    if (ROOT / "emulator/uncached.csv").is_file():
        data["uncached"] = ("build art latency_ms metric n median p95 max", list(emulator_startup(True)))
    data["emulator"] = ("build mode api volume " + TURN_HEADER +
                        " pss_median_mib pss_p95_mib pss_max_mib requests images patch errors decodes binds hits "
                        "server_mismatches_at_capture bitmap_results bitmap_total_mib ahead_binds max_history_mib",
                        list(simulator()))
    if (ROOT / "device/first-opens.csv").is_file():
        data["first-opens"] = ("build book metric n median p95 max", list(first_opens()))
    if (ROOT / "emulator/latency.csv").is_file():
        data["latency"] = ("build api delay_ms volume period_ms " + TURN_HEADER +
                           " chart_or_hud_mismatches pending_sync final_hud final_server "
                           "trial_requests trial_patch trial_errors trial_images unique_images furthest_page",
                           list(latency()))
    if (ROOT / "emulator/cache.csv").is_file():
        data["cache"] = ("build mode volume delay_ms limit_mib " + TURN_HEADER +
                         " images unique_pages repeats patch reopen_lists reopen_images", list(cache_pressure()))
    if (ROOT / "emulator/regions.csv").is_file():
        data["regions"] = ("build mode volume images samples missed_polls interrupted " + TURN_HEADER +
                           " peak_pss_mib peak_native_mib peak_java_mib peak_graphics_mib peak_swap_mib"
                           " peak_rss_mib min_available_mib", list(png_regions()))
        data["regions-warm"] = ("build volume format runs samples " + TURN_HEADER +
                                " median_peak_pss_mib max_peak_pss_mib median_peak_native_mib max_peak_native_mib"
                                " median_peak_rss_mib max_peak_rss_mib", list(warm_regions()))
    if (ROOT / "emulator/series.csv").is_file():
        data["series"] = ("build cycles book_requests failed_series successful_series retry_shown", list(series_errors()))
    if (ROOT / "device/shelf-idle.csv").is_file():
        data["shelf-idle"] = ("build scene seconds cpu_ms cpu_ms_per_s start_pss_mib end_pss_mib "
                              "responses transport_failures hot_ms", list(shelf_idle()))
    if (ROOT / "device/network.csv").is_file():
        data["network"] = ("build test book seconds valid rx_kib tx_kib bytes_per_s packets", list(network()))
    if (ROOT / "device/render.csv").is_file():
        data["render"] = ("build book action samples frames jank jank_pct median_bucket_ms p95_bucket_ms max_bucket_ms "
                          "missed_vsync high_input_latency slow_ui slow_uploads slow_draw missed_deadline", list(rendering()))
    for name, (header, values) in data.items():
        sink = io.StringIO()
        writer = csv.writer(sink, lineterminator="\n")
        writer.writerow(header.split())
        for row in values:
            require(len(row) == len(header.split()), (name, row))
            writer.writerow(row)
        yield ROOT / "summary" / (name + ".csv"), sink.getvalue()


def pixel_delta(first, second, gravity, crop):
    args = ["magick", str(first), str(second), "-gravity", gravity, "-crop", crop, "+repage",
            "-colorspace", "Gray", "-compose", "Difference", "-composite",
            "-format", "%[fx:mean] %[fx:maxima]", "info:"]
    return tuple(map(float, subprocess.check_output(args, text=True).split()))


def check_retries():
    for (api, build, volume), records in groups(read("emulator/retries.csv"), ("api", "build", "volume")).items():
        phases = ["last", "first", "second", "back", "retried", "next"]
        if (api, build) == ("26", "122"):
            phases = phases[:2]
        require([r["phase"] for r in records] == phases, (api, build, volume))
        require(nums(records, "cumulative_503") == sorted(nums(records, "cumulative_503")), records)
        for ix, row in enumerate(records):
            require(int(row["retry_count"]) == int(ix in (1, 2, 3)), row)
            require(int(row["frame_page"]) == (12 if ix < 4 else 13), row)
            if ix < 4:
                require(int(row["server_page"]) == 8 and int(row["cumulative_503"]) > 0, row)
            if ix == 5:
                require(int(row["server_page"]) == 13, row)


def check_screens():
    checker = ROOT.parents[2] / "tools/check_qa_chart.py"
    seen = set()
    for row in read("emulator/charts.csv"):
        name = row["file"]
        require(re.fullmatch(r"api(26|35)-[a-f0-9]{8}-[a-z0-9-]+\.png", name) and name not in seen, name)
        seen.add(name)
        command = [sys.executable, "-B", str(checker), str(ROOT / "emulator" / name),
                   row["volume"], row["page"]]
        if row["half"]:
            command.extend(("--half", row["half"]))
        if name.endswith("-strip-restored.png"):
            # The top page occupies the first 720 x 960 px of this continuous view.
            with tempfile.TemporaryDirectory() as temp:
                page = Path(temp) / "first.png"
                subprocess.run(["magick", command[3], "-crop", "720x960+0+0", "+repage", str(page)], check=True)
                command[3] = str(page)
                result = subprocess.run(command, text=True, capture_output=True)
        else:
            result = subprocess.run(command, text=True, capture_output=True)
        require(result.returncode == 0, (name, result.stdout, result.stderr))
    require(seen, "no charts")
    print("Verified", len(seen), "synthetic charts")
    check_retries()
    images = ROOT / "emulator"
    if (images / "slots.csv").exists():
        for build, api, slot, *coords in placements():
            number = ("tl", "tc", "tr", "br", "bl", "bc").index(slot) + 1
            if build == "125" and number not in (4, 5):
                continue
            prefix = {"125": "34a14906", "126": "552f92b7", "129": "c8234ded"}[build]
            preview = images / f"api{api}-{prefix}-place-preview-{number}.png"
            actual = images / f"api{api}-{prefix}-place-{number}.png"
            x, y, right, bottom, delta = coords[4:]
            region = f"{right-x}x{bottom-y}+{x}+{y}"
            mean, peak = pixel_delta(actual, preview, "NorthWest", region)
            if delta:
                require(build == "125" and mean > .08 and peak == 1, (build, slot, mean, peak))
            else:
                require((mean, peak) == (0, 0), (build, slot, mean, peak))
            print("Page position", build, slot, "max shift", delta, "px, mean difference", mean)
    for actual in sorted(images.glob("api*-????????-actual.png")):
        preview = actual.with_name(actual.name.replace("-actual.png", "-preview.png"))
        require(pixel_delta(actual, preview, "South", "185x46+0+0") == (0.0, 0.0), actual.name)
        print("Preview counter aligned", actual.name)
    for actual in sorted(images.glob("api35-????????-both-actual.png")):
        preview = actual.with_name(actual.name.replace("-actual.png", "-preview.png"))
        # Same regular-font 1440 x 1920 settings as the two regular-* bounds.
        for edge, crop in (("North", "186x86+0+11"), ("South", "124x22+0+22")):
            require(pixel_delta(actual, preview, edge, crop) == (0.0, 0.0), (actual.name, edge))
        print("Both custom counters aligned", actual.name)
    for source in sorted(images.glob("api*-????????-held-source.png")):
        regression = source.name.split("-")[1] == "ac888e44"
        phases = ["first"] if regression else ["first", "second", "back"]
        for phase in phases:
            after = source.with_name(source.name.replace("-source.png", "-" + phase + ".png"))
            crops = [("Center", "100%x64%+0+0"), ("South", "100%x8%+0+56"),
                     ("NorthWest", "18%x14%+0+0"), ("NorthEast", "18%x14%+0+0")]
            deltas = [pixel_delta(source, after, anchor, rect) for anchor, rect in crops]
            if regression:
                require(max(peak for _, peak in deltas) == 1, after.name)
            else:
                require(all(mean < .005 and peak < .08 for mean, peak in deltas), (after.name, deltas))
            print("Known regression" if regression else "Retained margins", after.name, max(deltas))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true")
    parser.add_argument("--screens", action="store_true", help="Check synthetic page numbers and sides with ImageMagick 7")
    args = parser.parse_args()
    files = list(generated())
    for path, contents in files:
        if args.write:
            path.parent.mkdir(exist_ok=True)
            path.write_text(contents, encoding="utf-8")
        require(contents == path.read_text(encoding="utf-8"), path.name)
    print("Verified", len(files), "summary tables")
    if args.screens:
        check_screens()
    manifest = ROOT / "SHA256SUMS.txt"
    if not args.write and manifest.exists():
        for line in manifest.read_text(encoding="utf-8").splitlines():
            digest, relative = line.split("  ", 1)
            file = ROOT / relative
            require(ROOT in file.resolve().parents and hashlib.sha256(file.read_bytes()).hexdigest() == digest, relative)
        print("Verified evidence checksums")


if __name__ == "__main__":
    main()
