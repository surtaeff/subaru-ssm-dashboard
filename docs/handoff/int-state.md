# beta20 integration — state (resume from here)

Worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int, branch `beta20-int`, based on 7ae1bf9 (1.0-beta19).
Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int :app:compileDebugKotlin`
(shared queue, max 2 builds machine-wide). Merge order: perf, ecu, fuel, ux, design, then link (coordinator update:
wip/link finished at b59fb1e, merge it last) (`git merge --no-ff`). Not merged: wip/3d, backup/link-wip-ee62dc1.
Reviewers may add commits to wip/ecu, fuel, ux, design, link later: re-merge when the coordinator asks.

Note: carpulse-handoff/mainactivity-keepscreenon.patch is NOT a valid patch (it was saved through rtk's diff
summary). The real patch was re-made from the main checkout's uncommitted MainActivity.kt diff (identical content).

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 0 | keep-screen-on fix | 01d70de | — | — |
| 1 | wip/perf@1562d24 | a8edb69 | none | OK (11m35s) |
| 2 | wip/ecu@91dc7a2 | cf49a46 | none | OK |
| 3 | wip/fuel@aed4bc6 | 3634780 | en.tsv | OK |
| 4 | wip/ux@fd247c0 | fd35468 (+5c8ac3f test) | en.tsv, MainActivity, Repo, LogColumns, HeaderPlan, Metrics | OK + 9 targeted test classes 75/75 |
| 5 | wip/design@4452804 | 3808ad1 | en.tsv | OK + 9 design/λ test classes 60/60 |
| 6 | wip/link@e231c15 | e48776e | en.tsv, EcuService | full run below |

## Conflict resolutions
Helper scripts (scratchpad, re-runnable on a re-merge; exact-text, they stop if a hunk differs):
/private/tmp/claude-501/s/941442678238/scratchpad/int/{tsv_resolve.py,resolve_ux.py,resolve_ux_tsv.py,resolve_design.py}.
- en.tsv (every merge): append-only on both sides, conflict = both tails. Kept ours then theirs, then dropped later lines
  whose key already appeared (tsv_resolve.py; prints keys whose duplicate had another value). `// file` comments kept.
- fuel: only en.tsv (166 lines appended, no duplicate keys).
- ux (fd247c0), resolve_ux.py + resolve_ux_tsv.py:
  - data/Repo.kt load(): both — `lpgOn.value = …` (fuel) and `topIcons`/`alertMute` (ux).
  - ui/HeaderPlan.kt headerPlan(): both params, `gas` (fuel) then `extraDp` (ux); all callers use names.
  - MainActivity.kt TopBar: `gas = rememberLpgBadge()` (now named) + `extraDp = …`; row: CheckEngine, LpgBadge, TopShortcuts.
    (LpgWiringTest's source checks still match.)
  - service/LogColumns.kt: both consts (LPG, LAMBDA); `offered(widebandOn, lpgOn, lambda)` filters all three, so all
    off = beta19 columns; order: old cols, λ (in the first list), wideband 5, gas 2.
  - ui/Metrics.kt Indicator: fuel's `unitNow` + ux's `mixture`/`lambdaSource`; unit = kind ?: unitNow ?: mixture unit.
    ofParam: ecu's RomRaider gauge scale (scale.start/endInclusive) + ux's `mixture = isAfrUnit`.
  - en.tsv: «ещё {} с» was in both with different English («{} s more» fuel, «{} s left» ux): one key serves the LPG
    warm-up countdown and the timed press countdown → «{} s left».

- design (4452804): only en.tsv. Auto-merged EngineGuard checked by hand: ecu (afCorrHi/afLearnHi roles, fineTrim,
  camSkewText, RomRaider.borrowed), ux (sw64_* roles, DefogLog.feed/reset, Alerts.newTrip() in newTrip) and design
  (tripStats, rangeSample/RANGE_KEYS, tripAvg reset in newTrip) all present.

- link (e231c15), resolve_link.py: service/EcuService.kt extras(): both — link's `engineSeenMs = now` stamp and ux's
  `WakeWatch.engineSample(...)`. Auto-merged parts checked by hand: the poll loop keeps ecu's
  `if (fast && EcuLink.sideReads !== client)` gating and the RomProbeJob hook beside link's recoverMute (bounded by
  recoveredAtCycle) / muteEnds / stopLeftoverStream; onSnapshot keeps link's `UnitPower.state.ecuAnswered()` and ux's
  defogger log gate + full-names file restart; BootReceiver keeps ux's WakeWatch.broadcastWake(); WakeWatch has link's
  UnitPower calls before wake(). SsmClient: ecu's readBlock (A0) beside link's read() timing/reprobe (independent paths).
  `node tools/log-upload/test.js`: 20/20.

## Semantic fixes (not flagged by git)
- design × ux, λ: design's styled cards show the trip average from Repo.tripAvg (kept in AFR); ux converts the trip
  min/max for "afr" in tripRangeState but design's tripAvgState only knew DistanceUnits → «Ø14.6» beside «↓0.92 ↑1.05»
  with «Смесь: λ». tripAvgState now converts "afr" through Mixture.shown like tripRangeState (resolve_design.py).
