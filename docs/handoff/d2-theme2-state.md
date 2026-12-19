# wip/d2-theme2 — state

Base: beta20-int 24a88f4. Rules: phase2-rules.md. Items (1)–(8) of the coordinator's follow-up to d2-theme.

| # | Item | State | Commit |
|---|------|-------|--------|
| 7 | Theme ids never collide; the editor's draft survives process death | done | fb93779 |
| 2 | Header «скрыта на экранах с приборами» | done | eb2a60c (2+3) |
| 3 | Rail width option | done | eb2a60c (2+3) |
| 1 | Settings rows 72 dp / 20 sp | done | 9bed39a |
| 4 | Day/night theme pair | done | dcd3721, e3f187e |
| 5 | LOW-tier snapshot preview | done | 6ebabaf |
| 6 | One import entry for CPP1/CPPBG1/CPT1 in the presets window | done | 60952f2, f467fb5, 7b9e554 |
| 8 | Theme sheet thumbnails via the preset renderer | not cheap: sketches kept, improved | 28774b3 |

## 7. Ids and the draft

- `ThemeSpec.newId(now, random)`: «t-» + the ms in base 36, past the last one given in this run (a counter: two in one ms,
  or a clock set back, don't repeat), + 4 random base-36 characters. Old ids (ms alone) are still own ids.
- `ThemeStore.saveNew(t)` / `added(list, t)`: a new theme (created, duplicated, imported) never goes over another; an id
  already taken gets `ThemeSpec.freshId(taken)`. `ThemeEditor.save` uses it for `session.isNew`, `save` (overwrite) for an edit.
- `data/ThemeDraft.kt`: `ThemeDraft` (spec, typed name, isNew, start, before, beforeLooks, savedAt) as JSON under
  settings «theme.draft»; dropped after 14 days. `ThemeDrafts` store with a flow; `discard()` puts back the looks of the
  screens that still show the draft's (a picture picked in «Фон» is persisted the usual way).
- The editor writes the draft 400 ms after the last change while there are changes (none when back to the start), never
  after its session is gone; `cancel`/`save` clear it; `open` discards an old one first.
- Offered back: `ThemeDraftPrompt()` in `App()` — once a start, parked only (a question while driving is not ok) —
  «Продолжить редактирование» / «Отбросить», a tap beside = later; and `ThemeDraftRow` at the top of «Тема и цвет».
- `ThemeEditor.resume(d)`: «before» = what is on now (the driver may have changed it), the screens still showing the
  draft's looks get their pre-editor looks as «before».
- `Wallpapers.prune` keeps the draft's pictures (one line, d2-presets' file).
- Tests: ThemeIdTest (6), ThemeDraftTest (7, incl. source wiring).

## 2 + 3. Header hidden on the gauge screens; rail width

Both are theme options (design-v2 B1: «Шапка», «Ширина»), set in the editor's «Меню» tab; one commit since they share
the files.
- `ThemeSpec.HeaderSpec.hidden` (JSON `hd.hb`), `ThemeSpec.RailSpec.width: RailWidth` (BASE 1.0 / COMPACT 0.85 / WIDE 1.2,
  JSON `rail.wd`); defaults are not written, older themes load with header shown, width as the names need.
- `Palette.headerHidden`, `Palette.railScale` via ThemeBuild.
- MainActivity: `headerHidden(screen, navPos)` = theme option && Главная/Мой экран/Динамика && a side rail (with the menu at
  the top or bottom there is nowhere for the clock: the header stays, the editor says so). `rememberHeaderHidden` adds
  «Check Engine» off: while codes are reported the header is back with its amber engine (the rail top has no room for a
  third control). App() and AppPreview skip TopBar + its spacer; NavRail's top shows `RailClock()` (clock in the label size,
  LinkIcon under it, a tap on it works as in the header), its box as tall as it needs.
- `railWidth` = `railNatural` × `railScale`, never under `car.tap + 4.dp`; NavBar items follow it too.
- Not moved to the rail: the theme button, demo pill, status pill, GPS, exit — they stay on the other screens' header.
- Tests: ThemeHeaderRailTest (4).

## 1. Settings rows in the calm style

- `SwitchRow` (Components.kt), calm themes only: min height `Ui.rowMin` (72 dp, or the tap token if larger), the name in
  `SETTING_TITLE_CALM` (16 sp → on a parked page `parkedSp` makes it secondary + 2 = 20 sp on 10", ≈ body = secondary×1.11
  on every diagonal; tested), a hairline (`Ui.hair()`) under each row. Other themes unchanged.
