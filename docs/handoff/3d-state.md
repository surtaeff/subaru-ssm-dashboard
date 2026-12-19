# 3D bodies from photos (Modly + Blender): state for resuming

Branch `wip/3d` (worktree `~/AndroidStudioProjects/cpwt-3d`). Work data outside git: `~/AndroidStudioProjects/cpwt-3d-work/`
(photos, background-removed/prepared images, helper scripts, generated meshes). The scratchpad copy
(`/private/tmp/claude-501/s/941442678238/scratchpad/3d/`) may vanish; the work folder is the durable one.

## Goal (from the brief)
Add missing Subaru bodies to the home-screen 3D turntable, generated from photos with Modly (image-to-3D), cleaned in
Blender, rendered with `render/render_turntable.py` like the existing bodies (72 frames, car/white/mask passes, 1100x620,
EEVEE, 64 samples) and packed with `render/pack_frames.py` into `app/src/main/assets/car_<id>/` (≤ ~3 MB each).
Priority: Impreza GH/GE → Legacy/Outback BP → Legacy BH (Lancaster; the owner drives one) → Forester SF → Forester SJ →
Legacy BL → Outback BR. Wire mapping in `ui/CarHeader.kt car3dFor()` + `CarModels3d` (ui/CarViewer.kt), update
`Car3dChoiceTest`. Quality gate: look at a still of every body; ship only good ones (fewer good > many bad). README «3D-модели»
credits in the existing format. Photos only CC0 / public domain / CC BY (record author+URL+licence); no Subaru badges.

## DONE
- Blender 4.5.18 LTS installed to `/Applications/Blender.app` (official blender.org dmg, sha256 checked). Calibration:
  re-rendering GD with it reproduces the shipped `car_gd` frames (same look).
- Modly 0.5.2: TripoSG extension (MIT, `lightningpixel/modly-triposg-extension`, = UI "Install from GitHub" done by hand:
  tarball → `~/Documents/Modly/extensions/triposg`, `setup.py` run with Modly's venv python and accelerator mps,
  `POST /extensions/reload`), weights `VAST-AI/TripoSG` (MIT) downloaded via `GET /model/hf-download` to
  `~/Documents/Modly/models/triposg/generate` (~7.9 GB).
  Fixes needed on this Mac:
  1. extension venv had diffusers 0.43 (TripoSG import error `LayerNorm`): pinned
     `diffusers==0.32.2 transformers==4.48.3 huggingface_hub==0.27.1 peft==0.14.0 accelerate==1.3.0` in
     `~/Documents/Modly/extensions/triposg/venv`.
  2. Through Modly the Marching-Cubes decoding swapped the 24 GB Mac to death (process 25 GB; Modly's API process also
     holds ~11 GB after the weights download). Patched `generator.py` load() (decoder chunk 8000; original saved as
     `cpwt-3d-work/triposg_generator.py.orig`) — still too big through Modly, so generation now runs with
     `render/gen3d/triposg_local.py` (same weights + venv, moves the DiT/image encoder off the GPU before decoding).
- Modly background removal (`POST /image/op/remove_background`, BiRefNet-lite; image must be inside
  `~/Documents/Modly/workspace/`) works well; results in `cpwt-3d-work/prep/<id>/nobg{0,1}.png`.
- Photos chosen + downloaded (1280 px renditions) for gh, ge, bp, bh (Lancaster), sf, sj, br, bl: see licences below.
- Code (committed, WIP, untested end to end yet):
  - `render/gen3d/prep_image.py` — wipes badge/plate boxes, writes `<name>_rgba.png` (projection) + `<name>_gen.png`
    (square on white, generator input).
  - `render/gen3d/modly_generate.py` — Modly API client (`/model/switch`, `/generate/from-image`, poll status). Works
    but the decode step through Modly runs out of memory on this machine (see above).
  - `render/gen3d/triposg_local.py` — the generator actually used.
  - `render/gen3d/clean_generated.py` — Blender: orient (PCA + symmetry search, front = low bonnet side), level, scale to
    real L/W/H, fit cameras to photo silhouettes, mirror the photographed side, cut wheel wells (boolean) + procedural
    tyres/alloys, project photo colours to vertex colours, label paint/glass/trim → materials GenPaint/GenGlass/GenTrim/
    ArchLiner, saves a .blend.
  - `render/gen3d/bodies.json` — per-body config (dims, tyre, photos, belt line). Only `gh` so far.
  - `render/render_turntable.py` — `.blend` import + `fix_gen_model()` for any id listed in bodies.json
    (plates at `render.plate_front_z/plate_rear_z`, exhausts at `render.exhausts`).

