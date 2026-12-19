# wip/d2-scene — review state

Independent review of `git diff 6c18398..8c76ce4` (D1 random splash, F1 night scene, F2 nav face). Reviewer commits go on
`wip/d2-scene` after 8c76ce4. Not pushed.

## Status

In progress: code read, baseline emulator session (HEAD build) running, red run of the new tests running.

## Findings (so far)

CONFIRMED (to fix, each with a test or an emulator check):

1. `SceneMath.dots` never ends for a card of height 0 (gap 0, `Int` overflow of «as many as fit») → UI thread hangs in
   the draw. Test `SceneMathTest.aFloorWithNoHeightOrWidthHasNoDotsAndEnds` (timeout).
2. `NavFace.eta`: «1 245 км» read as 245 km (thousands with a space/NBSP/thin space), «1,245 km» as 1.245 km,
   «10.25 km» taken as the arrival 10:25. Test `NavFaceTest.thousandsAreOneNumberAndADistanceIsNoArrivalTime`.
3. `navHint` intent extra not gated to debuggable builds (state doc said it was; the activity is exported).
   Test `D2SceneReviewTest.theScreenshotExtrasWorkOnlyInDebugBuilds`.
4. Nav face asks `MediaSessions.allowed` once (`remember {}`): after «Разрешить» → settings → back it still asks.
   Test `D2SceneReviewTest.theNavFaceAsksForNotificationAccessAgainOnReturn` + emulator.
5. (emulator pending) ETA bar on a narrow car card: the two buttons («Открыть рядом», «Машина» — the only way back to
   the car while guiding) are measured last and squeezed to nothing.
6. (gfxinfo pending) Night scene on HIGH redraws at the display rate while driving: the Smooths (glow, turn, zoom,
   lamps…) publish at `RoadHz` = every frame on HIGH; spec F1 caps the scene at 30.

PLAUSIBLE (hardened or documented): splash-decode thread had no catch (an exception there ends the app at start);
a prefetched picture finished after the splash gave up waiting stayed referenced for the process's life.
