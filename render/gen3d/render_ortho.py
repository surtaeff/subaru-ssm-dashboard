"""Orthographic clay views of a cleaned body (side from +X, front from -Y, rear from +Y) with a metric grid,
for drawing the material outlines of render/gen3d/regions/<id>.json ("ortho" entries, metres).

  Blender -b -P render_ortho.py -- gen_gh.blend out_prefix [px_per_m]

Writes <out_prefix>_side.png / _front.png / _rear.png and <out_prefix>.json (the pixel <-> metre mapping);
render/gen3d/ortho_grid.py draws the grid. Image axes: side u = +Y (rear to the right), front u = +X,
rear u = -X; v = height (up)."""
import json
import math
import os
import sys

import bpy
from mathutils import Vector

a = sys.argv[sys.argv.index("--") + 1:]
src, out = a[0], a[1]
ppm = float(a[2]) if len(a) > 2 else 240.0
if src.endswith(".blend"):
    bpy.ops.wm.open_mainfile(filepath=src)
else:  # an oriented GLB from clean_generated.py --stage orient
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=src)
    ms = [o for o in bpy.context.scene.objects if o.type == "MESH"]
    ms[0].name = "GenBody"
sc = bpy.context.scene
for o in list(sc.objects):
    if o.type != "MESH" or o.name.startswith("GenGlassPanes"):
        o.hide_render = True
body = bpy.data.objects["GenBody"]
vs = [body.matrix_world @ v.co for v in body.data.vertices]
xs, ys, zs = [v.x for v in vs], [v.y for v in vs], [v.z for v in vs]
L, W, H = max(ys) - min(ys), max(xs) - min(xs), max(zs) - min(zs)
zc = (max(zs) + min(zs)) / 2
sc.render.engine = "BLENDER_WORKBENCH"
sh = sc.display.shading
sh.light = "STUDIO"
sh.color_type = os.environ.get("ORTHO_COLOR", "SINGLE")  # TEXTURE for a textured scan
sh.single_color = (0.8, 0.8, 0.8)
sh.show_cavity = True
sh.cavity_type = "BOTH"
sh.cavity_ridge_factor = 1.5
sh.cavity_valley_factor = 1.5
sh.show_shadows = False
sc.render.film_transparent = True
cam_data = bpy.data.cameras.new("ortho")
cam_data.type = "ORTHO"
cam = bpy.data.objects.new("ortho", cam_data)
sc.collection.objects.link(cam)
sc.camera = cam
views = {"side": ((8, 0, zc), (0, 0, 0), L + 0.4, H + 0.3),
         "front": ((0, -8, zc), (0, 0, 0), W + 0.4, H + 0.3),
         "rear": ((0, 8, zc), (0, 0, 0), W + 0.4, H + 0.3)}
meta = {"ppm": ppm, "zc": zc, "views": {}}
for name, (loc, _, w, h) in views.items():
    cam.location = loc
    d = Vector((0, 0, zc)) - Vector(loc)
    cam.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()
    rx, ry = int(w * ppm), int(h * ppm)
    sc.render.resolution_x, sc.render.resolution_y = rx, ry
    sc.render.resolution_percentage = 100
    cam_data.ortho_scale = max(w, h)
    sc.render.filepath = "%s_%s.png" % (out, name)
    bpy.ops.render.render(write_still=True)
    # pixel of world point: u = (a - 0) * k + rx/2, v = ry/2 - (z - zc) * k, k = px per metre actually used
    k = max(rx, ry) / max(w, h)
    meta["views"][name] = {"w": rx, "h": ry, "k": k}
json.dump(meta, open(out + ".json", "w"), indent=1)
print("ORTHO", meta)
