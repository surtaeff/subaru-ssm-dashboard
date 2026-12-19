#!/usr/bin/env python3
"""
Finds the tail-lights of each 3D car in its straight rear frame and writes them into the model's meta.json, for the
«Ночная сцена» glow (ui/CarScene.kt). Offline only: nothing here goes into the APK.

    python3 -I tools/car_tails.py [app/src/main/assets] [--write] [--overlay /tmp/car_tails]

For each assets/car*/ folder it reads car_<driveFrame>.webp (and mask_<driveFrame>.webp, the paint mask, where there is
one), finds the lamp pixels and writes

    "tail": [[x0, y0, x1, y1], [x0, y0, x1, y1]]    left and right lamp, 0..1 of the frame
    "bar":  [x0, y0, x1, y1]                          a light bar across the tail (cars that have one)

Lamp pixels: inside the silhouette, outside the paint, reddish (R well above G and B), split left/right around carX.
A wide band of red joining both sides is a light bar. Models where nothing is found get no "tail" and no glow is drawn.

It also writes where the car stands, for the road under it (ui/CarScene.kt):

    "ground": [x0, x1, y]    the car's width where it meets the road and the row it stands on, 0..1 of the frame

(the lowest opaque row of the silhouette; the widest opaque span within the bottom fifth of the car's height: the tyres,
or the body over them where a diffuser hangs lower, GT3R).

No Python packages needed: the frames are decoded with `dwebp -pam` (libwebp, as cwebp for the splash art).
--overlay writes a PNG per model with the boxes drawn, for a manual check.
"""
import json
import os
import struct
import subprocess
import sys
import tempfile
import zlib


def decode(path):
    """RGBA pixels of a WebP through dwebp's PAM output: (w, h, bytes)."""
    with tempfile.NamedTemporaryFile(suffix=".pam", delete=False) as t:
        out = t.name
    try:
        subprocess.run(["dwebp", path, "-pam", "-o", out], check=True, capture_output=True)
        data = open(out, "rb").read()
    finally:
        os.unlink(out)
    head_end = data.index(b"ENDHDR\n") + len(b"ENDHDR\n")
    head = data[:head_end].decode("ascii").split("\n")
    fields = dict(l.split(" ", 1) for l in head if " " in l)
    w, h, depth = int(fields["WIDTH"]), int(fields["HEIGHT"]), int(fields["DEPTH"])
    px = data[head_end:]
    if depth == 3:  # no alpha: add an opaque one
        px = b"".join(px[i:i + 3] + b"\xff" for i in range(0, len(px), 3))
    return w, h, px


def write_png(path, w, h, rgba):
    def chunk(kind, body):
        c = struct.pack(">I", len(body)) + kind + body
        return c + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)
    raw = b"".join(b"\x00" + bytes(rgba[y * w * 4:(y + 1) * w * 4]) for y in range(h))
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b"")
    open(path, "wb").write(png)


# Checked by eye against the --overlay pictures (the lenses as a whole, not only their red part). The detector finds the
# red of most lamps but not clear or smoked lenses (GG, SH) or a light bar over a livery (GT3R): where a model is listed
# here its values win, and the detector's guess is printed next to them for comparison.
REVIEWED = {
    "car": {"tail": [[0.278, 0.55, 0.338, 0.69], [0.663, 0.55, 0.723, 0.69]]},
    "car_sgna": {"tail": [[0.278, 0.55, 0.338, 0.69], [0.663, 0.55, 0.723, 0.69]]},
    "car_22b": {"tail": [[0.294, 0.57, 0.393, 0.68], [0.604, 0.57, 0.703, 0.68]]},
    "car_bm": {"tail": [[0.30, 0.48, 0.39, 0.60], [0.61, 0.48, 0.70, 0.60]]},
    "car_gc": {"tail": [[0.29, 0.568, 0.392, 0.68], [0.602, 0.568, 0.705, 0.68]]},
    "car_gd": {"tail": [[0.299, 0.513, 0.375, 0.651], [0.627, 0.513, 0.704, 0.651]]},
    "car_gg": {"tail": [[0.292, 0.534, 0.371, 0.69], [0.627, 0.534, 0.706, 0.69]]},
    "car_grc": {"tail": [[0.267, 0.478, 0.365, 0.606], [0.633, 0.478, 0.731, 0.606]]},
    "car_gt3r": {"tail": [[0.334, 0.57, 0.39, 0.63], [0.61, 0.57, 0.669, 0.63]], "bar": [0.334, 0.585, 0.669, 0.615]},
    "car_gv": {"tail": [[0.314, 0.543, 0.38, 0.64], [0.62, 0.543, 0.686, 0.64]]},
    "car_sh": {"tail": [[0.285, 0.486, 0.328, 0.649], [0.674, 0.486, 0.718, 0.649]]},
    "car_shna": {"tail": [[0.285, 0.486, 0.328, 0.649], [0.674, 0.486, 0.718, 0.649]]},
    "car_sk": {"tail": [[0.279, 0.478, 0.376, 0.596], [0.624, 0.478, 0.722, 0.596]]},
    "car_va": {"tail": [[0.302, 0.499, 0.368, 0.618], [0.632, 0.499, 0.698, 0.618]]},
    # wip/3d's bodies (packs-src): GH and BH made from photos, the modelled SF; BP keeps what is found
    "car_gh": {"tail": [[0.288, 0.472, 0.375, 0.556], [0.625, 0.472, 0.712, 0.556]]},
    "car_bh": {"tail": [[0.312, 0.49, 0.39, 0.60], [0.61, 0.49, 0.688, 0.60]], "bar": [0.33, 0.505, 0.67, 0.567]},
    "car_sf": {"tail": [[0.289, 0.509, 0.321, 0.681], [0.679, 0.509, 0.711, 0.681]]},
}


