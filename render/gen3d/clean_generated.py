"""
Blender clean-up of an image-to-3D car mesh (Modly / TripoSG output: one untextured, roughly symmetric blob) into
a body the turntable renderer can paint:

  Blender -b -P clean_generated.py -- --cfg bodies.json --id gh --mesh raw.glb --out gen_gh.glb [--work dir]
      [--stage orient|full] [--preview]

1. orient: long axis along Y (front at -Y, like the --fix models), level on the ground, centred on its symmetry plane;
2. scale to the real car (length, width at the body, height in metres from bodies.json);
3. mirror the side that the photo shows onto the other one (the generator guesses the hidden side);
4. wheels: the generator's melted wheels are cut out of the body with a cylinder per wheel (the cut faces become
   the dark wheel-arch liner), clean procedural tyres + alloys go in at the axles found on the mesh;
5. colours: the cleaned photos are projected onto the mesh from cameras fitted to their silhouettes (vertex
   colours; a vertex the photo does not see takes its mirror twin's colour); each face is then classed as
   paint (-> "GenPaint", recoloured by render_turntable.py), glass ("GenGlass") or trim (keeps the photo colour,
   "GenTrim"), using the paint colour sampled on the doors plus the window band of bodies.json;
6. underside/arch liners dark, decimate, export GLB.
"""
import argparse
import json
import math
import os
import sys

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Vector
from mathutils.bvhtree import BVHTree

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
ap = argparse.ArgumentParser()
ap.add_argument("--cfg", required=True)
ap.add_argument("--id", required=True)
ap.add_argument("--mesh", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--work", default="")
ap.add_argument("--photos", default="", help="folder the photo paths of bodies.json are relative to")
ap.add_argument("--stage", default="full")
ap.add_argument("--faces", type=int, default=0, help="decimate the raw mesh to this many faces first")
ap.add_argument("--resume", action="store_true", help="start from the checkpoint saved after the wheels")
ap.add_argument("--debug", action="store_true", help="dump the labelling arrays")
args = ap.parse_args(argv)
CFG = json.load(open(args.cfg))[args.id]
WORK = args.work or os.path.dirname(os.path.abspath(args.out))
os.makedirs(WORK, exist_ok=True)
HERE = os.path.dirname(os.path.abspath(args.cfg))


def log(*a):
    print("GEN", *a, flush=True)


car = None


def verts_np(o=None):
    o = o or car
    a = np.empty(len(o.data.vertices) * 3, np.float64)
    o.data.vertices.foreach_get("co", a)
    return a.reshape(-1, 3)


def set_verts(a, o=None):
    o = o or car
    o.data.vertices.foreach_set("co", a.astype(np.float64).ravel())
    o.data.update()


def apply_matrix(m):
    v = verts_np()
    M = np.array(m)
    v = v @ M[:3, :3].T + M[:3, 3]
    set_verts(v)


def decimate(target):
    n = len(car.data.polygons)
    if n <= target:
        return
    mod = car.modifiers.new("Dec", "DECIMATE")
    mod.ratio = target / n
    bpy.context.view_layer.objects.active = car
    bpy.ops.object.modifier_apply(modifier=mod.name)
    log("decimated", n, "->", len(car.data.polygons))


# drop floating islands (generator crumbs): keep the biggest connected part(s)
def keep_main_islands(min_share=0.02):
    bm = bmesh.new()
    bm.from_mesh(car.data)
    bm.verts.ensure_lookup_table()
    seen = set()
    islands = []
    for v in bm.verts:
        if v.index in seen:
            continue
        stack, comp = [v], []
        seen.add(v.index)
        while stack:
            x = stack.pop()
            comp.append(x)
            for e in x.link_edges:
                w = e.other_vert(x)
                if w.index not in seen:
                    seen.add(w.index)
                    stack.append(w)
        islands.append(comp)
    islands.sort(key=len, reverse=True)
    total = sum(len(c) for c in islands)

    def box(c):
        a = np.array([x.co[:] for x in c])
        return a.min(0), a.max(0)

    # a big part lying outside the main body's box is a stray object (a spare wheel the
    # generator put next to the car, a piece of the background), not a part of the car
    lo, hi = box(islands[0])
    pad = 0.03 * (hi - lo)
    lo, hi = lo - pad, hi + pad

    def inside(c):
        a, b = box(c)
        ov = np.clip(np.minimum(b, hi) - np.maximum(a, lo), 0, None)
        return np.prod(ov) >= 0.6 * np.prod(np.maximum(b - a, 1e-6))

    stray = [c for c in islands[1:] if len(c) >= min_share * total and not inside(c)]
    if stray:
        log("stray parts outside the body:", len(stray), "verts", sum(len(c) for c in stray))
    drop = [v for c in islands if len(c) < min_share * total or any(c is s for s in stray) for v in c]
    if drop:
        bmesh.ops.delete(bm, geom=drop, context="VERTS")
        bm.to_mesh(car.data)
    bm.free()
    log("islands", len(islands), "dropped verts", len(drop))


def prepare():
    """Import the raw mesh, orient, level and scale it (sets the global `car`)."""
    global car
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=args.mesh)
    objs = [o for o in bpy.context.scene.objects if o.type == "MESH"]
    for o in objs:
        o.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    if len(objs) > 1:
        bpy.ops.object.join()
    car = bpy.context.view_layer.objects.active
    car.name = "GenBody"
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    for o in list(bpy.context.scene.objects):
        if o is not car:
            bpy.data.objects.remove(o, do_unlink=True)
    car.data.materials.clear()
    log("faces", len(car.data.polygons), "verts", len(car.data.vertices))

    if args.faces:
        decimate(args.faces)
    keep_main_islands()

    # ---------------------------------------------------------------- 1. orientation
    v = verts_np()
    c = v.mean(0)
    xy = v[:, :2] - c[:2]
    w, vec = np.linalg.eigh(np.cov(xy.T))
    major = vec[:, np.argmax(w)]
    yaw = math.atan2(major[0], major[1])  # rotate the major axis onto +Y
    apply_matrix(Matrix.Rotation(yaw, 4, "Z") @ Matrix.Translation(Vector((-c[0], -c[1], 0))))


    def sym_score(v, cell=0.01):
        """IoU of the top-view occupancy with its mirror image in X (after normalising the length to ~1)."""
        L = np.ptp(v[:, 1])
        g = np.floor(np.c_[v[:, 0], v[:, 1]] / (cell * L)).astype(int)
        a = set(map(tuple, g))
        b = set((-x - 1, y) for x, y in a)
        return len(a & b) / max(1, len(a | b))


    # refine yaw and the X offset so the car is symmetric about x = 0
    v = verts_np()
    best = (sym_score(v), 0.0, 0.0)
    L0 = np.ptp(v[:, 1])
    for d in np.radians(np.arange(-4, 4.01, 0.5)):
        R = np.array(Matrix.Rotation(d, 3, "Z"))
        vr = v @ R.T
        for dx in np.arange(-0.03, 0.031, 0.005) * L0:
            s = sym_score(vr - [dx, 0, 0])
            if s > best[0]:
                best = (s, d, dx)
    log("symmetry IoU %.3f yaw %+.2f deg dx %+.4f" % (best[0], math.degrees(best[1]), best[2]))
    apply_matrix(Matrix.Translation(Vector((-best[2], 0, 0))) @ Matrix.Rotation(best[1], 4, "Z"))


    def top_profile(v, n=40):
        y0, y1 = v[:, 1].min(), v[:, 1].max()
        idx = np.clip(((v[:, 1] - y0) / (y1 - y0) * n).astype(int), 0, n - 1)
        zmax = np.full(n, np.nan)
        for i in range(n):
            s = v[idx == i, 2]
            if len(s):
                zmax[i] = s.max()
        return zmax


    # front at -Y: the long low bonnet is the front (the roof reaches further to the rear on every body here)
    v = verts_np()
    prof = top_profile(v)
    z0, z1 = v[:, 2].min(), v[:, 2].max()
    high = np.where(prof > z0 + 0.85 * (z1 - z0))[0]
    front_gap, rear_gap = high.min(), len(prof) - 1 - high.max()
    flip = CFG.get("flip_front")
    if flip is None:
        flip = front_gap < rear_gap  # the low part (bonnet) is at +Y: turn round
    log("profile gaps: low -Y %d, low +Y %d -> turn %s" % (front_gap, rear_gap, flip))
    if flip:
        apply_matrix(Matrix.Rotation(math.pi, 4, "Z"))

    # level: the lowest points of the four corners (tyre contact) on one plane
    v = verts_np()
    pts = []
    for sx in (-1, 1):
        for sy in (-1, 1):
            m = (np.sign(v[:, 0]) == sx) & (np.sign(v[:, 1]) == sy)
            q = v[m]
            k = q[np.argsort(q[:, 2])[: max(5, len(q) // 2000)]]
            pts.append(k.mean(0))
    pts = np.array(pts)
    A = np.c_[pts[:, 0], pts[:, 1], np.ones(4)]
    (a, b, _), *_ = np.linalg.lstsq(A, pts[:, 2], rcond=None)
    pitch, roll = math.atan(b), math.atan(a)
    log("level: pitch %+.2f roll %+.2f deg" % (math.degrees(pitch), math.degrees(roll)))
    apply_matrix(Matrix.Rotation(roll, 4, "Y") @ Matrix.Rotation(-pitch, 4, "X"))
    v = verts_np()
    apply_matrix(Matrix.Translation(Vector((0, -(v[:, 1].min() + v[:, 1].max()) / 2, -v[:, 2].min()))))

    # ---------------------------------------------------------------- 2. scale to the real car
    dims = CFG["dims"]  # metres: length, width (body, no mirrors), height
    v = verts_np()
    L, H = np.ptp(v[:, 1]), np.ptp(v[:, 2])
    s = dims["length"] / L
    v *= s
    H *= s
    lowband = (v[:, 2] > 0.30 * H) & (v[:, 2] < 0.60 * H)  # below the mirrors
    W = 2 * np.percentile(np.abs(v[lowband, 0]), 99.7)
    sx = dims["width"] / W
    sz = dims["height"] / H
    log("raw proportions vs real: width x%.3f height x%.3f (length scale %.4f)" % (sx, sz, s))
    v[:, 0] *= sx if CFG.get("fit_width", True) else 1.0
    v[:, 2] *= sz if CFG.get("fit_height", True) else 1.0
    set_verts(v)

    if args.stage == "orient":
        bpy.ops.export_scene.gltf(filepath=args.out, export_format="GLB", use_selection=False)
        raise SystemExit(0)


def save_blend(name):
    bpy.ops.wm.save_as_mainfile(filepath=os.path.join(WORK, name), check_existing=False)


# ---------------------------------------------------------------- photos and cameras
def load_photo(path):
    img = bpy.data.images.load(path, check_existing=False)
    w, h = img.size
    px = np.empty(w * h * 4, np.float32)
    img.pixels.foreach_get(px)
    px = px.reshape(h, w, 4)[::-1]  # top row first
    bpy.data.images.remove(img)
    return px  # (h, w, 4) floats 0..1, sRGB values as stored in the PNG


def downsample_mask(alpha, width=256):
    h, w = alpha.shape
    f = w / width
    hh = int(h / f)
    ys = (np.arange(hh) * f).astype(int)
    xs = (np.arange(width) * f).astype(int)
    return alpha[np.ix_(ys, xs)] > 0.5, f


def cam_basis(az, el, roll, dist, target):
    C = target + dist * np.array([math.cos(el) * math.cos(az), math.cos(el) * math.sin(az), math.sin(el)])
    f = target - C
    f /= np.linalg.norm(f)
    r = np.cross(f, [0, 0, 1.0])
    r /= np.linalg.norm(r)
    u = np.cross(r, f)
    cr, sr = math.cos(roll), math.sin(roll)
    r, u = cr * r + sr * u, -sr * r + cr * u
    return C, r, u, f


def project(P, cam):
    C, r, u, f = cam
    d = P - C
    z = d @ f
    return np.c_[(d @ r) / z, -(d @ u) / z], z


def raster(xy, shape, dil=1):
    h, w = shape
    m = np.zeros((h, w), bool)
    ix = np.round(xy[:, 0]).astype(int)
    iy = np.round(xy[:, 1]).astype(int)
    ok = (ix >= 0) & (ix < w) & (iy >= 0) & (iy < h)
    m[iy[ok], ix[ok]] = True
    for _ in range(dil):
        m2 = m.copy()
        m2[1:] |= m[:-1]; m2[:-1] |= m[1:]; m2[:, 1:] |= m[:, :-1]; m2[:, :-1] |= m[:, 1:]
        m = m2
    return m


def bbox_fit(xy, mask):
    """2D scale + offset that puts the projected points' bbox onto the mask's bbox."""
    ys, xs = np.nonzero(mask)
    mx0, mx1, my0, my1 = xs.min(), xs.max(), ys.min(), ys.max()
    px0, py0 = xy.min(0)
    px1, py1 = xy.max(0)
    s = 0.5 * ((mx1 - mx0) / max(1e-9, px1 - px0) + (my1 - my0) / max(1e-9, py1 - py0))
    t = np.array([(mx0 + mx1) / 2, (my0 + my1) / 2]) - s * np.array([(px0 + px1) / 2, (py0 + py1) / 2])
    return s, t


def iou(a, b):
    return (a & b).sum() / max(1, (a | b).sum())


def fit_camera(P, mask, target, L, az_range=None, wheels=None):
    """Grid + local search over azimuth, elevation, roll and perspective (distance in car lengths); the image
    scale/offset follow from the silhouette bbox, then get a fine tune. `wheels` = (hub centres marked on the
    photo in mask pixels {"front": xy, "rear": xy}, axle y's, half track, radius): the silhouette alone can't
    tell a nose-heavy mesh from a wrong camera, the hubs can - their reprojection error is a penalty."""
    sub = P[np.random.default_rng(0).choice(len(P), min(len(P), 60000), replace=False)]
    best = (-1, None)
    wk = CFG.get("wheel_weight", 2.0)

    def score(az, el, roll, k, ds=1.0, dt=(0.0, 0.0)):
        cam = cam_basis(az, el, roll, k * L, target)
        xy, z = project(sub, cam)
        s, t = bbox_fit(xy, mask)
        s *= ds
        t = t + np.array(dt)
        sc = iou(raster(xy * s + t, mask.shape), mask)
        if wheels:
            marks, ys, xw, r = wheels
            side = np.sign(cam[0][0]) or 1.0
            err = []
            for key, y in (("front", ys[0]), ("rear", ys[1])):
                if key in marks:
                    q, _ = project(np.array([[side * xw, y, r]]), cam)
                    err.append(np.linalg.norm(q[0] * s + t - marks[key]))
            sc -= wk * np.mean(err) / mask.shape[1]
        return sc, (cam, s, t)

    azs = np.radians(np.arange(0, 360, 4)) if az_range is None else np.radians(np.arange(*az_range))
    for az in azs:
        for el in np.radians([2, 6, 10, 14, 18, 24]):
            for k in (1.4, 1.8, 2.4, 3.5):
                sc, p = score(az, el, 0.0, k)
                if sc > best[0]:
                    best = (sc, (az, el, 0.0, k, 1.0, 0.0, 0.0))
    log("camera coarse IoU %.3f az %.0f el %.0f k %.1f" % (best[0], math.degrees(best[1][0]), math.degrees(best[1][1]), best[1][3]))
    x = list(best[1])
    steps = [math.radians(2), math.radians(2), math.radians(1), 0.2, 0.01, 1.0, 1.0]
    lo = [None, math.radians(-5), math.radians(-6), CFG.get("k_min", 1.3), 0.9, -20, -20]
    hi = [None, math.radians(40), math.radians(6), 6.0, 1.1, 20, 20]
    cur = best[0]
    for it in range(6):
        improved = False
        for i in range(7):
            for sgn in (-1, 1):
                y = list(x)
                y[i] += sgn * steps[i]
                if lo[i] is not None and not (lo[i] <= y[i] <= hi[i]):
                    continue
                sc, _ = score(y[0], y[1], y[2], y[3], y[4], (y[5], y[6]))
                if sc > cur:
                    cur, x, improved = sc, y, True
        if not improved:
            steps = [s / 2 for s in steps]
    sc, (cam, s, t) = score(x[0], x[1], x[2], x[3], x[4], (x[5], x[6]))
    log("camera fine IoU %.3f az %.1f el %.1f roll %.1f k %.2f" % (sc, math.degrees(x[0]), math.degrees(x[1]), math.degrees(x[2]), x[3]))
    return cam, s, t, sc


def bvh_of(o):
    bm = bmesh.new()
    bm.from_mesh(o.data)
    t = BVHTree.FromBMesh(bm)
    bm.free()
    return t


def vertex_normals(o):
    n = np.empty(len(o.data.vertices) * 3)
    o.data.vertices.foreach_get("normal", n)
    return n.reshape(-1, 3)


def symmetrize(keep_positive):
    """Bisect at x = 0, keep the side the photo shows, mirror it across."""
    bm = bmesh.new()
    bm.from_mesh(car.data)
    geom = bm.verts[:] + bm.edges[:] + bm.faces[:]
    bmesh.ops.bisect_plane(bm, geom=geom, dist=0.0005, plane_co=(0, 0, 0), plane_no=(1, 0, 0),
                           clear_inner=keep_positive, clear_outer=not keep_positive)
    for v in bm.verts:
        if abs(v.co.x) < 0.0006:
            v.co.x = 0.0
    bmesh.ops.mirror(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], axis="X", merge_dist=0.001)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(car.data)
    bm.free()
    car.data.update()
    log("symmetrised, kept", "+X" if keep_positive else "-X", "faces", len(car.data.polygons))


def find_axles():
    v = verts_np()
    out = []
    for sgn in (-1, 1):
        half = v[(np.sign(v[:, 1]) == sgn) & (np.abs(v[:, 0]) > 0.3)]
        q = half[half[:, 2] < half[:, 2].min() + 0.04]
        ys = np.sort(q[:, 1])
        lo, hi = np.percentile(ys, 3), np.percentile(ys, 97)
        out.append((lo + hi) / 2)
    xs = np.abs(v[(v[:, 2] < 0.04) & (np.abs(v[:, 0]) > 0.3), 0])
    log("axles at y %.3f / %.3f, wheelbase %.3f (real %.3f); contact |x| %.3f..%.3f" % (
        out[0], out[1], out[1] - out[0], CFG["dims"]["wheelbase"], np.percentile(xs, 3), np.percentile(xs, 97)))
    return out


def cylinder_x(name, x0, x1, y, z, r, seg=72):
    bm = bmesh.new()
    ring0 = [bm.verts.new((x0, y + r * math.cos(2 * math.pi * i / seg), z + r * math.sin(2 * math.pi * i / seg))) for i in range(seg)]
    ring1 = [bm.verts.new((x1, y + r * math.cos(2 * math.pi * i / seg), z + r * math.sin(2 * math.pi * i / seg))) for i in range(seg)]
    for i in range(seg):
        j = (i + 1) % seg
        bm.faces.new((ring0[i], ring0[j], ring1[j], ring1[i]))
    bm.faces.new(ring0[::-1])
    bm.faces.new(ring1)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    o = bpy.data.objects.new(name, me)
    bpy.context.scene.collection.objects.link(o)
    return o


def fit_gen_tyre(y_a, x_lo, x_hi):
    """The generator's own tyre near the axle at y_a: a circle in (y, z) standing on the ground (centre z = r),
    fitted to the tread (outward-facing, between the sidewalls, lower half). Returns (yc, r, inliers) or None."""
    v = verts_np()
    n = vertex_normals(car)
    ax = np.abs(v[:, 0])
    m = (ax > x_lo) & (ax < x_hi) & (np.abs(v[:, 1] - y_a) < 0.6) & (v[:, 2] > 0.04) & (v[:, 2] < 0.5) & (np.abs(n[:, 0]) < 0.5)
    q, nq = v[m], n[m]
    if len(q) < 200:
        return None
    best = (0, None, None)
    for yc in np.arange(y_a - 0.15, y_a + 0.1501, 0.005):
        dy = q[:, 1] - yc
        r = (dy ** 2 + q[:, 2] ** 2) / (2 * q[:, 2])
        ok = (r > 0.25) & (r < 0.55)
        if ok.sum() < 100:
            continue
        hist, edges = np.histogram(r[ok], bins=np.arange(0.25, 0.5501, 0.005))
        i = int(np.convolve(hist, [1, 1, 1], "same").argmax())
        rc = (edges[i] + edges[i + 1]) / 2
        near = ok & (np.abs(r - rc) < 0.008)
        # the tread's normal points away from the wheel centre
        rad = np.c_[dy, q[:, 2] - rc] / rc
        good = near & ((nq[:, 1] * rad[:, 0] + nq[:, 2] * rad[:, 1]) > 0.8)
        if good.sum() > best[0]:
            best = (int(good.sum()), yc, float(np.median(r[good])))
    if best[1] is None or best[0] < 150:
        return None
    return best[1], best[2], best[0]


def cut_wheel_wells(axles, R, gap, x_in, extra=()):
    W2 = CFG["dims"]["width"] / 2
    cut = []
    for y in axles:
        for sx in (-1, 1):
            a, b = sorted((sx * x_in, sx * (W2 + 0.3)))
            cut.append(cylinder_x("Cut", a, b, y, R, R + gap))
    for (y, z, r, xi) in extra:  # the generator's tyres, bigger than ours or not where ours are
        for sx in (-1, 1):
            a, b = sorted((sx * xi, sx * (W2 + 0.3)))
            cut.append(cylinder_x("Cut", a, b, y, z, r))
    for o in cut[1:]:
        o.select_set(True)
    bpy.ops.object.select_all(action="DESELECT")
    for o in cut:
        o.select_set(True)
    bpy.context.view_layer.objects.active = cut[0]
    bpy.ops.object.join()
    cutter = bpy.context.view_layer.objects.active
    mod = car.modifiers.new("Wells", "BOOLEAN")
    mod.operation = "DIFFERENCE"
    mod.solver = "EXACT"
    mod.use_self = True  # the cutters overlap where the generator's tyre and ours do
    mod.use_hole_tolerant = True
    mod.object = cutter
    bpy.ops.object.select_all(action="DESELECT")
    car.select_set(True)
    bpy.context.view_layer.objects.active = car
    bpy.ops.object.modifier_apply(modifier=mod.name)
    bpy.data.objects.remove(cutter, do_unlink=True)
    log("wheel wells cut, faces", len(car.data.polygons))


def new_mat(name, rgb, rough=0.5, metal=0.0, coat=0.0, alpha=1.0, spec=0.5):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*rgb, 1)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    b.inputs["Coat Weight"].default_value = coat
    b.inputs["Specular IOR Level"].default_value = spec
    return m


def build_wheel(name, R, width, rim_r, spokes, side):
    """Tyre + alloy around the X axis at the origin; side = +1 for the right-hand wheels (face towards +X)."""
    rub = bpy.data.materials.get("Rubber") or new_mat("Rubber", (0.012, 0.012, 0.014), rough=0.85)
    alloy = bpy.data.materials.get("Alloy") or new_mat("Alloy", (0.6, 0.61, 0.63), rough=0.3, metal=0.55)
    dark = bpy.data.materials.get("WheelDark") or new_mat("WheelDark", (0.02, 0.02, 0.022), rough=0.6)
    bm = bmesh.new()
    seg = 96
    hw = width / 2
    # tyre: profile in (x, r), revolved about X
    prof = [(-hw * 0.80, rim_r + 0.004), (-hw * 0.97, rim_r + 0.03), (-hw, (rim_r + R) / 2), (-hw * 0.93, R - 0.02),
            (-hw * 0.75, R), (hw * 0.75, R), (hw * 0.93, R - 0.02), (hw, (rim_r + R) / 2), (hw * 0.97, rim_r + 0.03),
            (hw * 0.80, rim_r + 0.004)]
    rings = []
    for x, r in prof:
        rings.append([bm.verts.new((x, r * math.cos(2 * math.pi * i / seg), r * math.sin(2 * math.pi * i / seg))) for i in range(seg)])
    for k in range(len(rings) - 1):
        for i in range(seg):
            j = (i + 1) % seg
            f = bm.faces.new((rings[k][i], rings[k][j], rings[k + 1][j], rings[k + 1][i]))
            f.material_index = 0
            f.smooth = True
    # rim: barrel lip ring, recessed dish with spokes, hub, dark backing disc
    face_x = hw * 0.62
    def ring(x, r, n=seg):
        return [bm.verts.new((x, r * math.cos(2 * math.pi * i / n), r * math.sin(2 * math.pi * i / n))) for i in range(n)]
    lip_o = ring(hw * 0.80, rim_r + 0.004)
    lip_i = ring(face_x + 0.012, rim_r - 0.012)
    lip_b = ring(face_x - 0.03, rim_r - 0.016)
    for A, B in ((lip_o, lip_i), (lip_i, lip_b)):
        for i in range(seg):
            j = (i + 1) % seg
            f = bm.faces.new((A[i], A[j], B[j], B[i]))
            f.material_index = 1
            f.smooth = True
    back = ring(-hw * 0.3, rim_r)
    f = bm.faces.new(back)
    f.material_index = 2
    # spokes: tapered boxes from the hub to the barrel, slightly dished
    hub_r, n = 0.07, spokes
    w_hub, w_rim = (0.075, 0.06) if n <= 6 else (0.04, 0.032)
    for k in range(n):
        a = 2 * math.pi * k / n
        quad = []
        for r, wdt, x in ((hub_r, w_hub, face_x + 0.004), (rim_r - 0.014, w_rim, face_x - 0.014)):
            da = wdt / (2 * r)
            quad += [(x, r * math.cos(a - da), r * math.sin(a - da)), (x, r * math.cos(a + da), r * math.sin(a + da))]
        top = [bm.verts.new(p) for p in (quad[0], quad[1], quad[3], quad[2])]
        bot = [bm.verts.new((p[0] - 0.028, p[1], p[2])) for p in (quad[0], quad[1], quad[3], quad[2])]
        f = bm.faces.new(top)
        f.material_index = 1
        for i in range(4):
            j = (i + 1) % 4
            f = bm.faces.new((top[i], bot[i], bot[j], top[j]))
            f.material_index = 1
    hub = ring(face_x + 0.006, hub_r, 32)
    f = bm.faces.new(hub)
    f.material_index = 1
    cap = ring(face_x + 0.012, hub_r * 0.55, 32)
    f = bm.faces.new(cap)
    f.material_index = 1
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    if side < 0:
        bmesh.ops.scale(bm, vec=(-1, 1, 1), verts=bm.verts)
        bmesh.ops.reverse_faces(bm, faces=bm.faces)
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    for m in (rub, alloy, dark):
        me.materials.append(m)
    o = bpy.data.objects.new(name, me)
    bpy.context.scene.collection.objects.link(o)
    return o


def srgb_to_lab(c):
    c = np.clip(c, 0, 1)
    lin = np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)
    M = np.array([[0.4124, 0.3576, 0.1805], [0.2126, 0.7152, 0.0722], [0.0193, 0.1192, 0.9505]])
    xyz = lin @ M.T / np.array([0.9505, 1.0, 1.089])
    f = np.where(xyz > 0.008856, np.cbrt(xyz), 7.787 * xyz + 16 / 116)
    return np.c_[116 * f[:, 1] - 16, 500 * (f[:, 0] - f[:, 1]), 200 * (f[:, 1] - f[:, 2])]


