# wip/d2-scene — state

Branch `wip/d2-scene` off `beta20-int` (6c18398). Scope: D1 random splash, F1 «Ночная сцена», F2 the widget's
navigation face, Z its en.tsv block. Not pushed.

## D1 — random start-up picture

- `assets/splash_art/*.webp`: the owner's 5 pictures, cwebp q72 `-sharp_yuv`, 1672×941, 220–300 KB each (1.3 MB).
  One folder, one list (`SplashArt.owner`), one path resolver (`SplashArt.path`): deleting them is one commit
  (the folder + the list entries).
- `ui/SplashArt.kt`: the list with focus rects, `enabled/toggled/withOwn` (the pool string `splashPool`, "" = all),
  `SplashPicker.next` (never the same twice in a row; empty pool → CarPulse's own art).
- `ui/SplashStart.kt`: `randomSplash`, `ArtSplash` (decode on IO, inSampleSize/RGB_565 on LOW, blurred ambient sides
  past 2:1, a dark pill with the bar and the step), `SplashHold` (Android 12+: the system splash holds ≤ 400 ms until
  the picture is decoded; logs `CarPulseSplash: … shown N ms after the process start`).
- `ui/SplashSettings.kt`: «Экран загрузки: Случайная / Стандартная / … / Своя картинка», the pool grid with a tick per
  picture and «+ своя».
- `SplashFrame.kt`: `place` (cover ≤ 2:1, fit height + ambient bands wider), `pill`.
- `Repo.splashMode` default `"random"` (was `"carpulse"`): whoever picked a screen keeps it. The test
  `whoNeverPickedGetsCarPulse…` became `whoNeverPickedGetsRandom…` for that reason (spec change, not a weakening).
- `res/values-v31/themes.xml`: black system splash background so it hands over to the picture, not to white.

## F1 — «Ночная сцена»

- `data/SceneMath.kt`: pure geometry — horizon 0.37H, dot floor (4 depth buckets, filled into caller arrays, no
  allocation), floor phase from speed, 46 streaks from the vanishing point, tail-light rects, brake intensity, gear
  label, `SceneStyle` (CLASSIC/NIGHT/AUTO; updates keep CLASSIC, new installs AUTO), `still(tier)` / `hz` (≤ 30 fps,
  LOW → one still picture).
- `ui/CarScene.kt`: `NightBackdrop` (made in drawWithCache per size+accent; LOW draws a pre-rendered ImageBitmap) and
  `NightCar` (night grade, accent rim light, ADD-blend tail-light glow + floor reflection, GT3R bar).
- `ui/CarViewer.kt`: `CarOnRoad` draws the night backdrop instead of the classic road when the style resolves to
  NIGHT; night camera (frame 1.5H wide, bottom at 0.97H); the plate matrix and arrays no longer allocated per frame.
  FrameSource reads `tail`/`bar` from meta.json.
- `assets/car*/meta.json`: `tail` (+ `bar` for GT3R) from `tools/car_tails.py` (offline; detector + hand-reviewed
  table, `--overlay` writes check pictures).
- `ui/SceneTile.kt`: `CarSceneTile` for the home «3D-машина» tile (HomeScreen: one line) — speed, gear pill, status
  icons (cold engine, check engine), the navigation button; `SceneSettingsBlock` in Настройки → Внешний вид.

## F2 — navigation face

- `data/NavFace.kt`: when (AUTO: on guidance, back 20 s after the last hint; the button overrides until the trip
  changes; BUTTON; NEVER), the arrival line parser (Yandex/Google/2GIS), progress, app names.
- `ui/SceneNav.kt`: 2GIS's own frames while it guides, else our dark OSM map turned along the course; manoeuvre card,
  speed + limit (2GIS only), ETA bar with progress, «Открыть рядом» (split screen via Shortcuts.launch), back to the
  car, a notification-access card.
- The settings text says plainly that Yandex Navigator's live map cannot be embedded.

## Tests

SplashPickerTest, SplashFrameTest (+4), SceneMathTest, NavFaceTest. Results: see the log below.

## Log

- (in progress) code written, first compile fixed; tests, screenshots and cold start pending.
