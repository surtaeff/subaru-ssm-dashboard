#!/bin/bash
# Render + pack the bodies generated from photos (render/gen3d/README in docs/handoff/3d-state.md):
#   render/gen3d/render_gen.sh <work folder with gen/<id>/gen_<id>.blend> <id> [<id>...]
# Same settings as render_models.sh (72 frames, chameleon/white/mask, EEVEE 64 samples); output goes to the
# downloadable-pack sources packs-src/car_<id>/ (not app assets).
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
work=${1:?work folder}; shift
BLENDER=${BLENDER:-/Applications/Blender.app/Contents/MacOS/Blender}
PY=${PY:-python3}
for id in "$@"; do
  for mode in ${PASSES:-chameleon white mask}; do
    "$BLENDER" -b -P "$here/render_turntable.py" -- --model "$work/gen/$id/gen_$id.blend" --fix "$id" \
      --frames 72 --samples ${SAMPLES:-64} --paintmode $mode --out "$work/final/$id/$mode" > "$work/final/$id.$mode.log" 2>&1
  done
  "$PY" "$here/pack_frames.py" --car "$work/final/$id/chameleon" --white "$work/final/$id/white" \
    --mask "$work/final/$id/mask" --out "$here/../packs-src/car_$id" ${PACK_ARGS:-}
done
