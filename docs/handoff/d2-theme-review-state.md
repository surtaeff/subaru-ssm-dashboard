# d2-theme — review state

Reviewer pass over `git diff 6c18398..0a11f4e` (4 commits) on `wip/d2-theme`. Rules: `carpulse-handoff/specs/phase2-rules.md`;
spec: `design-v2.md` A, B. Classes: CONFIRMED (shown by a failing test, a screenshot or a deterministic code trace, as
noted), PLAUSIBLE (reasoned, not shown), REFUTED (looked into, not a bug).

## Status

Done. Fix commits on `wip/d2-theme` (not pushed), each with tests:

| Commit | What |
|---|---|
| 3ed7d1e | own themes read whatever the driver picks (contrast fixer, accent lift, honest tick) |
| ce24b6a | a restored backup keeps its look, only a blank install gets Графит |
| bdfc3e6 | picking a picture no longer deletes own themes' pictures |
| 7aaafa5 | the bars of Неон and Светлая look as in beta19 (`C.Accent` back, `C.AccentFill` for new buttons) |
| 01091fd | the editor rests while driving and ignores the ECU's samples |
| 01dfb5b | the calm menu ends across an icon, not across a name |
| a750f37 | «✕» in the editor finds the picture it puts back |
| 5f2110b | a fixed «Карточки» row prints its colour |
| 25e252a | coordinator: «Фиолетовый» as in beta19, the lavender is Графит's own (item 16) |
| c8ca919 | coordinator: Графит's bars in its accent, the fill under words only (item 17) |
| 2d6ef13 | coordinator: the screens' and own themes' pictures go into backups (item 19; Backup.kt, outside the zone) |

Tests: full `:app:testDebugUnitTest` + `:app:assembleDebug` at 2d6ef13: 1971 tests in 192 classes, 0 failed (1963 at
5f2110b, baseline 1943 at 4e9afd8); Beta19LooksTest and BackupPicturesTest added with the coordinator's decisions. New: ThemeReviewTest (2000 random own themes over every base + cases), ThemeKeepsTest,
AccentFillTest, ThemeEditorLockTest, CalmRailTest. Updated with a reason: GraphiteTest (firstTheme takes «empty»),
ThemeEditorWiringTest (the moving flag is a derivedStateOf).

