# wip/addons — state

Branch `wip/addons` is cut from `beta20-int` (6c18398). It implements the «Дополнения» system from
`carpulse-handoff/specs/addons.md`, including the coordinator decisions in section 0.1. Not pushed. Nothing published.

## WU1–WU2: registry, state, migration (`addons/`)

- `AddonRegistry.kt` defines 13 add-ons: car3d, media, video, maps, voice_alerts, voice_assistant, perf, motion,
  sensorbox, wideband, usb_screen, tpms, lpg.
  - Each add-on carries its texts, its screens and cards (ids and prefixes), its pack groups, its links, and the lines
    for the load chips and the confirmation dialog.
  - Profiles: Минимум = ∅; Стандарт = car3d, media, maps, voice_alerts, perf, motion; Всё = all 13.
- `AddonSet.kt` holds `AddonOps` (enable/disable with links, profiles, «Включить всё») and the undo stack
  `AddonUndo` (max 10; the base snapshot is never evicted; an undo is not pushed).
- `AddonStore`/`AddonMigration` use the `addons` prefs file. Every change is one edit. If the file can't be read,
  everything counts as on.
  - An existing install gets everything on. Only video/perf/motion keep a `f_*=false`. A base snapshot
    «после обновления» is stored.
  - A new install gets «Стандарт» plus `profilePending`.
- `InstallKind.detect`: setupDone, settings keys, `forester.db`, or firstInstall < lastUpdate → EXISTING.
- `Settings.feature/setFeature` for video/perf/motion delegate to the controller.
- Backup: the `addons` file is in `Backup.PREFS`. A restored copy without it → the next start migrates again.

## WU3: background modules

- `ModuleHost` in `EcuService` adds motion, tpms, voice, voice_alerts, media, video, sensorbox (+relays), the USB
  screen and the wideband in the original onCreate order.
  - Each runs in its own child scope. A switch starts or stops it live.
  - Errors are logged and never switch the add-on off.
- `ComponentSwitch` disables PlayerService, FytMusicService and MediaListener in the system while their add-ons are off.
  MediaListener = media ∨ maps ∨ voice_assistant. `requestRebind` on API 24+.
- `GpsRate`: 100 ms only with perf or maps on, else 1000 ms.
- Idle rules (`IdleRules`):
  - L1 ScreenLink looks only for VID 0x303A, every 5 s when no screen.
  - L2 RelayEngine waits while it has nothing.
  - L3 InnovateLink waits on its config.
  - L4 SensorBoxLink waits while the board or the add-on is off.
  - L5 the mini-player loop runs only with media.
- `Fyt.bind` stays core. Speech's audio focus, TapSound and FytVolume need it; without it, alerts would pause the
  radio. This deviates from the spec.

## WU4: hiding in the UI (render time only, nothing written)

- `CardOwners.hide` hides an off add-on's cards when they are drawn on Home, Мой экран, Динамика, АКПП and Расход.
  `BoardOps.move` skips hidden cards. In free-layout edit mode they show as dashed ghosts (`AddonGhost`).
  «Добавить виджет» ends with «Ещё N в выключенных дополнениях».
- Screens leave the menu (`AddonScreens`/`availableScreens`). The menu editor gets a note. The menu text is never
  written.
- Settings: the «Датчики и экраны» tab appears only with sensorbox, wideband or usb_screen. «Функции» says where its
  three switches went.
- Further gating:
  - the 3D car and the 3D engine: car3d;
  - the TPMS tab and its switch: tpms;
  - music on start: media;
  - the natural voices: voice_alerts (otherwise «Говорит голос Android»);
  - the voice assistant;
  - the wideband, SensorBox and USB screen parts;
  - the LPG settings: lpg. `Repo.lpgOn` = setting ∧ add-on, so the gas count stops too.
- The voice command for «Медиа» with media off answers «Медиа выключено в дополнениях».
- Deviation: p_accel and p_brake are RunPanel cards (they read Repo.perf), so they belong to **perf**, not motion.

## WU5: the «Дополнения» screen, first run

