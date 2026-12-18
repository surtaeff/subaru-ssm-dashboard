"""
Image -> 3D mesh through the local Modly app's API (Modly must be running; the generator extension installed and
its weights downloaded). Standard library only.

  python3 modly_generate.py --image front_gen.png --out car.glb [--model triposg/generate] [--seed 42]
      [--steps 50] [--cfg 7.0] [--api http://127.0.0.1:8765]
"""
import argparse
import json
import os
import shutil
import time
import urllib.request
import uuid

ap = argparse.ArgumentParser()
ap.add_argument("--image", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--model", default="triposg/generate")
ap.add_argument("--api", default=os.environ.get("MODLY_API_URL", "http://127.0.0.1:8765"))
ap.add_argument("--seed", type=int, default=42)
ap.add_argument("--steps", type=int, default=50)
ap.add_argument("--cfg", type=float, default=7.0)
ap.add_argument("--fg", type=float, default=0.9, help="foreground ratio")
ap.add_argument("--extra", default="{}", help="more generator params as JSON")
args = ap.parse_args()


def call(method, path, body=None, ctype=None):
    req = urllib.request.Request(args.api + path, data=body, method=method)
    if ctype:
        req.add_header("Content-Type", ctype)
    with urllib.request.urlopen(req, timeout=600) as r:
        return json.load(r)


params = {"num_inference_steps": args.steps, "guidance_scale": args.cfg, "seed": args.seed, "faces": -1,
          "foreground_ratio": args.fg, "use_flash_decoder": "Marching Cubes"}
params.update(json.loads(args.extra))
fields = {"model_id": args.model, "collection": "Default", "remesh": "none", "enable_texture": "false",
          "texture_resolution": "1024", "params": json.dumps(params)}
b = "----cp" + uuid.uuid4().hex
body = b""
for k, v in fields.items():
    body += ("--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n" % (b, k, v)).encode()
body += ("--%s\r\nContent-Disposition: form-data; name=\"image\"; filename=\"%s\"\r\nContent-Type: image/png\r\n\r\n"
         % (b, os.path.basename(args.image))).encode() + open(args.image, "rb").read() + ("\r\n--%s--\r\n" % b).encode()
call("POST", "/model/switch?model_id=" + args.model)
job = call("POST", "/generate/from-image", body, "multipart/form-data; boundary=" + b)
jid = job.get("job_id") or job.get("id")
print("job", jid, flush=True)
t0, last = time.time(), None
while True:
    st = call("GET", "/generate/status/" + jid)
    msg = (st.get("status"), st.get("progress"), st.get("step") or st.get("message"))
    if msg != last:
        print("%5.0fs" % (time.time() - t0), *msg, flush=True)
        last = msg
    if st.get("status") in ("done", "completed", "success") or st.get("output_url"):
        break
    if st.get("status") in ("error", "failed", "cancelled"):
        raise SystemExit("generation failed: " + json.dumps(st)[:2000])
    time.sleep(3)
url = st.get("output_url")
src = st.get("output_path") or st.get("path")
if url:
    with urllib.request.urlopen(args.api + url if url.startswith("/") else url, timeout=600) as r, open(args.out, "wb") as f:
        shutil.copyfileobj(r, f)
elif src:
    shutil.copy(src, args.out)
print("saved", args.out, os.path.getsize(args.out), "bytes in %.0fs" % (time.time() - t0))
print(json.dumps(st)[:800])
