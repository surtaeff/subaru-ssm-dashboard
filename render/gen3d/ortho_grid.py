"""Metric grid (and optional outlines) over render_ortho.py views: python ortho_grid.py <prefix> [regions.json]
Grid every 5 cm, labels every 25 cm, in the view's own coordinates: side u = y, front u = x, rear u = -x
(x of the outline = -u there), v = z. Writes <prefix>_<view>_grid.jpg."""
import json
import sys

from PIL import Image, ImageDraw

pre = sys.argv[1]
meta = json.load(open(pre + ".json"))
regs = json.load(open(sys.argv[2])).get("ortho", []) if len(sys.argv) > 2 else []
cols = {"glass": (0, 170, 255), "trim": (255, 120, 0), "grille": (200, 200, 0), "chrome": (255, 0, 255),
        "lamp_clear": (0, 200, 0), "lamp_red": (255, 0, 0), "lamp_amber": (255, 150, 0), "paint": (120, 0, 255), "clad": (0, 120, 120)}
for view, m in meta["views"].items():
    im = Image.open("%s_%s.png" % (pre, view)).convert("RGBA")
    bg = Image.new("RGBA", im.size, (255, 255, 255, 255))
    bg.alpha_composite(im)
    d = ImageDraw.Draw(bg)
    k, w, h, zc = m["k"], m["w"], m["h"], meta["zc"]

    def px(u, z):
        return (u * k + w / 2, h / 2 - (z - zc) * k)
    u = -w / 2 / k
    step = 0.05
    n0 = int(u / step) - 1
    for i in range(n0, -n0 + 2):
        uu = i * step
        X = px(uu, 0)[0]
        major = i % 5 == 0
        d.line([(X, 0), (X, h)], fill=(0, 150, 0, 255) if major else (150, 210, 150, 255), width=1)
        if major:
            d.text((X + 2, 2), "%.2f" % uu, fill=(0, 0, 0, 255))
    for i in range(0, int((zc + h / 2 / k) / step) + 2):
        zz = i * step
        Y = px(0, zz)[1]
        major = i % 5 == 0
        d.line([(0, Y), (w, Y)], fill=(0, 150, 0, 255) if major else (150, 210, 150, 255), width=1)
        if major:
            d.text((2, Y + 2), "%.2f" % zz, fill=(0, 0, 0, 255))
    for r in regs:
        if r["view"] != view:
            continue
        pts = [px(p[0], p[1]) for p in r["poly"]]
        d.line(pts + [pts[0]], fill=cols[r["label"]] + (255,), width=2)
    bg.convert("RGB").save("%s_%s_grid.jpg" % (pre, view), quality=90)