## IN PROGRESS (exact next step) — updated 2026-12-19 (evening)
Nothing running. Everything is packed and committed; see «Merge notes» for what the merge must do.
Owner-approved downloads done (Chrome, his Sketchfab login, Download button only; tab closed):
`cpwt-3d-work/downloads/sf/Subaru_Forester_1997.usdz` (5.2 MB, goldenblack4, CC BY 4.0) and
`cpwt-3d-work/downloads/br/photoscanned_subaru_outback.glb` (11.4 MB, spiiiiicy, CC BY 4.0). Untrusted data: only
imported into Blender. Nothing else downloaded.

Selection: bodies made from photos are listed in «Машина на экране» as «… (из фото, бета)» (owner, 3e4d1a3).
`car3dFor()` picks automatically:
- **SF (modelled, not from photos)** for Foresters ≤2001 and 2002 outside JDM (the JDM SG came out Feb 2002; no year
  in the ROM name → SG/SGNA as before). List entry "Forester SF 1997–2002" (no beta label).
- **BH (from photos)** for Legacy/Outback/Lancaster ≤2003, USDM 2004 (no modelled BH exists; owner accepted it).
- GH and BP stay opt-in only: cars of those years keep GV/GG and BM.
Tests: `Car3dChoiceTest.theModelledSfIsTheDefaultForItsYears`, `theBhMadeFromPhotosIsTheDefaultForItsYears`,
`theOtherBodiesMadeFromPhotosAreOnlyPickedByHand`, `theBodiesMadeFromPhotosAndTheSfArePacks`.

