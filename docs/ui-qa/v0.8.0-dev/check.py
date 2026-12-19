"""Recompute the 0.8.0-dev measurements from the public, anonymized CSV files."""

import csv
import json
from collections import defaultdict
from math import ceil
from pathlib import Path
from statistics import median

DATA = Path(__file__).resolve().parent / "measurements"


def read(name):
    with (DATA / (name + ".csv")).open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream))


def index(rows, *names):
    result = defaultdict(list)
    for row in rows:
        result[tuple(row[k] for k in names)].append(row)
    return result


def verify(condition, location):
    if not condition:
        raise ValueError(location)


def p95(values):
    return sorted(values)[ceil(len(values) * .95) - 1]


def numbers(rows, col):
    return [int(row[col]) for row in rows]


def build():
    suites = read("unit-tests")
    verify(len(suites) == len({(r["module"], r["suite"]) for r in suites}) == 125, "test suites")
    for (module,), rows in index(suites, "module").items():
        verify(sum(numbers(rows, "tests")) == {"app": 710, "core/common": 26}[module], module)
    for result in ("failures", "errors", "skipped"):
        verify(all(n == 0 for n in numbers(suites, result)), result)
    counts = {k: sum(numbers(v, "count")) for k, v in index(read("lint"), "module", "level").items()}
    verify(counts == {("app", "Warning"): 251, ("app", "Hint"): 20, ("settings-entry", "Warning"): 9}, "lint")
    before, after, entry = read("packages")
    verify([p["build"] for p in (before, after, entry)] == ["0.7.2", "0.8.0-dev", "settings 1.2"], "packages")
    for pkg in (before, after):
        verify(pkg["architecture"] == "arm64-v8a armeabi-v7a" and pkg["dex"] == "4", pkg["build"])
    libraries = index(read("native-libraries"), "build")
    for pkg in (before, after):
        contents = libraries[(pkg["build"],)]
        verify(len(contents) == int(pkg["nativeCount"]), (pkg["build"], "native count"))
        verify(sum(numbers(contents, "compressed")) == int(pkg["native"]), (pkg["build"], "native bytes"))
        arm32 = [r for r in contents if r["abi"] == "armeabi-v7a"]
        verify(numbers(arm32, "min_align").count(4096) == 9, (pkg["build"], "32-bit layout"))
    for name in ("0.7.2", "0.8.0-dev", "0.8.0-dev-114"):
        arm64 = [r for r in libraries[(name,)] if r["abi"] == "arm64-v8a"]
        verify(len(arm64) == 14 and min(numbers(arm64, "min_align")) >= 16384, (name, "64-bit layout"))
        verify(all(r["congruent16k"] == "True" for r in arm64), (name, "segment offsets"))
    pairs = list(zip(libraries[("0.7.2",)], libraries[("0.8.0-dev",)]))
    for old, new in pairs:
        for k in ("library", "abi", "sha256_without_build_id"):
            verify(old[k] == new[k], (old["library"], k))
    verify(sum(a["sha256"] != b["sha256"] for a, b in pairs) == 8, "library build IDs")
    print("unit tests", sum(numbers(suites, "tests")), "lint", counts,
          "reader bytes saved", int(before["apk"]) - int(after["apk"]))


