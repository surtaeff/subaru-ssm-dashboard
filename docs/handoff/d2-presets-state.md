# wip/d2-presets — state

Branch `wip/d2-presets` (worktree `cpwt-d2-presets`, base `beta20-int` @ 6c18398). Spec: `carpulse-handoff/specs/design-v2.md` §C
(C1 renderer, C2 page, C2b try-on, C3 presets, C3b lap card). Nothing pushed.

## Done

### C1 — real previews (`ui/Thumbs.kt`, `ui/Frozen.kt`, `data/ThumbKey.kt`)
- `PreviewData` (`ui/Frozen.kt`): one frozen moment of the demo (T = 22 s, flat out, ~113 km/h; a non-turbo car gets no boost),
  trip/GPS/guard, the minute of history before it for the charts. `LocalFrozen` + `LocalBoardShow` (layout, Home block, dials, look).
- Seams (one-line swaps, no signature changes): `Repo.live/trip/tcu/gps/guard.collectAsState()` → `liveState()/tripState()/…`
  in 12 UI files; `boardLayoutState`, `clusterSizeState`, `dialStylesState` in Home/BoardScreen; `rememberMetricCtx`,
  `rememberChart` (charts the frozen minute), `rememberLater` (draws whole), `ScreenWallpaper` (preview look).
  Stand-ins: 3D car → `FrozenCar` (a still of the chosen model/paint, prewarmed off the main thread); maps (`minimap`, `navmap`,
  `navcluster`) → `FrozenMap`. `PresetUndoBar`/`PresetHint`/Home tip are off in a preview.
- `ThumbStage`: the real board composed off screen at its real dp size, `Density(outW / areaWidthDp)` so it renders straight at
  thumbnail pixels, recorded with `drawWithContent { layer.record { … } }` and read with `GraphicsLayer.toImageBitmap()` after 4 frames.
- Blank check (64 samples; a hardware bitmap is copied first) → View fallback (`captureView`: own ComposeView in the page's
  window, off screen; Android 10+ draws it through a `RenderNode` + `HardwareRenderer` into an `ImageReader`, older ones
  `view.draw(Canvas(bitmap))`), logged `thumbs: fallback capturer`; debug `--ez thumbsView true` forces it. A picture that
  fails is logged (`thumbs: <key> failed …`) and the card keeps its schematic; it never takes the page down.
- `ThumbWorks`: one picture at a time, `ThumbQueue` order visible → rest of the list → board's other presets, paced 2/4/8 frames
  by tier, paused while the grid scrolls; kept pictures are read from disk unpaced. Memory `LruCache` 16 MB (6 MB LOW),
  disk `cacheDir/thumbs/<sha1>.webp` q80 (`WEBP` <30, `WEBP_LOSSY` ≥30), tmp + rename, RGB_565 on LOW, prune LRU >250 files /
  24 MB when the page closes. Key = `ThumbKey.of(ThumbInputs)` (board, preset, adapted layout, look, palette, accent, small,
  area, versionCode, car model|paint, Home block, picture mtime, dial designs, turbo/obd/other/lang/flat/gearbox, output width).
- Board area for the picture's shape: measured on each board by a zero-size node in `PresetUndoBar` (`Thumbs.areas`).

### C2 — the page (`ui/PresetsPage.kt`, `ui/PresetsUi.kt`, `ui/PresetSketch.kt`)
- Full screen: own dialog window (`PageWindow`; the bars hidden, the window made whole again on each layout — Compose's
  dialog shrank it to 1280×640 and the app showed round it). 84 dp top bar ✕ | «Пресеты» | board switcher | «Импорт» | «+ Сохранить»
  (title hidden under 1180 dp so it fits 1024); left column 248/220 dp: «Все», groups in `PRESET_GROUPS` order with counts,
  «Мои», «Не для этой машины» (faint, only when there are some), «Вернуть» when there is an undo, «Правый руль».
- Grid 3 columns ≥1100 dp, else 2; group headers under «Все». Card: real picture in the board's shape (radius 12, hairline),
  one badge (✓ На экране › ⚠ На стоянке › Ваш фон › Новый), ⇄ when adapted, dot in the look's colour, name 24 sp, line 18 sp
  (`short`; the reason in orange for a misfit), selected = 3 dp accent outline 2 dp off. Tap = try-on; «⋯»/long press = sheet
  (Применить сразу, Примерить, Поделиться, Дублировать в Мои и изменить; own: Переименовать, Обновить из текущего, Удалить ×2).
- Empty «Мои»: dashed ghost card with «Сохранить». Clipboard hint: neutral s3 row + ghost «Посмотреть». Import dialog shows
  the incoming preset's real picture. Colours via `PresetTone` (all from `C.*` tokens: d2-theme applies by itself).
- Schematic `drawLayout` kept as the placeholder (moved to `PresetSketch.kt`), 150 ms fade to the picture.
- «Новый» until first tried/applied (`PresetNews`, pref `presetSeen`). That pref is the only thing a try-on writes (checked on
  the emulator: settings.xml identical before the page, after ‹ › and after «Отмена», except `presetSeen`).

