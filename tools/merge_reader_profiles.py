"""Merge AndroidX text profiles recorded on clean and configured Minkon AVDs."""
import argparse
from pathlib import Path
import re

DEFAULT_OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/baselineProfiles"
PROJECT = ("Lapp/mihonsy/", "Leu/kanade/", "Ltachiyomi/", "Lmihon/")
RULE = re.compile(r"([HSP]*)(L[^ ;]+;(?:->[^ (]+\(\S*\)\S+)?)")


def read(paths):
    rules = {}
    for file in paths:
        for number, line in enumerate(file.read_text(encoding="utf-8").splitlines(), 1):
            if not line or line.startswith("#"):
                continue
            match = RULE.fullmatch(line)
            if not match or bool(match[1]) != ("->" in match[2]):
                raise ValueError(f"{file}:{number}: expected an AndroidX class or method rule")
            flags, descriptor = match.groups()
            # D8 generates these names after the startup layout is computed.
            # They are not stable class or method names in the release input.
            if any(part in descriptor for part in ("$$ExternalSynthetic", "$r8$", "$$Lambda$", "/R$")):
                continue
            if descriptor.startswith("Lleakcanary/"):
                continue
            rules.setdefault(descriptor, set()).update(flags)
    return rules


def profiles(startup_paths, baseline_paths):
    traces = [read([path]) for path in startup_paths]
    # Put both app entry paths in the main dex. Include dependencies only when
    # shared by all launch traces. One-off image/network work stays in the ART
    # profile without displacing the launcher or splitting startup across dexes.
    common = set.intersection(*(set(trace) for trace in traces))
    startup = {}
    baseline = read(baseline_paths)
    for trace in traces:
        for descriptor, flags in trace.items():
            baseline.setdefault(descriptor, set()).update(flags)
            if descriptor.startswith(PROJECT) or descriptor in common:
                startup.setdefault(descriptor, set()).update(flags)
    return startup, baseline


def render(rules):
    for descriptor in sorted(rules):
        flags = "".join(flag for flag in "HSP" if flag in rules[descriptor])
        yield flags + descriptor


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--startup", nargs="+", required=True, type=Path)
    parser.add_argument("--baseline", nargs="+", required=True, type=Path)
    parser.add_argument("--output", default=DEFAULT_OUTPUT, type=Path)
    args = parser.parse_args()
    startup, baseline = profiles(args.startup, args.baseline)
    if "Lapp/mihonsy/komga/ui/KomgaLauncherActivity;" not in startup:
        parser.error("No Minkon launcher in startup trace")
    if "Lapp/mihonsy/komga/ui/KomgaMainActivity;" not in baseline:
        parser.error("No Minkon shelf in baseline trace")
    args.output.mkdir(parents=True, exist_ok=True)
    for name, rules in (("baseline", baseline), ("startup", startup)):
        output = args.output / f"{name}-prof.txt"
        output.write_text("\n".join(render(rules)) + "\n", encoding="utf-8")
        print(output.name, len(rules), "rules,", sum(d.startswith("Lapp/mihonsy/komga/") for d in rules), "Komga")


if __name__ == "__main__":
    main()
