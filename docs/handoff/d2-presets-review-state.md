# wip/d2-presets — independent review (state)

Scope: `git diff 6c18398..5c98270` (Presets v2, en.tsv, emulator fixes, state doc). Reviewer's fixes are on the same branch,
after 5c98270. Nothing pushed; versionCode/versionName, README, changelog, latest.json untouched.

## Fix commits

| commit | what |
|---|---|
| b152b52 | pictures in sight pinned in memory + reloaded; sketch instead of an empty frame; all memory pictures and the Home car still released when the page closes |
| 60980bc | blank check: a plain board (one colour) no longer switches the process to the view capturer |
| b75942e | cache key: text size, screen inches, miles, λ, engine profile |
| e7b94c0 | previews have no effect on live screens: `Repo.freeEditing`, `Locus`, touches on the off-screen stage |
| 4fd82f0 | try-on bar over the bottom strip, not on the last row of cards |
| c53f6c2 | «Вернуть» after the diesel preset also restores the polled parameters (`watch`), exactly |
| f371d62 | previews no longer put their wallpapers / night-road art in the live caches (`Wallpapers.shown`, `RoadArt.last`) |
| d116ac6 | an own theme edited in place re-keys the pictures (`paletteSig`: hash of the palette as drawn + accent) |
| cfe0e4b | gearbox (via `Repo.carVersion`) and language are keys of the page's ThumbEnv |
| 77cf0cc | a try-on only from a real tap (TapCheck by the events' own times); `EngineId.detect` off the main thread |
| 76432da | badges moved under the picture into the caption line; «⇄» is now the labelled chip «Подогнан» |
| 94abd0d | page padded by `WindowInsets.displayCutout` |

Second round (the owner wanted the PLAUSIBLE items with a safe fix done too): c53f6c2…94abd0d.

## Findings

### CONFIRMED (fixed)
1. **Visible cards end as empty frames** (emulator, API 34, «Мой экран», 31 presets). LruCache(16 MB) counts insertions only;
   the queue draws the whole list and the board's other presets after the visible ones, so the 6 visible pictures were the
   first evicted (`entryRemoved` → `loaded.remove`), `ThumbQueue.done` never re-admitted them and `ThumbFrame`'s fade stayed
   at 1 → no picture and no sketch. 12 s: 6 pictures; 100 s: 6 empty frames (`40-review-head-01/02`).
   Fix: `ThumbMemory` (access-ordered, byte-bounded, the keys in sight never evicted), `ThumbQueue.plan(…, have)` re-admits
   a visible card whose picture is gone (from disk), `finished(k, ok=false)` keeps failures from retrying on every scroll,
   ThumbFrame shows the sketch when `img == null`. Tests: `ThumbMemoryTest` (LRU-alone repro + 8 more).
2. **Pictures retained for the life of the process** (measured). `Thumbs.mem` (16 MB / 6 MB LOW) and `PreviewCar.kept`
   were never released; on Android 6–7 bitmaps are Java heap. Fix: `Thumbs.release()` in the page's onDispose.
   With pictures read back off the disk (software bitmaps), closing the page + GC leaves HEAD +22.5 MB PSS (Native
   +20.5 MB) over "before", the fixed build +7.8 MB (Native +5.7 MB): ~14.6 MB given back (table "disk" below). When the
   pictures are fresh layer captures (hardware bitmaps, which the emulator doesn't count: Graphics 0) both builds look the
   same in meminfo (table "first opening").
3. **False "fallback capturer" on API 34** (reproduced twice, same 3 keys). 64-sample `isBlank` judged a plain board blank →
   `viewCapturer = true` for the process, and the view capture was also judged blank → «Кокпит», «Неон», «Лёд» never get a
   picture (log: `thumbs: fallback capturer`, 3× `blank from the view`; `50-review-head-three-presets-never-drawn` vs
   `51-review-fix-same-place-drawn`). Fix: `ThumbBlank` (24×14 grid, CLEAR vs FLAT vs PICTURE); only CLEAR switches; FLAT
   is checked once the other way. Fixed build: empty log, all drawn. Tests: `ThumbBlankTest`.
4. **Stale pictures after a settings change**: text size, screen inches, miles, λ, engine profile draw the cards differently
   but were not in the key. Fix: `thumbExtras()`; test `ThumbEnvTest`.
5. **Opening «Пресеты» while editing Home's free layout breaks the editor**: a free-layout preset's preview `FreeFrame`
   sets `Repo.freeEditing = false` on dispose → after closing the page the bottom bar is back and the edited board shrinks
   (emulator, HEAD: `40-review-free-1/2`). Fix: the effect is skipped under `LocalFrozen`.
6. **G-force page preview writes the frozen GPS fix into the live trajectory (`Locus`)** (code). Fix: skipped when frozen.
7. **Off-screen stage takes touches** (code: Compose hit-tests children outside a zero-size parent; under the actions sheet
   a finger could press the stage board's cards — peaks reset, open Sensors/Media). Fix: the stage consumes every pointer
   event in the Initial pass. In the grid itself REFUTED (the grid is hit first).
8. **Try-on bar covers the last row of card values** (author's 12-tryon.png: AFR; HEAD emulator: «Напряжение», «Темп. ATF»).
   Fix: the swipe overlay stays the board's size; the bar is its own popup over the app's bottom strip (the rest of the
   strip stays touchable), 14 dp above the board's foot where there is no strip.

### PLAUSIBLE, fixed in the second round
- **Diesel «Вернуть»** (c53f6c2): the snapshot keeps `watch` (the polled set, raw) when a preset fills slots; undo puts the
  slots back, then `watch` last. A preset applied after another (the driver's screen kept from before it) adds the sensors as
  they are to that snapshot. Old snapshots have no `watch` and leave it alone. Test `PresetSensorUndoTest` (3).
- **Wallpapers / RoadArt** (f371d62): `Wallpapers.render(keep = false)` and `RoadArt.make(keep = false)` under `LocalFrozen`.
  The road3d card can still come out black in a picture if its art takes longer than the stage's frames (not changed).
- **Own themes edited in place** (d116ac6): `paletteSig(palette, accent)` = SHA-1 of the palette data class with the font
  replaced by what it is made of (resource ids, weights; never an object identity), plus the accent; in the key as `theme`.
  Stable from run to run. Test in `ThumbEnvTest`.
- **Language / gearbox** (cfe0e4b): keys of `thumbEnv`'s remember; the gearbox re-read on `Repo.carVersion`. (A language
  switch recreates the activity anyway.)
- **Spontaneous try-on / long press during a stall** (77cf0cc): `TapCheck` judges a released touch by its events' own
  uptimes: TAP only if short, within the touch slop and the list not moving at its down or up; held past the long-press time
  → the actions sheet; otherwise nothing. An accessibility click (no touch of its own) is a tap. Test `TapCheckTest` (4).
  Emulator: tap → try-on (`55-review-fix-tap-tryon`), long press → actions (`54-review-fix-longpress-actions`), drag on a card
  → scroll. **`EngineId.detect`** runs on `Dispatchers.Default` (first call parses `ecu_ids.json`); the last answer is used
  meanwhile (a diesel owner's first opening may show the diesel preset under «Не для этой машины» for a frame).
- **Badges** (76432da): out of the picture, at the start of the caption line: one of «На экране» › «На стоянке» › «Ваш фон» ›
  «Новый», plus «⇄ Подогнан» (cards changed for this car; the try-on bar says which; a misfit shows its reason instead).
  30 dp chips, 16 sp, on the page's surface; the description is cut short after them. en.tsv: «Подогнан → Fitted».
  Test `PresetBadgeTest` (2). Shots `52-review-fix-badges-under-picture`, `53-review-fix-badges-home`.
- **Display cutout** (94abd0d): content padded by `WindowInsets.displayCutout` (background still full). Not checked on a
  cutout display: the AVD has none.

### PLAUSIBLE (documented, not changed)
- The view fallback's own ComposeView gets `LocalCar` only, not the app's other CompositionLocals.
- Two `ThumbWorks` run at once while the actions sheet is open (sheet picture + grid); one at a time each.
- Try-on popups stay above dialogs opened from the board (z-order untested; taps on the board are swallowed during a trial).
- `LapCard` collects the whole `Repo.perf` (recomposes at the sample rate while a lap line is set); harmless for one card.
- The road3d card's art is made asynchronously: in a picture it can be black if not ready within the stage's frames.
- Touch targets: «⋯» 48 dp, left column rows 52 dp, top bar 52 dp; chips are not targets. OK.

### REFUTED
- Debug extras (`presets`, `thumbsView`) are behind the FLAG_DEBUGGABLE gate in `lookTest()`.
- `PageWindow`: no relayout loop (`whole()` writes attributes only when they changed); insets as MainActivity/VideoPlayer.
- Imported codes cannot set slots (`PresetCheck` filters the extras).
- Unknown `rr:` params on a petrol car are not polled (`avail.filter { it.id in ids }`).
- The 12 state swaps are pass-throughs when `LocalFrozen` is null (same flows, same `collectAsState`).

## Tests
New: `ThumbMemoryTest` 8 (incl. `anLruAloneLostTheFirstOnes`, the bug as it was), `ThumbBlankTest` 3, `ThumbEnvTest` 2,
`PresetSensorUndoTest` 3, `TapCheckTest` 4, `PresetBadgeTest` 2. Second round: full `:app:testDebugUnitTest` at 94abd0d:
1938 tests, 0 failures, 0 skipped; `:app:assembleDebug` OK.
Full `:app:testDebugUnitTest` at 4fd82f0: 1928 tests, 0 failures, 0 skipped (baseline 1916 at edc2fc3 + 12).
`:app:assembleDebug` OK. No other branch's tests touched.

## meminfo (`dumpsys meminfo kg.forester.sg`, emulator-5554 API 34, «Мой экран» presets, 31 cards)

### disk: the page opened in a fresh process, pictures read off the disk (`s4`, same script on both builds)
Run first to fill the disk (HEAD 34 pictures, fixed 37: HEAD's 3 failed). Then force-stop and a fresh start; open, scroll the
whole list down and up; close; GC (SIGUSR1) twice 10 s apart. KB, TOTAL PSS / Java Heap / Native Heap.

| step | HEAD 5c98270 | fixed 4fd82f0 |
|---|---|---|
| before | 108 998 / 12 796 / 20 892 | 109 128 / 12 792 / 20 920 |
| page open, scrolled | 150 176 / 21 596 / 51 580 | 162 568 / 24 856 / 60 736 |
| closed + GC | **131 452** / 13 220 / **41 372** | **116 908** / 13 240 / **26 632** |

### first opening: empty thumbs cache, every picture drawn
Same script on both builds (`s3`): fresh process, thumbs cache empty; open 60 s; scroll the whole list down and up; each
category tapped and scrolled; close; GC by SIGUSR1 before the closed readings. KB, TOTAL PSS / Java Heap / Native Heap.

| step | HEAD 5c98270 | fixed 4fd82f0 |
|---|---|---|
| before | 109 071 / 12 772 / 20 920 | 109 118 / 12 824 / 20 872 |
| page open 60 s | 146 928 / 25 380 / 43 152 | 142 141 / 25 268 / 38 244 |
| after scrolling all | 145 044 / 19 516 / 46 100 | 171 738 / 22 036 / 69 792 |
| closed + GC | 132 159 / 14 424 / 38 276 | 141 193 / 14 508 / 46 888 |
| closed 30 s + GC | 130 659 / 13 352 / 37 856 | 130 305 / 13 348 / 37 176 |

The fixed build is higher while scrolling. The most likely cause is that it draws pictures HEAD never got: HEAD failed 3
presets, and its LRU dropped pictures without reloading them. Each capture also allocates short-lived native buffers: the
ARGB copy for the blank check and the WebP encoding. These are freed after the page closes. Thirty seconds after closing, both builds are back to the same figure, 21 MB above
"before". That 21 MB is not the picture cache.

## Screenshots (`carpulse-handoff/shots-v2/d2-presets/`, API 34 1280×720)
- `40-review-head-mine-12s`, `41-review-head-mine-100s-empty-frames`: HEAD, visible pictures lost while the rest are drawn
- `42-review-head-tryon-bar-covers-cards`: HEAD try-on bar over «Напряжение»/«Темп. ATF»
- `43-review-head-free-editing`, `44-review-head-free-editing-after-presets`: HEAD, Home free-layout editor broken by the page
- `45-review-fix-mine-122s`: fixed, pictures kept at 122 s
- `46-review-fix-drag-on-card-scrolls`: a drag starting on a card scrolls (no try-on)
- `47-review-fix-free-editing-after-presets`: fixed, editor intact after the page
- `48-review-fix-tryon-bar-over-strip`, `49-review-fix-tryon-back`: bar over the bottom strip; Back puts the board back
- `50-review-head-three-presets-never-drawn`, `51-review-fix-same-place-drawn`: false fallback (HEAD) vs fixed
- `52-review-fix-badges-under-picture`, `53-review-fix-badges-home`: marks in the caption line, pictures uncovered
- `54-review-fix-longpress-actions`, `55-review-fix-tap-tryon`: long press → actions, tap → try-on (second round build)

Emulator sessions: settings backed up before each and put back byte for byte after (checked by `cmp`), thumbs cache cleared,
`/data/local/tmp` cleaned. The device is left with the fixed debug build installed.