Shots (`carpulse-handoff/shots-v2/d2-theme/`, review build, emulator 1280×720 and 1024×600, settings restored after):
`r01-home-graphite-1280.png`, `r03-home-graphite-1024.png` (rail: the last item seen shows its icon only; compare
01-home-graphite.png), `r02-editor-graphite.png` (preview «0,00» is the needle under the point, see 10),
`r04-home-neon-bars.png` (Неон rail and bars as beta19), `r06-editor-own-light-cards.png` (light grey «Карточки» on
Графит: theme fixed, row warns «⚠ 1.6 : 1» + «Исправить»; taken before the hex fix, shows «#FF…»); final build:
`r06b-editor-own-light-cards-after.png`, `r06c-editor-own-light-cards-rows.png` (rows «Карточки» / «Подписи» warn with
the real colour, «Текст» ✓ 7.4 : 1), `r08-settings-own-mint-dark-ground.png` (Мята with its ground set to #7C0036:
its white cards turned dark grey, every word reads).

## Findings

| # | Class | What | Fix |
|---|---|---|---|
| 1 | CONFIRMED (failing test) | «Графит» went on for an existing driver whose beta19 backup is restored into a fresh install (Настройки → Резервная копия restarts the app with the old settings.xml; Android's own restore does the same before the first start): a backup has no `uiTheme` when the look was never changed, and `firstInstallTime == lastUpdateTime` | `ThemeDefaults.firstTheme(empty, …)`: only when the settings hold nothing at all, read first in `Settings.init` |
| 2 | CONFIRMED (failing tests, r06) | `ContrastFix.fix` couldn't fix a colour on the wrong side of its surface: light grey «Карточки» on Графит (text 1.8:1), black text on a dark theme (1.15:1), white text on Светлая (1.0:1), Мята's white cards under a dark ground (1.0:1), a grey card on Светлая (accent 4.46:1, #111 fallback). The theme put on stayed unreadable and could be saved; the row showed «✓ 1.8 : 1» in green. The driver's hue on own cards was never checked (violet 2.9:1 on a mid-grey card) | the ground decides the words' side; surfaces leave towards the other end; every colour toned towards its side (`ContrastFix.toward`, may cross over); `Palette.accentLift` lifts the followed hue on own cards; a base's own accent keeps the fixed main; light fallback black; `isDark` = the fixer's side; the tick only when it passes. 2000 random own themes over every base all pass `check()` |
| 3 | CONFIRMED (code + 18-home-neon-unchanged) | Неон/Светлая drivers: `C.Accent` (every bar, the dialogs' filled buttons) ended in the dark fill shade instead of the main one — not in the spec, every existing driver's bars changed | `C.Accent` back to beta19 for the gradient themes; `C.AccentFill` for the new pages' buttons; the editor's button picks its words by contrast; a copy keeps its base's `onAccent` unless it fills its own accent |
| 4 | CONFIRMED (code) | `ThemeEditorPage` read `Repo.live.collectAsState().value` in its composition: the whole page and preview recomposed on every ECU sample | `derivedStateOf`: recomposes only when parked/moving flips |
| 5 | CONFIRMED (code) | the > 5 km/h lock covered only the right panel: the name field (keyboard), undo/redo, «Сбросить», «Поделиться», «Сохранить» stayed live while driving | all of the top bar rests while moving, ✕ alone works |
| 6 | CONFIRMED (failing test) | `Wallpapers.prune` (after every picture pick) didn't count own themes: a saved theme's picture was deleted when that theme wasn't on → re-applying it shows no picture | `theme.own` added to the references |
| 7 | CONFIRMED (code trace) | picking a picture in the editor's «Фон» persists it on the board and prunes: the board's picture from before is then named only by the session (`beforeLooks`), so it was deleted, and «✕» / undo put back a look whose file is gone | no pruning while the editor is open (cleaned at the next pick after it) |
| 8 | CONFIRMED (r06) | a fixed «Карточки» row printed the fix's ARGB, «#FFC0C0C0», cut to «#FF…» | masked to six digits |
| 9 | CONFIRMED (shot 01) | calm rail at 1280×720: the scroll cut «АКПП» across its name under the divider | `Ui.railPeekHeight`: when the calm list scrolls, items a little taller so the last one seen is cut across its icon (45 % shows under the fade); never shorter (tap token kept); r01/r03 |
| 10 | REFUTED | editor preview «0,00» vs home «0.00» | not a locale: the same text «0.00» in both (uiautomator dump); at preview scale the needle's tip under the decimal point reads as a comma. The dial's ticks use Locale.US and its readout the default locale — on a ru unit the readout is «0,00» on every screen (beta19, not this branch) |
| 11 | REFUTED | debug adb extras | `uiTheme`, `themeTab`, `themeEditor` are inside `lookTest`, which returns unless FLAG_DEBUGGABLE. After merging wip/logs, `testExtras` gates them too (its TEST_EXTRAS lists uiTheme) |
| 12 | REFUTED | in-app updater / adb `install -r` / beta19 without `uiTheme` | updates move `lastUpdateTime`: look kept. Single process. Rotation: `configChanges` covers it |
| 13 | REFUTED | hostile CPT1 / `.cptheme` | input ≤ 4096 chars, inflate ≤ 16 KB, file ≤ PresetFile.MAX_FILE, JSON parse in runCatching (incl. StackOverflowError), values clamped, ids `t-[0-9a-z]{1,24}`; no crash, memory bounded |
| 14 | REFUTED | «can't save while it fails contrast» trapping the driver | saving never checks contrast: the raw colours are stored, the fixer runs at every build; the row offers «Исправить» |
| 15 | REFUTED | 13-home-light partial icon at the rail foot | the beta19 scroll peek; Светлая is not a calm palette |
| 16 | DECIDED → fixed | VIOLET was retuned (#A855F7 → #A898FF and its shades) for every look: every Неон/violet driver saw it | coordinator: «Фиолетовый» back to beta19 byte for byte; Графит shows it as its own lavender (`Palette.violet` = `GRAPHITE_VIOLET` #A898FF / #6F57F2 / #4E7CFF); the editor's accent row keeps #A898FF as a choice. Beta19LooksTest pins every old look × every hue to beta19's formula. With the stock violet back (4.2:1 on Неон's card, as in beta19), own themes now always lift the followed hue (`accentLift = !accentSet`), so a copy of Неон reads; Неон itself is untouched |
| 17 | DECIDED → fixed | Графит's bars used the fill (#6F57F2); the spec mockup has the accent (#A898FF) | coordinator: `C.Accent` (bars, progress, lines) is the accent itself in the solid looks; the new `C.AccentButton` (dialogs' ActionButton, media's selected mode and play control, video's play button) the fill. Identical to `C.Accent` in every look from before |
| 18 | PLAUSIBLE | `ThemeSpec.newId` = millis in base 36: on a unit without a clock that starts at the same time every boot, a new theme at the same millisecond as an old one would overwrite it on save | very unlikely; make ids unique against the store if it ever shows |
| 19 | DECIDED → fixed (outside the zone: Backup.kt, minimal) | `Backup.FILES` had no «backgrounds»: pictures of boards and own themes were not in a backup | the folder is in the copy: newest first, one picture over 8 MB left out with a log line, 48 MB in all; restore writes what the copy holds and deletes nothing, so an old copy (no folder) leaves the unit's pictures as they are. BackupPicturesTest |
| 20 | PLAUSIBLE | process death in the editor: the unsaved draft is lost; a picture picked in it stays on its board | acceptable; a draft in prefs if wanted |
| 21 | PLAUSIBLE | while the editor is open, alerts show only in the small preview's header | owner to judge |
| 25 | PLAUSIBLE — UX | a warned row is narrow: «⚠ 1.6 : 1» and «Исправить» leave room for «#C0…» only (r06c) | author: drop the hex on warned rows or put the ratio under it |
| 22 | NOTE | B5 LOW-tier still-preview not built (no double compose: the editor replaces the app); settings rows 72 dp not done (author's note) | — |
| 23 | NOTE — merge | wip/logs changes the TopBar line to `val linkNote = noLinkText(noLink, recovering)`; d2-theme's compact header `if (noLink \|\| !C.palette.headerCompact)` will conflict: resolve as `if (linkNote != null \|\| !C.palette.headerCompact)` | at merge |
| 24 | NOTE | cleared data on an install never updated starts in «Графит» | acceptable: everything else is reset too |
