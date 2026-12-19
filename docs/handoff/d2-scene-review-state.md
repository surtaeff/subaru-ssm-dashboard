# wip/d2-scene — review state

Independent review of `git diff 6c18398..8c76ce4` (D1 random splash, F1 night scene, F2 nav face). Reviewer commits are
on `wip/d2-scene` after 8c76ce4. Not pushed.

## Status

- Fixes committed (91e0cc2 … cb10ef7). Full `:app:testDebugUnitTest :app:assembleDebug` on cb10ef7: **1930 tests, 0
  failed** (author's 1926 + 4 new), APK built.
- Red run: the 4 new tests on the author's code (main sources of 8c76ce4) → **4 failed** (one a timeout: the endless
  loop), so each finding below marked "test" is shown by a failing test.
- Emulator: session 1 (HEAD build) done; session 2 (HEAD vs fixed A/B, nav face shots) running.

## CONFIRMED — fixed

| # | What | Fix / proof |
|---|---|---|
| 1 | `SceneMath.dots` with a card of height 0: gap 0, `((w/2)/gap).toInt()` = Int.MAX, `*2` wraps negative, thinning skipped, `while(true)` never reaches the edge → **UI thread hangs in the draw** (ANR, every start with that layout) | 91e0cc2: no floor under 1 px, count in floats. Test `SceneMathTest.aFloorWithNoHeightOrWidthHasNoDotsAndEnds` (timed out at SceneMath.dots before) |
| 2 | `NavFace.eta`: «1 245 км» (Yandex, NBSP/thin-space thousands) → 245 km; «1,245 km» → 1.245 km; «10.25 km · … · 18:54» → arrival 10:25 | 9eae5e1: one number with its thousands, clock not before a unit, explicit NBSP/U+202F/U+2009. Test `NavFaceTest.thousandsAreOneNumberAndADistanceIsNoArrivalTime` |
| 3 | `navHint` intent extra worked in release builds (state doc said gated; MainActivity is exported → any app could show a made-up turn on the face) | 215fea7: FLAG_DEBUGGABLE. Test `D2SceneReviewTest.theScreenshotExtrasWorkOnlyInDebugBuilds` |
| 4 | Nav face asked `MediaSessions.allowed` once (`remember {}`): after «Разрешить» → settings → back, still «Разрешите доступ…» | 9cabbb0: re-asked on ON_RESUME (VoiceUi's pattern). Test `D2SceneReviewTest.theNavFaceAsksForNotificationAccessAgainOnReturn`; emulator A/B (session 2) |
| 5 | ETA bar on a narrow car card: words measured first, the two 44 dp buttons last → «Открыть рядом» and «Машина» (the only way back to the car while guiding) squeezed to 0 | 9cabbb0: words in a weighted row, buttons fixed. Emulator A/B (session 2) |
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
  disposes HomeScreen (`when`). Emulator check on Home: see the numbers below (session 3).
- Per-frame allocations in the night draw: none on the Java heap (value-class Colors/Offsets, cached brushes, rewound
  path, preallocated point arrays); the plate matrix is no longer allocated per frame.
- Long street names / long words: `T` ellipsizes; manoeuvre card capped at 55 % of the clear width.
- 1 GB units: full-screen decode peak ≈ 10 MB ARGB (6.3 MB 1672×941 + 3.7 MB scaled), RGB_565 on LOW, glow sides
  ≈ 0.4 MB; bitmaps go with the composable when the splash ends.

## Emulator numbers

Session 1 (HEAD build, 1280×720, SwiftShader GPU, host load average 37–52): frame times p50 150–1000 ms, 93–100 % jank,
so the frame counts and CPU % were bound by the starved software renderer and are **not comparable** between configs
(and that session sat on «Мой экран», not Home: the open screen came from the restored settings). Kept only as raw data:
`scratchpad/rev/s1/log.txt`.

## Log

- 09b0df4 state · 91e0cc2 dot floor · 9eae5e1 arrival parser · 215fea7 navHint gate · 9cabbb0 nav face access + bar ·
  85ebd15 30 fps cap · cb10ef7 splash prefetch.
