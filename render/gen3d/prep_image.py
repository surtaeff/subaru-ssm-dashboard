"""
Prepare a background-removed car photo for image-to-3D and for colour projection.

  python3 prep_image.py --src nobg.png --out_dir prep/gh/ [--name front] [--box x0,y0,x1,y1 ...] [--flip]

--box   regions to wipe (badges, number plates): each is replaced by a strong blur of its own surroundings,
        so no logo or plate text survives into the generated model or its colours.
Writes <name>_rgba.png (cleaned, transparent background; used for projection) and <name>_gen.png (the same on
white, square, car filling ~90% of the side; what the generator gets).
"""
import argparse
import os

from PIL import Image, ImageFilter

ap = argparse.ArgumentParser()
ap.add_argument("--src", required=True)
ap.add_argument("--out_dir", required=True)
ap.add_argument("--name", default="front")
ap.add_argument("--box", action="append", default=[])
ap.add_argument("--flip", action="store_true", help="mirror the photo left-right")
ap.add_argument("--size", type=int, default=1024)
ap.add_argument("--fill", type=float, default=0.9)
args = ap.parse_args()

im = Image.open(args.src).convert("RGBA")
if args.flip:
    im = im.transpose(Image.FLIP_LEFT_RIGHT)
rgb = im.convert("RGB")
for b in args.box:
    x0, y0, x1, y1 = (int(v) for v in b.split(","))
    pad = max(x1 - x0, y1 - y0)
    region = rgb.crop((x0 - pad, y0 - pad, x1 + pad, y1 + pad))
    # shrink-and-grow blur: only the colours of the surroundings remain
    small = region.resize((4, 4), Image.BILINEAR).resize(region.size, Image.BICUBIC).filter(ImageFilter.GaussianBlur(pad / 4))
    rgb.paste(small.crop((pad, pad, pad + x1 - x0, pad + y1 - y0)), (x0, y0))
out = rgb.convert("RGBA")
out.putalpha(im.getchannel("A"))
os.makedirs(args.out_dir, exist_ok=True)
out.save(os.path.join(args.out_dir, args.name + "_rgba.png"))

bb = out.getchannel("A").point(lambda a: 255 if a > 8 else 0).getbbox()
car = out.crop(bb)
s = args.fill * args.size / max(car.size)
car = car.resize((max(1, round(car.width * s)), max(1, round(car.height * s))), Image.LANCZOS)
sq = Image.new("RGBA", (args.size, args.size), (255, 255, 255, 255))
sq.alpha_composite(car, ((args.size - car.width) // 2, (args.size - car.height) // 2))
sq.convert("RGB").save(os.path.join(args.out_dir, args.name + "_gen.png"))
print("car box", bb, "->", car.size)