def sequence():
    # One physical page can have two distinct reading positions.
    samples = index(read("turns"), "test")
    baseline = samples[("warm072",)]
    expected = {
        "33-1": [42, 32, 42, 32, 34, 32],
        "36-1": [18, 8, 18, 8, 10, 8],
        "38-1": [18, 8, 18, 8, 10, 8],
        "35-1": [8, 9, 8, 8, 13, 8, 13, 8, 8],
        "37-1": [8, 8, 15, 8, 7, 7],
    }
    verify(len(baseline) == 33, "baseline length")
    for book, pages in expected.items():
        verify(numbers([r for r in baseline if r["book"] == book], "verified_page") == pages, book)
    columns = ("book", "group", "directions", "period_ms", "verified_page")
    for name in ("vall", "shipall", "localeall", "edgeall"):
        other = samples[(name,)]
        verify(len(other) == len(baseline), name)
        for ref, curr in zip(baseline, other):
            verify(all(ref[c] == curr[c] for c in columns), (name, ref["book"], ref["group"]))
    for name in ("warm072", "shipall", "localeall", "edgeall"):
        records = samples[(name,)]
        intervals = [int(x) for r in records for x in r["interval_ms"].split()]
        verify(len(intervals) == 233, (name, "input count"))
        # Keep the two host scheduling outliers visible when comparing identical key sequences.
        outside = [(r["book"], r["group"], int(t)) for r in records for t in r["interval_ms"].split()
                   if not 290 <= int(t) <= 310]
        verify(outside == ([("38-1", "5", 311), ("38-1", "5", 288)] if name == "edgeall" else []),
               (name, "input pacing"))
        periods = [r["book"] for r in records for t in r["elapsed_ms"].split() if int(t) >= 300]
        verify(periods == (["38-1"] * 30 if name == "warm072" else []), (name, "callbacks >= 300 ms"))
        print(name, "300 ms or slower", len(periods), "intervals", len(intervals), min(intervals), max(intervals))
    for name in ("vsettle", "edgesettle"):
        verify(numbers(samples[(name,)], "verified_page") == expected["35-1"] * 3, (name, "split endpoints"))
    for name in ("vsustain", "shipcycle", "edgecycle"):
        verify(numbers(samples[(name,)], "verified_page") == [40, 8] * 5, name)
    for name in ("vvolumes", "shipvolumes", "edgevolumes"):
        verify(numbers(samples[(name,)], "verified_page") == [24, 44, 64] + [22, 43, 64] * 2 + [15], name)
    for name in ("vlifecycle", "shiptrim", "edgetrim"):
        verify(numbers(samples[(name,)], "verified_page") == [9, 8, 8], name)


def turns():
    fields = ("test", "run", "book")
    groups = index(read("turns"), *fields)
    totals = index(read("totals"), *fields)
    expected = {"shipall": 266, "localeall": 266, "vall": 266, "vsustain": 320, "vvolumes": 200, "vsettle": 180,
                "shipcycle": 320, "shipvolumes": 200, "shipdelay": 128, "shiptrim": 6,
                "edgeall": 266, "edgecycle": 320, "edgevolumes": 200, "edgetrim": 6, "edgesettle": 180}
    verify(groups.keys() == totals.keys(), "missing turn summary")
    verify(set(expected) <= {k[0] for k in groups}, "missing run")
    for key, rows in groups.items():
        total, = totals[key]
        elapsed = []
        for i, row in enumerate(rows, 1):
            times = list(map(int, row["elapsed_ms"].split()))
            keys = sum(abs(int(v)) for v in row["directions"].split())
            verify(int(row["group"]) == i and int(row["keys"]) == keys, (key, i))
            verify(len(row["interval_ms"].split()) == keys - 1, (key, i, "input count"))
            verify(0 < int(row["verified_page"]) <= 64, (key, i, "end page"))
            verify(0 <= int(row["ready"]) <= len(times) == int(row["frames"]), (key, i, "callbacks"))
            elapsed.extend(times)
        derived = {c: sum(numbers(rows, c)) for c in ("frames", "ready", "cpu_ms", "gets", "images", "writes")}
        derived.update(
            n=sum(numbers(rows, "keys")), endpoints=len(rows), bad=0,
            median=median(elapsed), p95=p95(elapsed), max=max(elapsed),
            pss_mib=round(max(numbers(rows, "pss_kib")) / 1024, 1),
            swap_mib=round(max(numbers(rows, "swap_pss_kib")) / 1024, 2),
            min_mem_mib=round(min(numbers(rows, "available_kib")) / 1024, 1),
        )
        for name, result in derived.items():
            verify(float(total[name]) == result, (key, name, result))
    for (name,), rows in index(read("turns"), "test").items():
        times = [int(v) for r in rows for v in r["elapsed_ms"].split()]
        if name in expected:
            verify(sum(numbers(rows, "keys")) == expected[name], (name, "key count"))
        if name in ("shipall", "vall", "vsustain", "vvolumes", "localeall", "edgeall"):
            verify(len(times) == sum(numbers(rows, "ready")) == expected[name], (name, "ready frames"))
        print(name, "keys", sum(numbers(rows, "keys")), "callbacks", len(times),
              "ready", sum(numbers(rows, "ready")), "median", median(times), "p95", p95(times))


