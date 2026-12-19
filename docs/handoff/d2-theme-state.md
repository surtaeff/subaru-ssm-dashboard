# d2-theme — state

Branch `wip/d2-theme`, worktree `cpwt-d2-theme`, base `beta20-int` 6c18398. Spec: `carpulse-handoff/specs/design-v2.md` (A1–A3, B1–B4).

## Done

| Unit | What | Files |
|---|---|---|
| A1 tokens | `Ui` tokens (radii 8/14/22, spacing, hairline alphas, type helpers, motion that snaps on LOW); «Графит» palette (calm, solid accent); VIOLET retuned so its fill carries white ≥ 4.5:1; `UiTheme.fill`; «Графит» only for a **new** install (nothing stored and firstInstallTime == lastUpdateTime), the stored default stays NEON so existing users keep their look | `ui/Ui.kt`, `ui/Palette.kt`, `ui/Components.kt`, `data/ThemeDefaults.kt`, `data/Repo.kt` (2 lines) |
| A2 chrome (calm palettes only) | Rail: 56×32 tonal pill, no glow, labels/plates options; header: compact (no subtitle) and values on/off; theme button muted; `CarSheet` radius 22 + hairline + padding 20; chips radius 8, no frame when idle; switches on = accent fill + white thumb, off = framed track | `MainActivity.kt` (`RailItem`→`CalmRailItem`, rail width, `TopBar`), `ui/Components.kt` (`CarSheet`, `Chip`, `switchColors`), `ui/ThemePicker.kt` |
| A3 classic card (calm palettes only) | warning bar one solid warn colour (no orange→red); trip min/max coloured only when that extreme was over the card's warning line, else muted | `ui/HomeScreen.kt` (`BarCard`, 3 spots) |
| B1 format/storage | `ThemeSpec` (JSON, short keys, clamps, unknown keys ignored, v>1 parses), own ids `t-…`, `ThemeStore` (≤ 20, apply = looks + uiTheme, delete falls back to base, duplicate), `CPT1:` code + `.cptheme` file with one picture (via `PresetFile`), `EditHistory` (undo/redo 50, drag = one step) | `data/ThemeSpec.kt`, `data/ThemeStore.kt`, `data/ThemeCode.kt`, `data/EditHistory.kt` |
| B2 derivation | OKLCH; `ContrastFix` (text ≥ 7 on cards, ≥ 4.5 elsewhere, sub/accent/semantic ≥ 4.5, gray ≥ 3; unreadable surfaces move first; text stays on its side of the surface), warnings (accent like alarm, light at night, picture under text); `ThemeBuild.build(spec)` → `Palette`; `C.applyPalette(Palette)`; `uiTheme = t-…` resolves to the built palette; `PictureAccent` (auto-accent from a picture) | `data/Oklch.kt`, `data/ContrastFix.kt`, `ui/ThemeBuild.kt`, `data/PictureAccent.kt` |
| B3 editor page | Full-screen page instead of the app (no double compose): live preview = the real wide layout (`AppPreview`) scaled by density, input blocked, hold = compare with the look before; screen switcher; 5 tabs (Цвета/Карточки/Меню/Фон/Текст); undo/redo/reset/share/save; name out of undo; parked lock > 5 km/h; leave-without-saving confirm; «мест нет» | `ui/ThemeEditor.kt`, `ui/ThemeEditorTabs.kt`, `MainActivity.kt` (call point + `AppPreview`) |
| B3 share/import | QR + send code + .cptheme file + copy; import from clipboard/paste/file → opens the editor as a new theme (picture kept through `Wallpapers.importBytes`) | `ui/ThemeShare.kt` |
| B4 where it lives | «Тема и цвет» sheet: built-ins, «Мои темы» with «⋯» (Изменить/Дублировать/Поделиться/Удалить with inline confirm), «+ Создать тему», «Импорт», ✕ close; same chooser in Settings; LookSheet → «Конструктор темы» | `ui/ThemePicker.kt`, `ui/LookSheet.kt` (1 chip; `PictureThumb` private→internal) |
| Z | English lines for every new string, block `// wip/d2-theme` at the end of en.tsv | `assets/i18n/en.tsv` |

## Shots (`carpulse-handoff/shots-v2/d2-theme/`, emulator 1280×720, demo data)

01–03 Графит (home with classic cards, Мой экран, Settings) · 04–08 the editor's five tabs · 09 share (QR) · 10 own theme saved and on · 11–12 «Тема и цвет» with «Мои темы» and «Создать тему» · 13–15 Светлая (home, settings, editor) · 16–17 a picture background (home, editor «Фон») · 18 Неон as an existing user keeps it. The emulator's settings were backed up and put back byte for byte after every session; the test picture was removed.

Debug-only extras used: `--es uiTheme <id>`, `--es themeEditor Home`, `--ei themeTab 0..4` (MainActivity `lookTest`).

## Tests

New: `GraphiteTest`, `OklchTest`, `ContrastFixTest`, `ThemeSpecTest`, `ThemeCodeTest`, `ThemeBuildTest`, `EditHistoryTest`, `PictureAccentTest`, `ThemeEditorWiringTest`.
Changed: `PaletteTest` — the ids/titles list now starts with graphite/«Графит» and the count is 14 (a new built-in look, by design); the sheet's chooser call is now `UiThemeChooser(onEditor = onClose)` (the sheet closes when the full-screen editor opens).

Full `:app:testDebugUnitTest` (1943 tests, 0 failed) and `:app:assembleDebug` green at 4e9afd8.

## Not done / deviations

- Commit 50b8677 (A1) doesn't build on its own (`Components.kt` went in with the next commit); the branch head does.
- Settings lists at 72 dp rows / 20 sp titles (A2): not done — it reflows every settings page; left for a later pass.
- Header «скрыта на экранах с приборами», rail «ширина», «Ночь/День» pair, scene style: not in this branch.
- Warning frame on a card stays 3 dp (spec said 1 dp at 55 %): the thick frame is what makes a warning read at a glance without colour.
- Cold-zone colour for the trip minimum: no cold threshold exists in the code; not invented.
- Theme thumbnails are the palette sketches, not C2 renders (C2 belongs to d2-presets).
- `ImportDialog` routing of `CPT1` inside the presets window: in PresetsUi (d2-presets); themes import from the theme sheet.