def sample(px, xy):
    """Bilinear RGBA at pixel coordinates."""
    h, w = px.shape[:2]
    x = np.clip(xy[:, 0], 0, w - 1.001)
    y = np.clip(xy[:, 1], 0, h - 1.001)
    x0, y0 = x.astype(int), y.astype(int)
    fx, fy = (x - x0)[:, None], (y - y0)[:, None]
    a = px[y0, x0] * (1 - fx) + px[y0, x0 + 1] * fx
    b = px[y0 + 1, x0] * (1 - fx) + px[y0 + 1, x0 + 1] * fx
    return a * (1 - fy) + b * fy


def project_photo(photo, P, N, bvh, mirror):
    """Colour (rgb) + weight per point from one photo with its fitted camera; mirror=True samples each point's
    mirror twin (x -> -x), which the photo may see when the point itself is on the hidden side."""
    px, cam, s, t = photo["px"], photo["cam"], photo["s"], photo["t"]
    Q = P * np.array([-1, 1, 1]) if mirror else P
    NQ = N * np.array([-1, 1, 1]) if mirror else N
    C = cam[0]
    xy, z = project(Q, cam)
    xy = xy * s + t
    d = C - Q
    dist = np.linalg.norm(d, axis=1)
    cosv = np.einsum("ij,ij->i", NQ, d / dist[:, None])
    rgba = sample(px, xy)
    h, w = px.shape[:2]
    inside = (xy[:, 0] >= 1) & (xy[:, 0] < w - 2) & (xy[:, 1] >= 1) & (xy[:, 1] < h - 2)
    cand = np.where(inside & (cosv > 0.12) & (rgba[:, 3] > 0.95))[0]
    vis = np.zeros(len(P), bool)
    Cv = Vector(C)
    for i in cand:
        q = Q[i]
        dv = Vector(q) - Cv
        L = dv.length
        hit = bvh.ray_cast(Cv, dv / L, L + 0.01)
        if hit[0] is not None and (hit[0] - Cv).length > L - 0.012:
            vis[i] = True
    wgt = np.where(vis, np.clip(cosv, 0, 1) ** 1.5 * photo.get("trust", 1.0), 0.0)
    return rgba[:, :3], wgt


