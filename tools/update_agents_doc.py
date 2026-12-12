"""Synchronize only the two live handoff documents. Never rewrite archived evidence."""

import argparse
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
START = "<!-- project-versions:start -->"
END = "<!-- project-versions:end -->"


def module_version(module: str) -> tuple[str, str]:
    path = Path(module, "build.gradle.kts")
    gradle = (ROOT / path).read_text(encoding="utf-8")
    names = re.findall(r'^\s*versionName\s*=\s*"([0-9][0-9A-Za-z.+-]*)"\s*$', gradle, re.MULTILINE)
    codes = re.findall(r"^\s*versionCode\s*=\s*(\d+)\s*$", gradle, re.MULTILINE)
    if len(names) != 1 or len(codes) != 1:
        raise ValueError(f"Expected one versionName and versionCode in {path}")
    return names[0], codes[0]


def update_versions(guide: str, relative_root: str = "") -> str:
    if guide.count(START) != 1 or guide.count(END) != 1 or guide.index(START) > guide.index(END):
        raise ValueError("Expected one ordered project-versions block")

    reader, reader_code = module_version("app")
    settings, settings_code = module_version("settings-entry")
    release_notes = Path("release-notes", f"v{reader}.md")
    block = (
        f"当前构建版本为 Minkon `{reader}`（`versionCode {reader_code}`）"
        f"和系统设置入口 `{settings}`（`versionCode {settings_code}`）。"
    )
    if (ROOT / release_notes).is_file():
        block += f" [v{reader} 版本说明]({relative_root}{release_notes.as_posix()})"

    return f"{guide[:guide.index(START)]}{START}\n{block}\n{guide[guide.index(END):]}"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Check for drift without writing")
    args = parser.parse_args()

    changes = {}
    for name, prefix in (("AGENTS.md", ""), ("docs/air3pro-optimization-plan.md", "../")):
        path = ROOT / name
        try:
            guide = path.read_text(encoding="utf-8")
            updated = update_versions(guide, prefix)
            if updated != guide:
                changes[path] = updated
        except (OSError, ValueError) as error:
            parser.exit(1, f"{name}: {error}\n")
    if args.check and changes:
        names = ", ".join(str(p.relative_to(ROOT)) for p in changes)
        parser.exit(1, f"Out of date: {names}. Run python3 tools/update_agents_doc.py.\n")
    for path, updated in changes.items():
        path.write_text(updated, encoding="utf-8")


if __name__ == "__main__":
    main()
