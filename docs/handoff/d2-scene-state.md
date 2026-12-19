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

- `data/SceneMath.kt` (pure): horizon 0.37H, dot floor (4 depth buckets into caller arrays, no allocation), floor
  phase from speed, 46 perspective streaks, lamp rects + their shift when the chase view turns (−4.3 % of the frame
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
Last full run (4b27fdd): `:app:testDebugUnitTest` **1926 tests, 0 failed** (base 1884); `:app:assembleDebug` green.

## Screenshots (`carpulse-handoff/shots-v2/d2-scene/`, emulator 1280×720 160 dpi, demo data)

- 01–04 night card: parked / cruise 118 (streaks) / pulling / braking (lamps brighter)
- 06–07 night band between the dials (free layout): parked / cruise
- 05, 05b, 08 nav face (Yandex hint words → arrow; card and band); 12, 13 no route + no notification access
- 09–10 LOW tier (still backdrop), 11 classic still selectable
- 20, 20b splash pool in settings; 20c car block; 21 «Сцена за машиной» + «Навигация в виджете»
- splash-<size>-<picture>: 1280×720 all six, 1024×600 and 1920×720 (blurred glow sides) for three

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

- `assets/car*/meta.json`: `tail`/`bar` appended; wip/addons moves bodies into packs → keep the fields (FrameSource
  ignores their absence: no lamps). `tools/car_tails.py --write` regenerates them for new bodies.
- `Repo.splashMode` default is now `"random"` (only for who never picked); `car3dScene` CLASSIC for updates.
- Debug-only intent extras: `splashStay`, `navHint "title|text|sub|pkg"` (FLAG_DEBUGGABLE gated).
- en.tsv block `// wip/d2-scene` at the end; allowlist block for the hint words.
- +1.3 MB of WebP (5 pictures). Some owner pictures are revealing; each can be unticked in settings.
- Scene overlay (speed/gear/icons/nav button) only on the free-layout «car3d» tile; the classic grid cluster gets the
  night backdrop only. Speed limit only from 2GIS. Live Yandex map cannot be embedded (explained in settings).

## Log

- d589546 logic/meta · 9ff64a6 D1 · fcf16ef F1/F2 · 68b8b7e tests+i18n · 343899f meta style, lamps · 4a42642 streaks,
  lamps follow the chase view · 95eb899 splash prefetch, nav polish · 4b27fdd ultra-wide blur. Done; not pushed.
