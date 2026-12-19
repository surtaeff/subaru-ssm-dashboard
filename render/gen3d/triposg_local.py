"""
TripoSG image -> mesh with the weights and Python environment that Modly installed, for a Mac with 24 GB:
the same pipeline as Modly's TripoSG extension, but the diffusion model and image encoder leave the GPU before
the Marching Cubes decoding and the decoder runs in small chunks (through Modly the decoding swapped for 15+ min
and never finished on this machine).

  ~/Documents/Modly/extensions/triposg/venv/bin/python triposg_local.py --image front_gen.png --out raw.glb \
      [--seed 42 --seed 7 ...] [--steps 50] [--cfg 7.0] [--depth 9]

--image is a car on white (render/gen3d/prep_image.py makes it); with several seeds one GLB per seed
(<out>_s<seed>.glb).
"""
import argparse
import os
import sys
import time

ap = argparse.ArgumentParser()
ap.add_argument("--image", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--seed", type=int, action="append")
ap.add_argument("--steps", type=int, default=50)
ap.add_argument("--cfg", type=float, default=7.0)
ap.add_argument("--depth", type=int, default=9, help="final octree depth (9 = 512^3)")
ap.add_argument("--chunk", type=int, default=8000)
ap.add_argument("--models", default=os.path.expanduser("~/Documents/Modly/models/triposg/generate"))
ap.add_argument("--ext", default=os.path.expanduser("~/Documents/Modly/extensions/triposg"))
args = ap.parse_args()
seeds = args.seed or [42]

os.environ.setdefault("PYTORCH_ENABLE_MPS_FALLBACK", "1")
sys.path.insert(0, args.ext)
import functools  # noqa: E402

import numpy as np  # noqa: E402
import torch  # noqa: E402
import trimesh  # noqa: E402
from PIL import Image  # noqa: E402
from triposg.pipelines.pipeline_triposg import TripoSGPipeline  # noqa: E402
import triposg.schedulers.scheduling_rectified_flow  # noqa: E402,F401

dev = "mps" if torch.backends.mps.is_available() else "cpu"
t0 = time.time()
pipe = TripoSGPipeline.from_pretrained(args.models).to(dev, torch.float32)
pipe.vae._decode = functools.partial(pipe.vae._decode, num_chunks=args.chunk)
print("loaded on", dev, "in %.0fs" % (time.time() - t0), flush=True)
image = Image.open(args.image).convert("RGB")
heavy = [m for m in (getattr(pipe, "transformer", None), getattr(pipe, "image_encoder_dinov2", None)) if m is not None]


def offload_at_end(p, i, t, kw):
    if i == args.steps - 1:  # diffusion done: free the GPU for the decoder
        for m in heavy:
            m.to("cpu")
        if dev == "mps":
            torch.mps.empty_cache()
        print("diffusion done %.0fs, decoding" % (time.time() - t1), flush=True)
    return kw


for seed in seeds:
    for m in heavy:
        m.to(dev)
    t1 = time.time()
    gen = torch.Generator(device=dev).manual_seed(seed)
    with torch.no_grad():
        out = pipe(image=image, generator=gen, num_inference_steps=args.steps, guidance_scale=args.cfg,
                   use_flash_decoder=False, hierarchical_octree_depth=args.depth,
                   callback_on_step_end=offload_at_end).samples[0]
    mesh = trimesh.Trimesh(vertices=out[0].astype(np.float32), faces=np.ascontiguousarray(out[1]))
    path = args.out if len(seeds) == 1 else args.out.replace(".glb", "_s%d.glb" % seed)
    mesh.export(path)
    print("seed", seed, "faces", len(mesh.faces), "->", path, "%.0fs" % (time.time() - t1), flush=True)
    if dev == "mps":
        torch.mps.empty_cache()
