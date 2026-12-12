"""Check release copy in CI and optionally verify staged public APKs locally."""
import argparse
import hashlib
import os
import json
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET
import zipfile

from update_agents_doc import ROOT, module_version

# Pinned against both published v0.4.0 attachments.
CERT = "c3187365bf09fea42b7e9fe61e4af2fe3bcadd36eb5d45b689921792591c62db"
SETTINGS_12 = "ebb5b2ea01638cc42c32db0291a7894299e9ee04ed121bf7157f5b1e96ca5218"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def check_changelogs(version):
    """Return the public version that owns the download links in both READMEs."""
    development = version.endswith("-dev")
    counts = []
    published = set()
    for folder in ("raw", "raw-zh-rTW", "raw-en"):
        entries = ET.parse(ROOT / "app/src/main/res" / folder / "changelog_release.xml").findall("changelogversion")
        require(len(entries) > int(development) and entries[0].get("versionName") == version, f"Check {folder} changelog")
        current = entries[:1 + int(development)]
        for entry in current:
            items = entry.findall("changelogtext")
            require(items and all((item.text or "").strip() for item in items), f"Empty entry in {folder}")
        counts.append(tuple(len(entry.findall("changelogtext")) for entry in current))
        published.add(current[-1].get("versionName", ""))
    require(len(set(counts)) == 1, "Translation counts differ")
    require(len(published) == 1, "Changelogs disagree on the public version")
    stable = published.pop()
    require(re.fullmatch(r"\d+\.\d+\.\d+", stable), "Missing stable release after the development entry")
    return stable


def check_copy(version, settings_name):
    stable = check_changelogs(version)
    if version != stable:
        draft = (ROOT / f"release-notes/v{version}.md").read_text()
        require(f"Minkon {version}" in draft and "未发布" in draft and "English" in draft and
                "unreleased" in draft.lower(), "Mark development notes as unreleased in both languages")
        for path in ("README.md", "README.en.md", f"release-notes/v{version}.md"):
            text = (ROOT / path).read_text()
            require(not re.search(r"releases/(?:download|tag)/v[^/\s)]*-dev", text),
                    f"Unpublished release link in {path}")
    version = stable
    reader_name = f"Minkon-{version}.apk"
    notes = (ROOT / f"release-notes/v{version}.md").read_text()
    require(f"Minkon {version}" in notes and reader_name in notes and "English" in notes, "Check bilingual release notes")
    for file in ("README.md", "README.en.md", f"release-notes/v{version}.md"):
        text = (ROOT / file).read_text()
        require(f"Anelace12/Minkon/releases/tag/v{version}" in text, f"Check release tag in {file}")
        for ref in re.findall(r'<img [^>]*src="([^"]+)"', text):
            raw = f"https://raw.githubusercontent.com/Anelace12/Minkon/v{version}/"
            if file.startswith("release-notes/"):
                require(ref.startswith(raw), f"Release images must use the tagged source in {file}: {ref}")
                ref = ref.removeprefix(raw)
            require((ROOT / ref).is_file(), f"Missing screenshot in {file}: {ref}")
        for name in (reader_name, settings_name, "SHA256SUMS.txt"):
            require(f"Anelace12/Minkon/releases/download/v{version}/{name}" in text, f"Check {name} link in {file}")
    return stable


def check_package(path, package, version, code):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"
    info = subprocess.check_output([tools / "aapt", "dump", "badging", path], text=True)
    require(f"package: name='{package}' versionCode='{code}' versionName='{version}'" in info, f"Wrong APK {path}")
    require("sdkVersion:'26'" in info and "targetSdkVersion:'36'" in info, f"SDK mismatch in {path}")
    cert = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", path], text=True)
    require(re.findall(r"Signer #\d+ certificate SHA-256 digest: (\w+)", cert) == [CERT], f"Unexpected signer for {path}")
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    if package == "app.minkon.settingsshortcut" and version == "1.2":
        require(digest == SETTINGS_12, "Use the previously published Settings 1.2 attachment")
    abis = set()
    assets = {}
    if package == "app.minkon.reader":
        with zipfile.ZipFile(path) as apk:
            names = apk.namelist()
            abis = {n.split("/")[1] for n in names if n.startswith("lib/") and n.endswith(".so")}
            require(abis == {"arm64-v8a", "armeabi-v7a"}, f"Unexpected ABIs {abis}")
            libraries = {abi: {n.split("/")[-1] for n in names
                               if n.startswith(f"lib/{abi}/") and n.endswith(".so")} for abi in abis}
            common = libraries["arm64-v8a"]
            require(common == libraries["armeabi-v7a"], "Native library sets differ between ABIs")
            require({"libmihonsy-enhance.so", "libimagedecoder.so", "libarchive-jni.so",
                     "libkomiho-pdfium-jni.so", "libsqlcipher.so"} <= common, "Missing required native library")
            licenses = sorted((ROOT / "app/src/main/publicAssets/licenses").glob("*.txt"))
            require({"Apache-2.0.txt", "GPL-3.0.txt", "NOTICES.txt"} <= {p.name for p in licenses},
                    "Missing public license files")
            for license_file in licenses:
                entry = "assets/licenses/" + license_file.name
                require(entry in names and apk.read(entry) == license_file.read_bytes(), f"License mismatch: {entry}")
            require(not any(re.search(r"(?i)^(lib|assets)/.*(ncnn|libqnn|w2xex-esrgan|\.onnx$)", n)
                            for n in names), "Unexpected optional runtime or model")
            assets = dict(nativeLibrariesPerABI=sorted(common), licenses=[p.name for p in licenses],
                          optionalModelsOrRuntimes=False)
    return dict(file=path.name, package=package, version=version, versionCode=int(code), sdkMin=26,
                sdkTarget=36, nativeAbis=sorted(abis), certSHA256=CERT, bytes=path.stat().st_size,
                sha256=digest, **assets)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifacts", type=Path, help="Directory containing both APKs and SHA256SUMS.txt")
    args = parser.parse_args()
    reader, code = module_version("app")
    settings, settings_code = module_version("settings-entry")
    names = (f"Minkon-{reader}.apk", f"Minkon-Settings-{settings}.apk")
    require(not (args.artifacts and reader.endswith("-dev")), "Cannot publish development builds")
    stable = check_copy(reader, names[1])
    if args.artifacts:
        checks = []
        packages = []
        for name, package, version, number in [
            (names[0], "app.minkon.reader", reader, code),
            (names[1], "app.minkon.settingsshortcut", settings, settings_code),
        ]:
            verified = check_package(args.artifacts / name, package, version, number)
            packages.append(verified)
            checks.append(f"{verified['sha256']}  {name}")
        manifest = (args.artifacts / "SHA256SUMS.txt").read_text().splitlines()
        require(sorted(checks) == sorted(manifest), "SHA256SUMS.txt must match exactly both verified APKs")
        print(json.dumps(packages, indent=2))
        raise SystemExit(0)
    print(f"Minkon {reader} ({code}), public links v{stable} and Settings {settings} ({settings_code}) checks passed")