- fuel × ux, CSV full names: fuel's titles «Топливо: 0 бензин, 1 прогрев, 2 газ» / «Расход газа, л/ч (м³/ч)» broke ux's
  «name, unit» rule (LogFullNamesTest.aUnitInTheNameIsTheColumnsUnit; fullName would read «Топливо: 0 бензин»). Now
  «Топливо: 0 бензин / 1 прогрев / 2 газ» and «Расход газа, л/ч или м³/ч», LogColumns.unit("gas_lh") = «л/ч или м³/ч»
  (full name «Расход газа (л/ч или м³/ч)», ≤12 chars for CsvRead.nameAndUnit). en.tsv lines replaced in place
  (they were fuel's own, new in this release) + «л/ч или м³/ч» added.
- fuel × ux, AlertKinds: fuel's `lpgEmpty` alert added to the «Смесь и топливо» group (AlertMuteTest scans raises),
  + 2 en.tsv lines.
- New test app/src/test/java/kg/forester/sg/LogHeaderBeta19Test.kt: all new options off → header byte-identical to
  beta19's (51 keys taken from 7ae1bf9's LogColumns.all minus the wideband group); each option appends after.
- KeepScreenOnTest.windowFollowsTheSetting (64ad0c9): a source check of the old inline `collect { on -> addFlags/
  clearFlags }`, which the keep-screen-on fix (step 0) moved into applyKeepScreenOn. Updated to the new shape and
  made stricter (decorView.keepScreenOn, re-applied in onResume). The main checkout's uncommitted MainActivity change
  (same fix) fails this test there too.
- Checked, nothing to do: Settings keys (no pref key used by two branches; Backup copies whole prefs files and the DB),
  DB version (only fuel touches Db: v5), AlertKinds (scan of every Alerts.raise id after each merge: none missing),
  i18n `python3 tools/i18n/scan.py stats` after every merge: pending = beta19's (62 keys, 3717 chars, all old:
  Torrent/Video/Tpms/…), nothing new pending.

## Build / test status
- Each merge: `:app:compileDebugKotlin` green (perf 11m35s cold, then 4–6 min); ux and design also ran their tests.
- After all six (e48776e): `:app:testDebugUnitTest` 176 classes, 1884 tests, 1 failure (KeepScreenOnTest, see
  above) → fixed in 64ad0c9; `:app:assembleDebug` OK (apk still named …beta19, version untouched on purpose).
- FINAL (64ad0c9): `:app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug` BUILD SUCCESSFUL —
  176 classes, 1884 tests, 0 failures, 0 errors, 0 skipped (all result files fresh); assembleDebug OK.
  i18n scan.py stats: unique 5842, done 5780, nothing new pending. `node tools/log-upload/test.js` 20/20.

## Status: DONE — all six merged, green. Next phase branches from beta20-int.