def reader_events():
    runs = index(read("reader-events"), "test")
    verify(set(runs) == {("vall",), ("vpair",), ("shipall",), ("localeall",), ("edgeall",)}, "reader log groups")
    for (name,), records in runs.items():
        verify(numbers(records, "seq") == list(range(1, len(records) + 1)), (name, "event order"))
        for (size,), events in index(records, "source_px").items():
            decodes = [r for r in events if r["event"] == "decode"]
            windows = [r for r in events if r["event"] == "window"]
            verify(len(decodes) + len(windows) == len(events), (name, size, "event type"))
            verify(all(r["valid"] == r["allowed"] == "true" for r in decodes), (name, size, "decode"))
            for event in windows:
                verify(event["window"] in ("1", "2"), (name, size, "window"))
                if event["window"] == "2":
                    margin = int(event["available_bytes"]) - int(event["low_memory_bytes"])
                    verify(event["eligible"] == "true" and margin >= 1024**3, (name, size, "expansion"))
            if size == "3072x4096":
                verify(len(windows) == (171 if name == "vpair" else 57), (name, size, "window updates"))
                verify(all(r["window"] == "2" for r in windows), (name, size, "large portrait"))
            if decodes:
                times = numbers(decodes, "decode_ms")
                print(name, size, "decodes", len(times), "median", median(times), "p95", p95(times),
                      "max", max(times), "window 1/2", numbers(windows, "window").count(1),
                      numbers(windows, "window").count(2))


def activity():
    samples = index(read("activity-5s"), "test")
    windows = read("activity")
    verify({(item["test"],) for item in windows} == samples.keys(), "activity windows")
    for item in windows:
        name = item["test"]
        points = samples[(name,)]
        verify(len(points) == 13, (name, "sample count"))
        verify(all(abs(float(p["second"]) - 5 * i) < 1 for i, p in enumerate(points)), (name, "sampling"))
        verify(all(p["ac"] == "true" for p in points), (name, "external power"))
        verify(float(points[-1]["second"]) == float(item["seconds"]), (name, "time"))
        for metric in ("cpu_ms", "diagnostic_dispatches"):
            verify(points[-1][metric] == item[metric], (name, metric))
        if item["gets"] and item["writes"]:
            verify(int(item["gets"]) + int(item["writes"]) == int(item["requests"]), (name, "requests"))
    tests = {row["test"]: row for row in windows}
    for name in ("steady072-turns", "shipsteady-turns", "locsteady-turns", "edgesteady-turns"):
        row = tests[name]
        verify(row["images"] == "0", (name, "prewarmed"))
        verify(len({r["charge_counter_raw"] for r in samples[(name,)]}) == 1, (name, "battery counter"))
        print(name, "cpu ms", row["cpu_ms"], "gets", row["gets"], "images", row["images"], "writes", row["writes"])


def startup():
    groups = index(read("startup"), "test")
    for name in ("before-startup", "shipraw-startup", "shipverify-startup", "lraw-startup", "lverify-startup",
                 "eraw-startup", "everify-startup"):
        verify(len(groups[(name,)]) == 7, (name, "cold launches"))
        if name != "before-startup":
            verify(numbers(groups[(name,)], "requests") == [4] * 7, (name, "request count"))
    for build in ("vbase", "v112", "lb072", "lb113", "eb072", "eb114"):
        for mode in ("verify", "speed", "speed-profile"):
            name = f"release-{build}-{mode}"
            rows = groups[(name,)]
            verify(len(rows) == (15 if mode == "speed-profile" else 9), (name, "sample size"))
            verify(all(r["art"] == mode and r["requests"] == "3" for r in rows), (name, "conditions"))
    for build in ("ex072", "ex114"):
        name = f"release-{build}-speed-profile"
        trials = groups[(name,)]
        verify(len(trials) == 40, (name, "repeat sample size"))
        verify(all(r["art"] == "speed-profile" and r["requests"] == "3" for r in trials),
               (name, "repeat conditions"))
    events = index(read("startup-events"), "test")
    expected = {k for k in groups if k[0].startswith(("release-eb", "release-ex"))}
    verify(set(events) == expected, "matching system launches")
    for case, stages in events.items():
        verify(len(stages) == len(groups[case]), (case, "launch count"))
        for r, detail in zip(groups[case], stages):
            verify(r["run"] == detail["run"] and r["total_ms"] == detail["total_ms"], (case, "launch match"))
            phases = [int(detail[k]) for k in ("pre_start_ms", "bind_ms", "to_recent_ms", "after_recent_ms")]
            verify(sum(phases) == int(r["total_ms"]) and min(phases[1:]) >= 0, (case, r["run"], "timings"))
    for (name,), rows in groups.items():
        times = numbers(rows, "total_ms")
        verify(numbers(rows, "run") == list(range(1, len(rows) + 1)), (name, "order"))
        print(name, "n", len(times), "median", median(times), "p95", p95(times))


