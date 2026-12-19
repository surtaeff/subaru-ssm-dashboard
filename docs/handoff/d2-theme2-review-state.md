# wip/d2-theme2 — review state

Reviewer's pass over the branch's own changes (`git diff 8151ccc 4008518`, items 1–8 and follow-up a–e). Fixes are on
wip/d2-theme2 after 4008518, one commit per finding group, each with its test. Not pushed.

## Commits

| Commit | What |
|--------|------|
| 59cf036 | Day/night with no place: the time zone's standard offset (summer time out); the unit's night mode trusted for a week after a change seen, not for ever |
| 8cae127 | A light theme saved in the editor at night: the night's theme and looks back on, not the draft's; an own night theme edited into a light one leaves the night to Графит |
| be3692d | Built-in theme pictures tinted to the driver's hue (Графит, Неон, Светлая); the picture cache by bytes, emptied at a memory trim |
| 8a5bdf0 | review state, round 1 |
| ec697c4 | Round 2 (coordinator): `Settings.over` + ThemeTestSettings — the theme stores, the editor's save and deletes run over real settings in tests (#16) |
| 98be5c1 | «Авто» by the sun; the unit's night mode only as the driver's pick «По магнитоле» (#7) |
| 7b5c860 | Opening another theme with an unsaved one waiting asks first (#9) |
| a20343d | Theme cards' picture look-up touches no file on the main thread (#14) |

Tests added, round 1: D2Theme2ReviewDayNightTest (2), D2Theme2ReviewPairTest (3), D2Theme2ReviewThumbsTest (2).
Round 2: D2Theme2StoresTest (5), D2Theme2DayNightSourceTest (2), D2Theme2EditorAskTest (5), D2Theme2ReviewThumbsTest +1;
the source-text checks they replace were removed (DayNightTest.aSavedOrDeletedThemeKeepsThePairRight, the save check in
D2Theme2ReviewPairTest, ThemeDraftTest's open/cancel/save lines). Checked: with the round-1 save fix or the ask taken out,
4 of the new tests fail. en.tsv: a `// wip/d2-theme2 review` block (5 lines, round 2's strings).

**Test infrastructure.** `Settings` has a private primary constructor over a SharedPreferences and `internal
Settings.over(p)` for tests; `Settings(ctx)` is unchanged for the app. `ThemeTestSettings` (test sources) puts a map
behind `Repo.settings`, `restart()` makes ThemeStore, ThemeDrafts, DayNightPrefs and BoardLooks read again (a process
death), `done()` unsets `Repo.settings` for the other tests.

## Findings

### CONFIRMED (fixed)

1. **Zone fallback an hour off all summer.** `dayNightTick` passed `TimeZone.getOffset(utc)` (with DST) to
   `zoneLongitude`, so with no GPS place the zone's middle moved 15° east in summer. Berlin, 1 July, 20:30 CEST, sun up:
   the engine said NIGHT. Now `DayNight.sunZoneOffset(tz)` = `rawOffset`; the test shows NIGHT with the old offset and DAY
   with the new one. (59cf036)
2. **A light theme saved at night left the editor's draft on screen.** `ThemeEditor.save` → `chooseTheme` returned false
   (a light theme at night goes to the day slot, not put on), nothing called `C.applyPalette`, so the editor's light
   palette and the draft's board looks stayed on at night. `DayNightRunner.putOn` returns early when
   `Repo.settings.uiTheme` already equals the night id, so the switch never repaired it. Now `save` puts the session's
   `beforeLooks` back, puts the night theme on and re-applies the palette from the setting. (8cae127)
3. **An own night theme edited into a light one stayed the night's.** By day `chooseTheme` set `day = id` and left
   `night = id`: a light theme at night, against design-v2 A2. `DayNight.Config.chosen` (pure, tested) gives the night to
   Графит whenever a light theme holds it, the pair on or off. (8cae127)
4. **Built-in thumbnails in the stock violet** (the author's open risk). Only three built-ins follow the driver's hue
   (Графит, Неон, Светлая; the other 11 have `ownAccent`), so a tint is cheap: `ThumbTint.remap` turns the violet hue band
   to the theme's accent in the chosen hue at decode, off the main thread, keyed by the hue. Checked on the emulator with
   «Зелёный»: the three cards show green bars, icons, rail pill and scene glow; the others are unchanged. Left as is: the
   3D car's paint in those three pictures turns with the glow (the pictures show the default paint anyway, not the
   driver's), and the gradient's blue end stays blue. (be3692d)

### PLAUSIBLE (fixed, safe)

5. **The unit's night mode trusted for ever after one change.** A unit seen to change once (a test of the switch, a phone's
   dark theme turned on for good) and stuck since never let the sun decide again. Now trust lasts `TRUST_MS` (7 days)
   after the last change seen; a clock behind the stored time counts as recent; the first builds' «1» reads as long ago.
   (59cf036)
6. **Theme picture memory.** The LruCache counted 48 pictures (~11 MB decoded) and was never given back. Now 8 MB by size
   and emptied with the backgrounds at `MemoryTrim` PICTURES. (be3692d)

### PLAUSIBLE (documented, not changed)

7. **Headlights always on — FIXED in round 2 (owner's decision).** A unit taking night mode from the illumination wire
   says night all day where dipped beams are mandatory. «Авто» now goes by the sun; the unit's night mode is an opt-in,
   «По солнцу | По магнитоле» under Авто (`Config.unit`, JSON «u», off by default, no migration — the pair is new), with
   the hint «Магнитола, подключённая к фарам, видит ночь всегда, когда горит ближний свет». Picked, it still needs the
   unit seen to change within the week (point 5); until then «…пока по солнцу». (98be5c1)
8. **No place in the southern hemisphere.** `ZONE_LAT` is +45° for every zone, so with no GPS place ever kept the seasons
   are mirrored (Sydney in December: night some hours early). Head units have GPS and the place is kept, so rare.
9. **The draft was let go unasked — FIXED in round 2.** `ThemeEditor.open` with a draft waiting now returns false and
   holds the theme in `pending`; `ThemeOpenAsk` in App() offers «Продолжить редактирование» / «Отбросить» / «Отмена».
   (7b5c860)
10. **An expired draft (> 14 days) stays in the settings text** and `Wallpapers.prune` keeps its picture. Not cleared on
    purpose: head-unit clocks jump (a clock ahead at boot would delete a live draft for good).
11. **Restore merges `theme-thumbs`.** `Backup.restoreFiles` copies over the folder; a theme id present now and in an
    older backup without its picture keeps today's picture. Pictures of themes not restored are pruned at the next start
    (`ThemeThumbs.init`). No theme or setting can be lost by it.
12. **Own themes' pictures keep the hue they were saved in**; a theme following the hue shows the old one after a hue
    change until it is saved again.
13. **Status line time moves.** `DayNightLive.next` is the first 5-minute step from now past the threshold, recomputed
    every 15 s, so «закат около …» shifts by a few minutes between ticks (only the sheet recomposes).
14. **The cards stat a file on the main thread — FIXED in round 2.** The cache key is the id and the `version` the card
    read (every write empties the cache and bumps it), no file. (a20343d)
15. **A stale `presetImportAsked`.** If the presets window does not open after `openPresetImport`, the code waits and the
    next «Пресеты» opens with «Импорт» and it.
16. **Source-string tests — the important ones converted in round 2.** Draft save/restore through a process death,
    the editor's ask, save with the pair on (day/night, light/dark), deletes with the pair, the source setting: all run
    over real settings now (ec697c4, 98be5c1, 7b5c860). Still source-text only (Compose wiring, not cheap without a UI
    test runner): NightTextTest's second test, ThemeSnapshotTest, the LaunchedEffect lines of ThemeDraftTest, the
    wiring halves of ThemeThumbsTest and DayNightTest.

### REFUTED

- **Stuck with the header hidden.** `RailTop` (clock, link, GPS, demo ×) and `RailFoot` (theme, exit) are outside the
  rail's scrolling list on every width (compact 68 dp stacks them), Настройки stays pinned, the header comes back on
  every other screen and with Check Engine. Shots 70–79 at 1280×720 and 1024×600 agree.
- **Id collisions.** Counter + 4 random base-36 characters, and `saveNew` re-ids anything taken; ids stay inside
  `t-[0-9a-z]{1,24}`, so thumbnail file names can't escape their folder.
- **Theme or backup loss via thumbnails.** `Backup` only adds a folder; `init` prunes pictures, never themes.
- **Import handoff losing or duplicating a code.** `kind()` picks the first prefix in both windows, so no ping-pong; the
  handed code is taken once (`presetImportAsked` cleared on read); an unfinished code waits for an 800 ms pause.
- **Day/night flapping.** −2°/+0.5° band, 15 s signal hold, 5 min dwell; polar day/night give a steady phase and no
  status time. Manual modes apply at once.
- **Dashboard cost.** `DayNightRunner` ticks every 15 s (≈ 312 sun evaluations for the status line), writes equal
  values; night text is one state read plus a luminance only at night; SnapshotBox drops the live preview 250 ms after
  the last change; pictures decode on IO.
- **Clipped text at 1024×600.** Shots 10–17, 74–76, 85–86: nothing cut.
- **Weakened tests.** SettingsMapTest and BackupPicturesTest follow renamed calls with the same claim.
- **i18n.** Every new Russian string of the branch has its en.tsv line in the `// wip/d2-theme2` block; I18n tests pass.

## Build

Full `:app:testDebugUnitTest :app:assembleDebug` at be3692d: green, 2519 tests (2512 + 7 new), 0 failures, 0 errors;
debug APK built.

Round 2: full `:app:testDebugUnitTest :app:assembleDebug` at 957e208: green, 2530 tests, 0 failures, 0 errors; debug APK
built. (The first try failed 3 source checks of Settings' constructor text — DisplayTest, GraphiteTest,
ThemeSceneDefaultTest — moved to the new constructor with the same claims in 957e208.)

## Emulator

One session (emu.sh): settings.xml backed up, debug APK installed, accent «Зелёный» + Графит written, theme sheet
screenshot, settings restored and compared with `cmp`: identical. No APK copies kept.

Round 2: three short sessions at `wm size 1024x600` (reset after), the pair written on with «По магнитоле»: Настройки →
Внешний вид shows «Авто | День | Ночь», «По солнцу | По магнитоле» and both hints in two lines, nothing cut. Settings
restored byte for byte each time (cmp).
