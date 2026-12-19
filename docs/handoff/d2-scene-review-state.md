# wip/d2-scene — review state

Independent review of `git diff 6c18398..8c76ce4` (D1 random splash, F1 night scene, F2 nav face). Reviewer commits are
on `wip/d2-scene` after 8c76ce4. Not pushed.

## Status

- Fixes committed (91e0cc2 … cb10ef7). Full `:app:testDebugUnitTest :app:assembleDebug` on cb10ef7: **1930 tests, 0
  failed** (author's 1926 + 4 new), APK built.
- Red run: the 4 new tests on the author's code (main sources of 8c76ce4) → **4 failed** (one a timeout: the endless
  loop), so each finding below marked "test" is shown by a failing test.
- Emulator (emulator-5554, API 34, SwiftShader): session 2 = HEAD vs fixed A/B on the same unit, session 3 = fixed
  build on Home. Settings and notification listeners restored after each (backup 24064 bytes). No crash in the crash
  buffer. A/B shots: `carpulse-handoff/shots-v2/d2-scene/review/`.

## CONFIRMED — fixed

| # | What | Fix / proof |
|---|---|---|
| 1 | `SceneMath.dots` with a card of height 0: gap 0, `((w/2)/gap).toInt()` = Int.MAX, `*2` wraps negative, thinning skipped, `while(true)` never reaches the edge → **UI thread hangs in the draw** (ANR, every start with that layout) | 91e0cc2: no floor under 1 px, count in floats. Test `SceneMathTest.aFloorWithNoHeightOrWidthHasNoDotsAndEnds` (timed out at SceneMath.dots before) |
| 2 | `NavFace.eta`: «1 245 км» (Yandex, NBSP/thin-space thousands) → 245 km; «1,245 km» → 1.245 km; «10.25 km · … · 18:54» → arrival 10:25 | 9eae5e1: one number with its thousands, clock not before a unit, explicit NBSP/U+202F/U+2009. Test `NavFaceTest.thousandsAreOneNumberAndADistanceIsNoArrivalTime`; on device HEAD shows «245 км», fixed «1245 км» (`review/*-nav-narrow-026.png`) |
| 3 | `navHint` intent extra worked in release builds (state doc said gated; MainActivity is exported → any app could show a made-up turn on the face) | 215fea7: FLAG_DEBUGGABLE. Test `D2SceneReviewTest.theScreenshotExtrasWorkOnlyInDebugBuilds` |
| 4 | Nav face asked `MediaSessions.allowed` once (`remember {}`): after «Разрешить» → settings → back, still «Разрешите доступ…» | 9cabbb0: re-asked on ON_RESUME (VoiceUi's pattern). Test `D2SceneReviewTest.theNavFaceAsksForNotificationAccessAgainOnReturn`; emulator: access allowed, settings, BACK → HEAD still asks, fixed shows «Маршрута нет» (`review/*-nav-access-granted-back.png`) |
| 5 | ETA bar on a narrow car card: words measured first, the two 44 dp buttons last → «Открыть рядом» and «Машина» (the only way back to the car while guiding) squeezed to 0 | 9cabbb0: words in a weighted row, buttons fixed. Emulator, card 0.26 of the width: HEAD has no buttons at all, fixed keeps both (`review/*-nav-narrow-026.png`) |
| 6 | Night scene on HIGH: floor/streaks ticked at 30, but glow, turn, zoom, nitro, turbo, lamps (Smooth `shownHz = RoadHz` = every frame on HIGH), the exhaust clock and the accel decay were published every frame → the night layer re-recorded at display rate while driving (spec F1: 30 on HIGH and MID) | 85ebd15: `drawHz = min(RoadHz, 30)` in night; classic unchanged. By code (frameTicks(…, 1000) is true every frame); see numbers below |

## PLAUSIBLE — hardened or documented

- Splash prefetch thread had no catch (an exception in layout/glow scaling would end the app at every start); a picture
  finished after the splash gave up waiting (1.5 s) stayed in a static field for the process's life (the service keeps
  the process for hours). Hardened in cb10ef7 (no device repro: needs a > 1.5 s decode).