- `ui/AddonsScreen.kt`, under Settings → «Дополнения» (after «Функции»):
  - The left column:
    - profile chips;
    - «Включено N из 13»;
    - a three-step load meter;
    - «Включить всё»;
    - «Вернуть как было · dd.MM, HH:mm» with its reason;
    - «Место на устройстве» → «Управлять» (the packs sheet).
  - The right side is a grid of cards by category. Each card has:
    - an icon in its category colour and a switch;
    - two lines of description and the load chips;
    - its state: off / on / board off in settings / «Используется: Главная — Плеер»;
    - for car3d, the current body's pack line.
  - A tap opens the details sheet: what the add-on includes, what runs in the background, what it works better with,
    its packs (install/remove), and «Перейти к настройкам».
- Changes:
  - Turning on is instant. If the add-on needs others, the note says «Включено вместе с ним: …».
  - Turning off, a profile with something to turn off, and the undo go through `AddonChangeDialog` (from
    `DisableImpact`: menu, widgets per board, settings, what stops, SensorBox's outputs warning, «Ничего не
    удаляется»).
  - «Включить всё» needs no confirmation and shows a banner with «Вернуть как было».
- The «Новое» badge stays on the tab until it is opened. There is no popup after the update.
- On the move, the screen shows «Остановитесь, чтобы менять дополнения» and its switches are disabled.
- First run (new installs only): step 2 «Что включить» (`AddonProfilePicker.kt`) offers three profile cards and
  «Выбрать по пунктам».
  - Preselected: «Минимум» at ≤ 2.2 GB RAM or tier LOW, with «Рекомендуем для этой магнитолы (N ГБ)»; otherwise
    «Стандарт».
  - «Готово» → `finishFirstRun` (snapshot «после первой настройки»). If the process dies before that, the step comes
    back.

## WU6: presets

- `AddonNeeds` + `ui/AddonPresetGate.kt`:
  - `AddonNeedsBadge` shows «Нужно: Медиа, Карты» on a preset card.
  - `applyWithAddons` asks «Включить и применить / Применить без них / Отмена».
  - `AddonGateHost` sits in MainActivity.
- PresetsUi has 2 one-line call sites. `PresetCheck` keeps add-on cards (verified by a test).

## WU7–WU8: content packs

- `packs/`:
  - `PackCatalog` (assets/packs/catalog.json);
  - `PackInstaller`: room check, `Updater.fetchResumable`, sha256, safe unzip (zip-slip, size and count caps, strip),
    atomic swap with recover, a mark, legacy vosk detection, cleanup;
  - `PackManager`: one queue, progress, cancel, remove only by the driver;
  - `PackFs`: installed, then the assets (bundlePacks), else null;
  - `AutoPacks`: the current body right away on the first start after an update, otherwise after 20 s, on network
    return and on body/add-on change. Only ≤ 8 MB, only for add-ons that are on, with backoff 1/5/30/120 min.
- `packs-src/` holds the 12 bodies, 3 engines and boards3d (the 3D views). The boards' `top.*` stay in the APK for the
  wiring diagrams. `car` (SG5) and `car_gt3r` stay in the APK.
- `tools/packs/build_packs.py` builds deterministic STORED zips named `<id>-<sha12>.zip`, the catalog (with each
  tree's digest), and `assets/car_thumbs/` (the chooser's pictures). `--check` reports a stale catalog.
  `verify_release.py` checks the release before an APK goes out. `tools/packs/README.md` is the release routine.
- `-PbundlePacks=true` adds `packs-src` as an assets source (old behaviour, nothing downloaded).
- Readers go through `PackFs`:
  - CarViewer: `car3dDir`, FrameSource, frame-cache key + `PackFs.version`;
  - CarLookSettings (thumbs, download mark);
  - Engine3D (the drawn engine stands in);
  - Boards3D/SensorBoxUi.

## Commits

