# wip/d2-scene — state

Branch `wip/d2-scene` off `beta20-int` (6c18398). Scope: D1 random splash, F1 «Ночная сцена», F2 the widget's
navigation face, Z its en.tsv block. Not pushed. Screenshots: `~/AndroidStudioProjects/carpulse-handoff/shots-v2/d2-scene/`.

## D1 — random start-up picture — done

- `assets/splash_art/*.webp`: the owner's 5 pictures, cwebp q72 `-sharp_yuv`, 1672×941, 220–300 KB each (1.3 MB).
  One folder, one list (`SplashArt.owner`), one path (`SplashArt.path`): removing them is one commit (folder + list).
- `ui/SplashArt.kt`: the list with focus rects; `enabled/toggled/withOwn` over the pool string `splashPool`
  ("" = all); `SplashPicker.next` (never the same twice in a row; empty pool → CarPulse's own art).
- `ui/SplashStart.kt`: `randomSplash`, `ArtSplash` (cover ≤ 2:1; wider: fit height + blurred glow sides; a dark
  pill with the CarPulse wordmark, the real start steps and the bar), `SplashPrefetch` (the picture is decoded on its
  own thread from MainActivity right after setContent, before anything is composed), `SplashHold` (Android 12+: the
  system splash holds ≤ 400 ms for the picture; logs `CarPulseSplash: … shown N ms after the process start`).
- `ui/SplashSettings.kt`: «Экран загрузки: Случайная / Стандартная / …», a grid of the pictures with a tick each,
  «+ своя» (own picture joins the pool); the last ticked one cannot be unticked.
- `Repo.splashMode` default `"random"` (was `"carpulse"`); a picked screen is kept. Test
  `whoNeverPickedGetsCarPulse…` → `whoNeverPickedGetsRandom…` (spec change, not a weakening).
- `res/values-v31/themes.xml`: black system-splash background. Debug only: `--ez splashStay true` keeps the picture.

## F1 — «Ночная сцена» — done

- `data/SceneMath.kt` (pure): horizon 0.37H, dot floor (4 depth buckets into caller arrays, no allocation) beside
  the road, the road (see «Road» below), lamp rects + their shift when the chase view turns (−4.3 % of the frame
  a frame, measured on SG/SK), brake intensity, gear label, `SceneStyle` (CLASSIC/NIGHT/AUTO), `still(tier)`/`hz`
  (≤ 30 fps; LOW → one still picture), `clearSpan` (the dials lying over the card in the free layout).
- `ui/CarScene.kt`: `NightBackdrop` (per size+accent in drawWithCache; LOW = pre-rendered bitmap) and `NightCar`
  (night grade, accent rim light, ADD-blend lamps + floor reflection, GT3R bar).
- `ui/CarViewer.kt`: `CarOnRoad` draws it when the style resolves to NIGHT; night camera; plate matrix no longer
  allocated per frame; FrameSource reads `tail`/`bar`.
- `assets/car*/meta.json`: `tail` (+ `bar` GT3R) appended in the files' own JSON style, from `tools/car_tails.py`.
- `ui/SceneTile.kt`: `CarSceneTile` (HomeScreen "car3d": one line) — speed + «км/ч», gear pill, cold-engine and
  check-engine icons, the navigation button; between the dials when they lie over it; speed hidden when a
  speedometer card covers it. `SceneSettingsBlock` in Настройки → Внешний вид → «Сцена за машиной».
- Classic stays selectable. Updates keep CLASSIC (setupDone), new installs AUTO (night in dark themes).

### Road — done (owner: «как будто трассы не хватает под колесами»; refs teyes-widget-13/14)

- Ground plane: depth s = Z0/z (Z0 = 30 m at the bottom edge), y = hz + (h−hz)·s, x = centre + X·mPx·s. The scale
  mPx comes from the car: its footprint (`meta.json` "ground" = widest opaque span in the bottom 20 % of the body
  + lowest row, `tools/car_tails.py`) is TRACK_M = 1.8 m wide at the contact row CONTACT = 0.87H, where the tyres
  of every model now stand (`SceneMath.frameWidth/frameTop`; the car is drawn by its own width, not the frame's).
  `class Road` (w, h, hz, contactY, mPx; `ok` false at zero size or no car) holds it, built once per size.
- `CarScene.NightBackdrop`: asphalt lane ±1.3 m (darker/bluer than the floor, vertical gradient, soft sheen along
  the middle, accent glow under the car), two accent edge lines (glow + core, ADD, fading with distance), dashed
  markings at ±1.0 m (2 m dash + 4 m gap, true foreshortening: `SceneMath.dash`), dots only outside the lane +
  verge. The road's far end bends with a turn ((1−s)², nothing under the car).
- Motion: `roadMetres` advances by speed (`metresAfter`, step capped, wraps at 1152 m — seamless for dots, dashes
  and trails); dashes and the dot rows come at one pace; parked = still. From 25 km/h (full at 100) up to 32 light
  trails lying ON the road plane, converging to the vanishing point and running under/past the car (`trail`,
  `trailX`: 4 on the lane, the rest beside it; a left one half a run behind its right neighbour so no side is ever
  bare). They replace the radial sky streaks; the classic scene's nitro blur no longer covers the night one.
- `NightCar`: contact shadow (centre ellipse + two wheel-corner pools) under the car; tail-lamp reflections
  stretched down the asphalt (halo + core streak, level² — much brighter braking), GT3R bar mirrored too.
- LOW: the still picture has the lane, edges, static markings, shadow and reflections (no trails: it is parked).
- No allocation per frame: Path, Paints, shaders, the Road and the 3-float scratch made in drawWithCache; ≤ 30 fps
  and pause rules untouched.

## F2 — navigation face — done

- `data/NavFace.kt`: when (AUTO: on guidance, back 20 s after the last hint, the button overrides until the trip
  changes; BUTTON; NEVER), arrival-line parser (Yandex/Google/2GIS), progress, app names, manoeuvre kind from words.
- `ui/SceneNav.kt`: 2GIS's own frames while it guides, else our dark OSM map turned along the course; manoeuvre card
  in the accent, speed badge + limit roundel (2GIS), ETA bar with progress, «Открыть рядом» (split screen), back to
  the car; no notification access → the bar says so with «Разрешить».
- Settings text: «Живую карту Яндекс Навигатора встроить нельзя…» (Android does not let ordinary apps show another
  app's window; only head-unit firmware can).

## Z — en.tsv

Block `// wip/d2-scene` at the end (33 lines). Hint-matching words allow-listed (never shown).

## Tests

New: SplashPickerTest 12, SceneMathTest 16, NavFaceTest 10, SplashFrameTest +6 (focus in crop at 4 windows, ultra-wide
glow, pill, blur). Changed: `whoNeverPickedGetsCarPulse…` → `whoNeverPickedGetsRandomAndWhoPickedKeepsIt` (spec).
Road: SceneMathTest now 19 — dots beside the road, every shipped body's wheels on the lane with room either side
(5 tile sizes × share × scale × zoom), dashes shorten and close up towards the horizon, dashes/dots/trails come with
the speed and stand still parked (pace match, seamless loop), zero size / no car = no road, no trails below 25 and
all at 100, trails on the road plane with both sides always populated.
Last full run (road, 8e595b2+): `:app:testDebugUnitTest` **1933 tests, 0 failed**; `:app:assembleDebug` green.

## Screenshots (`carpulse-handoff/shots-v2/d2-scene/`, emulator 1280×720 160 dpi, demo data)

- 01–04 night card: parked / cruise 118 (streaks) / pulling / braking (lamps brighter)
- 06–07 night band between the dials (free layout): parked / cruise
- 05, 05b, 08 nav face (Yandex hint words → arrow; card and band); 12, 13 no route + no notification access
- 09–10 LOW tier (still backdrop), 11 classic still selectable
- 20, 20b splash pool in settings; 20c car block; 21 «Сцена за машиной» + «Навигация в виджете»
- splash-<size>-<picture>: 1280×720 all six, 1024×600 and 1920×720 (blurred glow sides) for three
- `road/`: 01 card parked · 02 card ~55 km/h (pulling) · 03 card 120 · 04 card braking · 05 band parked ·
  06 band 120 · 07 LOW parked · 08 LOW at 120 (still) · 09 1024×600 at 120 · 10 1920×720 at 120 (turning)

## Cold start (`am start -W`, TotalTime ms, 5 runs each, base/mine interleaved, same emulator)

| build | run 1 median | run 2 median |
|---|---|---|
| base 6c18398 | 1342 | 1490 |
| this branch, random picture | 1367 | 1481 |
| this branch, «CarPulse» picture | 794 (load had dropped) | — |

No regression in TotalTime. Picture on screen (`CarPulseSplash … shown`, from the process start): median 1841 / 1925 ms
(random), 848 ms («CarPulse»). The machine ran other agents' builds (load average 11–35), so ±300 ms noise. On
Android 12+ the system splash may hold up to 400 ms for the picture (by design, it then gives up).

## Risks / for the merge

- `assets/car*/meta.json`: `tail`/`bar`/`ground` appended; wip/addons moves bodies into packs → keep the fields
  (FrameSource ignores their absence: no lamps; no "ground" → a guess around the car centre). `tools/car_tails.py
  --write` regenerates them for new bodies.
- Night car placement changed: it stands on the contact row 0.87H and is sized by its own width (was the frame's);
  the classic scene is untouched. Sky streaks gone in favour of the road trails.
- `Repo.splashMode` default is now `"random"` (only for who never picked); `car3dScene` CLASSIC for updates.
- Debug-only intent extras: `splashStay`, `navHint "title|text|sub|pkg"` (FLAG_DEBUGGABLE gated).
- en.tsv block `// wip/d2-scene` at the end; allowlist block for the hint words.
- +1.3 MB of WebP (5 pictures). Some owner pictures are revealing; each can be unticked in settings.
- Scene overlay (speed/gear/icons/nav button) only on the free-layout «car3d» tile; the classic grid cluster gets the
  night backdrop only. Speed limit only from 2GIS. Live Yandex map cannot be embedded (explained in settings).

## Log

- d589546 logic/meta · 9ff64a6 D1 · fcf16ef F1/F2 · 68b8b7e tests+i18n · 343899f meta style, lamps · 4a42642 streaks,
  lamps follow the chase view · 95eb899 splash prefetch, nav polish · 4b27fdd ultra-wide blur · 8c76ce4 state.
- Review (not mine) 09b0df4…86934de: dots at height 0, ETA parser, navHint debug gate, nav access re-check, 30 fps.
- 8e595b2 road · (next) trails on both sides, bend by height. Done; not pushed.