### C2b — try-on
- `PresetHost.show(key, layout?, extras)` (default no-op) + `PresetTryOn` (start / commit / cancel, one at a time; another
  board's trial is put back first). `RepoPresetHost.show` sets only the in-memory flows (`boardFlow`, `clusterSize`,
  `dialStyles`, `BoardLooks.set(persist = false)`); cancel reloads them from the settings. Commit = `PresetStore.apply` (undo).
- Bar (`TryOnBar` in `PresetUndoBar`): Popup over the board area, 80 dp, radius 20, shadow; ‹ «Примерка: X» / «2 из 9 · данные
  живые» or the adaptation note › | «Отмена» (ghost) | «✓ Применить» (filled); RHD puts the primary first. Swipe on the board
  = ‹ ›; taps on the board are swallowed (no editing under a trial). Back, leaving the screen, ON_PAUSE → cancel.

### C3 — 20 presets (`data/BuiltInPresets.kt`)
- All 20 rows of the table; `short` for every preset (table `SHORTS` for the old ones), `parkedOnly` (Лёд, Синий LED, Карбон,
  Диагностика ×2, АКПП диагностика), `since = 20` → «Новый».
- `Need.NA`, `Need.DIESEL` (`CarFacts.diesel` from `EngineId.detect(ctx).diesel`), `PresetFit.why(p, facts, adapted)` = the one
  place that decides fit and why (+ `PresetFit.extra` hook for wip/addons). `@lpgT` role «Темп. редуктора ГБО» (SensorBox),
  falls back to `maf` via reserve.
- Diesel `rr:` params: Board.parse drops `rr:` ids, so the preset uses the «Датчик 1–4» cards with extras `slot1…4 = rr:P165/
  P192/P189/P206`; apply fills the slots and ticks the params for polling; «Вернуть» restores the slots.
- Deviations from the table (ids not on the board): Динамика «Атмо: отклик» (`ve`, `intake` not on Динамика → pedal/AVCS),
  «ГБО: коррекции» (`afcorr/aflearn/afr` not on Динамика → AFR/MAF charts), «Круг» (`coolant/oil/speed` not on Динамика →
  rpm, knock, rpm chart; gmeter → load without MOTION).

### C3b — `lap` card
- `LapCard` in `ui/ExtraCards.kt` (lap being driven, last and best; a sample lap in previews), `lap` added to `EXTRA_CARDS`.

### Z — strings
- `en.tsv`: block `// wip/d2-presets` at the end (138 lines).

## Tests
New: `ThumbKeyTest` 5, `ThumbQueueTest` 6, `PresetCatalogTest` 11, `TryOnTest` 7, `PresetCompatTest` 3 (32). Existing preset tests
untouched and green (`BuiltInPresetsTest` 7, `I18nCoverageTest` 4). Full `:app:testDebugUnitTest` at edc2fc3: 1916 tests,
0 failures (an earlier run had one `LinkDropTest` timing failure under machine load; it passed on the rerun, nothing of
this branch touches it). `:app:assembleDebug` OK.

## Checked on emulators (shots in `carpulse-handoff/shots-v2/d2-presets/`)
- API 34, 1280×720 @160 (`emulator-5554`, demo data, settings backed up and put back byte for byte after every run, thumbs
  cache cleared): page on all five boards (10, 11, 15, 20, 21), actions sheet (16), try-on ‹ › and Back (12–14),
  1024×600 via `wm size` (18, reset after). Layer capturer: no `fallback capturer` in the log.
- Forced view capturer on API 34 (`--ez thumbsView true`): Drive (23). First version failed («Software rendering doesn't
  support drawRenderNode») → now drawn through `HardwareRenderer` on Android 10+.
- API 23 (throwaway AVD from the downloaded arm64 image, deleted after): the layer capturer itself works (30, 31), no fallback
  needed, try-on works. The software-canvas fallback for Android 6–9 is therefore not exercised.

## Not done / risks
- Picture speed: ~1–2 s each on the emulator's software GPU (looks with a wallpaper slower); a category opened for the first
  time shows sketches for a few seconds. Not measured on a real head unit.
- View fallback on Android 6–9 draws into a bitmap canvas: if a unit's layer comes back blank there AND the board has
  render-node layers, it fails → the card keeps its sketch (logged, no crash). Android 10+ fallback verified.
- Diesel preset: the try-on shows the board but not the slot cards' params (slots are filled only on «Применить»); its
  preview shows the user's current slots.
- The try-on bar is a Popup: it sits above any dialog that opens over the board (seen only via the debug intent on a fresh
  install, under the first-start dialog).
- «Ночная сцена» (Home) has no scene style: SceneStyle belongs to wip/d2-scene.
- Динамика presets deviate from the spec table where its ids are not on that board (see C3).
- Not shot: Save / Share / Import dialogs (built, unit-tested through `PresetStore`, not screenshotted).
