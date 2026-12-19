"""
Blender: turn a textured car PHOTOSCAN (e.g. Sketchfab photogrammetry, glass not captured) into a body for
render_turntable.py (--fix <id> with a bodies.json entry, like the generated bodies).

  Blender -b -P scan_repair.py -- --mesh scan.glb --out gen_<id>.blend --belt 0.98 [--ground 0.03]
      [--roof_z 1.50] [--depth 0.05] [--gap 0.015]

1. the scanned ground patch goes (faces below --ground), loose bits go, the car is centred and stood on z = 0;
2. the greenhouse is closed by its convex hull (cut into ~5 cm triangles): hull triangles floating more than
   --gap off the scan become glass, or roof paint where they face up above --roof_z (scans lose the roof
   between the rails and cave it in);
3. scan faces in the greenhouse lying more than --depth inside the hull become dark cabin (sunken glass,
   caved roof, seats);
4. paint = the light, unsaturated texture (the car is white or silver), grown over shaded slivers; the rest
   keeps the scan texture (lamps, grille, plastic, wheels).
Materials: GenPaint (the app repaints it), ScanTex, GenGlassPane, GenCabin; the body object is "GenBody".
"""
import argparse
import math
import sys

import bmesh
import bpy
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
ap = argparse.ArgumentParser()
ap.add_argument("--mesh", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--belt", type=float, required=True, help="belt line height (bottom of the side windows), m")
ap.add_argument("--roof_z", type=float, default=1.45, help="hull triangles facing up above this are roof")
ap.add_argument("--ground", type=float, default=0.03)
ap.add_argument("--depth", type=float, default=0.05)
ap.add_argument("--gap", type=float, default=0.015)
ap.add_argument("--xmargin", type=float, default=0.12, help="greenhouse hull: |x| < half width - this (no mirrors)")
ap.add_argument("--paint_v", type=float, default=0.42, help="paint: texture value at least this")
ap.add_argument("--paint_s", type=float, default=0.16, help="paint: texture saturation at most this")
ap.add_argument("--cfg", default="", help="bodies.json and --id: take the options from its \"scan\" entry")
ap.add_argument("--id", default="")
args = ap.parse_args(argv)
SC = {}
if args.cfg:
    import json
    SC = json.load(open(args.cfg))[args.id].get("scan", {})
    for k, v in SC.items():
        if hasattr(args, k):
            setattr(args, k, v)


def log(*a):
    print("SCAN", *a, flush=True)


bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=args.mesh)
ms = [o for o in bpy.context.scene.objects if o.type == "MESH"]
for o in ms:
    mw = o.matrix_world.copy()
    o.parent = None
    o.data.transform(mw)
    o.matrix_world.identity()
for o in [o for o in bpy.context.scene.objects if o.type != "MESH"]:
    bpy.data.objects.remove(o, do_unlink=True)
bpy.ops.object.select_all(action="DESELECT")
for o in ms:
    o.select_set(True)
bpy.context.view_layer.objects.active = ms[0]
if len(ms) > 1:
    bpy.ops.object.join()
car = bpy.context.view_layer.objects.active
car.name = "GenBody"
bm = bmesh.new()
bm.from_mesh(car.data)
bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=1e-5)  # the glTF export splits the scan into chunks
gone = [f for f in bm.faces if max(v.co.z for v in f.verts) < args.ground]
bmesh.ops.delete(bm, geom=gone, context="FACES")
bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
# loose bits: keep islands with at least 2 % of the faces
bm.faces.ensure_lookup_table()
seen, small = set(), []
for f in bm.faces:
    if f.index in seen:
        continue
    comp, stack = [f], [f]
    seen.add(f.index)
    while stack:
        for e in stack.pop().edges:
            for g in e.link_faces:
                if g.index not in seen:
                    seen.add(g.index)
                    comp.append(g)
                    stack.append(g)
    if len(comp) < 0.02 * len(bm.faces):
        small += comp
bmesh.ops.delete(bm, geom=small, context="FACES")
bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
bm.to_mesh(car.data)
bm.free()
log("ground faces dropped", len(gone), "loose faces dropped", len(small), "left", len(car.data.polygons))

