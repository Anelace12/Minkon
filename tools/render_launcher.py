"""Render Android launcher resources from app/artwork/minkon-mark.svg with librsvg."""
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SVG = "http://www.w3.org/2000/svg"
ET.register_namespace("", SVG)
SOURCE = ROOT / "app/artwork/minkon-mark.svg"
SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def render(size, background=None, ink=None, debug=False):
    icon = ET.parse(SOURCE).getroot()
    if debug:
        ink = "#ffffff"
        icon.find(f"{{{SVG}}}g").set("transform", "translate(54 46) scale(.76) translate(-37 -38)")
        # Draw the DEV badge as paths to keep the same letterforms on every build host.
        ET.SubElement(icon, f"{{{SVG}}}path", {"fill": ink, "fill-rule": "evenodd", "d": """
            M41 69 H67 Q71 69 71 73 V76 Q71 80 67 80 H41 Q37 80 37 76 V73 Q37 69 41 69 Z
            M45 71.5 H47.4 C52 71.5 52 77.5 47.4 77.5 H45 Z
            M46.7 73 V76 H47.4 C49.6 76 49.6 73 47.4 73 Z
            M52 71.5 H56.5 V72.9 H53.7 V73.8 H56.2 V75.1 H53.7 V76.1 H56.5 V77.5 H52 Z
            M57.3 71.5 H59.1 L60.5 75.5 L61.9 71.5 H63.7 L61.5 77.5 H59.5 Z"""})
    if ink is not None:
        icon.find(f"{{{SVG}}}g").set("fill", ink)
    if background:
        # Legacy launchers have no adaptive viewport/mask of their own.
        icon.set("viewBox", "18 18 72 72")
        backdrop = ET.Element(f"{{{SVG}}}rect", x="18", y="18", width="72", height="72",
                              rx="36" if background == "round" else "14", fill="#111111" if debug else "#ffffff")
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
        debug = variant == "debug"
        if debug:
            (res / "drawable-nodpi/ic_launcher_debug_foreground.png").write_bytes(render(432, debug=True))
        for density, size in SIZES.items():
            target = res / f"mipmap-{density}"
            (target / "ic_launcher.png").write_bytes(render(size, "square", debug=debug))
            (target / "ic_launcher_round.png").write_bytes(render(size, "round", debug=debug))
    web = render(512, "square")
    (ROOT / "app/src/main/ic_launcher-web.png").write_bytes(web)
    (ROOT / ".github/readme-images/app-icon.png").write_bytes(web)


if __name__ == "__main__":
    main()