- `SettingTitle(text)`: a setting's name over its hint and chips; calm → the same body size, else 15 sp as before. The 35
  standalone `T("…", 15.sp)` names in the settings pages became `SettingTitle` (LogSettingsScreens 17, CarSetup 15, VoiceUi,
  BrandLogo, OtherCar 1 each; one-line changes in others' files).
- `SettingsSection`, calm: a quiet head in the captions' size and colour (Medium), no band, 24 dp above.
- The hint stays one line + «i» (spec allows two lines; the one-line rule is tested elsewhere and kept).
- SettingsMapTest updated: it looked for `T("Размер экрана"`, now `SettingTitle("Размер экрана"` (same title, new call).
- Not done: tabs as a vertical list on ≥ 1100 dp (spec A3 option, not asked); the page-by-page check is by screenshots at
  1280×720 and 1024×600 (see shots).
- Tests: SettingsCalmRowsTest (4).

## 4. Day/night theme pair («Тема днём и ночью»)

- `data/DayNight.kt`, pure: `sunElevation(lat, lon, utc)` (Almanac low-precision, tested against solstice/equinox noon
  heights and Бишкек's sunset/sunrise), `bySun` with a band (night ≤ −2°, day ≥ +0.5°, in between as it was),
  `nextChange` (for the status line), `zoneLongitude` (no place known: the time zone's middle at 45°N).
- `DayNight.Engine.step(mode, now, utc, zone, systemNight, systemTrusted, lat, lon)`: AUTO uses the unit's night mode
  (Configuration.uiMode NIGHT_YES/NO) once it was **seen to change** while the app ran (`DayNightPrefs.systemTrusted`;
  a unit stuck at one value — or a phone with a permanent dark system theme — says nothing, the sun decides); the signal
  must hold 15 s (a tunnel's mouth); one automatic switch keeps ≥ 5 min. DAY/NIGHT = the driver's override, at once;
  back to AUTO decides at once too.
- No SSM headlight bit exists in the code (sensors' zone): «По фарам» is the unit's own night mode, which many head
  units drive from the illumination wire. Said so in the UI line («по ночному режиму магнитолы (фары, подсветка)»).
- `DayNightPrefs`: JSON under «theme.daynight» (on, day id, night id, mode), «theme.sysNight», «theme.place» (the last
  GPS place, kept when it moved ≥ 0.5°, so a start without a fix knows where it is).
- `ui/DayNightUi.kt`: `DayNightRunner()` in App() (every 15 s while STARTED, and at once on a uiMode/settings change;
  never under «Конструктор темы»; an own theme that is gone is passed by; own themes go on via ThemeStore.apply as in
  the sheet). `DayNightSection()` in «Тема и цвет» and Настройки → Внешний вид: the switch, two slots (picture + name,
  a tap opens a picker; the night's lists dark themes only), Авто | День | Ночь, a status line («Сейчас ночь: по солнцу,
  рассвет около 07:08»). First switch-on: the theme on for its phase + Светлая or Графит for the other.
- A theme tapped in the sheet with the pair on becomes the current phase's theme; a light one at night becomes the
  day's and isn't put on (hint says so).
- Not done: «text at 92 % at night» and «no white fills > 20 % at night» (spec A2) — the night slot only offers dark
  themes, which covers the second. Debug: `--es dayNight auto|day|night|off`, `--es ownTheme '<ThemeSpec JSON>'`.
- Saved in the editor with the pair on: it becomes the phase's theme (`chooseTheme`), else the switch would put the
  pair's back within seconds. A deleted own theme named in the pair: its base takes its place (Графит at night when the
  base is light).
- Tests: DayNightTest (12).

## 6. One «Импорт» for presets and themes

- `data/SharedImport.kt`: `kind(text)` = PRESET / THEME / NONE by what is in the message part (the CPPBG1 picture after it
  left aside; both codes: the first). Files are told by content, not by name.
- Presets window (d2-presets' PresetsUi.ImportDialog, a call point of 5 lines): the clipboard prefill takes a theme's code
  too; when the text (pasted, from the clipboard or read from a file) is a theme, the theme's own `ThemeImportDialog`
  takes over with `initial = PresetFile.write(text, picture)` — the file put back together, so a .cptheme's picture comes
  along. PresetsPage closes itself when «Конструктор темы» opens (1 line).
- `ThemeImportDialog(initial)`: reads a whole file (with picture) or a code; given a preset's code or file it says where it
  goes («Пресеты» → «Импорт» on that screen) instead of «нет кода темы».
- Found on the emulator: typed into the presets field, the code turns into a theme's at «CPT1:» and the theme's window
  took over with the cursor at 0, so the rest landed before «CPT1:». `ThemeImportDialog` now starts with the cursor after
  the text and, when handed an unfinished code (not a whole code, not a file), focuses its field so the typing goes on.
  Two characters typed while the windows changed were still lost, so the presets window now hands a whole code (or a
  file) over at once and an unfinished one only after the typing pauses (`THEME_HANDOVER_MS` 800 ms).
- Tests: SharedImportTest (5: codes, files by content, a theme file through the presets window whole, wiring with the pause, hand-over).

## 5. LOW tier: the editor's preview as a still

- `SnapshotBox(key)` in ThemeEditor.kt, used by `PreviewFrame` when `C.flat` (LOW tier): the preview is composed live
  and recorded into a GraphicsLayer while the draft changes; `SNAPSHOT_MS` = 250 ms after the last change (key = the
  palette, the draft's looks, the compare press, the screen) plus 4 frames it is read into an ImageBitmap and the live
  composition is let go — no more recomposition with each ECU sample. A layer that reads back empty (`Thumbs.blank`,
  some old Androids) keeps it live. The line under the preview says «Снимок, обновляется после изменения».
- During a slider drag the preview is live (the key changes every frame), as before; the saving is while idle.
- Tests: ThemeSnapshotTest (2, source wiring; the capture itself is Android).

## 8. Theme sheet thumbnails

- Not done with the preset renderer, on purpose: Thumbs draws a board with the palette that is on — `C.palette` is one
  global state for the whole app, not a CompositionLocal — so a picture of the board in another theme would mean putting
  that theme on for the frames it takes (the visible app recomposes in it, a flash per card). Making the palette a
  CompositionLocal is a sweep through every component; not for this release.
- The sketches stay and now show what a theme changes in the layout: the rail's width (`railScale`, narrower without
  names), plates under every item (`railPlates`), the header line and clock or none (`headerHidden`, the cards go up).
- Tests: ThemeSketchTest (2).

## Screenshots (carpulse-handoff/shots-v2/d2-theme2/, emulator 1280×720 160 dpi, demo data)

- Settings, calm (Графит): 01–08 the eight tabs at 1280×720 (07b Система scrolled), 09 Внешний вид scrolled;
  10–17 the same at `wm size 1024x600` (10b, 13b, 16b scrolled), 18 Home at 1024×600. Nothing clipped: the canvas
  is ≈ 1180×691 dp there, rows keep 72 dp, names one size.
- 20 Home with the header hidden (clock + link in the rail's top), 21 Динамика hidden, 22 Расход (no board: header stays);
  23 rail compact, 24 rail wide; 25 editor «Меню»: «Ширина меню» and «Скрыть на экранах с приборами».
- 26 the theme sheet's own themes: sketches without the header / narrow / wide.
- 30 the pair at night (Графит), 31 by day (Светлая), 32 the sheet's section on «День», 32b the slots, 33 the night
  picker (dark themes only), 34 «Авто» with «Сейчас день: по солнцу, закат около 17:38».
- 40 a change in the editor, 41 after the app was killed: «Тема не сохранена», 42 the row in «Тема и цвет», 43 resumed
  (the change is there), 44 after «Отбросить».
- 50 a weak unit (Мощность магнитолы → Слабая): «Снимок, обновляется после изменения».
- 59 the presets window, 59b its «Импорт», 60 a theme's code typed there → «Импорт темы» «Lagoon evening», 61 opened in
  the editor.
- Each session backed up settings.xml first and restored it byte-identical (cmp). The fourth pass's first restore read
  back different (the app had written after the stop); restored again under the lock at once, identical, app not running.

## Build

- Full `:app:testDebugUnitTest :app:assembleDebug` at e3f187e: green, 2258 tests.
- Final full run at 7b9e554 (all items + the import fixes): green, 2259 tests, 0 failures; debug APK built.

## Follow-up (a)–(e), after the review

| # | Item | State | Commit |
|---|------|-------|--------|
| a | Header hidden: theme, demo (×), GPS, exit reachable from the rail | done | 15eca42 |
| b | Real theme sheet pictures (built-in assets, own themes at save) | done | b96710c |
| c | Night text at 92 % (night half of the pair) | done | 1d4ed1f |
| d | Theme import given a preset code opens the presets window's import | done | 9388664 |
| e | Two lines of hint before «i» in the calm lists | done | 8ee7f8d |
| — | Merge beta20-int 8151ccc | done | 05926d2 |

**a.** `RailTop` (header hidden): clock; link + GPS (`GpsIcon(compact)`, the satellite alone, its colour says the state,
a tap tells the count); the demo plate as icon + × (`DemoPill(tiny)`, the same «Выключить демо?» question). `RailFoot`
above «Настройки»: «Тема и цвет» and the exit (left out where the app is the unit's home, as in the header). 52 dp tall,
two to a row where the rail has 2×52 dp + edges (`railPairs`), else one under the other — compact (68 dp, icons only)
included. The list between scrolls as before. Check Engine still brings the header back.

**b.** `ui/ThemeThumbs.kt`. Built-in: `tools/theme-thumbs.sh` puts each theme on the debug build in the emulator
(a fresh settings set past the first-start questions; the driver's set put back byte for byte), the home screen with demo
data at 1280×720 → 320×180 webp, `assets/theme-thumbs/<id>.webp`, 6–14 KB. Own: the editor's preview is recorded into a
graphics layer on every unit; at «Сохранить» `PreviewGrab.shot()` switches the preview to the home screen if needed, waits
for it to settle and reads it, then the theme is saved and the picture written off the main thread to
`files/theme-thumbs/<id>.webp` (in backups beside «backgrounds»; copied with «Дублировать»; removed with the theme and, at
start, for themes no longer there). `ThemeThumbnail` draws the picture, else `ThemeSketch`. `ThemeEditor.save` returns the
saved theme (null when full). Tests: ThemeThumbsTest (every built-in has its webp ≤ 40 KB; wiring).

**c.** `C.nightDim` set by `DayNightRunner` while the pair is on and its phase is night; `C.Text` and `C.Ink` at
`NIGHT_TEXT` (0.92) of their brightness where they are light. The spec ties it to night, so only the pair's night.
Tests: NightTextTest.

**d.** `ThemeImportDialog`: a whole preset code (`presetCodeWhole`) or a preset file goes on. From the theme sheet:
`openPresetImport` — the board from the code (home when unknown), the screen opened, `presetsAsked` + `presetImportAsked`;
`PresetsPage` opens with «Импорт» and `ImportDialog` takes the code (picture too) once; the theme sheet closes. Opened from
the presets window, it goes back to that window's import (`onPreset`). A damaged preset code stays and says what it is.
Tests: SharedImportTest.

**e.** Calm themes: `hintLines` 2, `hintMax` 120 characters before «i» (SwitchRow, SettingHint); other themes one line.
Checked at 1280×720 and 1024×600 (shots 83–86). Tests: SettingsCalmRowsTest.

**Merge.** beta20-int 8151ccc merged: Backup.kt conflict (add-ons prefs/remigrate from int + the theme-thumbs folder),
en.tsv (both blocks kept, no duplicate keys).

**Build.** Full `:app:testDebugUnitTest :app:assembleDebug` after the merge: green, 2512 tests, 0 failures. (A first try
stopped on «no space left on device» — the disk had 2.2 GB free; it passed on the retry.)

**Emulator.** The emulator was not running after the usage-limit pause; started the AVD carpulse_hu on port 5554 under the
emu.sh lock and left it running.

**Follow-up shots** (shots-v2/d2-theme2/, APK after the merge): 70 compact, 71 normal, 72 wide, 73 icons-only rail with
the header hidden (clock, link, GPS, demo ×, theme, exit); 74–76 the same at 1024×600; 77 the demo's ×, 78 the exit,
79 the theme button — each from the rail; 80 the sheet with the built-in pictures, 81 an own theme saved in the editor
with its picture (the others, made by a debug extra, keep the sketch); 82 the pair's night; 83–86 two-line hints at
1280×720 and 1024×600 (85a Внешний вид); 87 a preset code typed into the theme's import → the presets window on
«Мой экран» with «Импорт пресета» and the code. Settings backed up and restored byte for byte (cmp).