co = np.empty(len(car.data.vertices) * 3)
car.data.vertices.foreach_get("co", co)
P = co.reshape(-1, 3)
mn, mx = P.min(0), P.max(0)
shift = np.array([-(mn[0] + mx[0]) / 2, -(mn[1] + mx[1]) / 2, -mn[2]])
P = P + shift
car.data.vertices.foreach_set("co", P.ravel())
car.data.update()
W, L, H = P.max(0) - P.min(0)  # x = width (mirrors included), y = length
log("size L %.3f W %.3f H %.3f" % (L, W, H))
if SC.get("skirt"):
    # under the car the scan merges sills and bumpers with their shadow down to the ground: cut below the
    # sill line (higher at the ends), but keep the wheels (discs around the axles)
    sk = SC["skirt"]
    bm = bmesh.new()
    bm.from_mesh(car.data)
    cut = []
    for f in bm.faces:
        c = f.calc_center_median()
        zc_ = sk["z_ends"] if abs(c.y) > sk["y_ends"] else sk["z"]
        if c.z >= zc_:
            continue
        if any(math.hypot(c.y - ya, c.z - sk["r"]) < sk["r"] + 0.03 and abs(c.x) > sk["x_in"] for ya in sk["axles"]):
            continue
        cut.append(f)
    bmesh.ops.delete(bm, geom=cut, context="FACES")
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
    bm.to_mesh(car.data)
    bm.free()
    log("skirt: %d faces cut" % len(cut))
    co = np.empty(len(car.data.vertices) * 3)
    car.data.vertices.foreach_get("co", co)
    P = co.reshape(-1, 3)