- `NavGuidance` (not this branch's file) never clears the hint on `onListenerDisconnected`: access taken away mid-route
  leaves a frozen manoeuvre, and in «Сама» the face stays on it for good. Pre-existing for the cluster card; the face
  makes it more visible. Suggest: `MediaListener.onListenerDisconnected { NavGuidance.clear() }` (owner: logs/int).
- `DgisDashboard.frames` is one global request: with a 2GIS `navmap` card and the car3d nav face on one screen, the face
  going back to the car sends `frames(null)` and the map card loses its frames until re-keyed. Needs two map cards at
  once (not a default layout).
- `CarSceneTile` runs `machine.update` every second for as long as the tile is composed (also with the activity stopped):
  a 1 Hz main-thread wake-up, ~µs of work. Bounding it needs a change of the Machine's hold semantics (its test); left.
- Days in a duration («1 д 2 ч», very long trips) are not read (hours only).
- `values-v31/themes.xml` repeats the whole `Theme.ForesterSG`: an item later added to `values/themes.xml` won't apply
  on Android 12+ unless copied there too (no other branch touches the theme now).
- «Открыть рядом» on API 23 (no split screen): falls back to a full-screen launch, no crash; Shortcuts.launch may raise
  its «включите службу разделения» alert, which can't help on Android 6 (pre-existing in Shortcuts).
- On LOW the night scene reads none of the Smooths, but glow/turn/zoom/lamps still step (at 20 Hz publish) while their
  targets move (idle rpm wobbles): frame-clock callbacks with no draw. Small CPU; skipping them on a still scene would
  touch CarOnRoad's shared Smooth set, left.
- `NightCar.glowAt` sets a local matrix on a shared RadialGradient per lamp per frame (native shader re-made, not Java
  heap). Could draw a unit oval under canvas scale instead. Perf nit.

## REFUTED (checked, fine)

- Splash hang: the pre-draw hold lets go at 400 ms whatever happens (`decoded || elapsed`), the composable waits ≤ 1.5 s
  for the thread off the main thread, and `onPicture` also fires at 400 ms. No path keeps the first frame back longer.
- Activity recreation during the splash: pick cached per process, prefetch started once, `splashShown` set on dispose;
  a recreated activity reuses the prefetched picture or decodes its own.
- Random default only for who never picked: `getString("splashMode", "random")` — anything stored (carpulse, route,
  subaru, car, custom, name) is kept; «своя» file name unchanged; own picture missing → not in the pool; pool of
  unknown ids → CarPulse; the last ticked tile can't be unticked (`toggled` keeps `now`).
- «Авто по теме» for new installs only: the first read of `car3dScene` happens when the car is first composed, which on
  a fresh install is behind the first-run sheet (setupDone false → AUTO, stored); updates have setupDone → CLASSIC.
  Same outcome as d2-theme's `firstTheme` (empty prefs + install times) for fresh, updated and restored installs; the
  dark test (`hair == White`) is the one d2-theme's ThemeBuild uses too.
- meta.json without `tail`/`bar`, short `tail` arrays, other frame counts: `runCatching` → no lamps; `frameOff` works for
  any count; tails read from the same `meta` object FrameSource reads (one resolver for packs).
- Scene stops with the activity: Compose pauses `withFrameNanos` on ON_STOP (the one SmoothDriver loop); another tab
  disposes HomeScreen (`when`). Emulator, night HIGH at 120 km/h: behind the launcher 0 frames / 10 s, app CPU 7 %;
  screen off 7 % (the demo poll and the service), against 44 % in front.
- LOW «truly static»: parked on Home, night LOW draws 57 frames / 10 s where the same Home with the car card switched
  off draws 51 (the top bar's live values): the scene adds ~nothing. Classic LOW parked: 90 (its rpm glow).
- Split screen / PiP: the spec pauses when focus is lost *and* the window is not visible; a window not visible is
  stopped, and ON_STOP pauses the frame clock. Visible beside a navigator, the scene keeps drawing (as classic does).
  Not a regression; not emulator-checked (no split-screen launcher on this image).
- Per-frame allocations in the night draw: none on the Java heap (value-class Colors/Offsets, cached brushes, rewound
  path, preallocated point arrays); the plate matrix is no longer allocated per frame.
- Long street names / long words: `T` ellipsizes; manoeuvre card capped at 55 % of the clear width.
- 1 GB units: full-screen decode peak ≈ 10 MB ARGB (6.3 MB 1672×941 + 3.7 MB scaled), RGB_565 on LOW, glow sides
  ≈ 0.4 MB; bitmaps go with the composable when the splash ends.

## Emulator numbers

Caveat first: the emulator renders with SwiftShader (software GL) on a host at load average 15–52 on 10 cores. Frames are
render-bound (most frames > 16 ms, «jank» 87–100 %), so a 30-vs-60 cap can't show in frame counts; the cap (#6) stands
on the code. Numbers are app-process CPU (utime+stime ticks over 10 s; 100 ticks = one core) and gfxinfo frames/10 s.

| Build, config (Home, car card alone, 1280×720 unless said) | frames/10 s | p50 / p90 | app CPU |
|---|---|---|---|
| HEAD, night HIGH, 120 km/h, window 640×360 | 285 | 65 / 125 ms | 45 % |
| fixed, night HIGH, 120 km/h, window 640×360 | 168 | 121 / 200 ms | 45 % |
| fixed, night HIGH, 120 km/h | 279 | 65 / 113 ms | 44 % |
| fixed, night HIGH, 120 km/h, behind the launcher | 0 | — | 7 % |
| fixed, night HIGH, 120 km/h, screen off | — | — | 7 % |
| fixed, night HIGH, parked | 89 | 29 / 48 ms | 17 % |
| fixed, classic HIGH, parked | 87 | 21 / 32 ms | 16 % |
| fixed, night LOW, parked | 57 | 21 / 34 ms | 17 % |
| fixed, classic LOW, parked | 90 | 22 / 32 ms | 16 % |
| fixed, no car card (LOW), parked | 51 | 17 / 23 ms | 13 % |
| fixed, night LOW, 120 km/h | 84 | 65 / 133 ms | 30 % |

The two 640×360 rows ran 2 min apart: same CPU, frame counts within the emulator's noise. Session 1 (HEAD on «Мой экран»
by mistake, not Home) is not used. Raw logs: `scratchpad/rev/s{1,2,3}/log.txt`, gfxinfo dumps beside them.

## Log

- 09b0df4 state · 91e0cc2 dot floor · 9eae5e1 arrival parser · 215fea7 navHint gate · 9cabbb0 nav face access + bar ·
  85ebd15 30 fps cap · cb10ef7 splash prefetch · 19f14cb state · (this) state with the emulator A/B.
