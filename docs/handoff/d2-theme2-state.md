# wip/d2-theme2 — state

Base: beta20-int 24a88f4. Rules: phase2-rules.md. Items (1)–(8) of the coordinator's follow-up to d2-theme.

| # | Item | State | Commit |
|---|------|-------|--------|
| 7 | Theme ids never collide; the editor's draft survives process death | done | fb93779 |
| 2 | Header «скрыта на экранах с приборами» | done | (2+3 one commit) |
| 3 | Rail width option | done | (2+3 one commit) |
| 1 | Settings rows 72 dp / 20 sp | todo | |
| 4 | Day/night theme pair | todo | |
| 5 | LOW-tier snapshot preview | todo | |
| 6 | One import entry for CPP1/CPPBG1/CPT1 in the presets window | todo | |
| 8 | Theme sheet thumbnails via the preset renderer | todo | |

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
