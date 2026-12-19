# wip/d2-theme2 — review state

Reviewer's pass over the branch's own changes (`git diff 8151ccc 4008518`, items 1–8 and follow-up a–e). Fixes are on
wip/d2-theme2 after 4008518, one commit per finding group, each with its test. Not pushed.

## Commits

| Commit | What |
|--------|------|
| 59cf036 | Day/night with no place: the time zone's standard offset (summer time out); the unit's night mode trusted for a week after a change seen, not for ever |
| 8cae127 | A light theme saved in the editor at night: the night's theme and looks back on, not the draft's; an own night theme edited into a light one leaves the night to Графит |
| be3692d | Built-in theme pictures tinted to the driver's hue (Графит, Неон, Светлая); the picture cache by bytes, emptied at a memory trim |
| (this file) | review state |

Tests added: D2Theme2ReviewDayNightTest (2), D2Theme2ReviewPairTest (3), D2Theme2ReviewThumbsTest (2). ThemeThumbsTest's
wiring line follows the load's new signature (same claim). No user-visible strings were added, so en.tsv is unchanged.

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

7. **Headlights always on.** Where a unit drives its night mode from the illumination wire and the driver keeps dipped
   beams on by day (law in RU/KG), the unit says night all day; once trusted the pair follows it. Point 5 helps only when
   no change is seen for a week. A real fix (e.g. the unit's night accepted only with the sun below some height) changes
   the meaning of «по ночному режиму магнитолы» — owner's call.
8. **No place in the southern hemisphere.** `ZONE_LAT` is +45° for every zone, so with no GPS place ever kept the seasons
   are mirrored (Sydney in December: night some hours early). Head units have GPS and the place is kept, so rare.
9. **The draft has one slot.** `ThemeEditor.open` discards a pending draft without asking when the editor is opened for
   another theme. The draft row sits at the top of «Тема и цвет», so it is visible; asking first would be the safer UX.
10. **An expired draft (> 14 days) stays in the settings text** and `Wallpapers.prune` keeps its picture. Not cleared on
    purpose: head-unit clocks jump (a clock ahead at boot would delete a live draft for good).
11. **Restore merges `theme-thumbs`.** `Backup.restoreFiles` copies over the folder; a theme id present now and in an
    older backup without its picture keeps today's picture. Pictures of themes not restored are pruned at the next start
    (`ThemeThumbs.init`). No theme or setting can be lost by it.
12. **Own themes' pictures keep the hue they were saved in**; a theme following the hue shows the old one after a hue
    change until it is saved again.
13. **Status line time moves.** `DayNightLive.next` is the first 5-minute step from now past the threshold, recomputed
    every 15 s, so «закат около …» shifts by a few minutes between ticks (only the sheet recomposes).
14. **`ThemeThumbs.cached/key` stat the own theme's file on the main thread** per card composition; small (one stat).
15. **A stale `presetImportAsked`.** If the presets window does not open after `openPresetImport`, the code waits and the
    next «Пресеты» opens with «Импорт» and it.
16. **Source-string tests.** NightTextTest's second test, ThemeSnapshotTest, the wiring halves of ThemeDraftTest,
    ThemeThumbsTest and DayNightTest check text in the source, not behaviour. DayNightTest's
    `aSavedOrDeletedThemeKeepsThePairRight` passed while finding 2 was live. The new `Config.chosen` tests are behavioural.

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

## Emulator

One session (emu.sh): settings.xml backed up, debug APK installed, accent «Зелёный» + Графит written, theme sheet
screenshot, settings restored and compared with `cmp`: identical. No APK copies kept.