def neighbours(o):
    nv = len(o.data.vertices)
    e = np.empty(len(o.data.edges) * 2, int)
    o.data.edges.foreach_get("vertices", e)
    e = e.reshape(-1, 2)
    return e, nv


def diffuse_fill(col, wgt, edges, iters=60):
    """Vertices no photo sees take the average of seen neighbours, spreading inwards."""
    have = wgt > 0
    col = col.copy()
    for _ in range(iters):
        if have.all():
            break
        acc = np.zeros_like(col)
        cnt = np.zeros(len(col))
        a, b = edges[:, 0], edges[:, 1]
        for u, v in ((a, b), (b, a)):
            m = have[v] & ~have[u]
            np.add.at(acc, u[m], col[v[m]])
            np.add.at(cnt, u[m], 1)
        new = cnt > 0
        col[new] = acc[new] / cnt[new][:, None]
        have = have | new
    return col, have


def in_poly(xy, poly):
    """Even-odd rule, vectorised over points."""
    poly = np.asarray(poly, float)
    x, y = xy[:, 0], xy[:, 1]
    inside = np.zeros(len(xy), bool)
    j = len(poly) - 1
    for i in range(len(poly)):
        xi, yi = poly[i]
        xj, yj = poly[j]
        cross = ((yi > y) != (yj > y)) & (x < (xj - xi) * (y - yi) / np.where(yj - yi == 0, 1e-12, yj - yi) + xi)
        inside ^= cross
        j = i
    return inside