| Commit | Unit |
|---|---|
| a228d3b | WU1–WU2 registry, state, migration, undo, backup |
| 63a0581 | WU3 background modules, ComponentSwitch, GpsRate, idle rules |
| 6802944 | WU4 hiding in the UI, round-trip test |
| fb12cd9 | WU5–WU6 «Дополнения» screen, first-run profile, preset gate, en.tsv block |
| 9e805fc | WU7–WU8 content packs, asset moves, build script, readers |
| 070669e | fixes from the full suite (see below), this file |
| (this) | emulator polish: undo date under the button, even profile cards, measured car3d memory |

## Verification

- Full `:app:testDebugUnitTest`: **1982 tests, 0 failures** (int had 1884), last run after the polish commit. `:app:assembleDebug` OK.
- The first full run had 5 failures, all from this branch's moves, fixed in 070669e:
  - FailureTest (raw exception text): pack errors now go through `Failure.text`.
  - ScrollCueTest: the confirmation's text uses the alert's own scroller.
  - CarPoseTest: reads the bodies in `packs-src/` too.
  - SettingsMapTest: «Замеры»/G-meter feature switches are the add-ons' now (their `legacyKey`, reachable on
    «Дополнения»); the tab count allows 9 («Дополнения» is a tab by the spec).
- Debug APK: 159 MiB (int) → 112–117 MiB here. The 46.8 MB of packs are out; the release split will be smaller
  still (not built here: no signing).

## Measured memory (emulator 1280×720, API 34, demo data, factory «Главная» with the car between the dials)

`dumpsys meminfo` TOTAL PSS after a forced GC (SIGUSR1), three samples per run, the app restarted for each set:

| Add-ons on | PSS, MB | Native heap, MB |
|---|---|---|
| all 13 (run 1) | 131.4–131.9 | 36.9 |
| all but car3d | 124.7–126.3 | 29.8–31.8 |
| all but media + video | 134.9–135.3 | 40.0–40.2 |
| none (Минимум) | 123.6–126.1 | 29.8–31.6 |
| all 13 (run 2) | 131.8–131.9 | 36.5 |

- car3d off saves **6–7 MB** here (decoded frames, native). The card now says «Память: 7–15 МБ» (bigger screens
  decode bigger frames) in place of the old estimate «до 35 МБ».
- media/video off: no difference at idle on «Главная» (within the ±3 MB spread between runs). Their cost is when
  their screens play; that was not measured. The other add-ons' gain is CPU and wake-ups (GPS 10 Hz → 1 Hz, idle
  links waiting), which meminfo does not show.
- Without the car on «Главная» (the custom layout on the emulator) all sets measured 119–129 MB: within the spread.

## Screenshots (`carpulse-handoff/shots-v2/addons/`)

01 Home all on · 02 Settings with «Новое» on the tab · 03 «Дополнения» · 04 confirm car3d off · 05 details sheet ·
06 left column (count, load, «Включить всё», undo, storage) · 07 grid scrolled · 08 packs sheet · 09 confirm media
off · 10 after media off · 11 undo with its date · 12 Home with media off · 13 confirm undo · 14 confirm profile
«Минимум» · 16 first-run «Что включить» · 17–19 presets with «Нужно: …» and the gate · 20 «Функции» moved hint.

## Tests (new)

AddonRegistryTest, AddonResolveTest, InstallKindTest, AddonMigrationTest, AddonUndoTest, AddonLayoutRoundTripTest,
CardFilterTest, AddonPresetTest, AddonScreensTest, PackCatalogTest, PackInstallerTest (local HTTP server for the
resume), AutoPacksTest (+ PackFs and the load meter), ModuleHostTest, ComponentPlanTest/GpsRateTest,
BackupAddonsTest, IdleRulesTest.

## Not done / open

- USB-screen firmware stays in the APK (8 MB). Packing it needs a download step in the flasher UI.
- The assistant's speech model keeps its own downloader. PackInstaller recognises an existing model as LEGACY, but the
  download itself was not moved onto the pack machinery.
- **After merging wip/d2-scene, its `meta.json` edits land in `packs-src/car_*`. Rerun `tools/packs/build_packs.py`
  and commit the catalog: PackCatalogTest fails until then.**