def retention():
    runs = index(read("reopen"), "test")
    verify(set(runs) == {("leak110",), ("fix2",), ("verified",), ("ship",), ("locale",), ("edgefinal",)}, "open/exit tests")
    expected_steps = ["shelf"]
    for n in range(1, 7):
        expected_steps.extend([f"open-{n}", f"exit-{n}"])
    expected_steps.append("idle")
    for (name,), rows in runs.items():
        verify([r["step"] for r in rows] == expected_steps, (name, "six open/exit rounds"))
        exits = [r for r in rows if r["step"].startswith("exit-")]
        if name in ("fix2", "verified", "ship", "locale", "edgefinal"):
            verify(numbers(exits, "activities") == [1] * 6, (name, "retained activities"))
            verify(numbers(exits, "views") == [10] * 6, (name, "retained views"))
            verify(int(rows[-1]["activities"]) == 1, (name, "idle activity count"))
        print(name, "exit activities", numbers(exits, "activities"),
              "native MiB", [round(n / 1024, 1) for n in numbers(exits, "native_kib")])


def progress():
    groups = index(read("open-exit"), "test", "action")
    for name in ("warm072", "finalall", "vall", "shipall", "localeall", "edgeall"):
        exits = groups[(name, "exit")]
        verify([row["book"] for row in exits] == ["33-1", "36-1", "38-1", "35-1", "37-1"], name)
        verify(numbers(exits, "server_page") == [32, 8, 8, 8, 7], (name, "server pages"))
        verify(all(row["completed"] == "False" for row in exits), (name, "completion"))
    for name in ("volumesfinal", "vvolumes", "shipvolumes", "edgevolumes"):
        exits = groups[(name, "exit")]
        verify(numbers(exits, "server_page") == [64, 64, 64, 15], (name, "volume progress"))
        verify([r["completed"] for r in exits] == ["True"] * 3 + ["False"], name)
        verify(len(groups[(name, "next")]) == 3, (name, "transitions"))
    for name in ("shipcycle", "shipdelay", "shiptrim", "vsustain", "vlifecycle", "vsettle",
                 "edgecycle", "edgetrim", "edgesettle"):
        exits = groups[(name, "exit")]
        verify(len(exits) == (3 if name in ("vsettle", "edgesettle") else 1), (name, "exits"))
        verify(all(r["server_page"] == "8" and r["completed"] == "False" for r in exits), name)
    lifecycle = index(read("lifecycle"), "test")
    verify(set(lifecycle) == {("lifecycle",), ("vlifecycle",), ("shiptrim",), ("edgetrim",)}, "trim tests")
    for (name,), rows in lifecycle.items():
        verify([r["phase"] for r in rows] == ["before", "after-trim", "page-9", "page-8", "resumed"], name)
        verify(numbers(rows, "holders") == [5, 3, 5, 5, 5], (name, "low memory"))


def recovery():
    trials = index(read("recovery"), "test")
    verify(set(trials) == {("dev23low",), ("acceptednet",), ("r111low",), ("r111net",),
                           ("shlow",), ("shnet",), ("edge26net",), ("edge35net",)}, "network trials")
    for (name,), rows in trials.items():
        steps = ["open", "twelve", "waiting", "back", "again", "further", "return", "retry"]
        verify([r["stage"] for r in rows[:8]] == steps, (name, "navigation"))
        verify(numbers(rows[:8], "shown_page") == [8] + [12] * 6 + [13], (name, "retained page"))
        verify([r["stage"] for r in rows[8:]] == ["at_start", "after_exit", "confirmed"], name)
        verify(numbers(rows[8:], "server_page") == [8, 8, 13], (name, "server recovery"))
        print(name, "API", rows[0]["api"], "held 12, retried 13, server 13")