def visible_from(photo, Q, NQ, bvh, idx):
    """Of the points Q[idx]: which ones the photo's camera sees (facing it, nothing of the car in between)."""
    C = photo["cam"][0]
    Cv = Vector(C)
    out = np.zeros(len(Q), bool)
    for i in idx:
        q = Q[i]
        d = C - q
        L = np.linalg.norm(d)
        if np.dot(NQ[i], d / L) < 0.05:
            continue
        dv = Vector(q) - Cv
        hit = bvh.ray_cast(Cv, dv / L, L + 0.01)
        if hit[0] is not None and (hit[0] - Cv).length > L - 0.012:
            out[i] = True
    return out


def apply_regions(regions, photos, P, bvh, labl, codes, face_verts, step=1.5, min_cos=0.25):
    """Labels from polygons drawn on the photos (window outlines, lamps, grille...): rays from the photo's
    camera through the polygon's pixels (every `step` px) label the faces they hit first, and the mirror twins
    of those faces. Later polygons win over earlier ones."""
    for ph_reg in regions["photos"]:
        ph = [q for q in photos if os.path.basename(q["path"]) == os.path.basename(ph_reg["file"])]
        if not ph:
            log("regions: no photo", ph_reg["file"])
            continue
        ph = ph[0]
        C, r, u, f = ph["cam"]
        s, t = ph["s"], ph["t"]
        Cv = Vector(C)
        for reg in ph_reg["regions"]:
            poly = np.asarray(reg["poly"], float)
            x0, y0 = poly.min(0)
            x1, y1 = poly.max(0)
            gx, gy = np.meshgrid(np.arange(x0, x1 + 1e-6, step), np.arange(y0, y1 + 1e-6, step))
            pix = np.c_[gx.ravel(), gy.ravel()]
            pix = pix[in_poly(pix, poly)]
            X = (pix[:, 0] - t[0]) / s
            Y = (pix[:, 1] - t[1]) / s
            D = f[None, :] + X[:, None] * r[None, :] - Y[:, None] * u[None, :]
            D /= np.linalg.norm(D, axis=1)[:, None]
            code = codes[reg["label"]]
            n_hit = 0
            for d in D:
                hit = bvh.ray_cast(Cv, Vector(d), 50.0)
                if hit[0] is None or -hit[1].dot(Vector(d)) < min_cos:
                    continue  # (grazing hits smear a small outline over a large area)
                n_hit += 1
                labl[face_verts[hit[2]]] = code
                tw = bvh.find_nearest(Vector((-hit[0].x, hit[0].y, hit[0].z)), 0.03)
                if tw[0] is not None:
                    labl[face_verts[tw[2]]] = code
            if args.debug:
                log("  region %s %s: %d rays, %d hits" % (os.path.basename(ph_reg["file"]), reg["label"], len(D), n_hit))
    return labl


def apply_ortho_regions(regions, P, N, bvh, labl, codes, min_cos=0.05, tol=0.015):
    """Outlines drawn in metres on the body's own orthographic views (render_ortho.py): side (u = y, v = z;
    applied from both sides), front (u = x, from -Y), rear (u = -x, from +Y) and top (u = y, v = |x|);
    front/rear/top outlines are mirrored to the other half. A vertex takes the label when its view coordinates fall inside the outline and
    the view sees it (it faces the viewer and is the first thing a ray along the view direction meets), so the
    material border follows the outline at vertex resolution. No photo-to-mesh mismatch."""
    for reg in regions.get("ortho", []):
        poly = np.asarray(reg["poly"], float)
        code = codes[reg["label"]]
        mc = reg.get("min_cos", 0.35 if reg["view"] == "side" else min_cos)
        if reg["view"] == "side":
            uv = P[:, [1, 2]]
            cases = [(np.array([-1.0, 0, 0]), P[:, 0] > 0), (np.array([1.0, 0, 0]), P[:, 0] < 0)]  # ray dirs
        elif reg["view"] == "top":  # u = y, v = |x| (both halves), seen from above
            uv = np.c_[P[:, 1], np.abs(P[:, 0])]
            cases = [(np.array([0, 0, -1.0]), np.ones(len(P), bool))]
        else:
            sy = -1.0 if reg["view"] == "front" else 1.0
            ux = P[:, 0] if reg["view"] == "front" else -P[:, 0]
            uv = np.c_[np.abs(ux) * np.sign(poly[:, 0].mean() or 1.0), P[:, 2]]  # both halves
            cases = [(np.array([0, -sy, 0.0]), np.ones(len(P), bool))]
        inside = in_poly(uv, poly)
        if "zmin" in reg:  # e.g. roof rails seen from above: only on the roof, not down the tailgate glass
            inside &= P[:, 2] >= reg["zmin"]
        if "zmax" in reg:
            inside &= P[:, 2] <= reg["zmax"]
        n = 0
        for d, half in cases:
            cand = np.where(inside & half & (N @ -d > mc))[0]
            dv = Vector(d)
            for i in cand:
                o = Vector(P[i] - d * 5.0)
                hit = bvh.ray_cast(o, dv, 10.0)
                if hit[0] is not None and hit[3] > 5.0 - tol:
                    labl[i] = code
                    n += 1
        log("  ortho %s %s: %d vertices" % (reg["view"], reg["label"], n))
    return labl


def grid_vote(P, flag, w, groups, k=2, cell=0.03):
    """Share of `flag` among the (weighted) vertices around each vertex, counted on a `cell` grid in a plane
    (axes a, b of P; the first axis is taken as |value| so that both sides of the car vote together) and
    blurred over (2k+1)^2 cells."""
    out = np.zeros(len(P))
    for m, a, b in groups:
        if not m.any():
            continue
        u = np.abs(P[m, a]) if a == 0 else P[m, a]
        v = P[m, b]
        iu = ((u - u.min()) / cell).astype(int)
        iv = ((v - v.min()) / cell).astype(int)
        num = np.zeros((iu.max() + 1, iv.max() + 1))
        den = np.zeros_like(num)
        ww = w[m].astype(float)
        np.add.at(num, (iu, iv), ww * flag[m])
        np.add.at(den, (iu, iv), ww)
        pn, pd = np.pad(num, k), np.pad(den, k)
        bn, bd = np.zeros_like(num), np.zeros_like(den)
        for i in range(2 * k + 1):
            for j in range(2 * k + 1):
                bn += pn[i:i + num.shape[0], j:j + num.shape[1]]
                bd += pd[i:i + num.shape[0], j:j + num.shape[1]]
        out[np.where(m)[0]] = (bn / np.maximum(bd, 1e-6))[iu, iv]
    return out


def drop_islands(lab, edges, keep, to, min_size):
    """Connected patches of label `keep` smaller than `min_size` vertices become label `to`."""
    import collections
    m = lab == keep
    adj = collections.defaultdict(list)
    for a, b in edges[m[edges[:, 0]] & m[edges[:, 1]]]:
        adj[a].append(b)
        adj[b].append(a)
    seen = np.zeros(len(lab), bool)
    dropped = 0
    for v0 in np.where(m)[0]:
        if seen[v0]:
            continue
        comp, stack = [v0], [v0]
        seen[v0] = True
        while stack:
            for w in adj[stack.pop()]:
                if not seen[w]:
                    seen[w] = True
                    comp.append(w)
                    stack.append(w)
        if len(comp) < min_size:
            lab[comp] = to
            dropped += 1
    return dropped