# ---- greenhouse hull
sel = P[(P[:, 2] > args.belt) & (np.abs(P[:, 0]) < W / 2 - args.xmargin) & (P[:, 1] > SC.get("cowl_y", -99))]
hb = bmesh.new()
for p in sel[:: max(1, len(sel) // 60000)]:
    hb.verts.new(p)
bmesh.ops.convex_hull(hb, input=hb.verts, use_existing_faces=False)
bmesh.ops.delete(hb, geom=[v for v in hb.verts if not v.link_faces], context="VERTS")
bmesh.ops.recalc_face_normals(hb, faces=hb.faces)
bmesh.ops.delete(hb, geom=[f for f in hb.faces if f.normal.z < -0.2 or f.calc_center_median().z < args.belt + 0.02],
                 context="FACES")
HULL = BVHTree.FromBMesh(hb)
for _ in range(12):
    long_ = [e for e in hb.edges if e.calc_length() > 0.05]
    if not long_:
        break
    bmesh.ops.subdivide_edges(hb, edges=long_, cuts=1, use_grid_fill=False)
    bmesh.ops.triangulate(hb, faces=hb.faces)
hb.normal_update()
tmp = bmesh.new()
tmp.from_mesh(car.data)
BODY = BVHTree.FromBMesh(tmp)
tmp.free()
drop, roof = [], []
for f in hb.faces:
    c = f.calc_center_median()
    loc, nrm, idx, dist = BODY.find_nearest(c)
    if loc is not None and dist < args.gap:
        drop.append(f)  # the scan's own surface is there (pillars, frames, a good roof)
    elif f.normal.z > 0.75 and c.z > args.roof_z:
        roof.append(f)
bmesh.ops.delete(hb, geom=drop, context="FACES")
bmesh.ops.delete(hb, geom=[v for v in hb.verts if not v.link_faces], context="VERTS")
hb.normal_update()
for v in hb.verts:
    v.co -= v.normal * 0.004
for f in hb.faces:
    f.smooth = True
roof_set = set(roof)
paint = bpy.data.materials.new("GenPaint")
paint.use_nodes = True
paint.node_tree.nodes["Principled BSDF"].inputs["Base Color"].default_value = (0.8, 0.8, 0.82, 1)
pane = bpy.data.materials.new("GenGlassPane")
pane.use_nodes = True
b = pane.node_tree.nodes["Principled BSDF"]
b.inputs["Base Color"].default_value = (0.01, 0.012, 0.016, 1)
b.inputs["Roughness"].default_value = 0.05
b.inputs["Specular IOR Level"].default_value = 0.06
b.inputs["Alpha"].default_value = 0.85
pane.surface_render_method = "BLENDED"
cabin = bpy.data.materials.new("GenCabin")
cabin.use_nodes = True
cabin.node_tree.nodes["Principled BSDF"].inputs["Base Color"].default_value = (0.02, 0.02, 0.022, 1)
for f in hb.faces:
    f.material_index = 1 if f in roof_set else 0
hme = bpy.data.meshes.new("GenGlassPanes")
hb.to_mesh(hme)
hb.free()
hobj = bpy.data.objects.new("GenGlassPanes", hme)
bpy.context.scene.collection.objects.link(hobj)
hme.materials.append(pane)
hme.materials.append(paint)
log("hull: %d triangles kept (%d roof), %d dropped on the scan's own surface" % (len(hme.polygons), len(roof), len(drop)))

# ---- scan faces: cabin (deep inside the hull), paint (light texture), the rest keeps the texture
me = car.data
tex_mat = me.materials[0]
tex_mat.name = "ScanTex"
me.materials.append(paint)
me.materials.append(cabin)
img = next(n.image for n in tex_mat.node_tree.nodes if n.type == "TEX_IMAGE")
w, h = img.size
px = np.array(img.pixels[:], dtype=np.float32).reshape(h, w, img.channels)[:, :, :3]
uv = np.zeros(len(me.loops) * 2, np.float32)
me.uv_layers.active.data.foreach_get("uv", uv)
uv = uv.reshape(-1, 2)
glass_mat = bpy.data.materials.new("ScanGlass")  # scanned glass surfaces: opaque dark glass
glass_mat.use_nodes = True
b = glass_mat.node_tree.nodes["Principled BSDF"]
b.inputs["Base Color"].default_value = (0.012, 0.014, 0.018, 1)
b.inputs["Roughness"].default_value = 0.08
b.inputs["Specular IOR Level"].default_value = 0.1
me.materials.append(glass_mat)


def in_poly(pt, poly):
    x, y = pt
    inside = False
    for (x0, y0), (x1, y1) in zip(poly, poly[1:] + poly[:1]):
        if (y0 > y) != (y1 > y) and x < x0 + (y - y0) * (x1 - x0) / (y1 - y0):
            inside = not inside
    return inside


def in_glass(c, n):
    """Scan faces on the window areas: outlines (y, z) in the side view, (x, z) in the front / rear view."""
    g = SC.get("glass", {})
    if "side" in g and abs(n.x) > 0.45 and in_poly((c.y, c.z), g["side"]):
        return True
    if "front" in g and n.y < -0.3 and c.y < 0 and in_poly((abs(c.x), c.z), g["front"]):
        return True
    if "rear" in g and n.y > 0.3 and c.y > 0 and in_poly((abs(c.x), c.z), g["rear"]):
        return True
    return False


def wheel_disc(c):
    sk = SC.get("skirt")
    return bool(sk) and abs(c.x) > sk["x_in"] and any(
        math.hypot(c.y - ya, c.z - sk["r"]) < sk["r"] + 0.03 for ya in sk["axles"])


n_paint = n_cab = n_glass = 0
for p in me.polygons:
    c = Vector(p.center)
    if c.z > args.belt + 0.02:
        loc, nrm, idx, dist = HULL.find_nearest(c)
        if loc is not None and dist > args.depth and (c - loc).dot(nrm) < 0:
            p.material_index = 2
            n_cab += 1
            continue
    if wheel_disc(c):
        continue  # wheels keep the scan texture (silver rims are not paint)
    u = uv[p.loop_start:p.loop_start + p.loop_total]
    cu = u.mean(0)
    pts = np.vstack([cu[None], 0.7 * u + 0.3 * cu])
    xs = (np.mod(pts[:, 0], 1.0) * (w - 1)).round().astype(int)
    ys = (np.mod(pts[:, 1], 1.0) * (h - 1)).round().astype(int)
    rgb = px[ys, xs]
    v = rgb.max(1)
    s = (rgb.max(1) - rgb.min(1)) / np.maximum(v, 1e-3)
    light = ((v >= args.paint_v) & (s <= args.paint_s)).sum() * 2 > len(rgb)
    if in_glass(c, Vector(p.normal)):
        if light or v.mean() > 0.25:  # sky and trees mirrored in the scanned glass
            p.material_index = 3
            n_glass += 1
    elif light:
        p.material_index = 1
        n_paint += 1
log("scan faces: paint %d, cabin %d, glass %d, textured %d" % (n_paint, n_cab, n_glass, len(me.polygons) - n_paint - n_cab - n_glass))
# shaded slivers between paint faces join the paint
bm = bmesh.new()
bm.from_mesh(me)
grown = 0
for _ in range(3):
    flip = [f for f in bm.faces if f.material_index == 0 and f.calc_center_median().z > 0.35 and
            not wheel_disc(f.calc_center_median()) and
            sum(1 for e in f.edges if any(g is not f and g.material_index == 1 for g in e.link_faces)) >= 2]
    for f in flip:
        f.material_index = 1
    grown += len(flip)
    if not flip:
        break
for f in bm.faces:
    f.smooth = True
bm.to_mesh(me)
bm.free()
log("paint grown over", grown)
bpy.ops.wm.save_as_mainfile(filepath=args.out, check_existing=False)
log("saved", args.out)