## Open problems / for a human to double-check
- Reviewers may still add commits on any wip/* branch: `git merge --no-ff wip/<x>` again; the scripts above are
  exact-text and stop if a hunk changed (then resolve by hand the same way).
- ecu × link (not a conflict, worth a look): RomProbeJob's candidate reads go through SsmClient.read, which link
  changed (read-size learning off after a partial answer / for a size answered before, whole-request reprobe). A probe
  read of unknown addresses that the ECU ignores is still a "miss" for the learning; link's reprobe undoes a wrong
  limit within 60 s–10 min. Probe samples cut by a mute recovery count as no answer (ecu's < 3 of 4 rule → no finding).
- Nothing here was run on a device: the merged app is only unit-tested + assembled.
- Scratch worktrees prep/prep2 under the scratchpad were used for trial merges; removed.

# Round 2 (phase-2 branches on 6c18398)

Rules: carpulse-handoff/specs/phase2-rules.md. Round 3 (d2-theme, d2-presets, d2-scene, addons) follows.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 7 | wip/logs@1dc9370 | b212141 | none | OK (1m15s) |
| 8 | wip/sensors@8c4c19d | ca0ba51 | en.tsv (tails) | OK (11m12s) |
| 9 | misfire counters → slow round (integration fix) | 670a6db | — | full run below |

## Conflict resolutions / checks
- sensors: only en.tsv — both tail blocks kept (`// wip/logs`, then `// wip/sensors` and `// wip/sensors (review)`),
  tsv_resolve.py: 0 duplicate keys, 0 differing values.
- EcuService, AlertKinds (changed by both) merged cleanly; checked by hand: sensors' `Fuel.diesel = engine?.diesel`
  (car setup) and `EcuParams.basePoll(init)` (chooseBaseAddresses) sit beside logs' poll-loop changes (StreamCare,
  WakePolicy, Mono intervals, TraceRing) without touching the same code; AlertKinds has logs' voiceMissing and
  sensors' misfire/mafMax/bankSplit. Every `Alerts.raise` id / Analyzer `say` id resolves (AlertMuteTest logic).
- logs' debug-only gate: every adb test extra MainActivity reads (TEST_EXTRAS list, plus lookTest's
  preset/look/lookPicture and pretendCodes' openscreen/demohot/pretendcodes, each behind its own FLAG_DEBUGGABLE
  check) is ignored in a release build. Other intent extras in the app (Fyt track/artist, USB device, BtAudio,
  Updater EXTRA_INTENT, GPS location) are system/vendor broadcasts, not test extras.
- i18n: logs added two journal-only strings in ssm/SsmTrace.kt («--- обмен с адаптером при подключении (последние {})
  ---», «{} [обмен ×{}]»), not in en.tsv and not allowlisted like the journal's other headers → added to
  app/src/test/resources/i18n_allowlist.txt beside them. scan.py stats: pending back to beta19's 3717 chars.

## Integration fix: misfire counters in the slow round
The sensors review: MisfireWatch's counters (roles mf1..mf6 = P63/P64/P69/P70/P151/P152, internal watch → read with
the ticked parameters) were in every plain round: +4 addresses (+6 on an H6) × 4 bytes on the K-line, ~13–16 % longer
round. Existing periodic mechanisms looked at: SlowPoll (one-address cables: PRIORITY every round, the rest in turn),
the TCU's `cycle % tcuEvery`, DynoPoll.fullDue (time-based full read), fastWatchMs (10 s). None fits a K-line plain
round as is, so a small DynoPoll-style time gate was added, used only in the plain round:
- service/SlowRound.kt: `later(slow, now)` → the addresses to leave out of this round (all of them until EVERY_MS =
  1000 ms after the START of the last round that read them; then none, and that round is noted); `answered()` /
  `lost()`. Gap between two reads ≤ EVERY_MS + one round (< 2 s with rounds < 1 s); a lost round leaves them due.
- EngineGuard.slowRoles() / SLOW_ROLES (= mf1…mf6 only: the code has no wider notion of «optional diagnostic extras»;
  afCorr2/mafV/injQty are taken as they happen by their rules, so they stay in every round).
- EcuService.Watch.onlyOf(list): the addresses only those roles need (not shared with another watched parameter, not
  a parameter the driver ticked), cached per params/list.
- Plain round: `later` left out of the joined extras and of pollAlongside (new `later` parameter); `answered()` after a
  round that read them (joined, or apart with ecuWatch.answers), `lost()` on no answer. One-address cables (slow):
  untouched — SlowPoll already asks them in turn with the rest.
- Stream (A8 01): untouched on purpose. A stream can't leave an address out of some frames, and stopping it to read
  them apart is what fragile ECUs fall silent on (StreamCare); there they cost 1 byte a frame (written in SlowRound's
  doc). Risk/decision noted below.
- MisfireWatch: a null (not read this time) no longer drops a cylinder's base; the last read stays the base for
  HOLD_MS = 10 s, so a rise across a gap counts. Between slow rounds the guard feeds the last value (Repo.rrValues
  keeps it), which adds no rise: the minute's count doesn't depend on the read rate. Existing MisfireTest /
  SensorsReviewTest cases unchanged.
- Test app/src/test/java/kg/forester/sg/SlowRoundTest.kt: first round asks them; rounds in between leave them out and
  keep the rest in order; lost round keeps them due; rounds of 150–950 ms → read ≤ 2 s apart and (≤ 400 ms rounds)
  in under half of the rounds; SLOW_ROLES = mf1..mf6; source check of the plain round's wiring; Analyzer gives the
  same «цилиндре 2» WARN with the counters read every 250 ms or every 1.75 s; a dead cylinder read 2 s apart (capped
  steps) is still «one cylinder».

## Build / test status (round 2)
- After each merge: `:app:compileDebugKotlin` green (logs 1m15s, sensors 11m12s).
- FINAL (670a6db + allowlist): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL
  (5m32s) — 197 classes, 2023 tests, 0 failures, 0 errors, 0 skipped (all result files fresh; 1884 round 1 + logs'
  + sensors' 62 + SlowRoundTest 9); debug APK built (still named …beta19, version untouched on purpose).
  MisfireTest 7, SensorsReviewTest 10, AlertMuteTest 11, I18nCoverageTest 4, SlowRoundTest 9: green.
  i18n scan.py stats: unique 5876, done 5814, chars left 3717 (= beta19's), nothing new pending.

## Status (round 2): DONE — logs + sensors merged, slow round in, green. beta20-int = this commit.

## Open problems / for a human to double-check (round 2)
- Stream mode still carries the misfire counters in every frame (+4/6 bytes on a ~40-byte frame, ~10–15 % fewer
  frames/s on 2005+ ECUs that list them). Options if that matters: leave them out of the stream where it stops for
  the transmission anyway (AT, non-fragile: every ≥3 s) and read them apart then; MT/fragile ROMs would then read
  them rarely or never. Not done: untestable here and it touches the stream restart path StreamCare protects.
- From the sensors review (PLAUSIBLE, unchanged): MT cars left at the default «at» gearbox setting get the AT idle
  MAP limit; FuelRegulator FIXED ambiguity; afCorr2/mafV/injQty roles every round (1–2 bytes each, only on H6 /
  turbo / diesel).
- Nothing was run on a device.

# Round 3 (part 1: wip/d2-scene)

Still to come: d2-theme, d2-presets (in review), then wip/addons LAST — it moves car_*/meta.json to packs-src/:
carry the scene's `tail` (+ `bar` on GT3R) fields over into the moved files (or re-run `tools/car_tails.py --write`
there) and re-run build_packs.py; FrameSource treats missing fields as «no lamps», so a loss would be silent.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 10 | wip/d2-scene@86934de | 51be69c | en.tsv, MainActivity | OK (1m48s) |
| 11 | nav hint cleared on listener disconnect (review suggestion) | 321ce29 | — | full run below |

## Conflict resolutions / checks
- en.tsv: both tails kept (tsv_resolve.py: 0 duplicate keys, 0 differing values).
- MainActivity onCreate: the scene re-added `skipSetup` and `splashStay` inline next to the adb block that wip/logs
  had moved into `testExtras()` (debug builds only). Resolution: the scene's `skipSetup` line dropped (testExtras
  reads it already); `splashStay` moved into `testExtras()` and added to TEST_EXTRAS (a release build logs it as
  ignored), keeping its own FLAG_DEBUGGABLE check on the same line (D2SceneReviewTest checks that line). It runs
  before `SplashHold.hold`/the splash composable read it; it now also runs on onNewIntent (debug only, harmless).
  `navHint`: already in TEST_EXTRAS, read in voiceTest(), which only testExtras() calls, plus the scene's own inline
  FLAG_DEBUGGABLE check → behind both.
- Repo.kt auto-merged: the scene's settings (splashMode default "random", splashPool, splashLast, car3dScene,
  navFace); no pref key read by two properties.