def smooth_labels(lab, edges, n_lab, iters=3):
    for _ in range(iters):
        votes = np.zeros((len(lab), n_lab))
        np.add.at(votes, (np.arange(len(lab)), lab), 2.0)
        a, b = edges[:, 0], edges[:, 1]
        np.add.at(votes, (a, lab[b]), 1.0)
        np.add.at(votes, (b, lab[a]), 1.0)
        lab = votes.argmax(1)
    return lab



def hull_glass(bvh, belt, W, gap=0.012, inset=0.005, min_depth=0.06, cell=0.05, min_area=0.03):
    """Window glass for a mesh whose windows are openings (the generator models the cabin seen through the
    glass, not the glass): the convex hull of the greenhouse (above the belt line, mirrors left out) spans each
    opening from frame to frame like the real glass does. The hull is cut into ~5 cm triangles; a triangle is
    glass where it floats more than `gap` off the mesh with the cabin at least `min_depth` behind it (where
    the skin is right under it, the hull only bridges a dip: the cowl, under a spoiler). Pushed a few mm in."""
    P = verts_np()
    sel = P[(P[:, 2] > belt) & (np.abs(P[:, 0]) < W / 2 - 0.10)]
    bm = bmesh.new()
    for p in sel[:: max(1, len(sel) // 60000)]:
        bm.verts.new(p)
    bmesh.ops.convex_hull(bm, input=bm.verts, use_existing_faces=False)
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.normal.z < -0.2 or f.calc_center_median().z < belt + 0.02],
                     context="FACES")
    global HULL_BVH
    HULL_BVH = BVHTree.FromBMesh(bm)
    for _ in range(12):
        long_ = [e for e in bm.edges if e.calc_length() > cell]
        if not long_:
            break
        bmesh.ops.subdivide_edges(bm, edges=long_, cuts=1, use_grid_fill=False)
        bmesh.ops.triangulate(bm, faces=bm.faces)
    bm.normal_update()
    drop = []
    # "pane_ymin": in front of it the windscreen is a closed surface: no hull pane floating over it, and it is
    # not taken for cabin (the hull spans bonnet to roof, so a flattened windscreen lay "deep inside" it)
    y_front = CFG.get("pane_ymin", -99.0)
    for f in bm.faces:
        c = f.calc_center_median()
        if c.y < y_front:
            drop.append(f)
            continue
        loc, nrm, idx, dist = bvh.find_nearest(c)
        if loc is None or dist < gap:
            drop.append(f)
            continue
        hit = bvh.ray_cast(c, -f.normal, 2.0)
        if hit[0] is not None and hit[3] < min_depth:
            drop.append(f)
    bmesh.ops.delete(bm, geom=drop, context="FACES")
    # loose bits of glass: drop islands smaller than min_area
    seen, small = set(), []
    for f in bm.faces:
        if f in seen:
            continue
        comp, stack = [f], [f]
        seen.add(f)
        while stack:
            for e in stack.pop().edges:
                for g in e.link_faces:
                    if g not in seen:
                        seen.add(g)
                        comp.append(g)
                        stack.append(g)
        if sum(g.calc_area() for g in comp) < min_area:
            small += comp
    bmesh.ops.delete(bm, geom=small, context="FACES")
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
    bm.normal_update()
    for v in bm.verts:
        v.co -= v.normal * inset
    for f in bm.faces:
        f.smooth = True
    me = bpy.data.meshes.new("GenGlass")
    bm.to_mesh(me)
    n = len(bm.faces)
    area = sum(f.calc_area() for f in bm.faces)
    bm.free()
    o = bpy.data.objects.new("GenGlassPanes", me)
    bpy.context.scene.collection.objects.link(o)
    log("glass: %d triangles, %.2f m2 over the openings" % (n, area))
    return [o] if n else []


def enclosed(o, extra, need=8):
    """Per face: how many of 9 rays (sideways, fore/aft, up and up-diagonals) from just in front of it hit the
    car or the glass. The cabin seen through the windows is boxed in on all sides (roof above, doors and glass
    around); the outer skin always has a free way out, at least upwards or sideways."""
    bm = bmesh.new()
    bm.from_mesh(o.data)
    for e in extra:
        bm.from_mesh(e.data)
    tree = BVHTree.FromBMesh(bm)
    bm.free()
    fc = np.empty(len(o.data.polygons) * 3)
    o.data.polygons.foreach_get("center", fc)
    fc = fc.reshape(-1, 3)
    fn = np.empty(len(o.data.polygons) * 3)
    o.data.polygons.foreach_get("normal", fn)
    fn = fn.reshape(-1, 3)
    r2 = 1 / math.sqrt(2)
    dirs = [Vector(d) for d in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1),
                                (r2, 0, r2), (-r2, 0, r2), (0, r2, r2), (0, -r2, r2))]
    hits = np.zeros(len(fc), int)
    H = fc[:, 2].max()
    todo = np.where(fc[:, 2] > 0.25 * H)[0]
    for k in todo:
        c = Vector(fc[k] + fn[k] * 0.005)
        n = 0
        for d in dirs:
            if tree.ray_cast(c, d, 5.0)[0] is not None:
                n += 1
        hits[k] = n
    return hits >= need


# ================================================================ main
dims, tyre = CFG["dims"], CFG["tyre"]
Lr, Wr, Hr = dims["length"], dims["width"], dims["height"]
target = np.array([0.0, 0.0, Hr * 0.45])

photos = []
for ph in CFG["photos"]:
    path = ph["file"] if os.path.isabs(ph["file"]) else os.path.join(args.photos or HERE, ph["file"])
    px = load_photo(path)
    m, f = downsample_mask(px[:, :, 3], 256)
    photos.append(dict(px=px, mask=m, f=f, role=ph.get("role", ""), trust=ph.get("trust", 1.0), path=path,
                       az=ph.get("az"), wheels=ph.get("wheels")))


def fit_all():
    P = verts_np()
    ax = None
    for ph in photos:
        rng = None
        if ph["az"] is not None:
            rng = (ph["az"] - 30, ph["az"] + 30, 2)
        wh = None
        if ph.get("wheels"):
            ax = ax or find_axles()
            wh = ({k: np.array(v) / ph["f"] for k, v in ph["wheels"].items()}, ax, dims["track"] / 2,
                  tyre["diameter"] / 2)
        cam, s, t, sc = fit_camera(P, ph["mask"], target, Lr, rng, wh)
        ph.update(cam=cam, s=s * ph["f"], t=t * ph["f"], iou=sc)
        log("photo", os.path.basename(ph["path"]), "camera at", tuple(np.round(cam[0], 2)), "IoU %.3f" % sc)


CK = os.path.join(WORK, args.id + "_ck.blend")
CKJ = os.path.join(WORK, args.id + "_ck.json")
if args.resume:
    bpy.ops.wm.open_mainfile(filepath=CK)
    car = bpy.data.objects["GenBody"]
    st = json.load(open(CKJ))
    for ph, c in zip(photos, st["cams"]):
        ph.update(cam=tuple(np.array(x) for x in c["cam"]), s=c["s"], t=np.array(c["t"]), iou=c["iou"])
    axles, x_w, x_in, R = st["axles"], st["x_w"], st["x_in"], st["R"]
    gen_tyres = st.get("gen_tyres", [])
    wb = axles[1] - axles[0]
    log("resumed from", CK)
    # the wheels are cheap: build them again so wheel settings can change without a full run
    for o in [o for o in bpy.data.objects if o.name.startswith("Wheel")]:
        bpy.data.objects.remove(o, do_unlink=True)
    for mn in ("Rubber", "Alloy", "WheelDark"):
        if bpy.data.materials.get(mn):
            bpy.data.materials.remove(bpy.data.materials[mn])
    for y in axles:
        for sx in (-1, 1):
            o = build_wheel("Wheel", R, tyre["width"], tyre["rim_in"] * 0.0254 / 2, tyre.get("spokes", 10), sx)
            o.location = (sx * x_w, y, R)