def settling():
    for sample, test in (("settling", "vsettle"), ("settling-edge", "edgesettle")):
        verify({r["test"] for r in read(sample)} == {test}, sample)
        groups = index(read(sample), "run")
        verify(set(groups) == {("1",), ("2",), ("3",)}, "split rounds")
        for (run,), rows in groups.items():
            verify(len(rows) == 5, (run, "post-exit points"))
            for target, r in zip([3, 5, 8, 12, 16], rows):
                verify(abs(float(r["second"]) - target) < 1, (run, "sample time", target))
            print(test, run, "post-exit native MiB", [round(n / 1024, 1) for n in numbers(rows, "native_kib")])
    turns_by_test = index(read("turns"), "test", "book")
    for name in ("warm072", "shipall", "vsettle", "localeall", "edgeall", "edgesettle"):
        samples = [list(map(int, r["elapsed_ms"].split())) for r in turns_by_test[(name, "35-1")]]
        first = [x[0] for x in samples]
        rest = [n for x in samples for n in x[1:]]
        print(name, "split first median", median(first), "following", len(rest), "p95", p95(rest))


def link_delay():
    frames = index(read("turns"), "test", "run", "book", "group")
    traces = index(read("load-trace"), "test", "run", "book", "group")
    for key, group in frames.items():
        r, = group
        if r["test"] in ("edgesettle", "vsettle") and int(r["frames"]) > int(r["ready"]):
            verify(key in traces, (key, "missing loading trace"))
    for key, rows in traces.items():
        group, = frames[key]
        verify(numbers(rows, "callback") == list(range(1, len(rows) + 1)), (key, "callback order"))
        verify(numbers(rows, "elapsed_ms") == list(map(int, group["elapsed_ms"].split())), (key, "times"))
        verify(all(r["stage"] in ("ready-turn", "load-turn") for r in rows), (key, "callback stage"))
        verify(sum(r["stage"] == "ready-turn" for r in rows) == int(group["ready"]), (key, "ready"))
    network = read("delayed")
    verify(numbers(network, "group") == list(range(1, 7)), "delay group order")
    verify(numbers(network, "delay_ms") == [0, 500, 500, 500, 500, 0], "synthetic delay")
    verify(numbers(network, "target_page") == [40, 56, 40, 56, 40, 8], "delay endpoints")
    for row in network:
        key = ("shipdelay", "0", "38-1", row["group"])
        group, = frames[key]
        verify(row["target_page"] == group["verified_page"], (key, "rendered target"))
        verify(len(row["images_seen"].split()) == int(group["images"]), (key, "request sampling"))
        print("delay", row["delay_ms"], "group", row["group"], "images", group["images"],
              "ready", group["ready"], "callbacks", group["frames"])


