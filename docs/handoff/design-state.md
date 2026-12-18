# Design work (wip/design): state for resuming

Worktree: `/Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-design`, branch `wip/design` (base 1.0-beta19). Local commits only.
Build/test only via `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh <worktree> :app:compileDebugKotlin` / `:app:testDebugUnitTest`.

## Goal
Preset looks like DashSSM, but better, on the widget screens (Главная, Мой экран, Динамика):
- card styles «Неон» (magenta segments + ticks + min/avg/max), «Лёд» (cyan), «Красный неон» (red glow frames),
  «Синий LED» (dense, vertical level bar left), «Кокпит» (chamfered tiles, blue→yellow→red bar, round centre dial);
- per-card trip min / avg / max under the number (option);
- «ПРОГРЕВ» badge on coolant and oil while cold; alarm frame flashing at 2.5 Hz;
- screen backgrounds: none / 5 procedural (red lines, neon wave, HUD grid, carbon, petals) / gallery picture,
  with fill/whole, dim, blur (CPU, once, not on LOW), card see-through;
- presets carry the look; «Вернуть» restores it; own presets store it; code/QR carry only built-in backgrounds,
  the .cpreset file embeds the picture (WebP ≤ 1.5 MB); old codes/files import as before.
- Owner's test images (1672×941) in ~/Downloads («Неоновая сакура_ киберпанк-легенда.png», «Неоновый постер Subaru STI у Фудзи.png»):
  only for checking; NEVER bundle (STI/Subaru logos, third-party car).

## Done (commit bf4e480, compiles)
- data/BoardLook.kt (TileStyle, BuiltInBg, BoardLook format/parse/portable/fromOutside, LOOK_BOARDS, LOOK_EXTRA)
- data/BoardLooks.kt (state + settings `look.<board>`), data/TileScale.kt (steps, ticks, aligned segments, lit, zone, label fitting),
  data/TripStats.kt (avg), data/BoxBlur.kt
- Presets.kt: look in apply/undo/current/check/encode (portable), `PresetStore.lookFor` (sender's picture "u" keeps ours),
  `PresetFile` (.cpreset + `CPPBG1:` base64url picture + CRC24), RepoPresetHost.setPref → BoardLooks.reload
- EngineGuard: Repo.tripAvg (1 Hz), "oil" in trip range, reset per trip
- ui/TileLooks.kt: LookCard (5 styles), frames with cheap glow (3 strokes, none on LOW), SegmentScale, SlantBar, GlowLine,
  LevelBar, WarmPill, flash 200 ms, LocalBoardLook / LocalCardAlpha / ProvideLook, LookSwatch
- ui/Wallpapers.kt: import (off main, downsampled, WebP), render cache, CPU blur, ScreenWallpaper (dim toward theme bg:
  darker in dark themes, lighter in light ones; top/foot shade), procedural backgrounds, prune
- ui/LookSheet.kt: «Оформление» sheet, LooksChip, ScreenLooksSection (theme dialog), lookNote
- Integration: Home BarCard, My MiniGauge, Drive Mini/Small → LookCard when a style is set; Panel/Tile alpha; CarDialog resets
  look; MainActivity wallpaper + ProvideLook per screen + rail fades; GaugeImages `bg:<board>` target; edit-bar chip;
  PresetWindow chip/active check/look note/preview; Share file with picture + note; Import reads ≤ 2 MB file, picture applied
- Built-in presets group «Оформление»: My (Кокпит, Неон, Лёд, Красный неон, Синий LED), Home (Кокпит, Неон, Красный неон);
  dial style "cockpit" in GaugePresets.kt
- en.tsv lines for all new strings
- Tests written: TileScaleTest, TripStatsTest, BoxBlurTest, BoardLookTest, PresetLookTest

## State: feature complete, verified on the emulator (wip/design, see git log)
- Unit tests all pass (TileScale 11, TripStats 4, BoxBlur 3, BoardLook 7, PresetLook 14, plus every existing suite).
- Emulator 1280×720 (API 34) screenshots in /private/tmp/claude-501/s/941442678238/scratchpad/shots/design/.
- Fixed after the emulator pass: gallery import refused every picture (bounds-only decode returns null); bars of scales
  holding zero light from zero; a low zone is not lit red under normal values; «-0.0»; ticks give way to a bigger number in
  dense grids; a veil behind the rail over a picture.
- Debug extras for screenshots: `am start -n kg.forester.sg/.MainActivity --ez demo true --ez skipSetup true --es openscreen
  Mine --es preset "myTiles#0"` (index in the «Оформление» group: My 0 Кокпит, 1 Неон, 2 Лёд, 3 Красный неон, 4 Синий LED;
  Home 0 Кокпит, 1 Неон, 2 Красный неон); `--es look "'myTiles=v=1;t=red;bg=u;dim=35;op=70'"` (inner quotes: the device
  shell splits on «;»); `--es lookPicture "myTiles=fuji.png"` (file copied into the app's files dir with run-as);
  `--ei demohot 22` (overheat flash), `--ei demohot -55` after force-stop (cold start, «ПРОГРЕВ»).
- Owner's test images were pushed to the emulator only (/data/local/tmp, app files); never in the repo or APK.

## Next (optional)
- Look at a LOW-tier unit (flat frames, no glow, half-res RGB565 wallpaper, no blur) — not checked on a device.
- Fuel/АКПП screens and Drive presets with looks are not done.

## Remains / known gaps
- Fuel and АКПП screens have no looks (by design).
- Blur is CPU (once) instead of RenderEffect; works on all APIs except the LOW tier.
- Narrow/split (< 900 dp) layout and the compact panel don't show wallpapers.

## How users find it
Long-press a card → edit bar → «Оформление»; «Пресеты» window header → «Оформление», group «Оформление» of ready presets;
top-bar palette (Тема и цвет) → «Оформление экранов».