else:
    prepare()
    fit_all()
    # the side the front photo shows is the one to keep
    keep_pos = photos[0]["cam"][0][0] > 0
    symmetrize(keep_pos)
    if CFG.get("smooth_iter", 16):  # the generator's surfaces are lumpy: a volume-preserving Laplacian pass
        m = car.modifiers.new("smooth", "LAPLACIANSMOOTH")
        m.iterations = CFG.get("smooth_iter", 16)
        m.lambda_factor = CFG.get("smooth_lambda", 1.0)
        m.lambda_border = 0.0
        m.use_volume_preserve = True
        m.use_normalized = True
        bpy.context.view_layer.objects.active = car
        bpy.ops.object.modifier_apply(modifier="smooth")
        log("smoothed (Laplacian, %d iterations)" % m.iterations if False else "smoothed")
    fit_all()  # again on the symmetric mesh

    # ---------------------------------------------------------------- wheels
    R = tyre["diameter"] / 2
    axles = find_axles()
    fo = dims.get("front_overhang")
    if fo:
        # a close front 3/4 photo makes the generator stretch the nose and squash the tail: move the
        # axles to the real overhangs by stretching the parts between the arches (the arches stay rigid)
        v = verts_np()
        y0, y1 = v[:, 1].min(), v[:, 1].max()
        t0 = y0 + fo
        t1 = t0 + dims["wheelbase"]
        r = R + 0.12
        xp = [y0, axles[0] - r, axles[0] + r, axles[1] - r, axles[1] + r, y1]
        fp = [y0, t0 - r, t0 + r, t1 - r, t1 + r, y1]
        if all(b > a + 0.05 for a, b in zip(xp, xp[1:])) and all(b > a + 0.05 for a, b in zip(fp, fp[1:])):
            log("axle warp: front overhang %.3f -> %.3f, wheelbase %.3f -> %.3f, rear overhang %.3f -> %.3f" % (
                axles[0] - y0, fo, axles[1] - axles[0], dims["wheelbase"], y1 - axles[1], y1 - t1))
            v[:, 1] = np.interp(v[:, 1], xp, fp)
            set_verts(v)
            fit_all()
            axles = find_axles()
        else:
            log("axle warp skipped: segments would fold", xp, fp)
    wb = axles[1] - axles[0]
    if abs(wb / dims["wheelbase"] - 1) > 0.06:
        log("WARNING wheelbase off by %.1f%%" % (100 * (wb / dims["wheelbase"] - 1)))
    x_w = dims["track"] / 2
    x_in = x_w - tyre["width"] / 2 - 0.07
    gap = CFG.get("arch_gap", 0.035)
    gen_tyres = []
    if CFG.get("cut_gen_tyres", True):
        v = verts_np()
        xs = np.abs(v[(v[:, 2] < 0.04) & (np.abs(v[:, 0]) > 0.3), 0])
        x_lo, x_hi = np.percentile(xs, 3) + 0.015, np.percentile(xs, 97) - 0.015
        for y in axles:
            f = fit_gen_tyre(y, x_lo, x_hi)
            if f is None:
                log("generated tyre at y %.3f: not found" % y)
                continue
            yc, r, n_in = f
            # needed only when it sticks out of our wheel well
            out = math.hypot(yc - y, r - R) + r + 0.012 > R + gap + 0.005
            log("generated tyre at y %.3f: centre y %.3f r %.3f (ours r %.3f), %d tread points%s" % (
                y, yc, r, R, n_in, ", cut" if out else ""))
            if out and r < R + 0.12:
                gen_tyres.append((float(yc), float(r), float(r + 0.012), float(min(x_in, x_lo - 0.05))))
    cut_wheel_wells(axles, R, gap, x_in, gen_tyres)
    keep_main_islands(0.002)
    wheels = []
    for y in axles:
        for sx in (-1, 1):
            o = build_wheel("Wheel", R, tyre["width"], tyre["rim_in"] * 0.0254 / 2, tyre.get("spokes", 10), sx)
            o.location = (sx * x_w, y, R)
            wheels.append(o)
    bpy.ops.wm.save_as_mainfile(filepath=CK, check_existing=False)
    json.dump({"cams": [{"cam": [list(map(float, x)) for x in ph["cam"]], "s": float(ph["s"]),
                         "t": list(map(float, ph["t"])), "iou": float(ph["iou"])} for ph in photos],
               "axles": [float(y) for y in axles], "x_w": x_w, "x_in": x_in, "R": R, "gen_tyres": gen_tyres},
              open(CKJ, "w"))

# what is left of the generator's tyres below the axles (crescents around ours when its tyre was oval or off
# centre): drop the skin in a ring just outside our wheel well, inside the body's outer side plane; the outer
# sidewall left behind is then a loose piece and goes with the other crumbs
if CFG.get("tyre_ring_clean", True):
    gap_ = CFG.get("arch_gap", 0.035)
    x_out = CFG.get("tyre_ring_xmax", x_w + tyre["width"] / 2 - 0.02)
    bm = bmesh.new()
    bm.from_mesh(car.data)
    dead = []
    for f in bm.faces:
        c = f.calc_center_median()
        if c.z >= R or abs(c.x) < x_in - 0.02 or abs(c.x) > x_out:
            continue
        r = min(math.hypot(c.y - y, c.z - R) for y in axles)
        if R + gap_ - 0.005 < r < R + 0.14:
            dead.append(f)
    bmesh.ops.delete(bm, geom=dead, context="FACES")
    bm.to_mesh(car.data)
    bm.free()
    car.data.update()
    log("tyre ring: %d faces dropped" % len(dead))
    keep_main_islands(0.002)

# the roof and bonnet catch the studio light: the generator's ripples there read as lumps, so smooth the
# upward-facing skin harder (weighted by how much it faces up, so there is no seam)
if CFG.get("smooth_top_iter", 0):
    Nt = vertex_normals(car)
    w = np.clip((Nt[:, 2] - 0.45) / 0.3, 0, 1) * (verts_np()[:, 2] > 0.5)
    vg = car.vertex_groups.new(name="TopSkin")
    for k in np.where(w > 0)[0]:
        vg.add([int(k)], float(w[k]), "REPLACE")
    m = car.modifiers.new("smooth_top", "LAPLACIANSMOOTH")
    m.iterations = CFG["smooth_top_iter"]
    m.lambda_factor = CFG.get("smooth_top_lambda", 2.0)
    m.lambda_border = 0.0
    m.use_volume_preserve = True
    m.use_normalized = True
    m.vertex_group = "TopSkin"
    bpy.context.view_layer.objects.active = car
    bpy.ops.object.modifier_apply(modifier="smooth_top")
    car.vertex_groups.remove(car.vertex_groups["TopSkin"])
    log("top skin smoothed (%d iterations, %d vertices)" % (CFG["smooth_top_iter"], int((w > 0).sum())))

# big flat panels (roof, bonnet): pull the upward-facing skin onto a fitted smooth surface
# z = sum a_ij y^i x^2j (even in x: the car is symmetric), fading out towards the box's edges
for fb in CFG.get("flatten", []):
    v = verts_np()
    Nt = vertex_normals(car)
    ax = np.abs(v[:, 0])
    sel = (v[:, 1] > fb["y0"]) & (v[:, 1] < fb["y1"]) & (ax < fb["xmax"]) & (v[:, 2] > fb["zmin"]) & (Nt[:, 2] > 0.5)
    if sel.sum() < 500:
        log("flatten: too few points", fb)
        continue
    dy, dx = fb.get("deg", [4, 2])
    yc, ys = (fb["y0"] + fb["y1"]) / 2, (fb["y1"] - fb["y0"]) / 2

    def basis(y, x):
        t = (y - yc) / ys
        return np.stack([t ** i * (x / fb["xmax"]) ** (2 * j) for i in range(dy + 1) for j in range(dx + 1)], 1)

    q = v[sel]
    keep = np.ones(len(q), bool)
    for _ in range(3):  # drop the lumps and the rails from the fit, then fit again
        coef, *_ = np.linalg.lstsq(basis(q[keep, 1], q[keep, 0]), q[keep, 2], rcond=None)
        res = q[:, 2] - basis(q[:, 1], q[:, 0]) @ coef
        keep = np.abs(res) < max(0.006, 2.5 * np.std(res[keep]))
    edge = np.minimum.reduce([v[sel, 1] - fb["y0"], fb["y1"] - v[sel, 1], fb["xmax"] - ax[sel]])
    w = np.clip((Nt[sel, 2] - 0.5) / 0.3, 0, 1) * np.clip(edge / fb.get("fade", 0.08), 0, 1)
    z = v[sel, 2]
    v[sel, 2] = z + w * (basis(v[sel, 1], v[sel, 0]) @ coef - z)
    set_verts(v)
    log("flattened %d vertices (y %.2f..%.2f, |x| < %.2f): residual %.1f mm rms" % (
        sel.sum(), fb["y0"], fb["y1"], fb["xmax"], 1000 * np.sqrt(np.mean(res[keep] ** 2))))
# the same for the side glass: |x| = f(y, z) over the sideways-facing skin in a box
for fb in CFG.get("flatten_side", []):
    v = verts_np()
    Nt = vertex_normals(car)
    ax = np.abs(v[:, 0])
    out = np.sign(v[:, 0]) * Nt[:, 0]  # how much the vertex faces away from the middle
    sel = (v[:, 1] > fb["y0"]) & (v[:, 1] < fb["y1"]) & (v[:, 2] > fb["z0"]) & (v[:, 2] < fb["z1"]) & \
        (out > 0.5) & (ax > fb.get("xmin", 0.4))
    if sel.sum() < 500:
        log("flatten_side: too few points", fb)
        continue
    dy, dz = fb.get("deg", [3, 2])
    yc, ys = (fb["y0"] + fb["y1"]) / 2, (fb["y1"] - fb["y0"]) / 2
    zc, zs = (fb["z0"] + fb["z1"]) / 2, (fb["z1"] - fb["z0"]) / 2

    def basis(y, z):
        return np.stack([((y - yc) / ys) ** i * ((z - zc) / zs) ** j for i in range(dy + 1) for j in range(dz + 1)], 1)

    q = v[sel]
    keep = np.ones(len(q), bool)
    for _ in range(3):
        coef, *_ = np.linalg.lstsq(basis(q[keep, 1], q[keep, 2]), np.abs(q[keep, 0]), rcond=None)
        res = np.abs(q[:, 0]) - basis(q[:, 1], q[:, 2]) @ coef
        keep = np.abs(res) < max(0.006, 2.5 * np.std(res[keep]))
    edge = np.minimum.reduce([v[sel, 1] - fb["y0"], fb["y1"] - v[sel, 1], v[sel, 2] - fb["z0"], fb["z1"] - v[sel, 2]])
    w = np.clip((out[sel] - 0.5) / 0.3, 0, 1) * np.clip(edge / fb.get("fade", 0.04), 0, 1)
    xa = ax[sel]
    v[sel, 0] = np.sign(v[sel, 0]) * (xa + w * (basis(v[sel, 1], v[sel, 2]) @ coef - xa))
    set_verts(v)
    log("side-flattened %d vertices (y %.2f..%.2f, z %.2f..%.2f): residual %.1f mm rms" % (
        sel.sum(), fb["y0"], fb["y1"], fb["z0"], fb["z1"], 1000 * np.sqrt(np.mean(res[keep] ** 2))))