def slow_connection():
    pilot = read("delay-900")
    verify(numbers(pilot, "group") == [2, 3] and numbers(pilot, "period_ms") == [300, 650], "pilot pacing")
    verify(numbers(pilot, "frames") == [7, 16] and numbers(pilot, "ready") == [6, 16], "pilot readiness")
    verify(numbers(pilot, "verified_page") == numbers(pilot, "server_page") == [34, 50], "pilot pages")
    verify(all(r["book"] == "36-1" and r["delay_ms"] == "900" and r["keys"] == "16" for r in pilot),
           "pilot samples")
    verify(all(r["exit_page"] == "8" and r["exit_completed"] == "False" for r in pilot), "pilot exit")
    for r in pilot:
        verify(len(r["elapsed_ms"].split()) == len(r["stages"].split()) == int(r["frames"]) and
               r["stages"].split().count("ready-turn") == int(r["ready"]), "pilot callbacks")
    runs = index(read("latency"), "test")
    controls = index(read("latency-control"), "test")
    timing = index(read("latency-timing"), "test")
    for tag in ("edgechecka", "edgecheckb"):
        samples = timing[(tag,)]
        verify(numbers(samples, "page") == list(range(23, 35)), (tag, "diagnostic pages"))
        for point in samples:
            received, selected = int(point["file_ready_ms"]), int(point["selected_ms"])
            verify(point["book"] == runs[(tag,)][0]["book"], (tag, "diagnostic book"))
            verify(int(point["start_ms"]) <= int(point["network_ms"]) <= received <= selected,
                   (tag, "diagnostic event order"))
            verify(selected - received == int(point["before_selection_ms"]), (tag, "file lead"))
            verify(int(point["already_running"]) < 4, (tag, "transfer ceiling"))
        lead = numbers(samples, "before_selection_ms")
        print(tag, "file ready before selection, ms", min(lead), max(lead))
    expected = {
        "locale": ("edgebasea", "edgebaseb", "edgebigbase"),
        "edgedraft": ("edgedrafta", "edgedraftb", "edgebigtrial"),
        "edgecheck": ("edgechecka", "edgecheckb"),
        "edgeverify": ("edgeverifya",),
        "edgefinal": ("edgefinala", "edgefinalb", "edgebigfinal", "edgefinalc", "edgefinald",
                      "edgefinale", "edgebigclean"),
    }
    delays = {"edgefinalc": 500, "edgefinald": 0, "edgefinale": 950, "edgebigclean": 0}
    verify(controls.keys() == runs.keys() == {(t,) for tags in expected.values() for t in tags}, "delay trials")
    verify(len({r[0]["book"] for r in runs.values()}) == len(runs), "fresh trial books")
    for build, tags in expected.items():
        hashes = set()
        for name in tags:
            a, b = runs[(name,)]
            start, end = controls[(name,)]
            hashes.add(start["apk_sha256"])
            verify(start["apk_sha256"] == end["apk_sha256"] and len(start["apk_sha256"]) == 64, name)
            verify(start["version"] == "0.8.0-dev-" + ("114" if build == "edgefinal" else "113"), name)
            rows = [start, a, b, end]
            verify(all(r["build"] == build and r["book"] == a["book"] for r in rows), (name, "sample"))
            verify(numbers(rows, "group") == [1, 2, 3, 4], name)
            verify(numbers(rows, "keys") == [10, 16, 16, 42], name)
            verify(numbers(rows, "verified_page") == [18, 34, 50, 8], (name, "page images"))
            verify(numbers([a, b], "server_page") == [34, 50] and end["exit_page"] == "8", (name, "server"))
            verify(all(r["completed"] == "False" for r in rows), (name, "completion"))
            for r in rows:
                stamps = [int(t) for t in r["interval_ms"].split()]
                period = int(r.get("period_ms", r.get("period")))
                verify(period == (650 if r is b else 300), (name, "input cadence"))
                verify(len(stamps) == int(r["keys"]) - 1, (name, "input count"))
                outside = [(i, t) for i, t in enumerate(stamps, 1) if abs(t - period) > 10]
                # A paired deviation occurred in the return leg, after removing the injected delay.
                expected_outside = [(7, 319), (8, 288)] if name == "edgefinala" and r is end else []
                verify(outside == expected_outside, (name, r["group"], "input intervals", outside))
                times = list(map(int, r["elapsed_ms"].split()))
                verify(0 <= int(r["ready"]) <= len(times) == int(r["frames"]) <= int(r["keys"]), name)
            for r in (a, b):
                stages = r["stages"].split()
                verify(set(stages) <= {"ready-turn", "load-turn"} and len(stages) == int(r["frames"]), name)
                verify(stages.count("ready-turn") == int(r["ready"]), name)
                verify(int(r["delay_ms"]) == delays.get(name, 900), name)
                verify(int(r["height_px"]) == (4096 if "big" in name else 3328), name)
                verify(r["verified_early"] == "True" and r["verified_page"] == r["target"], name)
                verify(int(r["target"]) - int(r["start"]) == int(r["keys"]), name)
            fast = list(map(int, a["images"].split()))
            slow = list(map(int, b["images"].split()))
            verify(int(a["highest_before"]) == 22 and int(b["highest_before"]) == max(fast), name)
            verify(max(fast) in (38, 39) and sorted(fast + slow) == list(range(23, 55)), (name, "requests"))
        verify(len(hashes) == 1, (build, "one APK per build"))
        groups = [runs[(t,)][0] for t in tags if t not in delays]
        elapsed = [int(x) for r in groups for x in r["elapsed_ms"].split()]
        print(build, "900 ms delay at 300 ms/turn", "keys", sum(numbers(groups, "keys")),
              "callbacks", len(elapsed), "ready", sum(numbers(groups, "ready")),
              "p95 of callbacks", p95(elapsed), "last callback ms", [r["elapsed_ms"].split()[-1] for r in groups])