- i18n_allowlist.txt auto-merged (round 2's SsmTrace lines + the scene's NavFace stems). Added NavFace's distance-unit
  regex `(км|km|м|m|mi|миль|ft|фут)(?![a-zа-яё])` beside the scene's stems (a regex, never shown): scan.py stats
  back to 3717 pending chars (beta19's).
- No new Alerts.raise ids in the scene.

## Fix: nav hint frozen after notification access is revoked (pre-existing, scene review)
- service/NavGuidance.kt: `disconnected() = onWorker(::forget)` (on the hints' worker thread, after any read still
  queued, so a queued read can't bring the turn back); `internal fun forget() = clear()`.
- service/MediaSessions.kt MediaListener: `override fun onListenerDisconnected() { NavGuidance.disconnected() }`
  (API 24+; on API 23 the callback doesn't exist, as before). onListenerConnected re-reads active notifications.
- Test app/src/test/java/kg/forester/sg/NavAccessTest.kt: forget() clears a set hint; source check of the wiring
  (Handler is a stub in JVM tests, so the posted path itself can't run there).

## Build / test status (round 3, part 1)
- Merge: `:app:compileDebugKotlin` green (1m48s).
- FINAL (321ce29): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (3m59s) —
  202 classes, 2071 tests, 0 failures, 0 errors, 0 skipped (all result files fresh; 2023 round 2 + the scene's 46 +
  NavAccessTest 2); debug APK built (still …beta19). D2SceneReviewTest 2, SplashFrameTest 17, SplashPickerTest 12,
  TestExtrasTest 3, I18nCoverageTest 4, KeepScreenOnTest 3: green. scan.py stats: 3717 pending chars (beta19's).

## Status (round 3, part 1): DONE — d2-scene merged, nav-hint fix in, green. Waiting for d2-theme, d2-presets, addons.

## Open (round 3)
- Nothing run on a device; the Android 12 splash hand-over (values-v31/themes.xml + SplashHold, ≤400 ms) and the
  night scene's lamps need a look on a real unit.
- addons merge: keep `tail`/`bar` in the moved meta.json files (see top of this section).

# Round 3 (part 2: wip/d2-theme)

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 12 | wip/d2-theme@d850d14 | c785ead | en.tsv, MainActivity (TopBar) | OK (1m41s) |
| 13 | scene × theme: one new-install rule | c462058 | — | full run below |

## Conflict resolutions / checks
- en.tsv: both tails kept (tsv_resolve.py: 0 duplicate keys, 0 differing values).
- MainActivity TopBar: wip/logs' `val linkNote = noLinkText(noLink, recovering)` («нет связи» / «связь
  восстанавливается…») and d2-theme's compact header (no line under the car's name) →
  `if (linkNote != null || !C.palette.headerCompact) FitText(linkNote ?: sub, …, if (linkNote != null) C.Orange else C.Sub, …)`.
  A compact header still shows both link states (not only the lost link, as d2-theme's side had it before logs).
- Auto-merged by git, checked by hand (separate places): Repo (theme keys vs the scene's/logs'/sensors' keys: no pref
  key read by two properties), Components (logs' Mono clock in rememberNoLink vs the theme's C accessors), HomeScreen
  (scene's CarSceneTile vs the theme's BarCard), MediaScreen (logs' BtAudio off the main thread vs theme tokens),
  Wallpapers (logs' trim() of the memory cache vs the theme's prune keeping own themes' pictures; the scene's own
  splash pictures live in filesDir/brands, not in backgrounds/, so prune never sees them).
- Scene colours follow the theme: CarViewer's night backdrop is SceneColours(C.Violet, C.Purple, C.theme.second),
  state-backed (a theme change or the editor's live draft rebuilds the drawWithCache); the nav face's accent is
  C.Violet / C.OnAccent; «Авто по теме» decides dark by `C.palette.hair == Color.White`, the same test Palette and
  ThemeBuild use (an own theme sets hair = White when its background is dark). The fixed colours left are the night
  backdrop's blacks and the nav face's dark glass (dark by design in every theme).
- i18n scan.py stats: 3717 pending chars (beta19's); no new Alerts.raise ids.

## Fix: the scene's «Авто по теме» default and «Графит»'s fresh-install rule (scene × theme)
- Before: d2-theme gives «Графит» to a new install only (settings completely empty at the first start, installed
  not updated: ThemeDefaults.firstTheme). d2-scene gave «Авто по теме» when `setupDone` was false at the FIRST READ
  of the setting — that read comes when the 3D car is first drawn, i.e. after the setup, so a new install got the
  classic scene under «Графит», and an update whose setup was never finished got the night one under its «Неон».
- Now one rule: Settings init writes `car3dScene = "auto"` in the same branch that writes «Графит»; unset reads as
  «Классика» for everyone else, with no write-back. `SceneStyle.initial(stored, newInstall)` (was `setupDone`,
  meaning inverted); SceneMathTest's three calls updated to the new parameter, same expectations.
- New test app/src/test/java/kg/forester/sg/ThemeSceneDefaultTest.kt: new install → graphite + AUTO → NIGHT in
  graphite; updated / restored / unknown times → no graphite, CLASSIC; source check that both are written in the one
  branch and the getter no longer reads setupDone. GraphiteTest's own checks unchanged.

## Build / test status (round 3, part 2)
- Merge: `:app:compileDebugKotlin` green (1m41s).
- FINAL (c462058): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (3m28s) —
  219 classes, 2161 tests, 0 failures, 0 errors, 0 skipped (all result files fresh; 2071 part 1 + the theme's 87 +
  ThemeSceneDefaultTest 3); debug APK built (still …beta19). Theme*Test, GraphiteTest 9, ContrastFixTest 10,
  SceneMathTest 16, D2SceneReviewTest 2, I18nCoverageTest 4: green.

## Status (round 3, part 2): DONE — d2-theme merged, scene/theme default agreed, green. Next: d2-presets, then addons.

## Open (round 3, part 2)
- Compact header + demo: the short DemoPill relies on the line under the name saying «демо-данные»; a compact
  header hides that line (d2-theme's own behaviour, unchanged) — the pill still says demo, just shorter.
- Nothing run on a device: «Графит» + night scene on a fresh install is only unit-tested.

# Round 3 (part 3: wip/d2-presets)

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 14 | wip/d2-presets@872cb63 | 25a6042 | en.tsv, MainActivity (lookTest), HomeScreen (tiles) | OK (2m11s) |
| 15 | presets × theme × scene test | 9de7ed1 | — | full run below |

## Conflict resolutions / checks
- en.tsv: both tails kept (0 duplicate keys, 0 differing values).
- MainActivity lookTest (debug only, its own FLAG_DEBUGGABLE check at the top): d2-theme's editor shot extras
  (uiTheme / themeTab / themeEditor) and d2-presets' `presetsDebug(i)` (presets / thumbsView) both kept.
- HomeScreen HomeTile: "minimap" = the presets' FrozenMap in a preset's picture; "car3d" = the scene's
  CarSceneTile when live, and in a preset's picture (LocalFrozen) the presets' `Panel { LiveCar(…) }`, whose
  LiveCar draws FrozenCar: a thumbnail never starts CarViewer's 3D, DgisDashboard or the nav face. (The preview shows
  the still car on an accent floor, not the night scene.)
- Wallpapers.kt (auto-merged): wip/logs' `trim()`, d2-theme's `prune` (own themes' pictures, editor open) and
  d2-presets' `keep = false` for preview renders + previewLook — all three present. The presets' undo snapshot lives
  in `presetPrev.*`, which prune already counts; Thumbs.prune is the presets' own cache, a separate folder.
- Thumbnails × d2-theme: ThumbKey's `theme` extra is `paletteSig(C.palette, C.theme)` = SHA-1 of the whole Palette
  data class (font aside) + the shown accent → every d2-theme field (violet, solidAccent → AccentButton, accentFill,
  headerCompact, calm, own «t-…» themes built by ThemeBuild into C.palette, an own theme edited in place) changes
  the key; C.theme is `palette.accentFor(chosen)` (Palette.violet applied). Pictures render through the same C.*
  accessors as the screens.
- d2-theme's LookSheet «Конструктор темы» chip: LookSheet untouched by d2-presets, present. PresetFit.extra (the
  hook addons will set) present in data/Presets.kt.
- Need.DIESEL: the presets' CarFacts.diesel comes from EngineId.detect, the same source as wip/sensors'
  Fuel.diesel (EngineId.fromCar / fromRomId) — consistent.
- Other overlaps auto-merged in separate places: Components (presets' LocalFrozen log), Metrics (frozen metric),
  SensorBox (one name for lpgT).
- i18n scan.py stats: 3681 pending chars (below beta19's 3717: the presets translated BuiltInPresets' 3 old ones).
- New test app/src/test/java/kg/forester/sg/PresetsThemeSceneTest.kt: paletteSig changes with headerCompact,
  Palette.violet, solidAccent and the accent; HomeScreen's "car3d" draws the still car in a preset's picture and the
  scene otherwise.

## Build / test status (round 3, part 3)
- Merge: `:app:compileDebugKotlin` green (2m11s).
- FINAL (9de7ed1): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (3m29s) —
  231 classes, 2217 tests, 0 failures, 0 errors, 0 skipped (all result files fresh; 2161 part 2 + the presets' 54 +
  PresetsThemeSceneTest 2); debug APK built (still …beta19). Preset*/Thumb* tests, GraphiteTest, SceneMathTest,
  ThemeSceneDefaultTest, I18nCoverageTest: green.

## Status (round 3, part 3): DONE — d2-presets merged, green. Next and last: wip/addons (carry the scene's
meta.json `tail`/`bar` into packs-src/ and re-run build_packs.py; PresetFit.extra is its hook).

## Open (round 3, part 3)
- Nothing run on a device: the presets page's thumbnails in «Графит»/own themes and the try-on are unit-tested only.
- The theme editor previews the live app: with the scene on the home board it draws the live CarSceneTile there (not
  a still picture as in the presets' thumbnails) — fine by design, worth a look on a weak unit.

# Round 3 (part 4: wip/d2-scene again, the road)

Order still to come (coordinator): addons → sensors2 → d2-theme2, logs2 → wip/3d last.
For addons: meta.json now has `tail`, `bar` (GT3R) AND `ground` (all 14 bodies) — all three must reach
packs-src/car_*/meta.json (or re-run tools/car_tails.py --write there), then build_packs.py.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 16 | wip/d2-scene@e58387e (8e595b2, e58387e on top of 86934de) | ca83553 | none | full run below |

## Checks
- No conflicts. The integration's own edits in the scene's files survived the auto-merge: SceneStyle.initial(stored,
  newInstall) (c462058) and SceneMathTest's three calls with `newInstall` (the scene rewrote much of that test file).
- meta.json: all 14 car*/meta.json have `tail` + `ground`, car_gt3r also `bar`.
- en.tsv: the scene's one line replaced in place inside its own block; tsv_resolve.py: 0 duplicate keys. scan.py
  stats unchanged (3681 pending chars).
- Theme: the road's edge lines, dashes and trails take SceneColours (C.Violet / C.Purple / C.theme.second); the fixed
  colours added are the asphalt's dark blues/blacks. Nitro overlay now only off the night scene (`!night`).
- Presets' thumbnails unaffected: a preset's picture draws FrozenCar, not CarViewer (PresetsThemeSceneTest).

## Build / test status (round 3, part 4)
- FINAL (ca83553): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (3m16s) —
  231 classes, 2220 tests, 0 failures, 0 errors, 0 skipped (all fresh; SceneMathTest 16 → 19); debug APK
  173 458 990 bytes (165.4 MiB, before addons moves the bodies out).

## Status (round 3, part 4): DONE — the road merged, green. Next: wip/addons.

# Round 4 (wip/addons)

Order still to come (coordinator): sensors2 → d2-theme2, logs2 → wip/3d last.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 17 | wip/addons@d3b41db | a734499 | en.tsv, MainActivity, Backup, Speech, HomeScreen, PresetsUi | OK 2m10s (main + unit tests) |

## Conflict resolutions
- en.tsv → both blocks (`// wip/addons`, `// wip/addons review` at the end); tsv_resolve: 0 duplicates. scan.py stats
  unchanged: 3681 pending chars (every addons string translated).
- MainActivity → addons' `skipSetup` (+ `Addons.controller.skipSetup()`, every add-on on) and `settingsTab` moved into
  logs' debug-only `testExtras()`; "settingsTab" added to TEST_EXTRAS (a release build logs and ignores it). The
  profile-step hook (`setup` also while `profilePending`), AddonGateHost, the microphone ask, the mini player gate and
  availableScreens' filter came in clean.
- Backup → addons' PREFS (+ AddonStore.FILE) and `remigrate` + d2-theme's pictures (FILES with PICTURES, the caps,
  `restoreFiles`); on restore: the addons file dropped when the copy had none, then `restoreFiles`.
- Speech → addons' `unloadNow()` + the integration's `trim(critical)` with the link check; `current` gated by
  `Addons.naturalVoices()`; SpeechPipeline untouched.
- HomeScreen `LiveCar` → a preset picture's `FrozenCar` first (d2-presets), else CarViewer + `CarPackStatus` (addons).
- PresetsUi → the old `PresetWindow` dropped (d2-presets rewrote it as PresetsPage; HEAD side empty). The gate is wired in
  the new page instead: `AddonNeedsBadge(addonCards(e))` round each PresetCard; `applyNow` (the sheet's «Применить
  сразу» and the import) goes through `applyWithAddons`; `TryOnUi.commit()` (the try-on bar's «Применить») too —
  «Отмена» leaves the trial on. `addonCards(e)` = the preset's cards as written + as fitted (addons' own rule).

## Auto-merged, checked by hand
- meta.json: every packs-src/car_*/meta.json is byte-identical to int's assets/car_*/meta.json (tail + ground, GT3R's
  bar stays in assets with SG5). build_packs.py rebuilt the catalog (the 12 body packs get new sha/file names; engines
  and boards unchanged); `--check` ok; `verify_release.py --dir build/packs` all 16 ok (offline; the «packs» release
  does not exist yet). car_thumbs/ committed (12).
- CarViewer/CarLookSettings: every frame/meta/plates read goes through `car3dDir` → PackFs (FrameSource, carStill,
  CarFrames keyed by PackFs.version, CarLookSettings thumbs); d2-scene's tail/bar/ground parsed from the same meta.
- Rail: the calm rail and the plain one both draw `visibleScreens()` → `availableScreens()` (addons' filter), so a
  switched-off add-on's screen leaves both.
- EcuService: addons' ModuleHost replaced the direct starts; the integration's SlowRound untouched.
- New-install rules: addons' InstallKind signals are read before Settings writes the «Графит» theme (Repo init order).

## Fixes made in the merge
- CarSceneTile (d2-scene's 3D card, which replaced LiveCar in the home tile) gets `CarPackStatus` as LiveCar has.
- Preset pictures: ThumbEnv extras carry `body=1/0` (is the body pack here, `car3dDir != null`, re-read on
  PackFs.version) — a picture drawn with the SG5 stand-in is not taken off the disk once the body arrives; PreviewCar's
  still is keyed by PackFs.version too.
- AddonsIntegrationTest (4): the presets page gate, CarPackStatus on the scene card, the debug-only extras, the
  pictures' body key.

## Build / test status (round 4)
- First full run (a734499): 2334 tests, 2 failed — SceneMathTest `everyModelHasItsLampsWhereACarsTailIs` and
  `everyModelStandsOnTheRoadWithRoomBesideItsWheels` still listed the bodies in src/main/assets only; addons moved 12
  of them to packs-src/ (the test found 2 < 13). Updated to read assets + packs-src (one `bodyDirs()`, as addons did in
  CarPoseTest); the same checks on all 14 bodies, nothing weakened.
- FINAL: `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL — 250 classes, 2334
  tests, 0 failures, 0 errors, 0 skipped (all fresh). build_packs.py `--check` ok.
- Debug APK: the file is 168 204 560 bytes, but that is AGP's incremental packaging (the removed bodies leave holes in
  the zip): its 1333 entries hold 119.2 MB compressed (lib 74.4 MB for two ABIs, dex 23 MB, assets/usbscreen 4.1, car
  2.7, car_gt3r 2.7). A clean build ≈ 114 MiB (was 165.4 MiB at f81b692). No car_<body> other than car/car_gt3r in it.
- tools/car_tails.py takes the root: `python3 -I tools/car_tails.py packs-src --write` for the pack bodies (default
  is app/src/main/assets), then build_packs.py.

## Status (round 4): DONE — addons merged, green. Next: sensors2.

# Round 5 (wip/3d)

wip/3d branches from 7ae1bf9 (beta19), not from int; it already put its four new bodies in packs-src/.
Order still to come (coordinator): sensors2 → d2-theme2, logs2, addons2.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 18 | wip/3d@1c95021 | 13eaef5 | none | full run below |

## What came in, and the merge work
- CarHeader `car3dFor`: SF for Foresters ≤2001 (and non-JDM 2002), BH for Legacy/Outback/Lancaster ≤2003 (USDM 2004);
  GH/BP only by hand. CarViewer `CarModels3d` gains SF, BP, BH, GH (the generated three marked «(из фото, бета)»).
  int's PackFs `car3dDir`/FrameSource/scene/PreviewCar code untouched (auto-merge, no conflict).
- packs-src/car_{gh,bh,bp,sf}: 72 car/white/mask frames each, plates.json, meta.json.
- tools/car_tails.py: the REVIEWED boxes for car_gh, car_bh (+bar), car_sf added (BP keeps what is found).
  `python3 -I tools/car_tails.py packs-src --write`: all 16 pack bodies' meta.json byte-identical to before (wip/3d had
  written the same values) — the tool now reproduces them.
- Packs: build_packs.py → 20 packs (56.3 MB), the 4 new ones 2.4–2.6 MB each (under AutoPacks' 8 MB, so the SF and BH
  are fetched by themselves once the ECU names the car), titles straight from CarModels3d; 4 new car_thumbs; `--check`
  ok; `verify_release.py --dir build/packs` all 20 ok (offline).
- en.tsv `// wip/3d` block at the end: the three «(из фото, бета)» model names and the four «Кузов …» pack titles.
  scan.py stats back to 3681 pending chars.
- README «3D-модели» credits came in with the branch (SF by goldenblack4, CC BY 4.0; the photo sources). Not edited
  here. Stale since addons, not touched: README line ~237 still says `app/src/main/assets/car_va, car_22b, car_gc`
  (now packs-src/).
- AddonsIntegrationTest +1: SF/BH cars → their pack, the 3D add-on's, ≤ AUTO_MAX, a thumbnail, not in the APK; GH/BP
  titles marked. SceneMathTest's bodyDirs() now sees 18 bodies.

## Build / test status (round 5)
- FINAL (13eaef5): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (2m36s) — 250
  classes, 2339 tests, 0 failures, 0 errors, 0 skipped (all fresh). Car3dChoiceTest 19 (wip/3d's 4 new cases),
  SceneMathTest 19 on 18 bodies, PackCatalogTest 4, AutoPacksTest 8, AddonsIntegrationTest 5, I18nCoverageTest 4.
- Debug APK: 1337 entries, 119.3 MB compressed (the 4 bodies are packs: only their thumbnails, ~41 KB, in it); the file
  168 204 860 bytes is the incremental packaging's (see round 4).

## Status (round 5): DONE — wip/3d merged, green. Next: sensors2.

# Round 6 (wip/sensors2)

Base 8657144 (int after round 2). Order still to come: d2-theme2, logs2 (after its review), addons2.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 19 | wip/sensors2@1b76f91 | af87d85 | en.tsv | full run below |

## Conflicts / checks
- en.tsv → both (`// wip/sensors2` block last); tsv_resolve 0 duplicates; scan.py stats 3681 pending chars (unchanged).
- EcuService (auto): HandBits (`decodeEcu`, `skipping`/`skippingJunk`, `withoutHandJunk`), LockWatch, Ssm1Values,
  `carNotFromRom`, the OBD PID 0B scale memo sit beside addons' ModuleHost and the integration's SlowRound
  (`later`, `slowRound.answered/lost`) untouched. EngineGuard drops hand-set-bit misfire roles before `slowRoles()`
  sees them, so the slow round never asks for an address the ECU lacks.
- Repo: `obdMapScales` beside the d2-theme/addons settings; no pref key read twice. Backup copies the whole
  "settings" prefs file, so it is in a copy.
- LogColumns: misfire_c1…c6 after every other column, only as many as the guard reads (LogHeaderBeta19Test below).
- EcuCapsUi/SensorBoxUi: d2-theme has not restyled these files in int (SensorBoxUi: 3 lines since round 2); the new
  BoxVccTrim panel uses the file's own pattern (C.CardHi/C.Border, 12 dp, Chip, SettingHint). For d2-theme2.
- AlertKinds: no new id missing (tyre$wheel/leak$wheel are the old templated ones).

## Build / test status (round 6)
- FINAL (af87d85): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (6m43s, the
  queue shared) — 259 classes, 2407 tests, 0 failures, 0 errors, 0 skipped (all fresh). LogHeaderBeta19Test 3,
  Sensors2ReviewTest 9, HandBitsTest 10, ObdRound2Test 19, SlowRoundTest 9, AlertMuteTest 11, I18nCoverageTest 4.
- Debug APK: 1337 entries, 119.3 MB compressed (file 168 204 860 bytes, incremental packaging).

## Status (round 6): DONE — sensors2 merged, green. Next: d2-theme2, logs2, addons2.

# Round 7 (wip/logs2)

Base 24a88f4. Order still to come: d2-theme2, addons2.

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 20 | wip/logs2@9e5bfbd | 0c0c031 | EcuService (1 hunk) | full run below |

## Conflict / checks
- EcuService, the dyno short list: sensors2's `dynoSkip` (HandBits' junk-only skip) kept, with logs2's
  `modeScore.at(…)` moved after it (null for a side job's reads, the dyno's short list, CodeWatch's plain hold).
- Auto-merged, checked by hand: StreamPlan (atConnection / streamAgain / afterSilent / tcuBeforeStart / tcuInStream),
  CodeWatch's hold, MuteSeen, `silentCountInDrive`. A held or refused stream falls to the plain branch, which still
  goes through SlowRound (`later` out of the extras, `answered/lost`) and `decodeEcu(…, skip)` (HandBits); the stream
  path decodes with the same `skip`. No StreamPlan decision reads values outside those two branches.
- Speech: logs2's `SpeechMemory.unloads(…)` inside the integration's `trim(critical)`; addons' `unloadNow()` and
  `naturalVoices()` kept; MemoryTrim calls `trim(critical = VOICE_EVEN_LINKED)`.
- SceneNav (d2-scene) uses `NavFace.etaOf`; NavGuidance keeps the integration's `disconnected()`.
- i18n_allowlist: both sides; scan.py stats 3681 pending chars.

## Build / test status (round 7)
- FINAL (0c0c031): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (4m43s) — 268
  classes, 2461 tests, 0 failures, 0 errors, 0 skipped (all fresh). Logs2Fixes 13, Logs2Review* 11, StreamReplay 8,
  NavText 9, MemoryTrim 4, SlowRound 9, HandBits 10, NavAccess 2, I18nCoverage 4.
- Debug APK: 1337 entries, 119.3 MB compressed.

## Status (round 7): DONE — logs2 merged, green. Next: d2-theme2, addons2.

# Round 8 (wip/demofix)

| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 21 | wip/demofix@8b0c884 (from int 8151ccc) | af447e4 | none | full run below |

- LpgDemo (the demo and linkdemo drive the LPG switch in memory only), EcuService demoLoop/onSnapshot hooks,
  TripTracker's lpgNow shared as lpgNowOf. scan.py stats 3681 pending chars (unchanged).
- FINAL (af447e4): `:app:testDebugUnitTest :app:assembleDebug --continue` via gbuild.sh BUILD SUCCESSFUL (3m22s) — 270
  classes, 2469 tests, 0 failures, 0 errors, 0 skipped (all fresh); LpgDemoTest 7, CarTurnStepTest 1, LpgSwitchTest 15,
  LpgWiringTest 7.

## Status (round 8): DONE. Next: d2-theme2, addons2.

# Round 9 (wip/d2-theme2)

| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 22 | wip/d2-theme2@8d4d2c4 (held int 8151ccc) | 200a932 | none | full run below |

- Settings: private main constructor + `Settings.over(p)` for tests; no int code or test builds Settings otherwise
  (LpgDemo only reads one). Backup FILES gains "theme-thumbs" (BackupPicturesTest). MainActivity: ThemeOpenAsk,
  DayNightRunner beside AddonGateHost; the debug extras gate unchanged. en.tsv: `// wip/d2-theme2` (its place from its
  own base, before addons) and `// wip/d2-theme2 review` at the end; 0 duplicates, 0 lines removed, 3681 pending chars.
- FINAL (200a932): full suite + assembleDebug via gbuild.sh BUILD SUCCESSFUL (5m10s) — 286 classes, 2538 tests, 0
  failures, 0 errors, 0 skipped (all fresh).

## Status (round 9): DONE. Next: addons2.

# Round 10 (wip/addons2)

| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 23 | wip/addons2@25ac568 (held int af447e4) | a53a9b4 | en.tsv | full run below |

- en.tsv → both blocks; tsv_resolve 0 duplicates; 3681 pending chars.
- MainActivity: `packsBase` in TEST_EXTRAS and inside the debug-only `testExtras()` (beside settingsTab).
- Settings: no addons2 code or test constructs Settings (d2-theme2's private constructor + `Settings.over(p)` holds).
- build.gradle: `usbscreen-*` left out of the APK unless `-PbundlePacks=true`; no usbscreen-*.bin in the debug APK.
- Packs: `python3 -I tools/packs/build_packs.py` → 37 release packs, 67.3 MB (64.2 MiB): 16 bodies, 3 engines,
  boards3d, 17 usbfw_*; catalog unchanged by the rebuild (the auto-merge was already right); `--check` ok;
  `verify_release.py --dir build/packs` all ok (offline). The 2 voice models (vosk en 41.2 MB, ru 46.2 MB) are external
  entries (tools/packs/external.json) on the existing «voice-model» release + alphacephei, not in build/packs.
- FINAL (a53a9b4): full suite + assembleDebug via gbuild.sh BUILD SUCCESSFUL (3m46s) — 293 classes, 2571 tests, 0
  failures, 0 errors, 0 skipped (all fresh). Debug APK: 1334 entries, 115.4 MB compressed (≈110 MiB clean build).

## Status (round 10): DONE. Upload for the «packs» release: every file in build/packs/ except SHA256SUMS (37).

# Round 11 (wip/uxfix) — the last code merge

| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 24 | wip/uxfix@4cd6b53 (from int d39377b) | 86c21cb | none | full run below |

- Hint paths, settings cross-refs, first-run permission steps, video MoveJudge/pause, the defog log's second file, demo
  sensors/codes, the backup note, names. en.tsv `// wip/uxfix` and `// wip/uxfix review` at the end; 0 duplicates;
  3681 pending chars. No version/README/changelog/latest.json/gradle change. Packs catalog `--check` ok.
- FINAL (86c21cb): full suite + assembleDebug via gbuild.sh BUILD SUCCESSFUL (4m19s) — 308 classes, 2628 tests, 0
  failures, 0 errors, 0 skipped (all fresh). Debug APK (still named beta19, version untouched): 1334 entries, 115.4 MB
  compressed.

## Status (round 11): DONE — all branches merged, green. Release steps (version, README/changelog, packs upload,
## latest.json) are the coordinator's.