# and for the nose / tail fascia: y = f(|x|, z) over the skin facing forward (side -1) or back (side 1)
for fb in CFG.get("flatten_end", []):
    v = verts_np()
    Nt = vertex_normals(car)
    ax = np.abs(v[:, 0])
    sd = fb["side"]
    yend = v[:, 1].max() if sd > 0 else v[:, 1].min()
    face = Nt[:, 1] * sd
    sel = (ax < fb["xmax"]) & (v[:, 2] > fb["z0"]) & (v[:, 2] < fb["z1"]) & (face > 0.5) & \
        (np.abs(v[:, 1] - yend) < fb.get("depth", 0.5))
    if sel.sum() < 500:
        log("flatten_end: too few points", fb)
        continue
    dx, dz = fb.get("deg", [4, 3])
    zc, zs = (fb["z0"] + fb["z1"]) / 2, (fb["z1"] - fb["z0"]) / 2

    def basis(x, z):
        return np.stack([(x / fb["xmax"]) ** (2 * i) * ((z - zc) / zs) ** j for i in range(dx + 1) for j in range(dz + 1)], 1)

    q = v[sel]
    keep = np.ones(len(q), bool)
    for _ in range(3):
        coef, *_ = np.linalg.lstsq(basis(q[keep, 0], q[keep, 2]), q[keep, 1], rcond=None)
        res = q[:, 1] - basis(q[:, 0], q[:, 2]) @ coef
        keep = np.abs(res) < max(0.006, 2.5 * np.std(res[keep]))
    edge = np.minimum.reduce([fb["xmax"] - ax[sel], v[sel, 2] - fb["z0"], fb["z1"] - v[sel, 2]])
    w = np.clip((face[sel] - 0.5) / 0.3, 0, 1) * np.clip(edge / fb.get("fade", 0.05), 0, 1) * fb.get("strength", 1.0)
    # only pull lumps in, never push the skin out over a recess (plate / intake holes stay holes)
    tgt = basis(v[sel, 0], v[sel, 2]) @ coef
    dy = tgt - v[sel, 1]
    dy = np.where(np.abs(dy) < fb.get("max_move", 0.03), dy, 0.0)
    v[sel, 1] = v[sel, 1] + w * dy
    set_verts(v)
    log("end-flattened %s %d vertices (|x| < %.2f, z %.2f..%.2f): residual %.1f mm rms" % (
        "rear" if sd > 0 else "front", sel.sum(), fb["xmax"], fb["z0"], fb["z1"], 1000 * np.sqrt(np.mean(res[keep] ** 2))))

# ---------------------------------------------------------------- colours
P = verts_np()
N = vertex_normals(car)
bvh = bvh_of(car)
if args.debug:  # projected vertices per photo, for an overlay check
    for k, ph in enumerate(photos):
        xy, _ = project(P, ph["cam"])
        facing = np.einsum("ij,ij->i", N, ph["cam"][0] - P) > 0
        np.save(os.path.join(WORK, "%s_proj%d.npy" % (args.id, k)), np.c_[xy * ph["s"] + ph["t"], P, facing])
best_c = np.zeros((len(P), 3))
best_w = np.zeros(len(P))
for ph in photos:
    for mirror in (False, True):
        c, w = project_photo(ph, P, N, bvh, mirror)
        better = w > best_w
        best_c[better] = c[better]
        best_w[better] = w[better]
edges, nv = neighbours(car)
col, have = diffuse_fill(best_c, best_w, edges)
log("seen vertices %.1f%%, filled %.1f%%" % (100 * (best_w > 0).mean(), 100 * have.mean()))

# paint colour: the doors (middle of the wheelbase, below the window line, the outer skin)
belt = CFG.get("belt", 0.62) * Hr
door = (best_w > 0.4) & (np.abs(P[:, 0]) > 0.42 * Wr) & (P[:, 2] > 0.33 * Hr) & (P[:, 2] < belt - 0.06) & \
       (P[:, 1] > axles[0] + 0.35 * wb) & (P[:, 1] < axles[1] - 0.25 * wb)
lab = srgb_to_lab(col)
paint_lab = np.median(lab[door], axis=0)
log("paint colour (Lab) %s from %d door vertices" % (np.round(paint_lab, 1), door.sum()))
dL = np.abs(lab[:, 0] - paint_lab[0])
dC = np.linalg.norm(lab[:, 1:] - paint_lab[1:], axis=1)
tolL, tolC = CFG.get("paint_tol_L", 16.0), CFG.get("paint_tol_C", 9.0)
paintlike = (dL < tolL) & (dC < tolC)

PAINT, GLASS, TRIM = 0, 1, 2
LAMP_CLEAR, LAMP_RED, LAMP_AMBER, CHROME, GRILLE, CLAD = 5, 6, 7, 8, 9, 10
CODES = {"paint": PAINT, "glass": GLASS, "trim": TRIM, "lamp_clear": LAMP_CLEAR, "lamp_red": LAMP_RED,
         "lamp_amber": LAMP_AMBER, "chrome": CHROME, "grille": GRILLE, "clad": CLAD}
NLAB = 11
REG_PATH = os.path.join(HERE, "regions", args.id + ".json")
REGIONS = json.load(open(REG_PATH)) if os.path.exists(REG_PATH) else None
Ns = N.copy()  # marching-cubes normals are noisy: smooth them over the 1-ring a few times for the rules below
for _ in range(6):
    acc = Ns.copy()
    np.add.at(acc, edges[:, 0], Ns[edges[:, 1]])
    np.add.at(acc, edges[:, 1], Ns[edges[:, 0]])
    Ns = acc / np.maximum(1e-9, np.linalg.norm(acc, axis=1))[:, None]
N = Ns
# Photos of real cars are full of reflections (sky on the bonnet, the street on the doors), so colour alone
# can't tell paint from trim: everything is paint except what is clearly something else where it can be:
#  - greenhouse (above the belt line, not the roof): glass where it doesn't look like the paint;
#  - bumpers' ends (front/rear zone): dark parts (grille, intakes, diffuser) and lamps (red/amber);
#  - the lowest band (sills) when dark; the underside.
labl = np.full(len(P), PAINT)
seen = best_w > 0
green = P[:, 2] > belt
roof = N[:, 2] > CFG.get("roof_nz", 0.9)
# the roof line along the car: glass stays a few cm below it (gutters, spoiler edges are paint)
nb = 60
yb = np.clip(((P[:, 1] - P[:, 1].min()) / np.ptp(P[:, 1]) * nb).astype(int), 0, nb - 1)
top = np.zeros(nb)
np.maximum.at(top, yb, P[:, 2])
below_top = P[:, 2] < top[yb] - CFG.get("glass_top_margin", 0.05)
inside_w = np.abs(P[:, 0]) < Wr / 2 - 0.06  # not the mirrors
side = np.abs(N[:, 0]) >= np.abs(N[:, 1])
below_top |= ~side  # (the margin is for the roof's side edges; a sloping window is the top of its own y-slice)
cand = green & ~roof & below_top & inside_w
# per-vertex colour votes are noisy (reflections): vote on a 3 cm grid in the plane each face looks at
# (side windows: y-z, both sides together; windscreen / back window: x-z), blur, then threshold
glassy = grid_vote(P, ~paintlike, seen, [(cand & side, 1, 2), (cand & ~side & (N[:, 1] < 0), 0, 2),
                                         (cand & ~side & (N[:, 1] >= 0), 0, 2)], CFG.get("glass_blur", 2))
labl[cand & (glassy > CFG.get("glass_vote", 0.5))] = GLASS
# windscreen and back window: the middle of the greenhouse facing forward/back
screen = green & ~roof & below_top & (np.abs(P[:, 0]) < CFG.get("screen_w", 0.40) * Wr) & \
    (((N[:, 1] < -0.35) & (N[:, 2] > 0.1)) | (N[:, 1] > 0.35))
labl[screen] = GLASS
yc = (P[:, 1] - (P[:, 1].min() + P[:, 1].max()) / 2)
ends = np.abs(yc) > Lr / 2 - CFG.get("end_zone", 0.55)
dark = (lab[:, 0] < paint_lab[0] - CFG.get("dark_tol", 18.0)) & (lab[:, 0] < CFG.get("dark_max", 38.0))
chroma = np.linalg.norm(lab[:, 1:], axis=1)
lamp = (chroma > max(22.0, np.linalg.norm(paint_lab[1:]) + 14)) & (lab[:, 1] > 12)  # red / amber
zmin_end = np.where(yc < 0, CFG.get("trim_min_z", 0.15), CFG.get("trim_min_z_rear", 0.15)) * Hr
trim_ok = ~green & ends & (P[:, 2] > zmin_end) & (np.abs(N[:, 1]) > 0.3)
labl[trim_ok & seen & (dark | lamp)] = TRIM
# lamps, grille and the like: the ends' faces that don't look like paint, voted on the x-z grid
endvote = grid_vote(P, ~paintlike, seen, [(trim_ok & (N[:, 1] < 0), 0, 2), (trim_ok & (N[:, 1] >= 0), 0, 2)],
                    CFG.get("end_blur", 1))
labl[trim_ok & (endvote > CFG.get("end_vote", 0.6))] = TRIM
# underside dark trim
under = (N[:, 2] < -0.7) & (P[:, 2] < 0.3)
labl[under] = TRIM
if REGIONS:
    # outlines drawn on the photos decide; colour guesses are dropped (one clean paint, clean materials)
    labl = np.full(len(P), PAINT)
    labl[under] = TRIM
    lp_start = np.empty(len(car.data.polygons), int)
    car.data.polygons.foreach_get("loop_start", lp_start)
    lp_tot = np.empty(len(car.data.polygons), int)
    car.data.polygons.foreach_get("loop_total", lp_tot)
    lp_v = np.empty(len(car.data.loops), int)
    car.data.loops.foreach_get("vertex_index", lp_v)
    face_verts = [lp_v[a:a + n] for a, n in zip(lp_start, lp_tot)]
    if REGIONS.get("photos"):
        labl = apply_regions(REGIONS, photos, P, bvh, labl, CODES, face_verts)
    labl = apply_ortho_regions(REGIONS, P, N, bvh, labl, CODES)
    labl = smooth_labels(labl, edges, NLAB, 2)
    nd = [drop_islands(labl, edges, k, PAINT, CFG.get("min_island_reg", 40)) for k in range(1, NLAB) if k not in (3, 4)]
    log("regions from", REG_PATH, "small patches dropped", sum(nd))
