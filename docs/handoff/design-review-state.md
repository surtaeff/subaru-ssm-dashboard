# Review of wip/design (looks/themes): state for resuming

Reviewer pass over `git diff 7ae1bf9..HEAD` (the looks package). Fixes go in commits «design review: …» on wip/design.
Build/test: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh <worktree> :app:compileDebugKotlin :app:testDebugUnitTest`.

## Read so far
TileScale, TripStats, EngineGuard.updateRange, TileLooks, Wallpapers, BoxBlur, BoardLook(s), Presets (diff), PresetsUi (diff),
LookSheet, MainActivity (diff), call sites (Home BarCard, My, Drive), BuiltInPresets (diff), i18n scan.

## Findings — confirmed, to fix (status in brackets)
1. [fixed 83e6bbc] Stats «↓— Ø— ↑—» forever on cards the guard never tracks (mine-blueled.png «Загрузка форсунок»): EngineGuard.updateRange
   keeps only ~26 ids; injDuty, iamV, fbkc, flkc, throttleMotor, gaugeKpa, targetBoost, ATF lock-up/slip/transfer are missing,
   and LookCard shows the row whenever look.stats (range State is never null), also with the «minmax» feature off.
   Fix: track the plain readings, LookCard shows the row only for tracked ids with the feature on.
2. [fixed 83e6bbc] TripStats is a plain LinkedHashMap fed from the poll coroutine (Dispatchers.IO) and cleared by
   ACTION_RESET_TRIP → scope.launch { tracker.resetTrip() } → guard.newTrip on another IO thread: CME/corruption. Fix: synchronized.
3. [fixed 83e6bbc] «ПРОГРЕВ» stays on after a link loss: GuardState.afterLinkLoss keeps `cold`, warmBadge("coolant") = g.cold without
   «running»; the card shows «—» with ПРОГРЕВ. Fix: badge only while the engine runs (live rpm ≥ 400).
4. [fixed 83e6bbc] Perf: LookCard's local `Stats()`/number reads are not restart scopes (javap: local composable fun → startReplaceGroup),
   so new min/max (live rate while a value climbs), the 1 Hz average and the 220 ms digits recompose the whole card body.
   Fix: top-level LookStats/LookNumber taking State, average/min/max as derived strings.
5. [refuted] Thumbnails re-drawn on every slider frame: both sit under Modifier.clip (= a graphicsLayer of their own), so
   a re-record of the sheet doesn't re-run drawBuiltInBg.
6. [fixed d74d3db] Scale numbers use Locale.US, the value/stats the default locale: «12.5» beside «14,5» on a Russian unit.

7. [fixed 83e6bbc] lookFrame() built a new drawWithCache lambda on every LookCard recomposition (Динамика's boost
   card recomposes with its «разрежение» line every reading): frame path/brushes rebuilt; now remembered.
8. [fixed dbbc2de] decodeFor() kept a 1920×1080 picture whole on a 1280×720 unit (8.3 MB × 3 cache entries, Java heap
   before API 26): scaled to cover the screen (3.7 MB).

Build: full `:app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug` after these — see below.

## Verified OK / refuted
- Flash (2.5 Hz): state read only in draw (lookFrame onDrawBehind) — no recomposition; LaunchedEffect only on warn cards.
- Debug extras (lookTest): gated by FLAG_DEBUGGABLE at runtime like pretendCodes; release is not debuggable. (Pre-existing
  `demo`/`skipSetup` extras are NOT gated — outside this package.)
- sendFile on IO with applicationContext: has FLAG_ACTIVITY_NEW_TASK → fine.
- beta19 reads the first 8192 bytes of a file and finds «CPP1:» code at the top; image prefix «CPPBG1:» doesn't contain
  «CPP1:»; extract() stops at the check → old versions read new files. Old files/codes (no look) leave the look as is.
- Stored names: SAFE_FILE regex on «f:»; outside presets turn «f:» into «u» → no traversal.
- Huge picture: importBytes rejects >16384 px a side, sampleFor() keeps decodes ≲4 Mpx; importUri same sampling; OOM caught.
- TileScale: negative ranges, zero crossing, NaN, min==max (step 0, no ticks) — fine. i18n: no pending keys in new files.

## Plausible, not fixed (why)
- Light theme + picture + card opacity < ~70 %: styled dark plates over a light-washed picture → white value ≈3:1, labels and
  min/max colours below 4.5:1. User-chosen (default opacity 100 is fine); live preview.
- A code of an own preset saved with the default look carries look "" → applying it clears the receiver's background
  (reversible with «Вернуть»). Design choice.
- prune() only after a gallery pick: orphaned pictures stay until then (disk only).