def is_lamp(r, g, b):
    return r > 110 and r > 1.45 * g and r > 1.35 * b


def find(folder):
    meta_path = os.path.join(folder, "meta.json")
    meta = json.load(open(meta_path)) if os.path.exists(meta_path) else {}
    frame = int(meta.get("driveFrame", 43))
    car = os.path.join(folder, "car_%03d.webp" % frame)
    if not os.path.exists(car):
        return meta, None, None
    w, h, px = decode(car)
    mask_path = os.path.join(folder, "mask_%03d.webp" % frame)
    mask = decode(mask_path) if os.path.exists(mask_path) else None
    car_x = float(meta.get("carX", 0.5)) * w

    def painted(x, y):
        if mask is None:
            return False
        mw, mh, mp = mask
        i = ((y * mh // h) * mw + (x * mw // w)) * 4
        return mp[i] > 96  # white = paint

    # the silhouette, and the zones where lamps sit: the outer thirds, between the rear window and the bumper
    sx0, sy0, sx1, sy1 = w, h, 0, 0
    for y in range(0, h, 2):
        for x in range(0, w, 2):
            if px[(y * w + x) * 4 + 3] > 128:
                sx0, sy0, sx1, sy1 = min(sx0, x), min(sy0, y), max(sx1, x), max(sy1, y)
    sw, sh = sx1 - sx0, sy1 - sy0
    zone_y0, zone_y1 = sy0 + int(sh * 0.30), sy0 + int(sh * 0.80)

    hit = bytearray(w * h)
    for y in range(zone_y0, zone_y1):
        row = y * w * 4
        for x in range(sx0, sx1 + 1):
            if sx0 + sw * 0.30 < x < sx1 - sw * 0.30:
                continue
            i = row + x * 4
            r, g, b, a = px[i], px[i + 1], px[i + 2], px[i + 3]
            if a >= 128 and is_lamp(r, g, b) and not painted(x, y):
                hit[y * w + x] = 1

    def biggest(x_from, x_to):
        """The largest 8-connected patch of lamp pixels between two columns: (count, box)."""
        seen = bytearray(w * h)
        best = (0, None)
        for y in range(zone_y0, zone_y1):
            for x in range(x_from, x_to):
                k = y * w + x
                if not hit[k] or seen[k]:
                    continue
                stack, n, bx = [k], 0, [x, y, x, y]
                seen[k] = 1
                while stack:
                    q = stack.pop(); n += 1
                    qx, qy = q % w, q // w
                    bx = [min(bx[0], qx), min(bx[1], qy), max(bx[2], qx), max(bx[3], qy)]
                    for dy in (-1, 0, 1):
                        for dx in (-1, 0, 1):
                            nx, ny = qx + dx, qy + dy
                            if 0 <= nx < w and zone_y0 <= ny < zone_y1:
                                j = ny * w + nx
                                if hit[j] and not seen[j]:
                                    seen[j] = 1; stack.append(j)
                if n > best[0]:
                    best = (n, bx)
        return best

    mid = int(car_x)
    ln, lb = biggest(sx0, mid)
    rn, rb = biggest(mid, sx1 + 1)
    bar = None
    # one side much weaker (a highlight hides the lens): the stronger one mirrored about the car's centre line
    if ln >= 25 and (rn < ln * 0.4 or rb is None):
        rb = [int(2 * car_x - lb[2]), lb[1], int(2 * car_x - lb[0]), lb[3]]
    elif rn >= 25 and (ln < rn * 0.4 or lb is None):
        lb = [int(2 * car_x - rb[2]), rb[1], int(2 * car_x - rb[0]), rb[3]]
    if max(ln, rn) < 25:
        return meta, None, (w, h, px)

    def box(side):
        return lb if side < 0 else rb

    left, right = box(-1), box(1)
    tail = [b for b in (left, right) if b is not None]
    norm = lambda b: [round(b[0] / w, 4), round(b[1] / h, 4), round((b[2] + 1) / w, 4), round((b[3] + 1) / h, 4)]
    found = {}
    if len(tail) == 2:
        found["tail"] = [norm(b) for b in tail]
    if bar is not None and (bar[2] - bar[0]) > w * 0.2:
        found["bar"] = norm(bar)
    return meta, found, (w, h, px)


def ground(img):
    """Where the car meets the road in the rear frame: [left, right, row], 0..1 of the frame (None for an empty frame)."""
    w, h, px = img
    rows = [y for y in range(h) if any(px[(y * w + x) * 4 + 3] > 128 for x in range(0, w, 2))]
    if not rows:
        return None
    top, bottom = rows[0], rows[-1]
    band = max(2, int((bottom - top) * 0.20))
    x0, x1 = w, 0
    for y in range(bottom - band, bottom + 1):
        for x in range(w):
            if px[(y * w + x) * 4 + 3] > 128:
                x0, x1 = min(x0, x), max(x1, x)
    return [round(x0 / w, 4), round((x1 + 1) / w, 4), round((bottom + 1) / h, 4)]


def overlay(path, img, found):
    w, h, px = img
    out = bytearray(px)
    for y in range(h):  # a dark ground, so the car reads
        for x in range(w):
            i = (y * w + x) * 4
            a = out[i + 3] / 255.0
            for k in range(3):
                out[i + k] = int(out[i + k] * a + 24 * (1 - a))
            out[i + 3] = 255

    def rect(b, col):
        x0, y0, x1, y1 = int(b[0] * w), int(b[1] * h), int(b[2] * w) - 1, int(b[3] * h) - 1
        for x in range(max(0, x0), min(w, x1 + 1)):
            for y in (y0, y1):
                if 0 <= y < h:
                    out[(y * w + x) * 4:(y * w + x) * 4 + 3] = bytes(col)
        for y in range(max(0, y0), min(h, y1 + 1)):
            for x in (x0, x1):
                if 0 <= x < w:
                    out[(y * w + x) * 4:(y * w + x) * 4 + 3] = bytes(col)
    for b in found.get("tail", []):
        rect(b, (0, 255, 0))
    if "bar" in found:
        rect(found["bar"], (0, 200, 255))
    write_png(path, w, h, out)


def main():
    args = [a for a in sys.argv[1:]]
    write = "--write" in args
    over = None
    if "--overlay" in args:
        over = args[args.index("--overlay") + 1]
        os.makedirs(over, exist_ok=True)
    roots = [a for a in args if not a.startswith("--") and a != over]
    root = roots[0] if roots else "app/src/main/assets"
    for name in sorted(os.listdir(root)):
        folder = os.path.join(root, name)
        if not (name == "car" or name.startswith("car_")) or not os.path.isdir(folder):
            continue
        meta, found, img = find(folder)
        print("%-8s found    %s" % (name, json.dumps(found) if found is not None else "no frame or no lamps"))
        if name in REVIEWED:
            found = REVIEWED[name]
            print("%-8s reviewed %s" % (name, json.dumps(found)))
        if found is None:
            continue
        found = dict(found)
        if img:
            found["ground"] = ground(img)
            print("%-8s ground   %s" % (name, json.dumps(found["ground"])))
        if over and img:
            overlay(os.path.join(over, name + ".png"), img, found)
        if write:
            for k in ("tail", "bar", "wheels", "ground"):
                meta.pop(k, None)
            meta.update(found)
            with open(os.path.join(folder, "meta.json"), "w") as f:
                json.dump(meta, f)  # the files' own style: ", " and ": ", no newline at the end


if __name__ == "__main__":
    main()