else:
    labl = smooth_labels(labl, edges, 3, CFG.get("smooth", 4))
    nd = [drop_islands(labl, edges, k, PAINT, CFG.get("min_island", 300)) for k in (TRIM, GLASS)]
    labl = smooth_labels(labl, edges, 3, 2)
    log("small trim/glass patches back to paint: %d / %d" % tuple(nd))
for a, b in CFG.get("force", []):  # [[label, "python bool expr on x,y,z,nx,ny,nz"]]
    x, y, z = P[:, 0], P[:, 1], P[:, 2]
    nx, ny, nz = N[:, 0], N[:, 1], N[:, 2]
    labl[eval(b)] = {"paint": PAINT, "glass": GLASS, "trim": TRIM}[a]
if args.debug:
    np.savez(os.path.join(WORK, args.id + "_labdbg.npz"), P=P, N=N, labl=labl, green=green, roof=roof,
             below_top=below_top, cand=cand, screen=screen, glassy=glassy, paintlike=paintlike, seen=seen, lab=lab)
log("labels: " + " ".join("%d:%.1f%%" % (k, 100 * (labl == k).mean()) for k in range(NLAB) if (labl == k).any()))

# vertex colours (sRGB bytes) for the trim material
ca = car.data.color_attributes.new("PhotoCol", "BYTE_COLOR", "POINT")
ca.data.foreach_set("color_srgb", np.c_[col, np.ones(len(col))].ravel().astype(np.float32))

# ---------------------------------------------------------------- materials per face
gp = new_mat("GenPaint", (0.6, 0.6, 0.62), rough=0.3, coat=1.0)
gg = new_mat("GenGlass", (0.01, 0.011, 0.014), rough=0.05, spec=CFG.get("pane_spec", 0.06))
gt = new_mat("GenTrim", (1, 1, 1), rough=0.45)
nt = gt.node_tree
cn = nt.nodes.new("ShaderNodeVertexColor")
cn.layer_name = "PhotoCol"
nt.links.new(cn.outputs["Color"], nt.nodes["Principled BSDF"].inputs["Base Color"])
liner = new_mat("ArchLiner", (0.015, 0.015, 0.017), rough=0.8)
cabin = new_mat("GenCabin", (0.02, 0.02, 0.022), rough=0.7)
pane = new_mat("GenGlassPane", (0.01, 0.012, 0.016), rough=0.05, spec=CFG.get("pane_spec", 0.06))
pane.node_tree.nodes["Principled BSDF"].inputs["Alpha"].default_value = CFG.get("glass_alpha", 0.72)
pane.surface_render_method = "BLENDED"
if REGIONS:  # no photo colours: trim is plain black plastic
    nt.links.remove(nt.nodes["Principled BSDF"].inputs["Base Color"].links[0])
    nt.nodes["Principled BSDF"].inputs["Base Color"].default_value = (0.025, 0.025, 0.027, 1)
    nt.nodes["Principled BSDF"].inputs["Roughness"].default_value = 0.55
lamp_c = new_mat("GenLampClear", (0.8, 0.82, 0.86), rough=CFG.get("lamp_rough", 0.06), metal=CFG.get("lamp_metal", 1.0))
lamp_r = new_mat("GenLampRed", (0.42, 0.015, 0.02), rough=0.12, coat=1.0)
lamp_a = new_mat("GenLampAmber", (0.75, 0.32, 0.02), rough=0.12, coat=1.0)
for m_, em, k_ in ((lamp_c, (0.85, 0.88, 0.95, 1), 0.35), (lamp_r, (0.9, 0.02, 0.02, 1), 0.6),
                   (lamp_a, (1.0, 0.45, 0.02, 1), 0.5)):  # lamps glow a little so they read at turntable size
    b_ = m_.node_tree.nodes["Principled BSDF"]
    b_.inputs["Emission Color"].default_value = em
    b_.inputs["Emission Strength"].default_value = k_
chrome = new_mat("GenChrome", (0.9, 0.9, 0.92), rough=0.12, metal=1.0)
grille = new_mat("GenGrille", (0.012, 0.012, 0.014), rough=0.3)
# two-tone lower body (Lancaster / Outback cladding): a fixed grey, not repainted by the app
clad = new_mat("GenClad", tuple(CFG.get("clad_rgb", (0.12, 0.12, 0.125))), rough=0.45, metal=0.3, coat=0.25)
for m in (gp, gg, gt, liner, cabin, lamp_c, lamp_r, lamp_a, chrome, grille, clad):
    car.data.materials.append(m)
fv = np.empty(len(car.data.loops), int)
car.data.loops.foreach_get("vertex_index", fv)
starts = np.empty(len(car.data.polygons), int)
car.data.polygons.foreach_get("loop_start", starts)
tot = np.empty(len(car.data.polygons), int)
car.data.polygons.foreach_get("loop_total", tot)
face_lab = np.empty(len(starts), int)
fc = np.empty((len(starts), 3))
car.data.polygons.foreach_get("center", fc.ravel())
for k, (s0, n0) in enumerate(zip(starts, tot)):
    vv = labl[fv[s0:s0 + n0]]
    face_lab[k] = np.bincount(vv, minlength=NLAB).argmax()
# wheel-well walls from the boolean: on the cutting cylinders
gap = CFG.get("arch_gap", 0.035)
for y in axles:
    r = np.hypot(fc[:, 1] - y, fc[:, 2] - R)
    wall = (np.abs(r - (R + gap)) < 0.006) & (np.abs(fc[:, 0]) > x_in - 0.004)
    cap = (np.abs(np.abs(fc[:, 0]) - x_in) < 0.004) & (r < R + gap + 0.004)
    face_lab[wall | cap] = 3
for (y, z, rr, xi) in gen_tyres:
    r = np.hypot(fc[:, 1] - y, fc[:, 2] - z)
    wall = (np.abs(r - rr) < 0.006) & (np.abs(fc[:, 0]) > xi - 0.004)
    cap = (np.abs(np.abs(fc[:, 0]) - xi) < 0.004) & (r < rr + 0.004)
    face_lab[wall | cap] = 3
# glass panes over the window openings, then the cabin seen through them goes dark
panes = hull_glass(bvh_of(car), belt, Wr, gap=CFG.get("glass_gap", 0.012), min_depth=CFG.get("glass_depth", 0.06))
for o in panes:
    o.data.materials.append(pane)
inner = enclosed(car, panes, CFG.get("cabin_need", 8))
# and everything in the greenhouse lying well inside its convex hull (the outer skin, pillars and glass, is
# on the hull; seats, headrests and the parcel shelf seen through an opening are deep inside it)
deep_in = np.zeros(len(fc), bool)
for k in np.where((fc[:, 2] > belt + 0.02) & (fc[:, 1] >= CFG.get("pane_ymin", -99.0)))[0]:
    loc, nrm, idx, dist = HULL_BVH.find_nearest(Vector(fc[k]))
    deep_in[k] = loc is not None and dist > CFG.get("cabin_depth", 0.06) and (Vector(fc[k]) - loc).dot(nrm) < 0
log("cabin: enclosed %d, deep inside the greenhouse %d" % (inner.sum(), (deep_in & ~inner).sum()))
inner |= deep_in
face_lab[inner & (face_lab != 3)] = 4
log("cabin faces (dark)", int(inner.sum()))
car.data.polygons.foreach_set("material_index", face_lab)
for p in car.data.polygons:
    p.use_smooth = True
car.data.update()
log("faces per material: " + " ".join("%s %d" % (car.data.materials[k].name, (face_lab == k).sum()) for k in range(NLAB) if (face_lab == k).any()))

# the cabin is only seen dimly through tinted glass: split it off and thin it out (render time)
if CFG.get("cabin_ratio", 0.12) < 1:
    bm = bmesh.new()
    bm.from_mesh(car.data)
    cab_faces = [f for f in bm.faces if f.material_index == 4]
    cab = bmesh.new()
    vmap = {}
    for f in cab_faces:
        vs = []
        for v in f.verts:
            if v.index not in vmap:
                vmap[v.index] = cab.verts.new(v.co)
            vs.append(vmap[v.index])
        try:
            cab.faces.new(vs)
        except ValueError:
            pass
    bmesh.ops.delete(bm, geom=cab_faces, context="FACES")
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
    bm.to_mesh(car.data)
    bm.free()
    me = bpy.data.meshes.new("GenCabin")
    cab.to_mesh(me)
    cab.free()
    co = bpy.data.objects.new("GenCabinMesh", me)
    bpy.context.scene.collection.objects.link(co)
    co.data.materials.append(cabin)
    m = co.modifiers.new("dec", "DECIMATE")
    m.ratio = CFG.get("cabin_ratio", 0.12)
    bpy.context.view_layer.objects.active = co
    bpy.ops.object.modifier_apply(modifier="dec")
    for p_ in co.data.polygons:
        p_.use_smooth = True
    log("cabin split off: %d faces after decimation; body %d faces" % (len(co.data.polygons), len(car.data.polygons)))

# camera fits for the record
json.dump({os.path.basename(ph["path"]): {"iou": round(float(ph["iou"]), 3), "cam": [list(map(float, v)) for v in ph["cam"]]}
           for ph in photos}, open(os.path.join(WORK, args.id + "_cams.json"), "w"), indent=1)
bpy.ops.wm.save_as_mainfile(filepath=args.out, check_existing=False)
log("saved", args.out)
