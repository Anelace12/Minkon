"""Render Android launcher resources from app/artwork/minkon-mark.svg with librsvg."""
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SVG = "http://www.w3.org/2000/svg"
ET.register_namespace("", SVG)
SOURCE = ROOT / "app/artwork/minkon-mark.svg"
SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def render(size, background=None, ink=None):
    icon = ET.parse(SOURCE).getroot()
    if ink is not None:
        icon.find(f"{{{SVG}}}g").set("fill", ink)
    if background:
        # Legacy launchers have no adaptive viewport/mask of their own.
        icon.set("viewBox", "18 18 72 72")
        backdrop = ET.Element(f"{{{SVG}}}rect", x="18", y="18", width="72", height="72",
                              rx="36" if background == "round" else "14", fill="#ffffff")
        icon.insert(0, backdrop)
    return subprocess.run(
        ["rsvg-convert", "-w", str(size), "-h", str(size)],
        input=ET.tostring(icon), capture_output=True, check=True,
    ).stdout


def main():
    foreground = render(432)
    # Pre-render the night mark rather than relying on a launcher or SystemUI to honor a drawable tint.
    night = ROOT / "app/src/main/res/drawable-night-nodpi"
    night.mkdir(exist_ok=True)
    (night / "minkon_splash_mark.png").write_bytes(render(432, ink="#ffffff"))
    for variant in ("main", "debug"):
        res = ROOT / f"app/src/{variant}/res"
        (res / "drawable-nodpi/ic_launcher_foreground.png").write_bytes(foreground)
        for density, size in SIZES.items():
            target = res / f"mipmap-{density}"
            (target / "ic_launcher.png").write_bytes(render(size, "square"))
            (target / "ic_launcher_round.png").write_bytes(render(size, "round"))
    web = render(512, "square")
    (ROOT / "app/src/main/ic_launcher-web.png").write_bytes(web)
    (ROOT / ".github/readme-images/app-icon.png").write_bytes(web)


if __name__ == "__main__":
    main()
