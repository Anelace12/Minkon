"""Draw the local QA figures from anonymous CSVs. No web fonts or network access."""
import argparse
from collections import defaultdict
import csv
from html import escape
import math
from pathlib import Path
from statistics import median

ROOT = Path(__file__).resolve().parent
BOOKS = {"A": "A  ·  拆页", "B": "B  ·  单页", "C": "C  ·  拆页"}


def data(name):
    with (ROOT / name).open(encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


class Figure:
    def __init__(self, title, note, width, height):
        self.width = width
        self.items = [
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" '
            f'width="{width}" height="{height}" role="img" aria-labelledby="title desc">',
            f'<title id="title">{escape(title)}</title><desc id="desc">{escape(note)}</desc>',
            """<style>
text{font-family:system-ui,"PingFang SC","Noto Sans CJK SC",sans-serif;font-variant-numeric:tabular-nums;fill:#1e2830}
.paper{fill:#fff}.grid{stroke:#d6dce0}.muted{fill:#485664}
.old{color:#697785}.new{color:#07665b}
@media(prefers-color-scheme:dark){
text{fill:#f5f5f5}.paper{fill:#171c1e}.grid{stroke:#414c51}.muted{fill:#c3ccd2}
.old{color:#b7c4d2}.new{color:#5ce1bf}
}
</style>""",
            '<rect width="100%" height="100%" class="paper"/>',
        ]
        self.text(28, 43, title, size=26, bold=True)
        self.text(28, 77, note, size=16, muted=True)

    def text(self, x, y, value, size=16, bold=False, align="start", muted=False):
        weight = 650 if bold else 400
        tone = ' class="muted"' if muted else ""
        self.items.append(
            f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" font-weight="{weight}" '
            f'text-anchor="{align}"{tone}>{escape(str(value))}</text>'
        )

    def line(self, x1, y1, x2, y2, style="grid", width=1, dashed=False):
        dash = ' stroke-dasharray="7 5"' if dashed else ""
        self.items.append(
            f'<path class="{style}" stroke="currentColor" stroke-width="{width}"{dash} fill="none" '
            f'd="M{x1:.1f} {y1:.1f}L{x2:.1f} {y2:.1f}"/>'
        )

    def dot(self, x, y, style, radius=2, opacity=1):
        self.items.append(
            f'<circle class="{style}" fill="currentColor" cx="{x:.1f}" cy="{y:.1f}" '
            f'r="{radius}" opacity="{opacity}"/>'
        )

    def content(self):
        return "\n".join(self.items + ["</svg>", ""])


def memory():
    rows = data("device/states.csv")
    groups = defaultdict(list)
    for r in rows:
        if r["test"] == "long":
            groups[r["book"], int(r["build"])].append(r)
    builds = sorted({build for book, build in groups})
    selected = sorted({builds[0], builds[-1]})
    traces = {}
    for book in BOOKS:
        for v in selected:
            visits = groups[book, v]
            end, = [r for r in visits if r["event_type"] == "endurance"]
            start = float(end["sec"]) - float(end["continuous_s"])
            readings = [r for r in visits if r["event_type"] == "turn" and int(r["round"]) > 0 and float(r["sec"]) < float(end["sec"])]
            samples = [(float(r["sec"])-start, int(r["pss_kib"])/1024, int(r["round"])) for r in readings]
            full = max(n for t, p, n in samples) // 4
            blocks = []
            for i in range(full):
                segment = [(t, p) for t, p, n in samples if 4*i < n <= 4*(i+1)]
                if len(segment) != 10:
                    raise ValueError((book, v, i+1, "missing timeline samples"))
                blocks.append((median(t for t, _ in segment), median(p for _, p in segment)))
            traces[book, v] = samples, blocks
    # The incomplete turn groups remain visible as observations at the end.
    top = math.ceil(max(p for samples, _ in traces.values() for t, p, _ in samples) / 200) * 200
    duration = math.ceil(max(t for s, _ in traces.values() for t, p, _ in s) / 300) * 5
    x0, x1 = 79, 828
    def x(t):
        return x0 + (x1-x0) * t / (duration*60)
    fig = Figure("Air 3 Pro 连续阅读时的应用 PSS", "圆点为每组翻页结束后的采样。折线为每 182 次按键的中位数。只比较同一本书，时间均从长读开始计算。", 1120, 810)
    fig.text(28, 116, "MiB", muted=True)
    fig.text(856, 116, "构建", muted=True)
    fig.text(1000, 116, "中位", muted=True, align="end")
    fig.text(1094, 116, "峰值", muted=True, align="end")
    for i, (book, label) in enumerate(BOOKS.items()):
        bottom = 314 + i*208
        def y(p):
            return bottom - p/top*177
        for k in [0, top//2, top]:
            fig.line(x0, y(k), x1, y(k))
            fig.text(x0-11, y(k)+5, k, align="end", muted=True)
        for minute in range(0, duration+1, 10):
            px = x(minute*60)
            fig.line(px, y(0), px, y(top))
            if i == 2:
                fig.text(px, y(0)+29, minute, align="middle", muted=True)
        fig.text(856, bottom-137, label, size=20, bold=True)
        for j, v in enumerate(selected):
            samples, blocks = traces[book, v]
            style = "old" if j == 0 else "new"
            for t, p, _ in samples:
                fig.dot(x(t), y(p), style, radius=2.5, opacity=0.30)
            for (t0, p0), (t1, p1) in zip(blocks, blocks[1:]):
                fig.line(x(t0), y(p0), x(t1), y(p1), style, width=3, dashed=j == 0)
            for t, p in blocks:
                fig.dot(x(t), y(p), style, radius=3)
            cy = bottom-91+j*38
            fig.line(856, cy, 886, cy, style, 3, dashed=j == 0)
            fig.text(895, cy+6, v)
            fig.text(1000, cy+6, round(median(p for t, p, n in samples)), align="end", bold=True)
            fig.text(1094, cy+6, round(max(p for t, p, n in samples)), align="end")
    fig.text((x0+x1)/2, 791, "连续阅读时间（分钟）", align="middle")
    return fig.content()


def reverse(test="long"):
    records = [r for r in data("summary/reverse.csv") if r["test"] == test]
    builds = sorted({int(r["build"]) for r in records})
    if not builds:
        return None
    selected = sorted({builds[0], builds[-1]})
    bars = {(r["book"], int(r["build"]), r["boundary"], int(r["ordinal"])): r for r in records}
    dim = max(float(r["p95_ms"]) for r in records)
    scale = math.ceil(dim/20)*20
    subtitle = ("同组按键中立即回翻与间隔至少 4 秒后回翻分开统计" if test == "long" else
                "连续前进 35 或 36 次，停顿至少 8 秒后回翻。每本书 20 组")
    fig = Figure("Air 3 Pro 反向前两张的显示耗时（毫秒）", subtitle + "。横条为中位数，圆点为 P95。仅纳入按键与回调一一对应的组。", 1120, 879 if test == "long" else 590)
    x0, x1 = 312, 853
    def x(n):
        return x0 + (x1-x0) * n/scale
    for px, label in [(28, "样本"), (107, "回翻"), (205, "构建")]:
        fig.text(px, 118, label, muted=True)
    for px, label in [(924, "中位"), (1001, "P95"), (1094, "组数")]:
        fig.text(px, 118, label, muted=True, align="end")
    for tick in range(5):
        v = tick*scale / 4
        fig.text(x(v), 118, f"{v:g}", align="middle", muted=True)
    yy = 137
    for book in BOOKS:
        fig.line(28, yy, 1094, yy)
        fig.text(28, yy+37, book, size=22, bold=True)
        sections = [("immediate","立即"), ("pause","停顿")] if test == "long" else [("pause","停顿")]
        for boundary, label in sections:
            for ordinal in (1, 2):
                fig.text(107, yy+37, f"{label} {ordinal}")
                for tick in range(5):
                    fig.line(x(tick*scale/4), yy+3, x(tick*scale/4), yy+56)
                for j, v in enumerate(selected):
                    entry = bars[book, v, boundary, ordinal]
                    cy = yy+18+25*j
                    style = "old" if j == 0 else "new"
                    fig.text(205, cy+5, v, size=15)
                    fig.line(x0, cy, x(float(entry["median_ms"])), cy, style, width=11)
                    fig.dot(x(float(entry["p95_ms"])), cy, style, radius=5)
                    for px, field in [(924, "median_ms"), (1001, "p95_ms"), (1094, "samples")]:
                        fig.text(px, cy+5, entry[field], align="end", size=15)
                yy += 59
        yy += 5
    fig.text(28, yy+8, "耗时按应用选页到帧提交计，包含已就绪页面。实体墨水屏的刷新时间需单独测量。", muted=True)
    return fig.content()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    directory = ROOT / "summary"
    for name, svg in [("pss", memory()), ("reverse", reverse()), ("deep-reverse", reverse("reversal"))]:
        if not svg:
            continue
        path = directory / (name + ".svg")
        if args.write:
            path.write_text(svg, encoding="utf-8")
        if path.read_text(encoding="utf-8") != svg:
            raise ValueError("Figure differs from CSV: " + name)
        print("Verified", path.name)


if __name__ == "__main__":
    main()