def slow_reading():
    trials = index(read("slow"), "test")
    for name, start, steps in (("vread15", 32, 10), ("vbig15", 8, 24)):
        rows = trials[(name,)]
        verify(numbers(rows, "turn") == list(range(1, 2 * steps + 1)), (name, "turns"))
        expected = [start + min(i, steps * 2 - i) for i in range(1, steps * 2 + 1)]
        verify(numbers(rows, "verified_page") == expected, (name, "chart"))
        verify(numbers(rows, "server_page") == expected, (name, "server progress"))
        verify(all(r["ac"] == "true" and r["completed"] == "False" for r in rows), (name, "conditions"))
        verify(all(abs(float(r["at_seconds"]) - i * 15) < 3 for i, r in enumerate(rows)), (name, "pacing"))
        print(name, "cpu ms", sum(numbers(rows, "cpu_ms")), "gets", sum(numbers(rows, "gets")),
              "writes", sum(numbers(rows, "writes")), "ready", sum(numbers(rows, "ready")),
              "p95", p95(numbers(rows, "elapsed_ms")), "server matches", sum(
                  r["verified_page"] == r["server_page"] for r in rows))


def review():
    html = (DATA.parent / "report.html").read_text(encoding="utf-8")
    data, _ = json.JSONDecoder().raw_decode(html.split("const data=", 1)[1])
    digests = {r["apk_sha256"] for r in read("latency-control") if r["build"] == "edgefinal"}
    verify(len(digests) == 1 and next(iter(digests)) in html, "report APK")
    books = ["33-1", "36-1", "38-1", "35-1", "37-1"]
    summaries = index(read("totals"), "test")
    verify(len(data["frames"]) == len(books), "reported sample types")
    for side, test in enumerate(("warm072", "edgeall")):
        results = summaries[(test,)]
        verify([r["book"] for r in results] == books, (test, "book order"))
        for r, chart in zip(results, data["frames"]):
            verify(chart["n"] == int(r["n"]), (test, r["book"], "turn count"))
            for value in ("p95", "ready", "images"):
                verify(chart[value][side] == int(r[value]), (test, value))
            verify(chart["cpu"][side] == int(r["cpu_ms"]) / 1000, (test, "CPU"))
            verify(chart["pss"][side] == float(r["pss_mib"]), (test, "PSS"))
    windows = {r["test"]: r for r in read("activity")}
    tests = [("steady072-turns", "edgesteady-turns"), ("steady072-visible", "edgesteady-visible"),
             ("baseline-home", "edgehome"), ("baseline-bg", "edgebg")]
    verify(len(data["activity"]) == len(tests), "reported activity types")
    for plot, sources in zip(data["activity"], tests):
        for key, name in zip(("before", "after"), sources):
            verify(plot[key] == [int(windows[name][k]) for k in ("cpu_ms", "diagnostic_dispatches", "requests")],
                   (name, "activity comparison"))
    for case in data["cases"]:
        for pic in case["pics"]:
            path = DATA.parent / pic["src"]
            verify(path.parent in (DATA.parent / "device", DATA.parent / "emulator"), case["name"])
            verify(path.suffix == ".png" and pic["hash"] in path.name and path.is_file(), pic["src"])
    print("review checked", len(data["cases"]), "cases", sum(len(c["pics"]) for c in data["cases"]), "pictures")


if __name__ == "__main__":
    build()
    turns()
    sequence()
    reader_events()
    activity()
    startup()
    retention()
    progress()
    recovery()
    settling()
    link_delay()
    slow_connection()
    slow_reading()
    review()