- SF modelled — SHIPPED, replaces the generated SF in `packs-src/car_sf/` (2.47 MB; meta driveFrame 43,
  exhaustX 0.3898). goldenblack4's «Subaru Forester 1997» USDZ (USD import works in Blender 4.5) through
  `render_turntable.py --fix sfm` (id `sfm` because `sf` is the generated body in bodies.json and would route to
  `fix_gen_model`): `apply_world_transforms` (USD nests meshes under rotated/scaled empties → loose bboxes),
  scaled to 4.45 m (wheelbase ≈2.56, width ≈1.78, height 1.53 — matches the real SF), paint split out of the
  shared texture atlas by sampling the base-colour texture per face (`split_by_texture`, majority vote of centre + 4
  pulled-in corners; green → SFPaint) then grown over dark baked-shading slivers (`grow_into`); the beige two-tone
  bumpers/cladding stay as in the original; white JDM plate patches → dark recess + our 0.48 m plates on them;
  Windows → tinted glass, Interior darkened; the model's own tailpipe marked (one, +x = car's left). Stills:
  `cpwt-3d-work/review/sf/before_after_blue_vs_SG_SH.jpg`, `before_after_silver_vs_SG_SH.jpg` (rows: modelled /
  old generated / shipped SG5 / shipped SH, app tint), `chameleon_and_mask.jpg`, `tail_detector_overlay.png`; the
  old generated pack kept in `review/sf/generated_v1_pack/`. Honest: CAD quality on a par with SG/SH — real glass
  and cabin, crisp panel lines, proper lamps; the alloys are an aftermarket-looking dark 5-spoke (the model's own) and
  the lower body is two-tone like a Forester S/STB. The generated SF ("sf"/"sf_front" in bodies.json) stays only as
  a record.
- BR photoscan — REJECTED (`cpwt-3d-work/review/br/REJECTED_photoscan_repair.jpg`: raw scan / repair labels /
  white pass). New `render/gen3d/scan_repair.py` (config: bodies.json "brs" → "scan"): drops the ground patch and
  the under-car "skirt" (scan merged sills with their shadow; wheel discs kept), convex-hull greenhouse over the
  missing/caved roof (hull triangles on the scan's own surface dropped, top → roof paint, rest → glass panes),
  scanned window areas (outlines in metres) → dark glass, paint by light unsaturated texture, cabin seen deep in the
  hull → dark. Result: proportions right, but the greenhouse edges are ragged (glass/paint boundary follows the scan
  texture), A/C pillars blotchy, doors wavy, roof rails gone, badges/lettering scanned in. Clearly below the CAD and
  generated bodies; the BM stays the stand-in for BR years.

Owner/coordinator decisions: bodies must be GENERATED (TripoSG), quality bar high ("not children's drawings"); compare
stills side by side with a shipped body; don't ship toy-like ones (record them + stills in
`cpwt-3d-work/review/<id>/`). NEW bodies go to `packs-src/car_<id>/` at the repo root (same files as assets/car_<id>),
NOT app/src/main/assets (the release moves bodies to downloadable packs). Still wire car3dFor/CarModels3d/test.

Pipeline as it stands (all in `render/gen3d/`):
1. `prep_image.py` (badge/plate blur) → `triposg_local.py` (seed list: `--seed 42 --seed 7`, ~15 min each, decode
   needs ~13 GB: check `memory_pressure` first) → `raw.glb` (2 M faces, 512³ marching cubes).
2. `clean_generated.py --faces 1000000` (env FACES in the scratch helper): orient/level/scale to real dims, camera fit
   to the photo silhouettes + wheel-hub marks (`photos[].wheels` in bodies.json, pixel coords), mirror the photographed
   side, Laplacian smoothing (`smooth_iter`, default 8), wheel wells + procedural wheels, checkpoint
   `<id>_ck.blend/json` (`--resume` restarts after the wheels), labels/materials, convex-hull window panes over
   openings (`GenGlassPane`), cabin seen through them → dark `GenCabin`.
3. Materials come from OUTLINES IN METRES drawn on the body's own orthographic clay views:
   `render_ortho.py <blend> <prefix>` + `ortho_grid.py <prefix> [regions.json]` (grid + drawn outlines) →
   `regions/<id>.json` `"ortho"` entries (view side/front/rear, label glass/trim/grille/chrome/lamp_clear/lamp_red/
   lamp_amber). Projecting outlines drawn on the PHOTOS (`"photos"` entries) was tried: photo/mesh mismatch smears
   them (kept as an option). With regions present, everything else is one clean paint (no vertex colours).
4. Preview: `render_turntable.py -- --model gen_<id>.blend --fix <id> --frames 72 --only 0,18,43,54 --paintmode chameleon`.
- GH — SHIPPED to `packs-src/car_gh/` (2.6 MB, 72× car/white/mask + plates/meta; driveFrame 43). Seed 42 from the
  front photo; seeds 7/123 had broken window pillars, the rear-photo mesh had closed windows and a short nose.
  Materials from `regions/gh.json` (ortho outlines). Review stills: `cpwt-3d-work/review/gh/` (vs shipped SH at app
  size, tinted like the app's `tint()`). Honest: reads as a GH hatch at turntable size; softer/less detailed than the
  CAD-like Sketchfab bodies (front lamps are flat patches, rear is plain). Opt-in only: list entry "Impreza GH 2007–2011 (из фото, бета)"; Impreza/WRX
  of those years keep GV/GG.
  Final render: `render/gen3d/render_gen.sh <work> gh` (~35 min while the GPU is shared).
- GE — REJECTED both ways: from the front photo a hatchback, from the rear photo (`ger`) a fastback with a roof
  wing (`review/ge/`). TripoSG does not keep a sedan's boot (BL went the same way). GH stands in for the GE years.
- Pipeline additions (BP/SF): `tyre_ring_clean` (drops skin in a ring just outside our wheel wells, below the
  axle), `flatten_end` (nose/tail fascia, only pulls lumps in: `max_move`), `flatten_side.xmin` (ignore the cabin
  seen through open windows), `lamp_rough`/`lamp_metal`, `glass_alpha`; `render_turntable.py` puts a plate on the
  rim plane when the generated plate recess is an open hole (`PLATE_RIM`).
- Pipeline additions (after GH): stray parts outside the body box are dropped (BP had a spare wheel next to the
  car → roll −15° and a squashed width); `dims.front_overhang` warps the length so the axles land at the real
  overhangs (close front-3/4 photos stretch the nose: BH 1.25/0.72 m → 0.95/1.16); the generator's own tyre is
  found by a ground-tangent circle fit on the tread and cut out with its own cylinder (it left crescent shells
  around our wheels); the boolean uses self-intersection mode (overlapping cutters made box artefacts on BL).
- BH — SHIPPED to `packs-src/car_bh/` (2.6 MB on disk, 2.41 MB packed webp; meta driveFrame 43, exhaustX
  0.3872). Generated from the REAR photo (seed 42); `bodies.json` "bh" is that variant, "bh_front" the rejected
  first try from the close front photo (long nose, tyre shells). Outlines `regions/bh.json`: two-tone Lancaster
  cladding (`clad`), windscreen, roof rails (`top` view), garnish + wrap-round tail lamps, fog lamps. Roof/bonnet
  pulled onto fitted surfaces (`flatten`), side glass too (`flatten_side`), 10-spoke alloys. Review stills in
  `cpwt-3d-work/review/bh/` (packed frames, comparison with the shipped BM/SH, clay, outlines, inputs).
  Honest: reads clearly as a BH Lancaster wagon at turntable size; softer than the CAD bodies (lumpy cladding,
  opaque glass, simple wheels). Mapping (DEFAULT): Legacy/Outback/Lancaster ≤2003 (and USDM 2004) → BH.
  v2 (commit 833d09b, owner's notes; the continuous red tail bar is right and was kept): roof rails end on the
  roof with rounded ends (outline y 0.02..1.76, `zmin` 1.43; they ran down the tailgate glass); the windscreen is one
  dark pane: narrower outline with min_cos 0.3 (the A-pillars stay paint), a black wiper line at its foot, the bonnet
  flatten stops at the cowl and the windscreen has its own, and `pane_ymin` -0.30 (in front of it no hull pane
  floats over the closed windscreen and it is not taken for cabin: the lower half had turned black). 2.37 MB.
  Before/after with the input photos: `cpwt-3d-work/review/bh/rails_windscreen_before_after.jpg`.
- SJ — REJECTED both ways: from the front photo a blobby crossover, from the rear photo a wedge with the roof
  rising to the tail; neither reads as the boxy SJ.
- BR — REJECTED: from the rear photo (`brr`) the wagon is a people carrier (windscreen base ahead of the front axle,
  short bonnet; `review/br/REJECTED_preview_from_rear_photo.jpg`), from the front photo a generic crossover. The BM
  stands in (same generation). Outlines `regions/brr.json` kept (Outback cladding incl. arch flares).
- BP — SHIPPED to `packs-src/car_bp/` (2.8 MB; meta driveFrame 43, twin exhausts). Generated from the REAR photo
  (seed 42; `bodies.json` "bp" = the rear variant, "bp_front" the rejected sloping-hatch try). Outlines
  `regions/bp.json`: side glass + black B/C pillars, windscreen, back window, grille + chrome bar, swept headlights,
  lower intake, fog lamps, big tail lamps, chrome strip, roof rails. Nose/tail fascia pulled onto fitted surfaces
  (`flatten_end`), tyre-ring clean (crescents of the generator's own tyres). Stills `review/bp/` (packed frames, vs
  BM + generated BH/GH, clay, outlines, inputs). Honest: a recognisable BP Legacy wagon, on a par with GH/BH; the
  front is plainer than the real one (headlights are flat patches). Opt-in only ("Legacy BP / Outback 2003–2009 (из фото,
  бета)"); cars of those years keep the BM.
- SF (generated) — REPLACED by the modelled SF (above); was in `packs-src/car_sf/` (2.8 MB). From the REAR photo (seed 42;
  "sf" = rear variant, "sf_front" the rejected generic-SUV try). Outlines `regions/sf.json`: side glass + B/C
  pillars, windscreen, back window, mesh grille + square headlights, bumper slot, fog lamps, corner tail lamps,
  roof rails. `flatten_side.xmin` 0.55 (open quarter windows), `glass_alpha` 0.85. Stills `review/sf/`. Honest: a
  boxy SF Forester at turntable size, on a par with GH/BH; front grille lumpy, the tail lamps have a dark dent.
  Was opt-in only ("Forester SF 1997–2002 (из фото, бета)"); pack kept in `cpwt-3d-work/review/sf/generated_v1_pack/`.
- BL — REJECTED: only a front photo on Commons under CC0/PD; the mesh is a fastback, not the B4 sedan
  (`review/bl/`). BP stands in.
- First look at the raw meshes from the FRONT photos (`ortho/<id>_all.jpg` in scratch, clay with a 5 cm grid):
  BP spare-wheel problem (rerun pending), BH long nose + crescent shells, BR generic crossover with a cartoon
  grille, SJ blobby crossover (not boxy like an SJ), BL sedan came out a fastback. The BH REAR photo (near side
  view, far camera) gives a much better wagon silhouette: `gen/bhr/raw_s42.glb` (variant `bhr` in bodies.json).
  Order now: BH (owner's car) from the rear photo → BP rerun → the others only if they pass the gate.

## Merge notes (wip/addons, wip/d2-scene)
- Layout matches wip/addons' `tools/packs/build_packs.py`: `packs-src/car_<id>/` = 72× car_/white_/mask_ webp +
  plates.json + meta.json; build_packs wants each id in `CarModels3d` (GH, BH, BP, SF added; SF is now the
  modelled body, the folder name is unchanged). After the merge run
  `python3 tools/packs/build_packs.py` (catalog + `assets/car_thumbs/<id>.webp`) and commit the catalog.
  `car3dDir` here still checks assets only: take wip/addons' PackFs version at the merge (until the pack is there
  the SG5 stands in, AutoPacks fetches it).
- meta.json already carries wip/d2-scene's `tail` (and BH's `bar`, the red garnish across the tailgate):
  BP/SF from `tools/car_tails.py` (detector, checked on overlays), GH/BH set by hand (the detector caught only the
  red edge of GH's grey-and-red lenses, and does not make bars). At the merge add to `REVIEWED` in
  tools/car_tails.py, or a later `--write` puts the detector's guesses back:
  `"car_gh": {"tail": [[0.288, 0.472, 0.375, 0.556], [0.625, 0.472, 0.712, 0.556]]}`,
  `"car_bh": {"tail": [[0.312, 0.49, 0.39, 0.60], [0.61, 0.49, 0.688, 0.60]], "bar": [0.33, 0.505, 0.67, 0.567]}`,
  `"car_sf": {"tail": [[0.289, 0.509, 0.321, 0.681], [0.679, 0.509, 0.711, 0.681]]}` (modelled SF: the detector
  caught only the red lower half of the red-over-clear corner lenses).
  Boxes drawn: `cpwt-3d-work/review/tail_lamp_boxes_gh_bh_bp_sf.jpg` (generated SF) and
  `review/sf/tail_detector_overlay.png` (modelled SF, detector box). All four metas also carry d2-scene's `ground`
  (from `car_tails.py packs-src`, read-only run); a later `--write` recomputes it identically.

## REMAINS
- Done: GH, BH, BP generated and shipped; SF shipped as the modelled goldenblack4 body (default for SF years);
  GE, BL, BR (generated and photoscan), SJ rejected (stills in `cpwt-3d-work/review/<id>/`). Mapping in
  `car3dFor()` + `CarModels3d` + `Car3dChoiceTest`, README credits (SF under the modelled bodies, CC BY 4.0).
- Owner's call on SH/SG provenance (shortlist risk note): keep them as they are for now.
- If the owner wants SJ/BL/GE anyway: no clean CC BY model was found (see the shortlist).
- Free models (research 2026-12-19, thumbnails only): `cpwt-3d-work/candidates/shortlist.md` + `shortlist.jpg`.
  Usable CC BY with clean provenance only for SF (goldenblack4 «Subaru Forester 1997», own model; spiiiiicy 2000 SF
  photoscan) and BR (spiiiiicy 2014 Outback photoscan). BH: none (spiiiiicy's «1999 Legacy Outback» scan is a BG;
  dmastero's BH is 5.7k faces with unclear provenance). The earlier list here (szymonpasterczyk, niev, supercarmodels,
  teenlin3 …) is withdrawn: BeamNG imports, bulk re-uploads, AI output. The shortlist also notes a provenance
  risk for the shipped SH (niev, SketchUp material names) and SG (szymonpasterczyk, BeamNG).

## Known issues
- Memory: 24 GB Mac shared with other agents' Gradle; Modly's API process keeps ~11 GB after the HF download
  (restarting Modly frees it). Run one generation at a time.
- Modly MCP: bundled `/Applications/Modly.app/Contents/Resources/api/mcp_server.py` crashes with mcp 2.x
  (`'Server' object has no attribute 'list_tools'`). Options (not registered, owner's call):
  `claude mcp add --scope user modly -- uv run --no-project --python 3.12 --with "mcp>=1.2,<2" --with httpx python /Applications/Modly.app/Contents/Resources/api/mcp_server.py`
  or the community package the Modly UI recommends: `npm install -g modly-cli-mcp` then
  `claude mcp add --scope user modly -e MODLY_API_URL=http://127.0.0.1:8765 -- modly-mcp`. Neither installs extensions.
- Hunyuan3D (2mini/2mv) runs on MPS too but its licence excludes EU/UK/KR; not used.

## Photo licences (all Wikimedia Commons)
| body | file | author | licence |
|---|---|---|---|
| gh | 2007 Subaru Impreza (GH7 MY08) R hatchback (2015-07-09) 01.jpg / 02.jpg | OSX | public domain |
| ge | 2009 Subaru Impreza (GE7 MY09) RS sedan (2015-07-06) 01.jpg / 02.jpg | OSX | public domain |
| bp | Subaru Legacy (39143648180).jpg / Subaru Legacy (40244075464).jpg | Guillaume Vachey | CC0 |
| bh | Subaru LEGACY Lancaster6 (BH) front.JPG / rear.JPG | Tokumeigakarinoaoshima | CC0 |
| sf | 2000 Subaru Forester (SF5 MY00) GT wagon (2015-07-10) 01.jpg / 02.jpg | OSX | public domain (generated SF, replaced) |
| sj | 2013 Subaru Forester (SJ MY13) 2.0D-S wagon (2015-06-18) 01.jpg / 02.jpg | OSX | public domain |
| br | 2011 Subaru Outback (BR9 MY11) 2.5i Premium station wagon (2015-11-11) 01.jpg / 02.jpg | OSX | public domain |
| bl | Subaru LEGACY B4 2.0GT (BL5) front.JPG | Tokumeigakarinoaoshima | CC0 |
Page URLs and exact renditions: `cpwt-3d-work/photos/raw/<id>/sources.jsonl`.

## How to verify
- Stills: `Blender -b -P render/render_turntable.py -- --model <blend> --fix <id> --frames 72 --only 0,43 --out <dir>`;
  read the PNGs. Shipped bodies: `app/src/main/assets/car_<id>/` has 72× car_/white_/mask_ webp + plates.json + meta.json.
- Build/tests: `gbuild.sh <worktree> :app:compileDebugKotlin` and `:app:testDebugUnitTest`.
